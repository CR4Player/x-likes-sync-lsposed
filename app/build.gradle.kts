import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    kotlin("android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.gdlm.xlikessync"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.gdlm.xlikessync"
        minSdk = 32
        targetSdk = 36
        versionCode = 16
        versionName = "1.5.3"
    }

    // Release signing. The repository key is the default so `assembleRelease` never produces
    // an unsigned APK (adb install rejects those with INSTALL_PARSE_FAILED_NO_CERTIFICATES).
    // CI can override it with KEYSTORE_* variables, but only when *all four* are present:
    // a partial override would configure a signing config with an empty password, which AGP
    // accepts silently and which then leaves the APK unsigned.
    val envKeys = listOf("KEYSTORE_PATH", "KEYSTORE_PASS", "KEY_ALIAS", "KEY_PASS")
        .associateWith { System.getenv(it)?.takeIf { value -> value.isNotBlank() } }
    val envKsPath = envKeys["KEYSTORE_PATH"]
    val useEnvKeystore = envKeys.values.all { it != null } && file(envKsPath!!).isFile
    val repoKs = file("keystore/xlikes.jks")
    val ksFile = when {
        useEnvKeystore -> file(envKsPath!!)
        repoKs.isFile -> repoKs
        else -> null
    }
    if (ksFile != null) {
        signingConfigs {
            create("release") {
                storeFile = ksFile
                storePassword = if (useEnvKeystore) envKeys["KEYSTORE_PASS"] else "xlikes-sync-store"
                keyAlias = if (useEnvKeystore) envKeys["KEY_ALIAS"] else "xlikes"
                keyPassword = if (useEnvKeystore) envKeys["KEY_PASS"] else "xlikes-sync-store"
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            signingConfig = signingConfigs.findByName("release")
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        jniLibs {
            // Leave the default (true). Uncompressed libs only install when the archive is
            // page-aligned, and zipalign is unavailable offline; AGP's own zipalign step in
            // CI keeps this safe, but a locally re-signed build would not install.
            useLegacyPackaging = true
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }

    packaging {
        resources.excludes += setOf("META-INF/DEPENDENCIES", "META-INF/LICENSE*", "META-INF/NOTICE*")
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_21)
    }
}

dependencies {
    compileOnly(files("libs/api-82.jar"))

    implementation("androidx.activity:activity-compose:1.12.1")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.4")
    implementation("androidx.compose.material:material-icons-core:1.7.8")
    implementation("androidx.compose.material:material-icons-extended:1.7.8")
    implementation("top.yukonga.miuix.kmp:miuix-ui-android:0.9.3")
    implementation("top.yukonga.miuix.kmp:miuix-preference-android:0.9.3")
    implementation("top.yukonga.miuix.kmp:miuix-blur-android:0.9.3")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20250517")
}
