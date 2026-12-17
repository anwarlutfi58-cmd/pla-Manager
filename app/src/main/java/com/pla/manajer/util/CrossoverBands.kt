package com.pla.manajer.util

import kotlin.math.ln
import kotlin.math.roundToInt

/**
 * Empat pita Crossover, satu bentuk kendali yang sama di equalizer
 * global dan editor audio (arahan Bos 2026-12-17):
 *
 * - Wilayah tiap way tetap: Subwoofer 20–120, Bass 60–250,
 *   Menengah 300–950, Tinggi mulai 1000 Hz. Titik frekuensi
 *   bisa diatur pengguna: Subwoofer bisa diatur ke 20, 31, 40,
 *   60 Hz dan seterusnya sampai 120; Bass titiknya mengikuti
 *   karakternya, 60 Hz atau di atasnya, bisa diatur naik
 *   (penjelasan Bos 2026-12-17).
 * - Tiap pita tepat DUA penggeser: Frekuensi dan Volume. Tidak ada
 *   lagi penggeser bawah/atas terpisah yang membingungkan.
 * - Frekuensi 0–100 persen memilih titik Hz dari awal wilayahnya
 *   naik strip demi strip sampai akhir wilayahnya. Volume persen
 *   menaikkan suara wilayah pita itu dari awal wilayah sampai
 *   titik frekuensi terpilih.
 * - Model kenop analog (penjelasan Bos 2026-12-17): kenop
 *   berputar dari kiri ke kanan naik, kiri mentok 0 persen.
 *   Frekuensi 0 persen berarti titik paling rendah way itu
 *   (Subwoofer 20 Hz standar audio) sehingga tidak kentara,
 *   tetapi kalau volumenya dinaikkan pasti kentara berubah di
 *   titik itu. Volume 0 persen berarti datar apa adanya.
 *   Segarkan mengembalikan semua penggeser ke kiri mentok
 *   0 persen, benar-benar nol, bunyi normal utuh.
 * - Cara analog: mulai nol naik sampai mentok, tanpa minus/plus,
 *   tanpa titik tengah.
 */
object CrossoverBands {

    val NAMES = arrayOf("Subwoofer", "Bass", "Menengah", "Tinggi")

    /** Awal wilayah tiap pita (Hz). */
    val REGION_LOW = intArrayOf(20, 60, 300, 1000)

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
     * Bobot satu way crossover pada satu frekuensi (equalizer
     * global), model kenop analog: 1 di dalam wilayah way itu
     * (awal wilayah sampai titik frekuensi terpilih), menipis ke
     * 0 di kedua tepinya dalam faktor 1,2 (lereng filter analog).
     * Frekuensi 0 persen = titik paling rendah way itu (mis.
     * Subwoofer 20 Hz): bobot penuh tepat di titik itu dan
     * menipis di atasnya, jadi tidak kentara — tetapi volume
     * dinaikkan pasti kentara berubah di titik terendah itu.
     */
    fun weight(freqHz: Int, way: Int, freqPercent: Int, regionHigh: IntArray): Double {
        val low = REGION_LOW[way]
        val chosen = hzFor(way, freqPercent, regionHigh)
        val skirt = when {
            freqHz < low -> 1.0 - ln(low.toDouble() / freqHz) / ln(1.2)
            freqHz <= chosen -> 1.0
            else -> 1.0 - ln(freqHz.toDouble() / chosen) / ln(1.2)
        }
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
