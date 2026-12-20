plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Semantic version, single source of truth: ../VERSION (see CHANGELOG.md).
val versionNameText = file("../VERSION").readText().trim()
val (vMajor, vMinor, vPatch) = versionNameText.split(".").map { it.toInt() }

android {
    namespace = "ro.ibaciu.reader"
    compileSdk = 34

    defaultConfig {
        applicationId = "ro.ibaciu.reader"
        minSdk = 26
        targetSdk = 34
        versionCode = vMajor * 10000 + vMinor * 100 + vPatch
        versionName = versionNameText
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
}
