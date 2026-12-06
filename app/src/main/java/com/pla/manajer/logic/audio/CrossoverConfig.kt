package com.pla.manajer.logic.audio

import com.pla.manajer.util.Prefs

/**
 * Setelan Crossover 4-Way editor audio (alat baru; sebelumnya tidak ada
 * alat crossover apa pun di aplikasi).
 *
 * Pembagian pita mengikuti spesifikasi Lutfi:
 * - Way 1 Subwoofer: 20 Hz – (atas dapat digeser 20–150 Hz)
 * - Way 2 Bass: (bawah 60–150 Hz) – (atas 150–250 Hz)
 * - Way 3 Menengah: (bawah 300–1000 Hz) – (atas 1000–3000 Hz)
 * - Way 4 Tinggi: (bawah 4000–8000 Hz) – 16 kHz
 * Setiap way punya gain (±15 dB) dan saklar pita sendiri (di dialog
 * tampil sebagai saklar aktif: nyala = way ikut terdengar; simpanan
 * Prefs-nya berbentuk "bisu" dan dibalik di lapisan dialog); semua
 * tersimpan di Prefs. Rentang geser titik potong dibatasi di dalam rentang yang
 * ditetapkan untuk tiap way, dengan batas bawah selalu di bawah batas
 * atas pasangannya.
 */
data class CrossoverConfig(
    val gainsDb: List<Int>,
    val mutes: List<Boolean>,
    val subTop: Int,
    val bassLow: Int,
    val bassTop: Int,
    val midLow: Int,
    val midTop: Int,
    val trebleLow: Int
) {
    companion object {
        val WAY_NAMES = arrayOf("Way 1 Subwoofer", "Way 2 Bass", "Way 3 Menengah", "Way 4 Tinggi")

        fun load(prefs: Prefs): CrossoverConfig = CrossoverConfig(
            gainsDb = (0..3).map { prefs.getXoGain(it) },
            mutes = (0..3).map { prefs.getXoMute(it) },
            subTop = prefs.getXoCutoff("sub_top", 150),
            bassLow = prefs.getXoCutoff("bass_low", 60),
            bassTop = prefs.getXoCutoff("bass_top", 250),
            midLow = prefs.getXoCutoff("mid_low", 300),
            midTop = prefs.getXoCutoff("mid_top", 3000),
            trebleLow = prefs.getXoCutoff("treble_low", 4000)
        )
    }
}
