package com.pla.manajer.util

object AudioProHelper {
    // Audio Split: Pisah Kiri / Kanan (contoh output ke 2 file)
    fun getSplitChannelCommand(input: String, outLeft: String, outRight: String): String {
        return "-i \"$input\" -filter_complex \"[0:a]channelsplit=channel_layout=stereo[left][right]\" -map \"[left]\" \"$outLeft\" -map \"[right]\" \"$outRight\""
    }

    // Spectral Delay (Echo Lembut)
    fun getSpectralDelayFilter(): String = "aecho=0.8:0.88:1000:0.5"

    // Auto-Tune Ringan (Rubberband). pitch=1.0 = nada tidak digeser;
    // di varian 32-bit (FFmpeg 4.4 tanpa rubberband) setara anull.
    // Parameter strength SEBELUMNYA diabaikan total; kini ia menjadi
    // gerbang hidup/mati (<=0 = lewati). Rubberband tidak punya
    // parameter "jumlah koreksi" — tidak ada filter pendeteksi nada di
    // kedua build FFmpeg, jadi koreksi tangga-nada otomatis sejati
    // memang tidak tersedia; jalur ini pemrosesan rubberband mutu
    // tinggi yang menstabilkan nada apa adanya.
    fun getAutoTuneFilter(strength: Int): String {
        if (strength <= 0) return "anull"
        return if (RubberbandRuntime.isAvailable()) "rubberband=pitch=1.0:formant=preserved:pitchq=quality:transients=crisp:detector=compound:phase=laminar:window=standard:smoothing=off:channels=together"
        else "anull"
    }
}