plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Release signing comes from the environment (set by the build server). Without it, the
// release build is signed with the debug key so local builds still install.
val ksFile = System.getenv("BP_KEYSTORE_FILE")

android {
    namespace = "dev.bikepanel"
    compileSdk = 34

    defaultConfig {
        applicationId = "dev.bikepanel"
        minSdk = 26          // Android 8.0
        targetSdk = 34
        versionCode = (System.getenv("BP_VERSION_CODE") ?: "1").toInt()
        versionName = System.getenv("BP_VERSION_NAME") ?: "0.2"
    }

    signingConfigs {
        if (ksFile != null) {
            create("rider") {
                storeFile = file(ksFile)
                storePassword = System.getenv("BP_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("BP_KEY_ALIAS") ?: "bikepanel"
                keyPassword = System.getenv("BP_KEYSTORE_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            // Shrink hard: the app should stay a few hundred KB.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = if (ksFile != null) signingConfigs.getByName("rider") else signingConfigs.getByName("debug")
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

// No libraries: the display is the shared web engine in a WebView, and the map is Google's.
dependencies {}
