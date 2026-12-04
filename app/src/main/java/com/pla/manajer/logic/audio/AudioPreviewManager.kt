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
    
    fun playPause(hasFilter: () -> Boolean, getFilters: () -> List<String>, needMultiband: () -> Boolean, mbIntensity: () -> Int = { 50 }, xoConfig: () -> CrossoverConfig? = { null }, reverbSpec: () -> AudioFilterBuilder.ReverbSpec? = { null }, sampleRate: () -> Int = { 44100 }, vinyl: () -> Boolean = { false }) {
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
            buildPreview(getFilters(), needMultiband(), mbIntensity(), xoConfig(), reverbSpec(), sampleRate(), vinyl())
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
            Toast.makeText(context, com.pla.manajer.util.ExportErrorHelper.fromThrowable(e, "Pemutaran pratinjau").userMessage, Toast.LENGTH_LONG).show()
        }
    }
    
    private fun buildPreview(filters: List<String>, hasMb: Boolean, mbIntensity: Int = 50, xoConfig: CrossoverConfig? = null, reverb: AudioFilterBuilder.ReverbSpec? = null, sampleRate: Int = 44100, vinylCrackle: Boolean = false) {
        isPreparing = true; onStateChange(false, "Menyiapkan...", 0)
        notif.showEdit("Menyiapkan Preview", inputFile.name)
        val outFile = File(context.cacheDir, "preview_${System.currentTimeMillis()}.m4a")
        val cmd = StringBuilder("-y -i \"${inputFile.absolutePath}\" ")
        // Perakitan grafik IDENTIK dengan ekspor (AudioProcessHelper):
        // rantai dasar lalu tahap Gema konvolusi bila aktif, agar yang
        // didengar saat pratinjau = hasil simpan.
        val baseGraph: String?
        val inLabel: String
        when {
            xoConfig != null -> { baseGraph = AudioFilterBuilder.buildCrossoverFilterGraph(filters, xoConfig); inLabel = "xo_out" }
            hasMb -> { baseGraph = AudioFilterBuilder.buildMultibandFilterGraph(filters, mbIntensity); inLabel = "mb_out" }
            filters.isNotEmpty() -> { baseGraph = "[0:a]${filters.joinToString(",")}[chain_out]"; inLabel = "chain_out" }
            else -> { baseGraph = null; inLabel = "0:a" }
        }
        var graph = baseGraph
        var outLabel = inLabel
        if (vinylCrackle) {
            val stage = AudioFilterBuilder.buildVinylStage(outLabel, sampleRate)
            graph = if (graph != null) "$graph;$stage" else stage
            outLabel = "vc_out"
        }
        if (reverb != null) {
            val stage = AudioFilterBuilder.buildReverbStage(outLabel, reverb, sampleRate)
            graph = if (graph != null) "$graph;$stage" else stage
            outLabel = "rv_out"
        }
        if (graph != null) {
            cmd.append("-filter_complex \"$graph\" -map \"[$outLabel]\" ")
        }
        cmd.append("-b:a 192k \"${outFile.absolutePath}\"")
        
        FFmpegKit.executeAsync(cmd.toString(), { session ->
            isPreparing = false; notif.hideEdit()
            if (ReturnCode.isSuccess(session.returnCode)) { previewFile = outFile; playRaw(outFile) }
            else {
                onStateChange(false, "Putar", android.R.drawable.ic_media_play)
                val logs = try { session.allLogsAsString } catch (t: Throwable) { null }
                val trace = try { session.failStackTrace } catch (t: Throwable) { null }
                val failure = com.pla.manajer.util.ExportErrorHelper.fromFfmpeg(logs, trace, "Pratinjau audio")
                Toast.makeText(context, failure.userMessage, Toast.LENGTH_LONG).show()
            }
        }, {}, {})
    }
    
    fun currentPositionMs(): Int = try { player?.currentPosition ?: 0 } catch (e: Exception) { 0 }
    fun durationMs(): Int = try { player?.duration ?: 0 } catch (e: Exception) { 0 }

    fun release() { player?.release(); player = null; previewFile?.delete(); previewFile = null; isPlaying = false; isPreparing = false }
    fun invalidatePreview() { previewFile?.delete(); previewFile = null }
}