plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "app.vitra"
    compileSdk = 35
    buildToolsVersion = "35.0.0"

    defaultConfig {
        applicationId = "app.vitra"
        minSdk = 29 // Android 10 core; glass tiers: blur 31+, refraction 33+, QPR2 native later
        targetSdk = 35
        versionCode = 5
        versionName = "0.2.0"
        ndk {
            abiFilters += "arm64-v8a"
        }
    }

    // Pin debug signing to one backed-up keystore so every build installs
    // over the previous one. Earlier builds used different per-machine debug
    // keystores, causing "different signed key" on update. The keystore itself
    // is NEVER committed; path comes from env/property with a local fallback.
    // Standard Android debug credentials only (androiddebugkey/android).
    signingConfigs {
        getByName("debug") {
            val keystorePath = System.getenv("VITRA_DEBUG_KEYSTORE")
                ?: providers.gradleProperty("vitra.debugKeystore").orNull
                ?: "${System.getProperty("user.home")}/workspace/private/vitra-debug.keystore"
            val keystoreFile = file(keystorePath)
            if (keystoreFile.exists()) {
                storeFile = keystoreFile
                storePassword = "android"
                keyAlias = "androiddebugkey"
                keyPassword = "android"
            }
            // If absent (e.g. CI/fresh clone), fall back to AGP's default
            // per-machine debug keystore.
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    buildFeatures {
        compose = true
    }
    packaging {
        jniLibs {
            // 16 KB page-size readiness: keep native libs uncompressed/aligned.
            useLegacyPackaging = false
        }
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.media3:media3-exoplayer:1.5.1")
    implementation("androidx.media3:media3-common:1.5.1")
    implementation("androidx.media3:media3-transformer:1.5.1")
    implementation("androidx.media3:media3-effect:1.5.1")
    // LiquidDroid (see settings.gradle.kts): implementation(liquiddroid.compose)
}
