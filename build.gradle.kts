// Standard Gradle build (Android Studio / ./gradlew assembleDebug).
// In the build environment used for the first APK, Gradle dependency
// resolution was blocked by a proxy, so build.sh produces the same APK
// with aapt2/kotlinc/d8 directly.
plugins {
    id("com.android.application") version "8.5.2" apply false
    id("org.jetbrains.kotlin.android") version "2.0.20" apply false
}
