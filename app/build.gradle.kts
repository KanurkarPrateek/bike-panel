plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "dev.bikepanel"
    compileSdk = 34

    defaultConfig {
        applicationId = "dev.bikepanel"
        minSdk = 26          // Android 8.0
        targetSdk = 34
        versionCode = 1
        versionName = "0.1"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            // Signed with the debug key so it can be sideloaded without a keystore.
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    // OpenStreetMap map view: no API key, caches tiles on the phone.
    implementation("org.osmdroid:osmdroid-android:6.1.18")
}
