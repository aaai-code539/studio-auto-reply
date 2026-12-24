plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("com.chaquo.python")
}

android {
    namespace = "com.studio.autoreply"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.studio.autoreply"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "1.0"
        ndk { abiFilters += listOf("arm64-v8a", "x86_64") }
    }

    flavorDimensions += "channel"
    productFlavors {
        create("stable") {
            dimension = "channel"
            applicationId = "com.studio.autoreply"
            versionCode = 2
            versionName = "1.0.1"
            buildConfigField("String", "CHANNEL_NAME", "\"Stable\"")
        }
        create("experimental") {
            dimension = "channel"
            applicationId = "com.studio.autoreply.experimental"
            versionName = "1.1-experimental"
            versionCode = 2
            buildConfigField("String", "CHANNEL_NAME", "\"Experimental\"")
        }
    }

    val keystorePath = System.getenv("ANDROID_KEYSTORE_PATH")
    val keyAlias = System.getenv("ANDROID_KEY_ALIAS")
    val keystorePassword = System.getenv("ANDROID_KEYSTORE_PASSWORD")
    val keyPassword = System.getenv("ANDROID_KEY_PASSWORD")
    val releaseSigningReady = !keystorePath.isNullOrBlank() && !keyAlias.isNullOrBlank() &&
        !keystorePassword.isNullOrBlank() && !keyPassword.isNullOrBlank()
    val releaseSigning = if (releaseSigningReady) {
        signingConfigs.create("release") {
            storeFile = file(keystorePath!!)
            this.keyAlias = keyAlias!!
            storePassword = keystorePassword!!
            this.keyPassword = keyPassword!!
        }
    } else null

    buildTypes {
        getByName("release") {
            isMinifyEnabled = false
            if (releaseSigning != null) signingConfig = releaseSigning
        }
    }

    // Never produce an unsigned release APK that looks like a distributable build.
    tasks.configureEach {
        if (name.endsWith("Release", ignoreCase = true)) {
            doFirst {
                if (!releaseSigningReady) {
                    throw GradleException(
                        "Release signing is not configured. Set ANDROID_KEYSTORE_PATH, " +
                            "ANDROID_KEY_ALIAS, ANDROID_KEYSTORE_PASSWORD and ANDROID_KEY_PASSWORD."
                    )
                }
            }
        }
    }
    buildFeatures { buildConfig = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

chaquopy {
    defaultConfig { version = "3.13" }
}

dependencies {
    implementation("org.mozilla:rhino:1.7.15")
}
