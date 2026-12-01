package com.pla.manajer.logic.audio

import android.content.Context
import android.os.Environment
import android.widget.Toast
import com.arthenica.ffmpegkit.FFmpegKit
import com.arthenica.ffmpegkit.ReturnCode
import com.pla.manajer.util.AudioSystemHelper
import com.pla.manajer.util.NotificationHelper
import java.io.File

object AudioProcessHelper {
    fun renderAudio(
        context: Context, inputFile: File, outputFile: File,
        simpleFilters: List<String>, hasMb: Boolean, mbIntensity: Int,
        isTrim: Boolean, startTime: String, endTime: String,
        format: String, bitDepth: String, bitrate: String, sampleRate: String,
        removeMeta: Boolean, onSuccess: (File) -> Unit, onError: (String) -> Unit
    ) {
        val notif = NotificationHelper(context)
        notif.showEdit("Memproses Audio", inputFile.name)
        val cmd = StringBuilder("-y ")
        if (isTrim && endTime != "00:00:00") cmd.append("-ss $startTime -to $endTime ")
        cmd.append("-i \"${inputFile.absolutePath}\" ")
        
        if (hasMb) cmd.append("-filter_complex \"${AudioFilterBuilder.buildMultibandFilterGraph(simpleFilters, mbIntensity)}\" -map \"[mb_out]\" ")
        else if (simpleFilters.isNotEmpty()) cmd.append("-filter_complex \"[0:a]${simpleFilters.joinToString(",")}[out]\" -map \"[out]\" ")
        
        when (format) {
            "wav24" -> cmd.append("-c:a pcm_s24le -ar $sampleRate ")
            "flac12" -> cmd.append("-c:a flac -compression_level 12 -ar $sampleRate ")
            "mp3vbr" -> cmd.append("-c:a libmp3lame -q:a 0 ")
            else -> cmd.append("-c:a ${if(format=="wav") "pcm_s16le" else format} -b:a $bitrate -ar $sampleRate ")
        }
        if (removeMeta) cmd.append("-map_metadata -1 ")
        cmd.append("\"${outputFile.absolutePath}\"")
        
        FFmpegKit.executeAsync(cmd.toString(), { session ->
            if (ReturnCode.isSuccess(session.returnCode)) {
                AudioSystemHelper.registerToMediaStore(context, outputFile, format); onSuccess(outputFile)
            } else onError(session.failStackTrace ?: "Unknown error")
            notif.hideEdit()
        }, {}, {})
    }
    
    fun splitChannels(context: Context, inputFile: File, notif: NotificationHelper) {
        val outDir = File(Environment.getExternalStorageDirectory(), "PlaProjects/Edit_Audio")
        if (!outDir.exists()) outDir.mkdirs()
        val outL = File(outDir, "LEFT_${System.currentTimeMillis()}.m4a")
        val outR = File(outDir, "RIGHT_${System.currentTimeMillis()}.m4a")
        val cmd = "-y -i \"${inputFile.absolutePath}\" -map_channel 0.0.0 \"${outL.absolutePath}\" -map_channel 0.0.1 \"${outR.absolutePath}\""
        notif.showEdit("Memisahkan Kanal", "Mohon tunggu...")
        FFmpegKit.executeAsync(cmd) { session ->
            if (ReturnCode.isSuccess(session.returnCode)) {
                AudioSystemHelper.registerToMediaStore(context, outL, "m4a")
                AudioSystemHelper.registerToMediaStore(context, outR, "m4a")
                Toast.makeText(context, "Berhasil dipisah (L & R)", Toast.LENGTH_LONG).show()
            } else Toast.makeText(context, "Gagal memisahkan kanal", Toast.LENGTH_SHORT).show()
            notif.hideEdit()
        }
    }
}