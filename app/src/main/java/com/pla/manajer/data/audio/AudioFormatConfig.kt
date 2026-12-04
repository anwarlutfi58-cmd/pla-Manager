package com.pla.manajer.data.audio

object AudioFormatConfig {
    val FORMAT_LABELS = arrayOf("MP3", "WAV", "AAC", "M4A", "FLAC (Lossless)", "AIFF", "WAV 24-bit", "MP3 VBR", "Opus", "FLAC 12")
    val FORMAT_IDS = arrayOf("mp3", "wav", "aac", "m4a", "flac", "aiff", "wav24", "mp3vbr", "opus", "flac12")
    
    // ATURAN CERDAS: [Min Bitrate, Max Bitrate, Sample Rates yang Diizinkan]
    val FORMAT_RULES = mapOf(
        "mp3" to Triple(64, 320, arrayOf("44100", "48000")),
        "mp3vbr" to Triple(0, 0, arrayOf("44100", "48000")), // VBR tidak pakai bitrate fixed
        "wav" to Triple(0, 0, arrayOf("44100", "48000", "88200", "96000")),
        "wav24" to Triple(0, 0, arrayOf("44100", "48000", "88200", "96000")),
        "flac" to Triple(0, 0, arrayOf("44100", "48000", "88200", "96000")),
        "flac12" to Triple(0, 0, arrayOf("44100", "48000", "88200", "96000")),
        "aac" to Triple(64, 256, arrayOf("44100", "48000")),
        "m4a" to Triple(64, 256, arrayOf("44100", "48000")),
        "opus" to Triple(32, 192, arrayOf("48000")),
        "aiff" to Triple(0, 0, arrayOf("44100", "48000"))
    )
    
    // Laju sampel yang ditawarkan tab Resample. Adapter spinner-nya
    // dipasang di AudioUiSetupHelper (sebelumnya tidak dipasang di mana
    // pun sehingga pilihan selalu null -> "aresample=null").
    val RESAMPLE_RATES = arrayOf("22050", "32000", "44100", "48000", "88200", "96000")

    val EQ_FREQUENCIES = intArrayOf(31, 44, 60, 80, 150, 250, 360, 460, 700, 900, 1500, 2500, 4000, 6000, 8000, 12000)
}