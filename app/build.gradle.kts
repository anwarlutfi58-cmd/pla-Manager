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
        // versionCode naik otomatis mengikuti nomor run GitHub Actions
        // (1000 + nomor run, sama seperti repo pla-Manager-C30) supaya
        // update tidak pernah ditolak sebagai penurunan versi dan PLA
        // Store bisa membandingkan versi dengan pasti. Build lokal tanpa
        // nomor run memakai 1000 / 1.4.0.
        val runNumber = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull()
        versionCode = 1000 + (runNumber ?: 0)
        versionName = if (runNumber != null) "1.4.$runNumber" else "1.4.0"
        ndk { abiFilters += "arm64-v8a" }

    }

    // Repo utama KHUSUS 64-bit (keputusan Lutfi 2026-12-11): hanya
    // arm64-v8a dengan ffmpeg-kit-full-gpl 8.1.9 untuk HP utama
    // (Samsung). Jalur 32-bit untuk Realme C30/HP Cina dikembangkan
    // terpisah di repo pla-Manager-C30; unduhan repo ini berlabel
    // 64-bit supaya PLA Store dan pengguna tidak bingung.

    signingConfigs {
        getByName("debug") {
            enableV1Signing = true
            enableV2Signing = true
            enableV3Signing = true
            enableV4Signing = true
        }
        // Kunci rilis TETAP yang sama dengan PLA Game (perintah Lutfi 2026-12-07):
        // dibaca dari environment yang diisi workflow dari secret repo
        // (PLA_KEYSTORE_BASE64 didekode menjadi PLA_KEYSTORE_FILE di CI).
        // Bila env tidak ada (build lokal), rilis jatuh ke kunci debug seperti dulu.
        create("plaRelease") {
            val keystorePath = System.getenv("PLA_KEYSTORE_FILE")
            if (!keystorePath.isNullOrBlank()) {
                storeFile = file(keystorePath)
                storePassword = System.getenv("PLA_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("PLA_KEY_ALIAS")
                keyPassword = System.getenv("PLA_KEY_PASSWORD") ?: System.getenv("PLA_KEYSTORE_PASSWORD")
            }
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
            signingConfig = if (System.getenv("PLA_KEYSTORE_FILE").isNullOrBlank())
                signingConfigs.getByName("debug")
            else
                signingConfigs.getByName("plaRelease")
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

// Nama berkas APK berlabel jelas 64-bit (pasangan label 32-bit di
// repo pla-Manager-C30) supaya PLA Store/pengguna tidak salah unduh.
androidComponents {
    onVariants { variant ->
        variant.outputs.forEach { output ->
            (output as com.android.build.api.variant.impl.VariantOutputImpl).outputFileName =
                "PLA-Manajer-64bit.apk"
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
    // Chrome Custom Tabs: langkah MASUK akun layanan cloud (Google
    // Drive & Microsoft OneDrive) tidak boleh di WebView tertanam —
    // Google/Microsoft melarang masuk dari WebView (disallowed_useragent)
    // sehingga pengguna mendarat di halaman pencarian/berita, bukan
    // pemilih akun. Custom Tab memakai sesi peramban sungguhan.
    implementation("androidx.browser:browser:1.8.0")
    // Mesin FFmpeg 64-bit (arm64-v8a).
    implementation("dev.ffmpegkit-maintained:ffmpeg-kit-full-gpl:8.1.9")
    // PLA TXT ke PDF: PdfBox-Android — pustaka PDF MURNI JAVA (tanpa
    // pustaka native) dan TIDAK melewati penjaga
    // FfmpegSupport. Dipakai untuk MEMBUAT PDF teks sungguhan (bisa
    // dipilih/dicari teksnya) sekaligus MEMBACA KEMBALI isinya
    // (verifikasi header + jumlah halaman, dan ekstraksi teks untuk
    // menyunting PDF hasil buatan fitur ini sendiri).
    implementation("com.tom-roush:pdfbox-android:2.0.27.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("com.google.code.gson:gson:2.10.1")
    // Pemisah Suara Mode Lanjutan (meniru mekanisme SplitAudio, MIT):
    // dua jalan mendapatkan hak shell untuk pembantu perute suara.
    // - Shizuku API (Maven Central): bila pengguna memasang Shizuku.
    // - libadb-android (JitPack; lisensi ganda GPL-3.0/Apache-2.0,
    //   dipakai di bawah Apache-2.0): klien ADB bawaan ke HP sendiri
    //   lewat debugging nirkabel — jalan utama, tanpa memasang apa pun.
    // - Conscrypt: penyedia TLS yang dibutuhkan libadb-android.
    // Ketiganya murni Java (tanpa pustaka native per-ABI); gerbang
    // Android 12+ untuk fitur ini diperiksa saat berjalan, bukan
    // saat build.
    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")
    implementation("com.github.MuntashirAkon:libadb-android:3.1.1")
    implementation("org.conscrypt:conscrypt-android:2.5.3")
}