package com.pla.manajer.util

/**
 * Kemampuan mesin FFmpeg varian 64-bit (ffmpeg-kit 8.1.9, FFmpeg 8.1):
 * semua filter yang dipakai aplikasi tersedia, termasuk rubberband dan
 * asubcut. Lihat pasangan berkas ini di source-set g32 untuk varian 32-bit.
 */
object FfmpegCaps {
    const val RUBBERBAND = true
    const val ASUBCUT = true
}
