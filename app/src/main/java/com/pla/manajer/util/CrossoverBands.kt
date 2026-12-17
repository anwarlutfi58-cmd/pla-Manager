package com.pla.manajer.util

import kotlin.math.ln
import kotlin.math.roundToInt

/**
 * Empat pita Crossover, satu bentuk kendali yang sama di equalizer
 * global dan editor audio (arahan Bos 2026-12-17):
 *
 * - Wilayah tiap pita tetap: Subwoofer 20–120, Bass 80–250,
 *   Menengah 300–950, Tinggi mulai 1000 Hz.
 * - Tiap pita tepat DUA penggeser: Frekuensi dan Volume. Tidak ada
 *   lagi penggeser bawah/atas terpisah yang membingungkan.
 * - Frekuensi 0–100 persen memilih titik Hz dari awal wilayahnya
 *   naik strip demi strip sampai akhir wilayahnya. Volume persen
 *   menaikkan suara wilayah pita itu dari awal wilayah sampai
 *   titik frekuensi terpilih.
 * - Frekuensi 0 persen berarti belum ada wilayah yang dibuka:
 *   volume tidak menaikkan apa-apa. Volume 0 persen berarti datar
 *   apa adanya. Segarkan mengembalikan frekuensi DAN volume
 *   semuanya ke 0 persen, benar-benar nol, bunyi normal utuh.
 * - Cara analog: mulai nol naik sampai mentok, tanpa minus/plus,
 *   tanpa titik tengah.
 */
object CrossoverBands {

    val NAMES = arrayOf("Subwoofer", "Bass", "Menengah", "Tinggi")

    /** Awal wilayah tiap pita (Hz). */
    val REGION_LOW = intArrayOf(20, 80, 300, 1000)

    /** Akhir wilayah tiap pita di equalizer global (Hz). */
    val REGION_HIGH_GLOBAL = intArrayOf(120, 250, 950, 20000)

    /** Akhir wilayah tiap pita di editor audio (Hz). */
    val REGION_HIGH_EDITOR = intArrayOf(120, 250, 950, 16000)

    /** Tulisan wilayah tetap satu pita, mis. "20–120 Hz". */
    fun rangeLabel(way: Int, regionHigh: IntArray): String =
        "${REGION_LOW[way]}–${regionHigh[way]} Hz"

    /**
     * Titik Hz terpilih dari persen frekuensi: 0 persen = awal
     * wilayah, naik lurus strip demi strip, 100 persen = akhir
     * wilayah. Mis. Subwoofer 10 persen = 30 Hz, 100 persen =
     * 120 Hz; Tinggi 10 persen = 2900 Hz di equalizer global.
     */
    fun hzFor(way: Int, freqPercent: Int, regionHigh: IntArray): Int {
        val low = REGION_LOW[way]
        val high = regionHigh[way]
        val percent = freqPercent.coerceIn(0, 100)
        return low + ((high - low) * percent / 100.0).roundToInt()
    }

    /**
     * Bobot satu pita crossover pada satu frekuensi (equalizer
     * global): 1 di dalam wilayah yang dibuka (awal wilayah
     * sampai titik frekuensi terpilih), menipis ke 0 di atas titik
     * terpilih dalam faktor 1,2 (rok filter), dan 0 di bawah awal
     * wilayahnya — pita hanya mengendalikan wilayahnya sendiri.
     * Frekuensi 0 persen = bobot 0 di mana pun, jadi volume tidak
     * menaikkan apa-apa.
     */
    fun weight(freqHz: Int, way: Int, freqPercent: Int, regionHigh: IntArray): Double {
        if (freqPercent <= 0) return 0.0
        val low = REGION_LOW[way]
        if (freqHz < low) return 0.0
        val chosen = hzFor(way, freqPercent, regionHigh)
        if (freqHz <= chosen) return 1.0
        val skirt = 1.0 - ln(freqHz.toDouble() / chosen) / ln(1.2)
        return skirt.coerceIn(0.0, 1.0)
    }

    /**
     * Persen volume crossover dari nol menjadi dB kenaikan:
     * 0 persen = 0 dB (datar), 50 persen = +3 dB, 100 persen =
     * +6 dB (amplitudo dua kali), mentok 200 persen = +12 dB.
     * Volume pita menaikkan suara pitanya sendiri, terpisah dari
     * volume HP.
     */
    fun volumePercentToDb(percent: Int): Double =
        percent.coerceIn(0, 200) * 0.06
}
