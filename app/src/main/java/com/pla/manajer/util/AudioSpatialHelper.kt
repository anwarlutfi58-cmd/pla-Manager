package com.pla.manajer.util

object AudioSpatialHelper {
    
    // Fitur 123-126 (Spasial & 3D)
    // 8D: mode=square lama membuat suara MELOMPAT keras kiri-kanan;
    // gelombang sinus bawaan apulsator (sama dengan tab 3D) berputar
    // halus. hz disamakan 0.125 (satu putaran 8 detik).
    fun get8DAudio(): String = "apulsator=hz=0.125" // Efek 8D
    fun getBinaural3D(azimuth: Int): String = "afir=dry=5:wet=5" // Simulasi HRTF
    fun getAmbisonicDecoder(): String = "aformat=channel_layouts=stereo" // Simulasi
    // Dulu SATU pantulan jauh aecho 500|1000 ms (gema kasar berlubang).
    // Kini pantulan rapat meluruh + peredaman nada tinggi — pendekatan
    // ruangan studio untuk menu cepat ini. (Gema konvolusi penuh ada
    // di tab Echo & Reverb / preset ruangan mastering.)
    fun getSpatialAudio(): String = "aecho=0.9:0.32:40|70|110|160|230:0.40|0.33|0.26|0.19|0.13,lowpass=f=7000"
}