package com.pla.manajer.util

import android.app.Activity
import android.widget.Toast

/**
 * Penjaga ketersediaan FFmpeg (pustaka native libffmpegkit).
 *
 * Pustaka FFmpeg yang dipakai aplikasi (ffmpeg-kit-full-gpl dari
 * ffmpegkit-maintained) HANYA menyediakan varian 64-bit (arm64-v8a dan
 * x86_64) — tidak ada varian 32-bit (armeabi-v7a) di semua lini rilisnya.
 * Karena itu APK dipaketkan sebagai split per-ABI: APK arm64-v8a berisi
 * pustaka FFmpeg penuh, sedangkan APK armeabi-v7a (untuk HP 32-bit seperti
 * Android Go) tidak berisi pustaka native sama sekali agar tetap bisa
 * DIPASANG. Di varian 32-bit, fitur berbasis FFmpeg (editor audio/video)
 * tidak dapat berjalan; penjaga ini mendeteksi keadaan itu sejak awal dan
 * menutup halaman terkait dengan pesan yang jelas, bukan membiarkan
 * aplikasi tertutup mendadak karena UnsatisfiedLinkError.
 */
object FfmpegSupport {

    @Volatile
    private var cachedAvailable: Boolean? = null

    /** True bila pustaka native FFmpeg bisa dimuat di proses ini. */
    fun isAvailable(): Boolean {
        cachedAvailable?.let { return it }
        val result = try {
            System.loadLibrary("ffmpegkit")
            true
        } catch (t: Throwable) {
            // UnsatisfiedLinkError (Error, bukan Exception) bila ABI proses
            // tidak punya pustaka FFmpeg — misalnya proses 32-bit.
            false
        }
        cachedAvailable = result
        return result
    }

    /**
     * Dipanggil di awal onCreate halaman yang bergantung pada FFmpeg.
     * Mengembalikan true bila FFmpeg tersedia dan halaman boleh lanjut;
     * bila tidak, menampilkan penjelasan (terbaca TalkBack) lalu menutup
     * halaman dan mengembalikan false.
     */
    fun guard(activity: Activity): Boolean {
        if (isAvailable()) return true
        Toast.makeText(
            activity,
            "Fitur ini memakai FFmpeg yang hanya tersedia untuk HP 64-bit. " +
                "Di HP ini (32-bit) fitur editor audio/video tidak dapat dibuka, " +
                "tetapi fitur lain tetap bisa dipakai.",
            Toast.LENGTH_LONG
        ).show()
        activity.finish()
        return false
    }
}
