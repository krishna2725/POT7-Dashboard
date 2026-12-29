plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.mypot.player"
    compileSdk = 35

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    defaultConfig {
        applicationId = "com.mypot.player"
        minSdk = 23
        targetSdk = 35
        // GitHub Actions supplies an increasing version code for every build.
        versionCode = providers.gradleProperty("VERSION_CODE").orElse("1001").get().toInt()
        versionName = providers.gradleProperty("VERSION_NAME").orElse("1.0").get()
    }

    signingConfigs {
        create("mypotStable") {
            val keystorePath = System.getenv("MYPOT_KEYSTORE_PATH")
                ?: throw GradleException("MYPOT_KEYSTORE_PATH is not set")
            storeFile = file(keystorePath)
            storePassword = System.getenv("MYPOT_KEYSTORE_PASSWORD")
                ?: throw GradleException("MYPOT_KEYSTORE_PASSWORD is not set")
            keyAlias = System.getenv("MYPOT_KEY_ALIAS")
                ?: throw GradleException("MYPOT_KEY_ALIAS is not set")
            keyPassword = System.getenv("MYPOT_KEY_PASSWORD")
                ?: throw GradleException("MYPOT_KEY_PASSWORD is not set")
        }
    }

    buildTypes {
        getByName("debug") {
            // Keep the debug APK installable as an update using the same stable key.
            signingConfig = signingConfigs.getByName("mypotStable")
        }
        getByName("release") {
            signingConfig = signingConfigs.getByName("mypotStable")
            isMinifyEnabled = false
        }
    }
}

dependencies {
    implementation("androidx.core:core:1.15.0")
}
