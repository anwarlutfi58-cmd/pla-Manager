package com.pla.manajer.util

import android.app.Activity
import android.widget.Toast

/**
 * Penjaga ketersediaan FFmpeg (pustaka native).
 *
 * Kedua varian aplikasi kini punya mesin FFmpeg sungguhan:
 * - 64-bit: libffmpegkit dari ffmpeg-kit 8.1.9 (ffmpegkit-maintained).
 * - 32-bit: libmobileffmpeg dari MobileFFmpeg 4.4.LTS full-gpl, dipanggil
 *   lewat kelas jembatan FFmpegKit di source-set g32.
 * Penjaga ini hanya menutup halaman bila pustaka native BENAR-BENAR
 * gagal dimuat di perangkat (ABI tidak cocok / berkas rusak), dengan
 * pesan yang jelas — bukan lagi penolakan umum untuk semua HP 32-bit.
 */
object FfmpegSupport {

    @Volatile
    private var cachedAvailable: Boolean? = null

    /** True bila pustaka native FFmpeg (varian mana pun) bisa dimuat. */
    fun isAvailable(): Boolean {
        cachedAvailable?.let { return it }
        val result = try {
            System.loadLibrary("ffmpegkit")
            true
        } catch (t: Throwable) {
            try {
                System.loadLibrary("mobileffmpeg")
                true
            } catch (t2: Throwable) {
                false
            }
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
            "Fitur ini memakai FFmpeg, tetapi pustaka FFmpeg tidak dapat dimuat di HP ini. " +
                "Fitur lain tetap bisa dipakai.",
            Toast.LENGTH_LONG
        ).show()
        activity.finish()
        return false
    }
}
