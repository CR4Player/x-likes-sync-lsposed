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
        versionCode = 15
        versionName = "1.5.2"
    }

    // Release signing. CI can supply a keystore through the KEYSTORE_* variables, and local
    // builds fall back to the checked-in key so `assembleRelease` is never unsigned: an
    // unsigned APK fails adb install with INSTALL_PARSE_FAILED_NO_CERTIFICATES.
    val envKsPath = System.getenv("KEYSTORE_PATH")
    val repoKs = file("keystore/xlikes.jks")
    val ksFile = when {
        !envKsPath.isNullOrBlank() && file(envKsPath).isFile -> file(envKsPath)
        repoKs.isFile -> repoKs
        else -> null
    }
    if (ksFile != null) {
        val fromEnv = ksFile != repoKs
        signingConfigs {
            create("release") {
                storeFile = ksFile
                storePassword = if (fromEnv) System.getenv("KEYSTORE_PASS") ?: "" else "xlikes-sync-store"
                keyAlias = if (fromEnv) System.getenv("KEY_ALIAS") ?: "" else "xlikes"
                keyPassword = if (fromEnv) System.getenv("KEY_PASS") ?: "" else "xlikes-sync-store"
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
