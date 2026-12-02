package com.gdlm.xlikessync.hook;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reflection bridge to the host app's OkHttp3 & Okio classes without bundling OkHttp.
 * Tolerates obfuscated okio.* class/method names via structural discovery, Unsafe allocation,
 * and dynamic sink Proxy fallback.
 */
public final class OkHttpBridge {

    private static final String REAL_CALL_CLASS = "okhttp3.internal.connection.RealCall";
    private static final String PRIMARY_METHOD = "getResponseWithInterceptorChain$okhttp";
    private static final int MAX_REQ_BODY_BYTES = 64 * 1024;
    private static final Pattern DIGITS_PATTERN = Pattern.compile("^\\d+$");
    private static final Pattern OAUTH_UID_PATTERN = Pattern.compile(
            "oauth_token(?:=|%3[dD])\\s*(?:%22|\")?(\\d{2,})(?:-|%2[dD])");
    private static final Pattern TWID_COOKIE_PATTERN = Pattern.compile(
            "(?:^|[;,\\s])twid\\s*=\\s*\"?(?:u(?:%3[dD]|=))?(\\d{2,})\"?");

    private final Class<?> realCallClass;
    private final Method targetMethod;
    private final Method realCallRequestMethod;

    private final Method requestUrlMethod;
    private final Method requestMethodMethod;
    private final Method requestHeaderMethod;
    private final Method requestHeadersMethod;
    private final Method headersSizeMethod;
    private final Method headersNameMethod;
    private final Method requestBodyMethod;

    private final Method bodyWriteToMethod;
    private final Method bodyIsOneShotMethod;
    private final Method bodyContentLengthMethod;
    private final Class<?> sinkType;
    private final Class<?> bufferClass;
    private final Constructor<?> bufferCtor;
    private final Object unsafeInstance;
    private final Method unsafeAllocateMethod;
    private final Method bufferReaderMethod;
    private final int bufferReaderKind; // 1=InputStream, 2=byte[], 3=String
    private final int captureMode;      // 0=none, 1=ctor, 2=unsafe, 3=proxy
    private final String reqReaderDiag;
    private volatile String lastReqReadError = "";

    private final Method responseRequestMethod;
    private final Method responseCodeMethod;
    private final Method responseHeaderMethod;
    private final Method responseHeadersMethod;
    private final Method responseNetworkResponseMethod;
    private final Method responsePriorResponseMethod;
    private final Method responseBodyMethod;
    private final Method responsePeekBodyMethod;
    private final Method responseNewBuilderMethod;

    private final Method respBodyBytesMethod;
    private final Method respBodyContentTypeMethod;
    private final Method respBodyContentLengthMethod;
    private final Method respBodyCloseMethod;
    private final Method respBodyCreateMethod;
    private final boolean respBodyCreateBytesFirst;

    private final Class<?> responseBuilderClass;
    private final Method builderRequestMethod;
    private final Method builderProtocolMethod;
    private final Method builderCodeMethod;
    private final Method builderMessageMethod;
    private final Method builderBodyMethod;
    private final Method builderRemoveHeaderMethod;
    private final Method builderBuildMethod;

    private final Method mediaTypeParseMethod;
    private final Object http11Protocol;

