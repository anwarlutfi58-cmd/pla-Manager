pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        // Cermin Maven Central: artefak lama com.arthenica (MobileFFmpeg
        // 4.4.LTS — satu-satunya FFmpeg 32-bit/armeabi-v7a siap pakai) sudah
        // DIHAPUS dari Maven Central sejak April 2025, tetapi masih
        // dilayani utuh oleh cermin-cermin ini.
        maven { url = uri("https://maven.aliyun.com/repository/central") }
        maven { url = uri("https://repo.huaweicloud.com/repository/maven") }
        // JitPack: hanya untuk libadb-android (klien ADB bawaan Pemisah
        // Suara Mode Lanjutan) dan dependensi spake2-nya.
        maven { url = uri("https://jitpack.io") }
    }
}

rootProject.name = "PlaManajer"
include(":app")