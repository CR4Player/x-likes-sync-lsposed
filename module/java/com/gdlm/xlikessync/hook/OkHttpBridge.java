package com.gdlm.xlikessync.hook;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;

/**
 * Reflection bridge to the host app's OkHttp3 & Okio classes without bundling OkHttp.
 */
public final class OkHttpBridge {

    private static final String REAL_CALL_CLASS = "okhttp3.internal.connection.RealCall";
    private static final String PRIMARY_METHOD = "getResponseWithInterceptorChain$okhttp";

    private final Class<?> realCallClass;
    private final Method targetMethod;
    private final Method realCallRequestMethod;

    private final Method requestUrlMethod;
    private final Method requestBodyMethod;

    private final Method bodyWriteToMethod;
    private final Method bodyIsOneShotMethod;
    private final Constructor<?> bufferCtor;
    private final Method bufferReadUtf8Method;

    private final Method responseRequestMethod;
    private final Method responseCodeMethod;
    private final Method responseHeaderMethod;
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
        Class<?> bufferClass = Class.forName("okio.Buffer", false, loader);
        Class<?> bufferedSinkClass = Class.forName("okio.BufferedSink", false, loader);

        targetMethod = resolveTargetMethod(realCallClass, responseClass);
        realCallRequestMethod = realCallClass.getMethod("request");

        requestUrlMethod = requestClass.getMethod("url");
        requestBodyMethod = requestClass.getMethod("body");

        bodyWriteToMethod = requestBodyClass.getMethod("writeTo", bufferedSinkClass);
        Method oneShot = null;
        try {
            oneShot = requestBodyClass.getMethod("isOneShot");
        } catch (NoSuchMethodException ignored) {
        }
        bodyIsOneShotMethod = oneShot;
        bufferCtor = bufferClass.getConstructor();
        bufferReadUtf8Method = bufferClass.getMethod("readUtf8");

        responseRequestMethod = responseClass.getMethod("request");
        responseCodeMethod = responseClass.getMethod("code");
        responseHeaderMethod = responseClass.getMethod("header", String.class);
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

    public Object getCallRequest(Object realCall) throws Exception {
        return realCallRequestMethod.invoke(realCall);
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
        return url.startsWith("https://api.x.com/graphql/")
                || url.startsWith("https://api.twitter.com/graphql/");
    }

    public static String extractGraphQlOperation(String url) {
        if (url == null) {
            return "";
        }
        int q = url.indexOf('?');
        String path = q >= 0 ? url.substring(0, q) : url;
        int slash = path.lastIndexOf('/');
        return slash >= 0 && slash + 1 < path.length() ? path.substring(slash + 1) : "";
    }

    public String readRequestBodySafely(Object request) {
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
            Object buffer = bufferCtor.newInstance();
            bodyWriteToMethod.invoke(body, buffer);
            Object text = bufferReadUtf8Method.invoke(buffer);
            return text instanceof String ? (String) text : "";
        } catch (Throwable ignored) {
            return "";
        }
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
        String mime = (semi >= 0 ? mtStr.substring(0, semi) : mtStr).trim();
        if (!"application/json".equalsIgnoreCase(mime)) {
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
