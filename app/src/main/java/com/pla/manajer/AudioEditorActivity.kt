package com.pla.manajer.ui.audio

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.google.android.material.tabs.TabLayout
import com.pla.manajer.R
import com.pla.manajer.databinding.ActivityAudioEditorBinding
import com.pla.manajer.logic.audio.AudioPreviewManager
import com.pla.manajer.logic.audio.AudioFilterBuilder
import com.pla.manajer.logic.audio.AudioProcessHelper
import com.pla.manajer.util.audio.AudioUiSetupHelper
import com.pla.manajer.util.audio.AudioProMenuHelper
import com.pla.manajer.ui.audio.tabs.Spatial3dTabFragment
import com.pla.manajer.util.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class AudioEditorActivity : AppCompatActivity(), Spatial3dTabFragment.OnSpatialSettingsChanged {
    private lateinit var b: ActivityAudioEditorBinding
    private lateinit var inputFile: File
    private lateinit var notif: NotificationHelper
    private lateinit var previewMgr: AudioPreviewManager
    private lateinit var spatialTab: Spatial3dTabFragment
    
    // Daftar ID Layout untuk setiap Tab (Sesuai urutan TabItem di XML)
    private val tabLayoutIds = listOf(
        R.layout.tab_trim,          // 0: Potong
        R.layout.tab_format,        // 1: Format
        R.layout.tab_speed,         // 2: Kecepatan
        R.layout.tab_eq_master,     // 3: EQ & Master
        R.layout.tab_stereo,        // 4: Stereo
        R.layout.tab_loudness,      // 5: Loudness
        R.layout.tab_dinamika,      // 6: Dinamika
        R.layout.tab_resample,      // 7: Resample
        R.layout.tab_stereo_pro,    // 8: Stereo Pro
        R.layout.tab_vokal_pro,     // 9: Vokal Pro
        R.layout.tab_efek_spesial,  // 10: Efek Spesial
        R.layout.tab_echo_reverb,   // 11: Echo & Reverb
        R.layout.tab_fade_noise,    // 12: Fade & Noise
        -1                          // 13: 3D/Spatial (Gunakan Fragment, bukan inflate XML biasa)
    )

    private var sourceSampleRate = 44100
    private var startTime = "00:00:00"
    private var endTime = "00:00:00"
    private var customEffectFilter = ""
    private var spatialFilter = ""

    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        b = ActivityAudioEditorBinding.inflate(layoutInflater)
        setContentView(b.root)
        notif = NotificationHelper(this)

        // Load File Input
        var path = intent.getStringExtra("file_path")
        if (path == null && intent?.action == Intent.ACTION_SEND) {
            val uri = if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                      else @Suppress("DEPRECATION") intent.getParcelableExtra(Intent.EXTRA_STREAM)
            if (uri != null) {
                val tempFile = AudioSystemHelper.copyUriToCache(this, uri, "shared_edit_audio.mp3")
                if (tempFile != null) path = tempFile.absolutePath
            }
        }
        if (path == null) { finish(); return }
        inputFile = File(path)
        b.tvFileName.text = inputFile.name

        // Inisialisasi Preview Manager
        previewMgr = AudioPreviewManager(this, inputFile, notif) { isPlaying, text, icon ->
            b.btnPreviewAudio.text = text
            if (icon != 0) b.btnPreviewAudio.setIconResource(icon)
            b.btnPreviewAudio.isEnabled = true
        }

        // Setup UI Cerdas (Spinner Format Otomatis)
        detectSampleRate()
        AudioUiSetupHelper.setupSmartSpinners(this, b)
        AudioUiSetupHelper.resetAllCheckboxes(b)
        AudioUiSetupHelper.bindSlidersToDirtyPreview(b) { previewMgr.invalidatePreview() }

        // Setup Tab & Load Konten Awal
        setupTabs()
        loadTabContent(0) // Muat Tab Pertama (Potong) saat dibuka

        // Time Pickers
        b.btnPickStartTime.setOnClickListener { AudioUiHelper.showTimePicker(this, "Waktu Mulai", startTime) { startTime = it; b.btnPickStartTime.text = it; previewMgr.invalidatePreview() } }
        b.btnPickEndTime.setOnClickListener { AudioUiHelper.showTimePicker(this, "Waktu Selesai", endTime) { endTime = it; b.btnPickEndTime.text = it; previewMgr.invalidatePreview() } }

        // Tombol Lanjutan
        AudioProMenuHelper.attachAdvancedToolsButton(null, this, inputFile, notif) { filter -> customEffectFilter = filter }
        AudioProMenuHelper.attachAudioProButton(null, this, inputFile, notif) { filter -> customEffectFilter = filter }

        // Aksi Utama
        b.btnPreviewAudio.setOnClickListener { 
            previewMgr.playPause(
                hasFilter = { hasAnyFilter() },
                getFilters = { getFilters() },
                needMultiband = { needMultiband() }
            )
        }
        b.btnProcess.setOnClickListener { processAudio() }
        b.btnMeasureLoudness.setOnClickListener { measureLoudness() }
    }

    // FUNGSI OTOMATIS UNTUK GANTI TAB TANPA EDIT MANUAL
    private fun setupTabs() {
        spatialTab = Spatial3dTabFragment()
        spatialTab.setListener(this)
        
        b.tabLayoutAudio.addOnTabSelectedListener(object : TabLayout.OnTabSelectedListener {
            override fun onTabSelected(tab: TabLayout.Tab?) {
                val pos = tab?.position ?: 0
                loadTabContent(pos)
            }
            override fun onTabUnselected(tab: TabLayout.Tab?) {}
            override fun onTabReselected(tab: TabLayout.Tab?) {}
        })
    }

    private fun loadTabContent(position: Int) {
        b.containerTabContent.removeAllViews()
        
        if (position == 13) {
            // Khusus Tab 3D/Spatial pakai Fragment
            supportFragmentManager.beginTransaction()
                .replace(R.id.containerTabContent, spatialTab)
                .commit()
        } else if (position in tabLayoutIds.indices && tabLayoutIds[position] != -1) {
            // Tab Lainnya pakai Inflate XML Terpisah
            val inflater = LayoutInflater.from(this)
            val tabView = inflater.inflate(tabLayoutIds[position], b.containerTabContent, false)
            b.containerTabContent.addView(tabView)
            
            // Re-bind slider/checkbox di tab baru agar tetap update preview
            AudioUiSetupHelper.bindSlidersToDirtyPreviewFromView(tabView) { previewMgr.invalidatePreview() }
        }
    }

    // Callback dari Tab 3D/Spatial
    override fun onSpatialChanged(rotationHz: Float, intensity: Float, direction: String) {
        spatialFilter = spatialTab.getCurrentFilter()
        previewMgr.invalidatePreview()
    }

    private fun getFilters() = AudioFilterBuilder.buildFilters(b, sourceSampleRate, customEffectFilter + if(spatialFilter.isNotEmpty()) ",$spatialFilter" else "")
    private fun needMultiband() = b.cbTabDinamika.isChecked && b.cbMultiband.isChecked
    private fun hasAnyFilter() = getFilters().isNotEmpty() || needMultiband() || customEffectFilter.isNotEmpty() || spatialFilter.isNotEmpty()

    private fun detectSampleRate() {
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val session = com.arthenica.ffmpegkit.FFprobeKit.getMediaInformation(inputFile.absolutePath)
                val sr = session?.mediaInformation?.streams?.firstOrNull { it.type == "audio" }?.sampleRate
                if (!sr.isNullOrBlank()) sourceSampleRate = sr.toIntOrNull() ?: 44100
            } catch (_: Exception) { sourceSampleRate = 44100 }
        }
    }

    private fun measureLoudness() {
        b.tvLoudnessResult.text = "Mengukur..."
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val session = com.arthenica.ffmpegkit.FFmpegKit.execute("-i \"${inputFile.absolutePath}\" -af ebur128=peak=true -f null -")
                val logs = session.allLogsAsString ?: ""
                val i = Regex("I:\\s*(-?[\\d.]+)\\s*LUFS").findAll(logs).lastOrNull()?.groupValues?.get(1) ?: "?"
                val lra = Regex("LRA:\\s*(-?[\\d.]+)\\s*LU").findAll(logs).lastOrNull()?.groupValues?.get(1) ?: "?"
                val peak = Regex("Peak:\\s*(-?[\\d.]+)\\s*dBFS").findAll(logs).lastOrNull()?.groupValues?.get(1) ?: "?"
                withContext(Dispatchers.Main) { b.tvLoudnessResult.text = "Loudness: $i LUFS\nLRA: $lra LU\nTrue Peak: $peak dBFS" }
            } catch (e: Exception) { withContext(Dispatchers.Main) { b.tvLoudnessResult.text = "Gagal mengukur: ${e.message}" } }
        }
    }

    private fun processAudio() {
        previewMgr.release()
        val idx = b.spinnerFormat.selectedItemPosition
        val fmt = com.pla.manajer.data.audio.AudioFormatConfig.FORMAT_IDS[idx.coerceIn(0, com.pla.manajer.data.audio.AudioFormatConfig.FORMAT_IDS.size - 1)]
        val ext = when (fmt) { "wav24" -> "wav"; "mp3vbr" -> "mp3"; "flac12" -> "flac"; else -> fmt }
        val outFile = AudioSystemHelper.getOutputFile(ext)
        
        b.btnProcess.isEnabled = false; b.tvProgress.text = "Sedang memproses... Mohon tunggu."
        
        AudioProcessHelper.renderAudio(
            context = this, inputFile = inputFile, outputFile = outFile,
            simpleFilters = getFilters(), hasMb = needMultiband(), mbIntensity = b.seekMbIntensity.progress,
            isTrim = b.cbTabTrim.isChecked, startTime = startTime, endTime = endTime,
            format = fmt, bitDepth = b.spinnerBitDepth.selectedItem.toString(),
            bitrate = b.spinnerBitrate.selectedItem.toString(), sampleRate = b.spinnerSampleRate.selectedItem.toString(),
            removeMeta = b.cbRemoveMetadata.isChecked,
            onSuccess = { file -> runOnUiThread { b.btnProcess.isEnabled = true; notif.hideEdit(); AudioSystemHelper.registerToMediaStore(this, file, ext); b.tvProgress.text = "Berhasil disimpan di:\nPlaProjects/Edit_Audio/${file.name}"; Toast.makeText(this, "Audio berhasil diproses!", Toast.LENGTH_LONG).show() } },
            onError = { err -> runOnUiThread { b.btnProcess.isEnabled = true; notif.hideEdit(); b.tvProgress.text = "Gagal memproses audio."; Toast.makeText(this, "Gagal: $err", Toast.LENGTH_LONG).show() } }
        )
    }

    override fun onDestroy() { super.onDestroy(); previewMgr.release(); notif.hideEdit() }
}