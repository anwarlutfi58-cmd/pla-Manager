package com.pla.manajer.logic.audio

import android.content.Context
import android.media.MediaPlayer
import android.widget.Toast
import com.arthenica.ffmpegkit.FFmpegKit
import com.arthenica.ffmpegkit.ReturnCode
import com.pla.manajer.util.NotificationHelper
import java.io.File

class AudioPreviewManager(
    private val context: Context,
    private val inputFile: File,
    private val notif: NotificationHelper,
    private val onStateChange: (isPlaying: Boolean, btnText: String, btnIcon: Int) -> Unit
) {
    private var player: MediaPlayer? = null
    private var isPlaying = false
    private var isPreparing = false
    private var previewFile: File? = null
    
    fun playPause(hasFilter: () -> Boolean, getFilters: () -> List<String>, needMultiband: () -> Boolean, mbIntensity: () -> Int = { 50 }, xoConfig: () -> CrossoverConfig? = { null }) {
        if (isPlaying) {
            player?.pause(); isPlaying = false
            onStateChange(false, "Putar", android.R.drawable.ic_media_play)
            return
        }
        if (isPreparing) return
        
        if (!hasFilter()) {
            previewFile?.delete(); previewFile = null
            playRaw(inputFile)
        } else if (previewFile == null || !previewFile!!.exists()) {
            buildPreview(getFilters(), needMultiband(), mbIntensity(), xoConfig())
        } else {
            playRaw(previewFile!!)
        }
    }
    
    private fun playRaw(file: File) {
        try {
            player?.release()
            player = MediaPlayer().apply {
                setDataSource(file.absolutePath); prepare()
                // Pakai this@AudioPreviewManager: di dalam apply{}, nama
                // isPlaying merujuk ke MediaPlayer.isPlaying (val) sehingga
                // assignment biasa gagal "Val cannot be reassigned".
                setOnCompletionListener { this@AudioPreviewManager.isPlaying = false; onStateChange(false, "Putar", android.R.drawable.ic_media_play) }
                start()
            }
            isPlaying = true; onStateChange(true, "Jeda", android.R.drawable.ic_media_pause)
        } catch (e: Exception) {
            isPlaying = false; onStateChange(false, "Putar", android.R.drawable.ic_media_play)
            Toast.makeText(context, "Gagal memutar: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }
    
    private fun buildPreview(filters: List<String>, hasMb: Boolean, mbIntensity: Int = 50, xoConfig: CrossoverConfig? = null) {
        isPreparing = true; onStateChange(false, "Menyiapkan...", 0)
        notif.showEdit("Menyiapkan Preview", inputFile.name)
        val outFile = File(context.cacheDir, "preview_${System.currentTimeMillis()}.m4a")
        val cmd = StringBuilder("-y -i \"${inputFile.absolutePath}\" ")
        if (xoConfig != null) cmd.append("-filter_complex \"${AudioFilterBuilder.buildCrossoverFilterGraph(filters, xoConfig)}\" -map \"[xo_out]\" ")
        else if (hasMb) cmd.append("-filter_complex \"${AudioFilterBuilder.buildMultibandFilterGraph(filters, mbIntensity)}\" -map \"[mb_out]\" ")
        else if (filters.isNotEmpty()) cmd.append("-filter_complex \"[0:a]${filters.joinToString(",")}[out]\" -map \"[out]\" ")
        cmd.append("-b:a 192k \"${outFile.absolutePath}\"")
        
        FFmpegKit.executeAsync(cmd.toString(), { session ->
            isPreparing = false; notif.hideEdit()
            if (ReturnCode.isSuccess(session.returnCode)) { previewFile = outFile; playRaw(outFile) }
            else { onStateChange(false, "Putar", android.R.drawable.ic_media_play); Toast.makeText(context, "Gagal preview", Toast.LENGTH_SHORT).show() }
        }, {}, {})
    }
    
    fun currentPositionMs(): Int = try { player?.currentPosition ?: 0 } catch (e: Exception) { 0 }
    fun durationMs(): Int = try { player?.duration ?: 0 } catch (e: Exception) { 0 }

    fun release() { player?.release(); player = null; previewFile?.delete(); previewFile = null; isPlaying = false; isPreparing = false }
    fun invalidatePreview() { previewFile?.delete(); previewFile = null }
}