    private OkHttpBridge(ClassLoader loader) throws Exception {
        realCallClass = Class.forName(REAL_CALL_CLASS, false, loader);
        Class<?> responseClass = Class.forName("okhttp3.Response", false, loader);
        Class<?> requestClass = Class.forName("okhttp3.Request", false, loader);
        Class<?> requestBodyClass = Class.forName("okhttp3.RequestBody", false, loader);
        Class<?> responseBodyClass = Class.forName("okhttp3.ResponseBody", false, loader);
        Class<?> mediaTypeClass = Class.forName("okhttp3.MediaType", false, loader);
        responseBuilderClass = Class.forName("okhttp3.Response$Builder", false, loader);
        Class<?> protocolClass = Class.forName("okhttp3.Protocol", false, loader);

        targetMethod = resolveTargetMethod(realCallClass, responseClass);
        realCallRequestMethod = realCallClass.getMethod("request");

        requestUrlMethod = requestClass.getMethod("url");
        requestMethodMethod = requestClass.getMethod("method");
        requestHeaderMethod = requestClass.getMethod("header", String.class);
        Method reqHdrsM = null;
        Method hdrSizeM = null;
        Method hdrNameM = null;
        try {
            reqHdrsM = requestClass.getMethod("headers");
            Class<?> headersClass = reqHdrsM.getReturnType();
            hdrSizeM = headersClass.getMethod("size");
            hdrNameM = headersClass.getMethod("name", int.class);
        } catch (Throwable ignored) {
        }
        requestHeadersMethod = reqHdrsM;
        headersSizeMethod = hdrSizeM;
        headersNameMethod = hdrNameM;
        requestBodyMethod = requestClass.getMethod("body");

        // Resolve okio (obfuscated in X 12.x) structurally inside try/catch so failure never aborts init.
        Method writeTo = null;
        Method oneShot = null;
        Method bodyLenM = null;
        Class<?> sink = null;
        Class<?> bufCls = null;
        Constructor<?> bufCtor = null;
        Object unsafeObj = null;
        Method unsafeAlloc = null;
        Method readerM = null;
        int readerKind = 0;
        int mode = 0;
        StringBuilder diag = new StringBuilder();
        try {
            writeTo = findMethodByNameAndParamCount(requestBodyClass, "writeTo", 1);
            try {
                oneShot = requestBodyClass.getMethod("isOneShot");
            } catch (NoSuchMethodException ignored) {
            }
            try {
                bodyLenM = requestBodyClass.getMethod("contentLength");
            } catch (NoSuchMethodException ignored) {
            }
            if (writeTo != null) {
                sink = writeTo.getParameterTypes()[0];
                diag.append("sink=").append(sink.getName());
                bufCls = discoverBufferClass(sink, responseBodyClass);
                if (bufCls != null) {
                    diag.append(",buf=").append(bufCls.getName());
                    Method streamM = findZeroArgMethodReturning(bufCls, InputStream.class);
                    if (streamM != null) {
                        readerM = streamM;
                        readerKind = 1;
                    } else {
                        Method bytesM = findZeroArgMethodReturning(bufCls, byte[].class);
                        if (bytesM != null) {
                            readerM = bytesM;
                            readerKind = 2;
                        } else {
                            try {
                                Method utf8M = bufCls.getDeclaredMethod("readUtf8");
                                if (String.class.equals(utf8M.getReturnType())) {
                                    utf8M.setAccessible(true);
                                    readerM = utf8M;
                                    readerKind = 3;
                                }
                            } catch (NoSuchMethodException ignored) {
                            }
                        }
                    }
                    diag.append(",rk=").append(readerKind);

                    if (readerM != null) {
                        try {
                            bufCtor = bufCls.getDeclaredConstructor();
                            bufCtor.setAccessible(true);
                            mode = 1;
                        } catch (Throwable ctorErr) {
                            diag.append(",noCtor");
                            try {
                                Class<?> unsafeCls = Class.forName("sun.misc.Unsafe");
                                Field f = unsafeCls.getDeclaredField("theUnsafe");
                                f.setAccessible(true);
                                unsafeObj = f.get(null);
                                unsafeAlloc = unsafeCls.getMethod("allocateInstance", Class.class);
                                mode = 2;
                            } catch (Throwable unsafeErr) {
                                diag.append(",noUnsafe=").append(unsafeErr.getClass().getSimpleName());
                            }
                        }
                    }
                } else {
                    diag.append(",buf=null");
                }
                if (mode == 0 && sink.isInterface()) {
                    mode = 3;
                }
            } else {
                diag.append("writeTo=null");
            }
        } catch (Throwable t) {
            diag.append(",err=").append(t.getClass().getSimpleName());
            mode = 0;
        }
        diag.append(",mode=").append(mode);

        bodyWriteToMethod = writeTo;
        bodyIsOneShotMethod = oneShot;
        bodyContentLengthMethod = bodyLenM;
        sinkType = sink;
        bufferClass = bufCls;
        bufferCtor = bufCtor;
        unsafeInstance = unsafeObj;
        unsafeAllocateMethod = unsafeAlloc;
        bufferReaderMethod = readerM;
        bufferReaderKind = readerKind;
        captureMode = mode;
        reqReaderDiag = diag.toString();

        responseRequestMethod = responseClass.getMethod("request");
        responseCodeMethod = responseClass.getMethod("code");
        responseHeaderMethod = responseClass.getMethod("header", String.class);
        Method respHdrsM = null;
        Method netRespM = null;
        Method priorRespM = null;
        try {
            respHdrsM = responseClass.getMethod("headers");
        } catch (Throwable ignored) {
        }
        try {
            netRespM = responseClass.getMethod("networkResponse");
        } catch (Throwable ignored) {
        }
        try {
            priorRespM = responseClass.getMethod("priorResponse");
        } catch (Throwable ignored) {
        }
        responseHeadersMethod = respHdrsM;
        responseNetworkResponseMethod = netRespM;
        responsePriorResponseMethod = priorRespM;
        responseBodyMethod = responseClass.getMethod("body");
        responsePeekBodyMethod = responseClass.getMethod("peekBody", long.class);
        responseNewBuilderMethod = responseClass.getMethod("newBuilder");

        respBodyBytesMethod = responseBodyClass.getMethod("bytes");
        respBodyContentTypeMethod = responseBodyClass.getMethod("contentType");
        respBodyContentLengthMethod = responseBodyClass.getMethod("contentLength");
        respBodyCloseMethod = responseBodyClass.getMethod("close");

        Method createM = null;
        boolean bytesFirst = false;
        try {
            createM = responseBodyClass.getMethod("create", mediaTypeClass, byte[].class);
        } catch (NoSuchMethodException e) {
            createM = responseBodyClass.getMethod("create", byte[].class, mediaTypeClass);
            bytesFirst = true;
        }
        respBodyCreateMethod = createM;
        respBodyCreateBytesFirst = bytesFirst;

        builderRequestMethod = responseBuilderClass.getMethod("request", requestClass);
        builderProtocolMethod = responseBuilderClass.getMethod("protocol", protocolClass);
        builderCodeMethod = responseBuilderClass.getMethod("code", int.class);
        builderMessageMethod = responseBuilderClass.getMethod("message", String.class);
        builderBodyMethod = responseBuilderClass.getMethod("body", responseBodyClass);
        builderRemoveHeaderMethod = responseBuilderClass.getMethod("removeHeader", String.class);
        builderBuildMethod = responseBuilderClass.getMethod("build");

        Method mtParse;
        try {
            mtParse = mediaTypeClass.getMethod("parse", String.class);
        } catch (NoSuchMethodException e) {
            mtParse = mediaTypeClass.getMethod("get", String.class);
        }
        mediaTypeParseMethod = mtParse;

        @SuppressWarnings({"unchecked", "rawtypes"})
        Object proto = Enum.valueOf((Class<Enum>) protocolClass, "HTTP_1_1");
        http11Protocol = proto;
    }

