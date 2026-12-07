plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.contrivances.guardshield"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.contrivances.guardshield"
        minSdk = 24
        targetSdk = 34
        versionCode = 5
        versionName = "1.3.1"
    }
    signingConfigs {
        create("release") {
            // keystore kept in this PRIVATE repository (signing/); password from the build environment
            storeFile = rootProject.file("signing/guard-shield.jks")
            storePassword = System.getenv("SHIELD_KS_PASS") ?: ""
            keyAlias = "guardshield"
            keyPassword = System.getenv("SHIELD_KS_PASS") ?: ""
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("release")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}
// No libraries: only the Android SDK (Camera2, LocationManager, DevicePolicyManager, JobScheduler).
