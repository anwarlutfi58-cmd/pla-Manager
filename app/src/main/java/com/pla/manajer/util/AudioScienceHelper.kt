package com.pla.manajer.util

object AudioScienceHelper {

    // Fitur 71-85 (Frekuensi & Fisika)
    fun getFourierFilter(): String = "afftfilt=\"real='hypot(re,im)':imag='0'" // Contoh sederhana Fourier
    // CATATAN: fungsi lama ini tidak dipakai lagi dan parameter irPath
    // dulu diabaikan. Reverb konvolusi yang BENAR (IR terprogram + afir)
    // kini hidup di AudioFilterBuilder.buildReverbStage.
    fun getConvolutionReverb(irPath: String): String = "afir=dry=10:wet=10"
    fun getSpectralSubtraction(noiseProfile: String): String = "anlmdn=s=1:p=0.002:r=0.002" // Mirip spectral subtract
    // rubberband TIDAK ADA di FFmpeg 4.4 varian 32-bit (terbukti dari AAR
    // MobileFFmpeg); di sana tempo diganti atempo (WSOLA) yang setara
    // fungsinya. Di 64-bit tetap rubberband seperti sebelumnya.
    // CATATAN ATURAN CENTANG: fungsi ini (dan getFormantShifting di
    // bawah) SEBELUMNYA menempelkan dynaudnorm + alimiter di ekor
    // rantainya — penormal dinamis yang mengubah keras suara naik-turun
    // TANPA saklarnya sendiri, menumpang pada efek tempo/nada. Ekor itu
    // kini DICABUT: penormalan dinamis hanya boleh masuk grafik lewat
    // alatnya sendiri yang bersaklar (AGC / Normalisasi / Penstabil
    // Keras Suara). Efek ini kini mengerjakan persis namanya saja.
    fun getPhaseVocoder(speed: Float): String =
        if (RubberbandRuntime.isAvailable()) "rubberband=tempo=$speed:pitch=1:formant=preserved:pitchq=quality:transients=crisp:detector=compound:phase=laminar:window=standard:smoothing=off:channels=together"
        else atempoChain(speed) + ",aresample=resampler=soxr:precision=28"
    // asubcut baru ada sejak FFmpeg 5.0; di 32-bit diganti highpass yang
    // perannya sama (memotong sub-bass di bawah 200 Hz).
    fun getHPSS(): String =
        if (FfmpegCaps.ASUBCUT) "asubcut=cutoff=200,asubboost=cutoff=200"
        else "highpass=f=200,asubboost=cutoff=200"

    /** Rantai atempo untuk faktor di luar rentang tunggal 0.5–2.0. */
    private fun atempoChain(speed: Float): String {
        var remaining = speed.toDouble()
        val parts = mutableListOf<String>()
        while (remaining > 2.0) { parts.add("atempo=2.0"); remaining /= 2.0 }
        while (remaining < 0.5) { parts.add("atempo=0.5"); remaining *= 2.0 }
        parts.add("atempo=$remaining")
        return parts.joinToString(",")
    }
    fun getSubBandCompression(): String = "acompressor=threshold=0.1:ratio=4:attack=20:release=250"
    fun getDynamicEq(): String = "superequalizer=1b=1.5:2b=1.2:3b=1.0" // Contoh simulasi
    fun getMidSideEq(): String = "stereotools=mlev=1.2:slev=0.8"
    fun getLinearPhase(): String = "lowpass=f=20000:poles=2" // Pendekatan
    fun getNotchFilter(freq: Int): String = "bandreject=f=$freq:width_type=o:width=1"
    fun getShelfFilter(lowGain: Int, highGain: Int): String = "bass=g=$lowGain,treble=g=$highGain"
    fun getEnvelopeFollower(): String = "acompressor=makeup=1.5"

    // Fitur 86-100 (Mixing & Mastering)
    fun getParallelCompression(): String = "asplit=2[a][b];[b]acompressor=threshold=0.1:ratio=8:makeup=2[c];[a][c]amix=inputs=2"
    fun getUpwardCompression(): String = "dynaudnorm=p=0.9:s=5:m=10"
    fun getOTTCompression(): String = "acompressor=threshold=0.05:ratio=10:attack=5:release=50:makeup=4"
    // Saturasi: kode lama aeval 'val*abs(val)' adalah waveshaper kuadrat
    // yang kasar (distorsi keras, bukan saturasi). Kini soft-clipping
    // tanh — kurva saturasi pita analog yang lazim — dinormalisasi agar
    // level puncak kurang lebih terjaga.
    fun getSaturation(): String = "aeval='tanh(val(0)*2)/tanh(2)':c=same"
    fun getTapeEmulation(): String = "atempo=1.01,highpass=f=60,lowpass=f=12000,aecho=0.8:0.7:20:0.2"
    fun getTransientShaper(attack: Float, sustain: Float): String = "acompressor=threshold=0.1:ratio=2:attack=${attack}:release=${sustain}"
    fun getHaasEffect(): String = "adelay=10|0"
    fun getTruePeakLimiter(): String = "alimiter=limit=0.95:level=false"
    fun getDithering(): String = "aresample=osf=s16:dither_method=triangular"
    
    // Fitur 101-115 (Restorasi Lanjutan)
    fun getDeBleed(): String = "highpass=f=150,lowpass=f=8000,afftdn=nr=10"
    fun getDeThump(): String = "highpass=f=80"
    fun getDeEsser(): String = "deesser=i=0.5:m=0.5:f=0.5"
    fun getBreathControl(): String = "agate=threshold=0.05:ratio=2:attack=10:release=100"
    fun getCrackleRepair(): String = "adeclick=w=55:o=75"
    fun getSilenceTrim(): String = "silenceremove=start_periods=1:start_threshold=-50dB:start_silence=0.1"
    fun getNoiseGateAdvanced(): String = "agate=threshold=0.02:ratio=4:range=0.01:attack=5:release=150"
    // Di 32-bit (tanpa rubberband): geser nada 1.2x lewat laju sampel
    // + atempo pemulih durasi. Laju aliran disamakan dulu ke 44100
    // dengan resampler yang benar (pola jalur cadangan nada utama),
    // karena asetrate mutlak tanpa penyamaan hanya tepat bila berkas
    // kebetulan 44100 — pada berkas 48000 geserannya meleset dan
    // durasinya ikut berubah.
    fun getFormantShifting(): String =
        if (RubberbandRuntime.isAvailable()) "rubberband=pitch=1.2:formant=preserved:pitchq=quality:transients=crisp:detector=compound:phase=laminar:window=standard:smoothing=off:channels=together"
        else "aresample=44100:resampler=soxr:precision=28,asetrate=52920,atempo=0.833333,aresample=44100:resampler=soxr:precision=28"
    // Koreksi pitch memakai filter rubberband yang BENAR-BENAR ada di
    // FFmpeg. Sebelumnya fungsi ini mengembalikan "autotalent" — nama itu
    // BUKAN filter FFmpeg (tidak ada di libavfilter), sehingga saat ekspor
    // grafik -filter_complex gagal diurai di tingkat native dan proses
    // aplikasi bisa mati mendadak alih-alih sekadar mengembalikan error.
    // pitch=1.0 berarti nada TIDAK digeser; di 32-bit tanpa rubberband
    // koreksi ini setara lewati-saja (anull) — tidak ada nada yang diubah.
    fun getPitchCorrection(): String =
        if (RubberbandRuntime.isAvailable()) "rubberband=pitch=1.0:formant=preserved:pitchq=quality:transients=crisp:detector=compound:phase=laminar:window=standard:smoothing=off:channels=together"
        else "anull"
}