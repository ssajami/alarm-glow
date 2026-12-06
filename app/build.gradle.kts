plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.alarmglow"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.alarmglow"
        minSdk = 26
        targetSdk = 34
        versionCode = 1
        versionName = "1.0"
    }
    // Fixed debug key committed to the repo, so APKs built on any machine install over each other
    // (otherwise every machine's random debug key forces an uninstall and a redo of the permissions).
    signingConfigs {
        getByName("debug") {
            storeFile = rootProject.file("keystore/debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}
// No dependencies: framework APIs only (Kotlin stdlib is added by the plugin).
