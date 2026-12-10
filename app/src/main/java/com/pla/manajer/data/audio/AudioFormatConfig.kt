package com.pla.manajer.data.audio

object AudioFormatConfig {
    // Daftar format kini hanya format SUNGGUHAN. Dua entri lama dicabut
    // karena bukan format melainkan kedalaman/tingkat kompresi:
    // - "WAV 24-bit" = format WAV + pilihan kedalaman 24-bit (kini ada
    //   di spinner Kedalaman Bit untuk WAV).
    // - "FLAC 12" = FLAC dengan tingkat kompresi 12, yang diatur
    //   penggeser Mutu (qualityPercent memetakan ke compression_level
    //   0..12 di renderAudio).
    val FORMAT_LABELS = arrayOf("MP3", "WAV", "AAC", "M4A", "FLAC (Lossless)", "AIFF", "MP3 VBR", "Opus")
    val FORMAT_IDS = arrayOf("mp3", "wav", "aac", "m4a", "flac", "aiff", "mp3vbr", "opus")

    // Entri pertama spinner Laju Sampel untuk semua format: laju hasil
    // mengikuti laju berkas sumber (tanpa resample). AudioEditorActivity
    // menerjemahkannya menjadi angka laju sumber sebelum renderAudio.
    const val SOURCE_RATE_LABEL = "Ikuti Sumber"
    // Nilai pembawa spinner Kedalaman Bit untuk format terkompresi.
    // Sejak 2026-12-10 (permintaan Lutfi) baris Kedalaman Bit HILANG
    // SEPENUHNYA (GONE, termasuk dari lintasan TalkBack) untuk format
    // terkompresi — teks ini TIDAK lagi ditampilkan di mana pun. Ia
    // hanya tinggal sebagai isi adapter spinner yang tersembunyi,
    // supaya nilai yang dibaca jalur simpan (nama otomatis, Prefs,
    // renderAudio — semuanya memang mengabaikan kedalaman untuk
    // format terkompresi) tetap persis sama seperti sebelumnya.
    const val DEPTH_NA_LABEL = "Tidak berlaku (format terkompresi)"
    const val BITRATE_NA_LOSSLESS_LABEL = "Tidak berlaku (tanpa kompresi)"
    const val BITRATE_NA_VBR_LABEL = "Diatur penggeser Mutu (VBR)"

    // Kedalaman bit per format — hanya format tak-terkompresi/lossless
    // yang punya. Diverifikasi GANDA: (1) nama encoder ada di string
    // libavcodec kedua pustaka yang terpasang (ffmpeg-kit-full-gpl
    // 8.1.9 arm64 dan MobileFFmpeg 4.4.LTS armeabi-v7a), (2) perintah
    // persisnya dijalankan di ffmpeg VM dan hasilnya diperiksa ffprobe:
    // - WAV: pcm_u8, pcm_s16le, pcm_s24le, pcm_s32le, pcm_f32le,
    //   pcm_f64le — semua berjalan bersih dan kedalamannya terbukti.
    // - AIFF: pcm_s8, pcm_s16be, pcm_s24be, pcm_s32be, pcm_f32be,
    //   pcm_f64be — sama, semua terbukti.
    // - FLAC: encoder FLAC FFmpeg menulis MAKSIMUM 24 bit nyata —
    //   masukan s32 dari sumber 32-bit pun tersimpan sebagai 24 bit
    //   (terbukti ffprobe bits_per_raw_sample=24). Jadi "32-bit"
    //   SENGAJA TIDAK ditawarkan untuk FLAC: menawarkannya berarti
    //   menjanjikan kedalaman yang tidak benar-benar ditulis berkas.
    val BIT_DEPTHS = mapOf(
        "wav" to arrayOf("8-bit", "16-bit", "24-bit", "32-bit", "32-bit float", "64-bit float"),
        "aiff" to arrayOf("8-bit", "16-bit", "24-bit", "32-bit", "32-bit float", "64-bit float"),
        "flac" to arrayOf("16-bit", "24-bit")
    )
    val DEFAULT_BIT_DEPTH = mapOf(
        "wav" to "24-bit",
        "aiff" to "24-bit",
        "flac" to "24-bit"
    )

