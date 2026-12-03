package com.pla.manajer.util

import com.arthenica.ffmpegkit.FFmpegKit
import com.arthenica.ffmpegkit.ReturnCode

object AudioAnalysisHelper {
    
    // Fungsi untuk memanggil eksekusi FFmpeg (bisa diekstrak lognya).
    // Seluruhnya dijaga Throwable: kegagalan di jalur ini tidak boleh
    // menutup aplikasi, cukup sampaikan log kosong ke pemanggil.
    fun executeAndGetLogs(command: String, callback: (String) -> Unit) {
        try {
            FFmpegKit.executeAsync(command) { session ->
                try {
                    callback(session.allLogsAsString ?: "")
                } catch (t: Throwable) {
                    try { callback("") } catch (_: Throwable) {}
                }
            }
        } catch (t: Throwable) {
            try { callback("") } catch (_: Throwable) {}
        }
    }

    // Fitur 138-145 (Generator dan Analisis)
    fun getWaveformVideoCommand(inputAudio: String, outputVideo: String): String {
        // Membuat video visualizer dari audio
        return "-i \"$inputAudio\" -filter_complex \"[0:a]showwaves=s=1280x720:mode=line:colors=cyan[v]\" -map \"[v]\" -map 0:a -c:v libx264 -c:a aac -shortest \"$outputVideo\""
    }

    fun getSpectrogramCommand(inputAudio: String, outputImage: String): String {
        return "-i \"$inputAudio\" -lavfi showspectrumpic=s=1920x1080 \"$outputImage\""
    }
}