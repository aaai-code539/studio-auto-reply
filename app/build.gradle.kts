plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

dependencies {
    implementation("org.mozilla:rhino:1.7.15")
    testImplementation("junit:junit:4.13.2")
}

android {
    namespace = "com.studio.autoreply"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.studio.autoreply"
        minSdk = 26
        targetSdk = 35
        versionCode = 3
        versionName = "1.0.2"
    }

    flavorDimensions += "channel"
    productFlavors {
        create("stable") {
            dimension = "channel"
            applicationId = "com.studio.autoreply"
            versionName = "1.0.2"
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
    val releaseSigningReady = !keystorePath.isNullOrBlank() &&
        !keyAlias.isNullOrBlank() &&
        !keystorePassword.isNullOrBlank() &&
        !keyPassword.isNullOrBlank()

    val releaseSigning = if (releaseSigningReady) {
        signingConfigs.create("release") {
            storeFile = file(keystorePath!!)
            this.keyAlias = keyAlias!!
            storePassword = keystorePassword!!
            this.keyPassword = keyPassword!!
        }
    } else {
        null
    }

    buildTypes {
        getByName("release") {
            isMinifyEnabled = false
            if (releaseSigning != null) {
                signingConfig = releaseSigning
            }
        }
    }

    buildFeatures {
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }
}
