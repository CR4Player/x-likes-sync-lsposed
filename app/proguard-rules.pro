# R8 rules for x-likes-sync-lsposed.
#
# The module is loaded by LSPosed from assets/xposed_init and from the manifest, so the
# entry points below are reached without any static reference and R8 would otherwise
# rename or strip them.

# LSPosed reads assets/xposed_init, then instantiates this class and calls handleLoadPackage.
-keep class com.gdlm.xlikessync.hook.XEntry { *; }
-keep interface de.robv.android.xposed.IXposedHookLoadPackage { *; }

# HookRuntime and the bridge are only reached through XEntry and through Xposed's callback
# dispatch, both of which R8 cannot see.
-keep class com.gdlm.xlikessync.hook.HookRuntime { *; }
-keep class com.gdlm.xlikessync.hook.OkHttpBridge { *; }
-keep class com.gdlm.xlikessync.hook.GraphQlLikePatcher { *; }

# Xposed resolves hook callbacks reflectively.
-keep class de.robv.android.xposed.** { *; }
-keep class * extends de.robv.android.xposed.XC_MethodHook { *; }

# Components named in AndroidManifest.xml.
-keep class com.gdlm.xlikessync.SyncProvider { *; }
-keep class com.gdlm.xlikessync.GrantReceiver { *; }
-keep class com.gdlm.xlikessync.SettingsActivity { *; }
-keepclassmembers class com.gdlm.xlikessync.SettingsActivity { *; }

# The provider is reached through ContentResolver.call(), whose method names are matched
# by string, and openFile() is dispatched by the framework.
-keepclassmembers class com.gdlm.xlikessync.SyncProvider { *; }

# Config constants are written to DeviceProtectedStorage and read back by name.
-keepclassmembers class com.gdlm.xlikessync.Config { public static final java.lang.String *; }

# Compose + Miuix ship their own consumer rules; keep the runtime metadata that kotlin
# reflection and Compose's inspector rely on.
-keep class kotlin.Metadata { *; }
-keepclassmembers class kotlin.Metadata { public <methods>; }

# Keep line numbers so a hook crash stack trace stays readable in LSPosed logs.
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
