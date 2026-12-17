package com.pla.manajer.logic.audio

import com.pla.manajer.util.Prefs

/**
 * Setelan Crossover 4-Way editor audio.
 *
 * Pembagian pita mengikuti arahan Lutfi, terakhir 2026-12-17:
 * - Way 1 Subwoofer: selalu mulai 20 Hz; batas atas bawaan 120 Hz
 *   dan dapat digeser pengguna 20–150 Hz (mis. 44 Hz).
 * - Way 2 Bass: bawaan 80–250 Hz, batasnya dapat digeser;
 *   tumpukan 80–120 Hz dengan Subwoofer memang disengaja.
 * - Way 3 Menengah: bawaan 300–950 Hz; awalnya dapat digeser dan
 *   batas atas efektif mengikuti batas bawah Tinggi dikurangi
 *   50 Hz supaya tidak tumpang tindih membingungkan.
 * - Way 4 Tinggi: batas bawah bawaan 1000 Hz, dapat digeser
 *   1000–8000 Hz, sampai 16 kHz.
 * Setiap way punya VOLUME sendiri-sendiri dalam persen dari nol
 * (0 datar, 50 setengah, 100 penuh, mentok 200) dan saklar pita
 * sendiri (di dialog tampil sebagai saklar aktif: nyala = way ikut
 * terdengar; simpanan Prefs-nya berbentuk "bisu" dan dibalik di
 * lapisan dialog). Nilai yang sudah digeser pengguna tidak ditimpa
 * oleh perubahan bawaan.
 */
data class CrossoverConfig(
    val volumesPercent: List<Int>,
    val mutes: List<Boolean>,
    val subTop: Int,
    val bassLow: Int,
    val bassTop: Int,
    val midLow: Int,
    val midTop: Int,
    val trebleLow: Int
) {
    companion object {
        val WAY_NAMES = arrayOf("Subwoofer", "Bass", "Menengah", "Tinggi")

        fun load(prefs: Prefs): CrossoverConfig {
            val trebleLow = prefs.getXoCutoff("treble_low", 1000).coerceIn(1000, 8000)
            val midLow = prefs.getXoCutoff("mid_low", 300).coerceIn(150, 950)
            val storedMidTop = prefs.getXoCutoff("mid_top", 950).coerceIn(300, 3000)
            return CrossoverConfig(
                volumesPercent = (0..3).map { prefs.getXoVolumePercent(it) },
                mutes = (0..3).map { prefs.getXoMute(it) },
                subTop = prefs.getXoCutoff("sub_top", 120).coerceIn(20, 150),
                bassLow = prefs.getXoCutoff("bass_low", 80).coerceIn(20, 300),
                bassTop = prefs.getXoCutoff("bass_top", 250).coerceIn(120, 1000),
                midLow = midLow,
                // Batas atas Menengah efektif mengikuti batas bawah
                // Tinggi pilihan pengguna. Nilai tersimpan tidak
                // ditimpa; bila Tinggi digeser naik lagi, batas atas
                // Menengah pilihan lama berlaku kembali.
                midTop = maxOf(midLow, minOf(storedMidTop, trebleLow - 50)),
                trebleLow = trebleLow
            )
        }
    }
}
