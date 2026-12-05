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
        maven {
            url = uri("https://maven.aliyun.com/repository/central")
            // Kelompok com.github.* TIDAK dari cermin: cermin huaweicloud
            // terbukti menyimpan metadata spake2 tetapi berkas AAR-nya
            // 404, dan Gradle menempel ke repositori pemilik metadata
            // sehingga build gagal mencari artefaknya di sana.
            content { excludeGroupByRegex("com\\.github\\..*") }
        }
        maven {
            url = uri("https://repo.huaweicloud.com/repository/maven")
            content { excludeGroupByRegex("com\\.github\\..*") }
        }
        // JitPack: hanya untuk libadb-android (klien ADB bawaan Pemisah
        // Suara Mode Lanjutan) dan dependensi spake2-nya.
        maven {
            url = uri("https://jitpack.io")
            content { includeGroupByRegex("com\\.github\\..*") }
        }
    }
}

rootProject.name = "PlaManajer"
include(":app")