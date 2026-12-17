package com.pla.manajer.logic.audio

import com.pla.manajer.util.CrossoverBands
import com.pla.manajer.util.Prefs

/**
 * Setelan Crossover editor audio. Empat pita, tiap pita tepat dua
 * kendali persen dari nol (arahan Bos 2026-12-17): Frekuensi
 * memilih titik Hz dari awal wilayahnya naik strip demi strip,
 * Volume menaikkan suara wilayah itu sampai titik terpilih.
 * Wilayah tetap: Subwoofer 20–120, Bass 80–250, Menengah
 * 300–950, Tinggi 1000–16000 Hz. Frekuensi 0 persen atau volume
 * 0 persen berarti pita itu tidak menaikkan apa-apa; semuanya
 * nol berarti bunyi normal utuh tanpa perubahan.
 */
data class CrossoverConfig(
    val freqPercents: List<Int>,
    val volumesPercent: List<Int>
) {
    /** Titik Hz terpilih satu pita dari persen frekuensinya. */
    fun chosenHz(way: Int): Int =
        CrossoverBands.hzFor(way, freqPercents[way], CrossoverBands.REGION_HIGH_EDITOR)

    /** Pita yang benar-benar menaikkan suara: frekuensi dan volume di atas nol. */
    fun activeWays(): List<Int> =
        (0..3).filter { freqPercents[it] > 0 && volumesPercent[it] > 0 }

    companion object {
        val WAY_NAMES = CrossoverBands.NAMES

        fun load(prefs: Prefs): CrossoverConfig = CrossoverConfig(
            freqPercents = (0..3).map { prefs.getXoFreqPercent(it) },
            volumesPercent = (0..3).map { prefs.getXoVolumePercent(it) }
        )
    }
}
