package com.gdlm.xlikessync.hook;

import android.app.Application;
import android.content.Context;

import com.gdlm.xlikessync.Config;

import java.util.concurrent.atomic.AtomicBoolean;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

/** Xposed entry point scoped to com.twitter.android main process. */
public class XEntry implements IXposedHookLoadPackage {

    private static final AtomicBoolean STARTED = new AtomicBoolean(false);

    @Override
    public void handleLoadPackage(final XC_LoadPackage.LoadPackageParam lpparam) {
        if (!Config.TARGET_PKG.equals(lpparam.packageName)
                || !Config.TARGET_PKG.equals(lpparam.processName)) {
            return;
        }
        XposedHelpers.findAndHookMethod(
                Application.class,
                "attach",
                Context.class,
                new XC_MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam param) {
                        if (!STARTED.compareAndSet(false, true)) {
                            return;
                        }
                        Application app = (Application) param.thisObject;
                        Context ctx = (Context) param.args[0];
                        HookRuntime.start(app, ctx, lpparam.classLoader);
                    }
                });
    }
}
