plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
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
    }

    flavorDimensions += "channel"
    productFlavors {
        create("stable") {
            dimension = "channel"
            applicationId = "com.studio.autoreply"
            versionName = "1.0"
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