    public static OkHttpBridge create(ClassLoader loader) throws Exception {
        return new OkHttpBridge(loader);
    }

    private static Class<?> discoverBufferClass(Class<?> sinkType, Class<?> responseBodyClass) {
        Class<?> found = findConcreteBufferFromOwner(sinkType, sinkType);
        if (found != null) {
            return found;
        }
        try {
            Method sourceM = responseBodyClass.getMethod("source");
            found = findConcreteBufferFromOwner(sourceM.getReturnType(), sinkType);
            if (found != null) {
                return found;
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static Class<?> findConcreteBufferFromOwner(Class<?> owner, Class<?> sinkType) {
        if (owner == null) {
            return null;
        }
        Method[][] lists = new Method[][]{owner.getMethods(), owner.getDeclaredMethods()};
        for (Method[] methods : lists) {
            for (Method m : methods) {
                if (m.getParameterTypes().length != 0) {
                    continue;
                }
                Class<?> rt = m.getReturnType();
                if (rt == null || rt.isInterface() || Modifier.isAbstract(rt.getModifiers())) {
                    continue;
                }
                if (sinkType.isAssignableFrom(rt)) {
                    return rt;
                }
            }
        }
        return null;
    }

    private static Method findMethodByNameAndParamCount(Class<?> cls, String name, int paramCount) {
        for (Method m : cls.getMethods()) {
            if (name.equals(m.getName()) && m.getParameterTypes().length == paramCount) {
                m.setAccessible(true);
                return m;
            }
        }
        return null;
    }

    private static Method findZeroArgMethodReturning(Class<?> cls, Class<?> retType) {
        Method[][] lists = new Method[][]{cls.getMethods(), cls.getDeclaredMethods()};
        for (Method[] methods : lists) {
            for (Method m : methods) {
                if (!Modifier.isStatic(m.getModifiers())
                        && m.getParameterTypes().length == 0
                        && retType.equals(m.getReturnType())) {
                    m.setAccessible(true);
                    return m;
                }
            }
        }
        return null;
    }

    private static Method resolveTargetMethod(Class<?> realCallClass, Class<?> responseClass)
            throws NoSuchMethodException {
        try {
            Method m = realCallClass.getDeclaredMethod(PRIMARY_METHOD);
            if (m.getReturnType().equals(responseClass)) {
                m.setAccessible(true);
                return m;
            }
        } catch (NoSuchMethodException ignored) {
        }
        for (Method m : realCallClass.getDeclaredMethods()) {
            if (!Modifier.isStatic(m.getModifiers())
                    && !Modifier.isAbstract(m.getModifiers())
                    && m.getParameterTypes().length == 0
                    && m.getReturnType().equals(responseClass)) {
                m.setAccessible(true);
                return m;
            }
        }
        throw new NoSuchMethodException("No Response-returning 0-arg method on " + REAL_CALL_CLASS);
    }

    public Method getTargetMethod() {
        return targetMethod;
    }

    public boolean hasRequestBodyReader() {
        return captureMode > 0 && bodyWriteToMethod != null;
    }

    public String getRequestBodyReaderDiag() {
        return reqReaderDiag;
    }

    public String getLastReqReadError() {
        return lastReqReadError;
    }

    public Object getCallRequest(Object realCall) throws Exception {
        return realCallRequestMethod.invoke(realCall);
    }

    public String getRequestMethod(Object request) {
        try {
            Object m = requestMethodMethod.invoke(request);
            return m instanceof String ? (String) m : "";
        } catch (Throwable ignored) {
            return "";
        }
    }

    public String getRequestHeader(Object request, String name) {
        if (request == null || name == null) {
            return "";
        }
        try {
            Object val = requestHeaderMethod.invoke(request, name);
            return val instanceof String ? (String) val : "";
        } catch (Throwable ignored) {
            return "";
        }
    }

    /** Extract active X numeric user ID from request headers (`x-act-as-user-id`, OAuth1 token, Cookie `twid`). */
    public static String extractAccountIdFromHeaders(String authorization, String cookie, String actAsUserId) {
        return extractAccountIdFromHeaders(authorization, cookie, actAsUserId, null);
    }

    public static String extractAccountIdFromHeaders(
            String authorization,
            String cookie,
            String actAsUserId,
            String twitterClientUserId) {
        if (actAsUserId != null) {
            String trimmed = actAsUserId.trim();
            if (DIGITS_PATTERN.matcher(trimmed).matches()) {
                return trimmed;
            }
        }
        if (twitterClientUserId != null) {
            String trimmed = twitterClientUserId.trim();
            if (DIGITS_PATTERN.matcher(trimmed).matches()) {
                return trimmed;
            }
        }
        if (authorization != null && !authorization.isEmpty()) {
            Matcher m = OAUTH_UID_PATTERN.matcher(authorization);
            if (m.find()) {
                return m.group(1);
            }
        }
        if (cookie != null && !cookie.isEmpty()) {
            Matcher m = TWID_COOKIE_PATTERN.matcher(cookie);
            if (m.find()) {
                return m.group(1);
            }
        }
        return "";
    }

    public String extractAccountIdFromRequest(Object request) {
        if (request == null) {
            return "";
        }
        return extractAccountIdFromHeaders(
                getRequestHeader(request, "Authorization"),
                getRequestHeader(request, "Cookie"),
                getRequestHeader(request, "x-act-as-user-id"),
                getRequestHeader(request, "x-twitter-client-user-id"));
    }

    public String extractAccountIdFromResponse(Object response) {
        Object cur = response;
        for (int depth = 0; cur != null && depth < 3; depth++) {
            try {
                if (responseNetworkResponseMethod != null) {
                    Object netResp = responseNetworkResponseMethod.invoke(cur);
                    if (netResp != null) {
                        Object netReq = responseRequestMethod.invoke(netResp);
                        String uid = extractAccountIdFromRequest(netReq);
                        if (!uid.isEmpty()) {
                            return uid;
                        }
                        String netSetCookie = getResponseHeader(netResp, "Set-Cookie");
                        uid = extractAccountIdFromHeaders("", netSetCookie, "", "");
                        if (!uid.isEmpty()) {
                            return uid;
                        }
                    }
                }
                Object req = responseRequestMethod.invoke(cur);
                String uid = extractAccountIdFromRequest(req);
                if (!uid.isEmpty()) {
                    return uid;
                }
                String setCookie = getResponseHeader(cur, "Set-Cookie");
                uid = extractAccountIdFromHeaders("", setCookie, "", "");
                if (!uid.isEmpty()) {
                    return uid;
                }
                cur = responsePriorResponseMethod != null ? responsePriorResponseMethod.invoke(cur) : null;
            } catch (Throwable ignored) {
                break;
            }
        }
        return "";
    }

    public String getResponseHeader(Object response, String name) {
        if (response == null || name == null) {
            return "";
        }
        try {
            Object val = responseHeaderMethod.invoke(response, name);
            return val instanceof String ? (String) val : "";
        } catch (Throwable ignored) {
            return "";
        }
    }

    public String debugHeaderNames(Object response) {
        Set<String> names = new LinkedHashSet<String>();
        try {
            if (response != null) {
                Object targetReq = null;
                if (responseNetworkResponseMethod != null) {
                    Object netResp = responseNetworkResponseMethod.invoke(response);
                    if (netResp != null) {
                        targetReq = responseRequestMethod.invoke(netResp);
                    }
                }
                if (targetReq == null) {
                    targetReq = responseRequestMethod.invoke(response);
                }
                if (targetReq != null && requestHeadersMethod != null
                        && headersSizeMethod != null && headersNameMethod != null) {
                    Object hdrs = requestHeadersMethod.invoke(targetReq);
                    int n = ((Integer) headersSizeMethod.invoke(hdrs)).intValue();
                    for (int i = 0; i < n && i < 32; i++) {
                        Object hName = headersNameMethod.invoke(hdrs, i);
                        if (hName instanceof String) {
                            names.add((String) hName);
                        }
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return String.join(",", names);
    }

    public String getRequestUrl(Object request) throws Exception {
        Object url = requestUrlMethod.invoke(request);
        return url != null ? url.toString() : "";
    }

    public String getResponseUrl(Object response) throws Exception {
        Object req = responseRequestMethod.invoke(response);
        return req != null ? getRequestUrl(req) : "";
    }

    public int getResponseCode(Object response) throws Exception {
        Object code = responseCodeMethod.invoke(response);
        return code instanceof Integer ? ((Integer) code).intValue() : -1;
    }

    public static boolean isGraphQlApiUrl(String url) {
        if (url == null) {
            return false;
        }
        return matchesApiPrefix(url, "https://api.x.com/graphql")
                || matchesApiPrefix(url, "https://api.twitter.com/graphql")
                || matchesApiPrefix(url, "https://x.com/i/api/graphql")
                || matchesApiPrefix(url, "https://twitter.com/i/api/graphql");
    }

    private static boolean matchesApiPrefix(String url, String prefix) {
        if (!url.startsWith(prefix)) {
            return false;
        }
        if (url.length() == prefix.length()) {
            return true;
        }
        char next = url.charAt(prefix.length());
        return next == '/' || next == '?';
    }

    public static String extractGraphQlOperation(String url) {
        if (url == null) {
            return "";
        }
        int q = url.indexOf('?');
        String path = q >= 0 ? url.substring(0, q) : url;
        int slash = path.lastIndexOf('/');
        if (slash < 0 || slash + 1 >= path.length()) {
            return "";
        }
        String seg = path.substring(slash + 1);
        return "graphql".equalsIgnoreCase(seg) ? "" : seg;
    }

    public String readRequestBodySafely(Object request) {
        if (!hasRequestBodyReader()) {
            return "";
        }
        try {
            Object body = requestBodyMethod.invoke(request);
            if (body == null) {
                return "";
            }
            if (bodyIsOneShotMethod != null) {
                Object oneShot = bodyIsOneShotMethod.invoke(body);
                if (Boolean.TRUE.equals(oneShot)) {
                    return "";
                }
            }
            long expectedLen = -1L;
            if (bodyContentLengthMethod != null) {
                try {
                    expectedLen = ((Long) bodyContentLengthMethod.invoke(body)).longValue();
                } catch (Throwable ignored) {
                }
            }

            String out = "";
            if (captureMode == 1 || captureMode == 2) {
                try {
                    Object buffer = (captureMode == 1)
                            ? bufferCtor.newInstance()
                            : unsafeAllocateMethod.invoke(unsafeInstance, bufferClass);
                    bodyWriteToMethod.invoke(body, buffer);
                    Object res = bufferReaderMethod.invoke(buffer);
                    if (bufferReaderKind == 1 && res instanceof InputStream) {
                        try (InputStream is = (InputStream) res) {
                            out = readUtf8Capped(is);
                        }
                    } else if (bufferReaderKind == 2 && res instanceof byte[]) {
                        byte[] bytes = (byte[]) res;
                        int len = Math.min(bytes.length, MAX_REQ_BODY_BYTES);
                        out = new String(bytes, 0, len, StandardCharsets.UTF_8);
                    } else if (bufferReaderKind == 3 && res instanceof String) {
                        out = (String) res;
                    }
                    lastReqReadError = "";
                } catch (Throwable modeErr) {
                    lastReqReadError = "m" + captureMode + ":" + modeErr.getClass().getSimpleName()
                            + ":" + modeErr.getMessage();
                    out = "";
                }
                if (!out.isEmpty() || expectedLen == 0L) {
                    return out;
                }
            }
            if (sinkType != null && sinkType.isInterface()) {
                try {
                    out = readViaSinkProxy(body);
                    if (!out.isEmpty()) {
                        lastReqReadError = "";
                    }
                    return out;
                } catch (Throwable proxyErr) {
                    lastReqReadError = "m3:" + proxyErr.getClass().getSimpleName()
                            + ":" + proxyErr.getMessage();
                }
            }
            return out;
        } catch (Throwable t) {
            lastReqReadError = t.getClass().getSimpleName() + ":" + t.getMessage();
            return "";
        }
    }

    private String readViaSinkProxy(Object body) throws Exception {
        final ByteArrayOutputStream captured = new ByteArrayOutputStream();
        final OutputStream cappedOut = new OutputStream() {
            @Override
            public void write(int b) {
                if (captured.size() < MAX_REQ_BODY_BYTES) {
                    captured.write(b);
                }
            }

            @Override
            public void write(byte[] b, int off, int len) {
                int rem = MAX_REQ_BODY_BYTES - captured.size();
                if (rem > 0 && len > 0) {
                    captured.write(b, off, Math.min(len, rem));
                }
            }
        };

        Object proxy = Proxy.newProxyInstance(
                sinkType.getClassLoader(),
                new Class<?>[]{sinkType},
                new InvocationHandler() {
                    @Override
                    public Object invoke(Object self, Method m, Object[] args) throws Throwable {
                        String mname = m.getName();
                        Class<?> rt = m.getReturnType();
                        if ("close".equals(mname) || "flush".equals(mname)) {
                            return null;
                        }
                        if (OutputStream.class.equals(rt) && (args == null || args.length == 0)) {
                            return cappedOut;
                        }
                        if (args != null) {
                            if (args.length == 1 && args[0] instanceof byte[]) {
                                cappedOut.write((byte[]) args[0], 0, ((byte[]) args[0]).length);
                            } else if (args.length == 3 && args[0] instanceof byte[]
                                    && args[1] instanceof Integer && args[2] instanceof Integer) {
                                cappedOut.write((byte[]) args[0],
                                        ((Integer) args[1]).intValue(),
                                        ((Integer) args[2]).intValue());
                            } else if (args.length == 3 && args[0] instanceof Integer
                                    && args[1] instanceof Integer && args[2] instanceof byte[]) {
                                cappedOut.write((byte[]) args[2],
                                        ((Integer) args[0]).intValue(),
                                        ((Integer) args[1]).intValue());
                            } else if (args.length == 1 && args[0] instanceof String) {
                                byte[] utf8 = ((String) args[0]).getBytes(StandardCharsets.UTF_8);
                                cappedOut.write(utf8, 0, utf8.length);
                            } else if (args.length == 1 && args[0] != null) {
                                Method byteArrayGetter = findZeroArgMethodReturning(
                                        args[0].getClass(), byte[].class);
                                if (byteArrayGetter != null) {
                                    byte[] raw = (byte[]) byteArrayGetter.invoke(args[0]);
                                    if (raw != null) {
                                        cappedOut.write(raw, 0, raw.length);
                                    }
                                }
                            }
                        }
                        if (sinkType.isAssignableFrom(rt)) {
                            return self;
                        }
                        if (long.class.equals(rt)) {
                            return Long.valueOf(0L);
                        }
                        if (int.class.equals(rt)) {
                            return Integer.valueOf(0);
                        }
                        if (boolean.class.equals(rt)) {
                            return Boolean.FALSE;
                        }
                        return null;
                    }
                });
        bodyWriteToMethod.invoke(body, proxy);
        return new String(captured.toByteArray(), StandardCharsets.UTF_8);
    }

    private static String readUtf8Capped(InputStream is) throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] tmp = new byte[4096];
        int total = 0;
        int n;
        while (total < MAX_REQ_BODY_BYTES && (n = is.read(tmp)) != -1) {
            int take = Math.min(n, MAX_REQ_BODY_BYTES - total);
            bos.write(tmp, 0, take);
            total += take;
        }
        return new String(bos.toByteArray(), StandardCharsets.UTF_8);
    }

    public String peekJsonBodyIfEligible(Object response, int maxBytes) throws Exception {
        int code = getResponseCode(response);
        if (code < 200 || code >= 300) {
            return null;
        }
        String encoding = (String) responseHeaderMethod.invoke(response, "Content-Encoding");
        if (encoding != null && !"identity".equalsIgnoreCase(encoding.trim())) {
            return null;
        }
        Object origBody = responseBodyMethod.invoke(response);
        if (origBody == null) {
            return null;
        }
        Object mediaType = respBodyContentTypeMethod.invoke(origBody);
        if (mediaType == null) {
            return null;
        }
        String mtStr = mediaType.toString();
        int semi = mtStr.indexOf(';');
        String mime = (semi >= 0 ? mtStr.substring(0, semi) : mtStr).trim().toLowerCase(java.util.Locale.ROOT);
        if (!"application/json".equals(mime)
                && !"application/graphql-response+json".equals(mime)
                && !mime.endsWith("+json")) {
            return null;
        }
        long len = ((Long) respBodyContentLengthMethod.invoke(origBody)).longValue();
        if (len > maxBytes) {
            return null;
        }
        Object peek = responsePeekBodyMethod.invoke(response, (long) maxBytes + 1L);
        byte[] bytes;
        try {
            bytes = (byte[]) respBodyBytesMethod.invoke(peek);
        } finally {
            try {
                respBodyCloseMethod.invoke(peek);
            } catch (Throwable ignored) {
            }
        }
        if (bytes == null || bytes.length == 0 || bytes.length > maxBytes) {
            return null;
        }
        return new String(bytes, StandardCharsets.UTF_8);
    }

    public Object replaceResponseBody(Object original, String newJson) throws Exception {
        Object origBody = responseBodyMethod.invoke(original);
        Object mediaType = respBodyContentTypeMethod.invoke(origBody);
        byte[] utf8 = newJson.getBytes(StandardCharsets.UTF_8);
        Object replacement = respBodyCreateBytesFirst
                ? respBodyCreateMethod.invoke(null, utf8, mediaType)
                : respBodyCreateMethod.invoke(null, mediaType, utf8);
        Object updated;
        try {
            Object builder = responseNewBuilderMethod.invoke(original);
            builderBodyMethod.invoke(builder, replacement);
            builderRemoveHeaderMethod.invoke(builder, "Content-Length");
            updated = builderBuildMethod.invoke(builder);
        } catch (Exception e) {
            try {
                respBodyCloseMethod.invoke(replacement);
            } catch (Throwable ignored) {
            }
            throw e;
        }
        try {
            respBodyCloseMethod.invoke(origBody);
        } catch (Throwable ignored) {
        }
        return updated;
    }

    public Object buildBlockedUnfavoriteResponse(Object request) throws Exception {
        Object mediaType = mediaTypeParseMethod.invoke(null, "application/json; charset=utf-8");
        byte[] payload = ("{\"data\":{\"unfavorite_tweet\":null},\"errors\":[{\"message\":"
                + "\"Archived like protected by XLikesSync\"}]}").getBytes(StandardCharsets.UTF_8);
        Object body = respBodyCreateBytesFirst
                ? respBodyCreateMethod.invoke(null, payload, mediaType)
                : respBodyCreateMethod.invoke(null, mediaType, payload);
        Object builder = responseBuilderClass.getConstructor().newInstance();
        builderRequestMethod.invoke(builder, request);
        builderProtocolMethod.invoke(builder, http11Protocol);
        builderCodeMethod.invoke(builder, 200);
        builderMessageMethod.invoke(builder, "OK");
        builderBodyMethod.invoke(builder, body);
        return builderBuildMethod.invoke(builder);
    }
}