    // Tangga bitrate LENGKAP per format terkompresi. Tangga lama hanya
    // menyaring (64k, 128k, 192k, 320k) dengan batas min/maks format,
    // sehingga mis. AAC/M4A tidak pernah menawarkan 256k (batas atasnya
    // sendiri) dan Opus tidak pernah menawarkan di bawah 64k.
    // Ujung-ujung tangga ini dijalankan di ffmpeg VM: MP3 32k..320k,
    // AAC 32k..320k (encoder AAC bawaan membatasi hasil nyata sekitar
    // 224k untuk stereo — perilaku encoder, perintahnya tetap sah),
    // Opus 16k..320k.
    val BITRATES = mapOf(
        "mp3" to arrayOf("32k", "40k", "48k", "56k", "64k", "80k", "96k", "112k", "128k", "160k", "192k", "224k", "256k", "320k"),
        "aac" to arrayOf("32k", "48k", "64k", "80k", "96k", "112k", "128k", "160k", "192k", "224k", "256k"),
        "m4a" to arrayOf("32k", "48k", "64k", "80k", "96k", "112k", "128k", "160k", "192k", "224k", "256k"),
        "opus" to arrayOf("16k", "24k", "32k", "40k", "48k", "56k", "64k", "80k", "96k", "112k", "128k", "160k", "192k", "256k", "320k")
    )

    // Tangga laju sampel per format (di luar entri "Ikuti Sumber").
    // - MP3: laju MPEG-1/2/2.5 yang didukung libmp3lame (diuji VM:
    //   8000..48000 semua bersih; pada laju <=12000 encoder membatasi
    //   bitrate ke maksimum MPEG-2.5 — perilaku encoder yang sah).
    // - AAC/M4A: sampai 96000 (diuji VM 8000..96000 bersih).
    // - Opus: keluaran Opus SELALU 48000 Hz (terbukti VM: -ar lain pun
    //   hasilnya 48000), jadi hanya 48000 yang jujur ditawarkan.
    // - WAV/FLAC/AIFF: tangga penuh sampai 192000 (diuji VM: 176400
    //   dan 192000 bersih untuk ketiganya).
    private val RATES_LOSSLESS = arrayOf("8000", "11025", "12000", "16000", "22050", "24000", "32000", "44100", "48000", "88200", "96000", "176400", "192000")
    val SAMPLE_RATES = mapOf(
        "mp3" to arrayOf("8000", "11025", "12000", "16000", "22050", "24000", "32000", "44100", "48000"),
        "mp3vbr" to arrayOf("8000", "11025", "12000", "16000", "22050", "24000", "32000", "44100", "48000"),
        "aac" to arrayOf("8000", "11025", "12000", "16000", "22050", "24000", "32000", "44100", "48000", "64000", "88200", "96000"),
        "m4a" to arrayOf("8000", "11025", "12000", "16000", "22050", "24000", "32000", "44100", "48000", "64000", "88200", "96000"),
        "opus" to arrayOf("48000"),
        "wav" to RATES_LOSSLESS,
        "flac" to RATES_LOSSLESS,
        "aiff" to RATES_LOSSLESS
    )

    // --- Keputusan tampilan menu Ekspor per format (2026-12-10) ---
    // Menu Ekspor menyesuaikan isiannya dengan format terpilih:
    // isian yang tidak berlaku untuk format itu TIDAK ditampilkan
    // sama sekali (barisnya GONE), bukan diisi teks penjelasan —
    // permintaan Lutfi sesudah melihat baris "Tidak berlaku (format
    // terkompresi)" tetap nongol saat MP3 dipilih. Keputusan ini
    // tinggal di sini (obyek murni tanpa Android) supaya menu dan
    // pengujian memakai sumber yang sama persis.
    /** Punya pilihan Kedalaman Bit? Hanya format lepas/lossless. */
    fun hasBitDepth(fmtId: String): Boolean = BIT_DEPTHS.containsKey(fmtId)

    /** Punya pilihan Bitrate? Hanya format terkompresi ber-bitrate
     *  tetap. MP3 VBR tidak: mutunya diatur penggeser Mutu. */
    fun hasBitrate(fmtId: String): Boolean = BITRATES.containsKey(fmtId)

    /** Daftar pilihan spinner Laju Sampel persis seperti yang tampil
     *  di menu Ekspor: "Ikuti Sumber" pertama (bawaan, tanpa resample
     *  diam-diam) lalu tangga formatnya — KECUALI Opus: keluarannya
     *  selalu 48000, jadi "Ikuti Sumber" di sana akan menipu dan
     *  hanya "48000" yang jujur ditawarkan. */
    fun sampleRateOptions(fmtId: String): Array<String> =
        if (fmtId == "opus") arrayOf("48000")
        else arrayOf(SOURCE_RATE_LABEL) + (SAMPLE_RATES[fmtId] ?: arrayOf("44100", "48000"))

    // Laju sampel yang ditawarkan tab Resample. Adapter spinner-nya
    // dipasang di AudioUiSetupHelper (sebelumnya tidak dipasang di mana
    // pun sehingga pilihan selalu null -> "aresample=null").
    val RESAMPLE_RATES = arrayOf("22050", "32000", "44100", "48000", "88200", "96000")

    val EQ_FREQUENCIES = intArrayOf(31, 44, 60, 80, 150, 250, 360, 460, 700, 900, 1500, 2500, 4000, 6000, 8000, 12000)
}
