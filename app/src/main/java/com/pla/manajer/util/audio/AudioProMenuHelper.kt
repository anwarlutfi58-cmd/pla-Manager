package com.pla.manajer.util.audio

import android.content.Context
import android.os.Environment
import android.widget.Button
import android.widget.LinearLayout
import android.widget.Toast
import com.arthenica.ffmpegkit.FFmpegKit
import com.arthenica.ffmpegkit.ReturnCode
import com.pla.manajer.util.AudioAnalysisHelper
import com.pla.manajer.util.AudioProHelper
import com.pla.manajer.util.AudioProcessHelper
import com.pla.manajer.util.AudioSystemHelper
import com.pla.manajer.util.NotificationHelper
import java.io.File

object AudioProMenuHelper {
    fun attachAdvancedToolsButton(container: LinearLayout?, context: Context, inputFile: File, notif: NotificationHelper, onFilterSelected: (String) -> Unit) {
        val btn = Button(context).apply {
            text = "Buka Menu Alat Lanjutan (Efek, Master, 3D)"
            setOnClickListener {
                com.pla.manajer.util.AudioUiHelper.showAdvancedToolsMenu(context,
                    onFilterSelected = { filter -> onFilterSelected(filter) },
                    onVisualizer = { generateVisualizer(context, inputFile, notif) })
            }
        }
        container?.addView(btn)
    }
    
    fun attachAudioProButton(container: LinearLayout?, context: Context, inputFile: File, notif: NotificationHelper, onFilterSelected: (String) -> Unit) {
        val btn = Button(context).apply {
            text = "Alat Audio Lanjutan (Split, Spectral)"
            setOnClickListener { showAudioProMenu(context, inputFile, notif, onFilterSelected) }
        }
        container?.addView(btn)
    }
    
    private fun showAudioProMenu(context: Context, inputFile: File, notif: NotificationHelper, onFilterSelected: (String) -> Unit) {
        val options = arrayOf("Pisah Kanal Kiri & Kanan (Split)", "Spectral Delay (Echo Lembut)", "Auto-Tune Ringan (Pro)")
        android.app.AlertDialog.Builder(context).setTitle("Alat Audio Lanjutan").setItems(options) { _, which ->
            when(which) {
                0 -> AudioProcessHelper.splitChannels(context, inputFile, notif)
                1 -> { onFilterSelected(AudioProHelper.getSpectralDelayFilter()); Toast.makeText(context, "Spectral Delay Aktif", Toast.LENGTH_SHORT).show() }
                2 -> { onFilterSelected(AudioProHelper.getAutoTuneFilter(50)); Toast.makeText(context, "Auto-Tune Aktif", Toast.LENGTH_SHORT).show() }
            }
        }.show()
    }
    
    private fun generateVisualizer(context: Context, inputFile: File, notif: NotificationHelper) {
        val outDir = File(Environment.getExternalStorageDirectory(), "PlaProjects/Edit_Audio")
        if (!outDir.exists()) outDir.mkdirs()
        val outFile = File(outDir, "visualizer_${System.currentTimeMillis()}.mp4")
        val cmd = AudioAnalysisHelper.getWaveformVideoCommand(inputFile.absolutePath, outFile.absolutePath)
        notif.showEdit("Membuat Visualizer", "Mohon tunggu...")
        // Callback FFmpegKit berjalan di benang latar tanpa Looper: Toast
        // langsung dari sana bisa melempar RuntimeException (Handler tanpa
        // Looper) dan menutup aplikasi. Antar semua UI ke benang utama.
        val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())
        try {
            FFmpegKit.executeAsync(cmd) { session ->
                val ok = try { ReturnCode.isSuccess(session.returnCode) } catch (t: Throwable) { false }
                mainHandler.post {
                    try {
                        if (ok) {
                            AudioSystemHelper.registerToMediaStore(context, outFile, "mp4")
                            Toast.makeText(context, "Visualizer disimpan di Edit_Audio", Toast.LENGTH_LONG).show()
                        } else Toast.makeText(context, "Gagal membuat visualizer.", Toast.LENGTH_SHORT).show()
                    } catch (_: Throwable) {
                    } finally {
                        notif.hideEdit()
                    }
                }
            }
        } catch (t: Throwable) {
            notif.hideEdit()
            Toast.makeText(context, "Gagal membuat visualizer: ${t.message ?: "FFmpeg tidak tersedia"}", Toast.LENGTH_LONG).show()
        }
    }
}