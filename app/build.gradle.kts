plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

fun env(name: String): String? = providers.environmentVariable(name).orNull?.takeIf { it.isNotBlank() }

android {
    namespace = "dev.atv.launcher"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }
    buildToolsVersion = "37.0.0"

    defaultConfig {
        applicationId = "dev.atv.launcher"
        minSdk = 26
        targetSdk = 36
        versionCode = env("VERSION_CODE")?.toIntOrNull() ?: 1
        versionName = env("VERSION_NAME") ?: "1.0.0"
    }

    signingConfigs {
        create("release") {
            val external = env("KEYSTORE_FILE")
            if (external != null) {
                // Your own key, supplied by CI secrets (see README).
                storeFile = file(external)
                storePassword = env("KEYSTORE_PASSWORD")
                keyAlias = env("KEY_ALIAS")
                keyPassword = env("KEY_PASSWORD") ?: env("KEYSTORE_PASSWORD")
            } else {
                // Public, NON-SECRET sideload key so that every build can be installed over
                // the previous one. It proves nothing about who built the APK.
                storeFile = rootProject.file("signing/sideload.keystore")
                storePassword = "sideload"
                keyAlias = "sideload"
                keyPassword = "sideload"
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.getByName("release")
            vcsInfo.include = false
        }
        debug {
            applicationIdSuffix = ".debug"
        }
    }

    // The app itself is pure Kotlin; only a tiny Compose helper is native, so the 32-bit
    // APK is the primary artifact and the universal one covers everything else.
    splits {
        abi {
            isEnable = true
            reset()
            include("armeabi-v7a", "arm64-v8a")
            isUniversalApk = true
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
    }

    packaging {
        resources.excludes += setOf(
            "DebugProbesKt.bin",
            "kotlin-tooling-metadata.json",
            "kotlin/**",
            "META-INF/*.version",
            "META-INF/**/LICENSE.txt",
        )
    }

    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }

    lint {
        checkReleaseBuilds = false
    }
}

dependencies {
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.compose.animation.core)
    implementation(libs.androidx.core)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime)
    implementation(libs.androidx.profileinstaller)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kyant.backdrop)

    testImplementation(libs.junit)
    testImplementation(libs.json)
}
