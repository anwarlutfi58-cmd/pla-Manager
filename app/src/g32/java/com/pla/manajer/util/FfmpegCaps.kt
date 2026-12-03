package com.pla.manajer.util

/**
 * Kemampuan mesin FFmpeg varian 32-bit (MobileFFmpeg 4.4.LTS full-gpl,
 * FFmpeg 4.4) — DIBUKTIKAN dari pemeriksaan AAR-nya (strings/bita pada
 * lib/armeabi-v7a/libavfilter.so):
 * - rubberband TIDAK ADA di build 4.4.LTS (0 temuan di semua .so), padahal
 *   ada di paket non-LTS — tetapi paket non-LTS tidak menyediakan
 *   armeabi-v7a sama sekali. Jalur yang memakai rubberband diganti
 *   padanannya (asetrate+atempo untuk geser nada, atempo untuk tempo,
 *   anull untuk koreksi nada 1.0 yang memang tanpa perubahan nada).
 * - asubcut TIDAK ADA (baru muncul di FFmpeg 5.0); asubboost ADA.
 *   HPSS memakai highpass sebagai padanan asubcut.
 * Semua filter lain yang dipakai aplikasi TERBUKTI ADA di build ini.
 */
object FfmpegCaps {
    const val RUBBERBAND = false
    const val ASUBCUT = false
}
