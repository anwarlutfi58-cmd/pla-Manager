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
        versionCode = 14
        versionName = "1.3.2"

        // CATATAN: ndk abiFilters TIDAK boleh dipakai bersama splits ABI
        // (AGP menolak konfigurasi yang bentrok). Pilihan ABI kini diatur
        // sepenuhnya oleh blok splits di bawah.
    }

    // APK terpisah per ABI. Latar belakang: pustaka FFmpeg yang dipakai
    // (ffmpeg-kit-full-gpl, ffmpegkit-maintained) HANYA menyediakan
    // pustaka native 64-bit (arm64-v8a + x86_64) di semua lini rilisnya —
    // tidak ada armeabi-v7a. Akibatnya APK universal sebelumnya hanya
    // berisi lib/arm64-v8a, dan HP yang Android-nya 32-bit (mis. Realme
    // C30, Android 11 Go) MENOLAK pemasangan (tidak ada ABI yang cocok).
    // Dengan splits:
    // - app-arm64-v8a-release.apk  : berisi FFmpeg penuh (HP 64-bit).
    // - app-armeabi-v7a-release.apk: tanpa pustaka native sama sekali,
    //   sehingga BISA DIPASANG di HP 32-bit; fitur non-FFmpeg (pengelola
    //   berkas, editor teks/foto, pembuat aplikasi GitHub) berjalan
    //   normal, sedangkan halaman berbasis FFmpeg ditutup rapi oleh
    //   FfmpegSupport dengan pesan penjelasan.
    splits {
        abi {
            isEnable = true
            reset()
            include("arm64-v8a", "armeabi-v7a")
            isUniversalApk = false
        }
    }

    signingConfigs {
        getByName("debug") {
            enableV1Signing = true
            enableV2Signing = true
            enableV3Signing = true
            enableV4Signing = true
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            isShrinkResources = false
            signingConfig = signingConfigs.getByName("debug")
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions { jvmTarget = "17" }

    buildFeatures { viewBinding = true }

    packaging {
        jniLibs {
            useLegacyPackaging = true
        }
        resources {
            excludes += setOf(
                "META-INF/NOTICE.md",
                "META-INF/LICENSE.md",
                "META-INF/LICENSE",
                "META-INF/NOTICE",
                "META-INF/INDEX.LIST",
                "META-INF/DEPENDENCIES"
            )
        }
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.constraintlayout:constraintlayout:2.1.4")
    implementation("androidx.recyclerview:recyclerview:1.3.2")
    implementation("androidx.activity:activity-ktx:1.9.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.4")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    implementation("androidx.room:room-runtime:2.6.1")
    implementation("androidx.room:room-ktx:2.6.1")
    ksp("androidx.room:room-compiler:2.6.1")
    implementation("androidx.media:media:1.7.0")
    implementation("dev.ffmpegkit-maintained:ffmpeg-kit-full-gpl:8.1.9")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("com.google.code.gson:gson:2.10.1")
}