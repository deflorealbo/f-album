plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.falbum.app"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.falbum.app"
        minSdk = 26
        targetSdk = 36
        versionCode = 21
        versionName = "2.4.1"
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
    // The app intentionally uses Android's native widgets and APIs: no account,
    // network access, or third-party runtime dependency is required.
}
