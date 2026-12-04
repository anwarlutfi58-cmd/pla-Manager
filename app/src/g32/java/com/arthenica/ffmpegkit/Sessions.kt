package com.arthenica.ffmpegkit

/**
 * Kelas jembatan (shim) FFmpegKit untuk varian 32-bit — HANYA ada di
 * source-set g32. Paket dan bentuk antarmukanya meniru FFmpegKit asli
 * (yang dipakai varian g64) supaya seluruh kode editor aplikasi tidak
 * perlu ditulis dua kali; di baliknya yang bekerja adalah MobileFFmpeg
 * 4.4.LTS (com.arthenica.mobileffmpeg), satu-satunya FFmpeg siap pakai
 * yang masih menyediakan armeabi-v7a.
 *
 * Semua panggilan native dibungkus penjaga Throwable: kegagalan mesin
 * selalu berakhir sebagai sesi berkode gagal (yang oleh kode aplikasi
 * ditampilkan sebagai pesan error terbaca TalkBack), tidak pernah
 * menutup aplikasi.
 */

class ReturnCode(val value: Int) {
    companion object {
        @JvmStatic
        fun isSuccess(returnCode: ReturnCode?): Boolean = returnCode != null && returnCode.value == 0

        @JvmStatic
        fun isCancel(returnCode: ReturnCode?): Boolean = returnCode != null && returnCode.value == 255
    }

    override fun toString(): String = value.toString()
}

class Log(val text: String)

class Statistics

fun interface ExecuteCallback {
    fun complete(session: FFmpegSession)
}

fun interface LogCallback {
    fun apply(log: Log)
}

fun interface StatisticsCallback {
    fun apply(statistics: Statistics)
}

class FFmpegSession(
    val returnCode: ReturnCode?,
    val allLogsAsString: String? = null,
    val failStackTrace: String? = null,
    // Meniru FFmpegSession.getSessionId() milik FFmpegKit asli: id
    // eksekusi MobileFFmpeg, dipakai pengelola pratinjau untuk
    // membatalkan pembangunan pratinjau yang sedang berjalan.
    val sessionId: Long = 0L
)

class StreamInformation(
    val type: String?,
    val sampleRate: String?
)

class MediaInformation(
    val streams: List<StreamInformation>?,
    // Durasi media (detik, teks) — meniru FFmpegKit asli; dipakai
    // editor audio untuk menghitung titik mulai fade keluar.
    val duration: String? = null
)

class FFprobeSession(
    val mediaInformation: MediaInformation?
)
