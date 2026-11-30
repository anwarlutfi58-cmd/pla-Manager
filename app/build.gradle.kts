plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("com.google.devtools.ksp")
}

android {
    namespace = "com.pla.manajer"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.pla.manajer"
        minSdk = 24
        targetSdk = 34
        versionCode = 12
        versionName = "1.3.0"

        ndk {
            // Realme C30 = 32-bit (armeabi-v7a). WAJIB ada di APK!