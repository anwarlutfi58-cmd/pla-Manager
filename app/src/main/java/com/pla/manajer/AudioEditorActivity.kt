package com.pla.manajer

import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.google.android.material.tabs.TabLayout
import com.pla.manajer.databinding.ActivityAudioEditorBinding
import com.pla.manajer.logic.audio.AudioPreviewManager
import com.pla.manajer.logic.audio.AudioFilterBuilder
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
    
    // Semua halaman tab sekarang menyatu di activity_audio_editor.xml
    // (dulu file tab_*.xml terpisah yang di-inflate dinamis, sehingga
    //  ViewBinding tidak bisa melihat ID-ID di dalamnya).
    // Urutan sesuai TabItem di XML; tab ke-14 (3D/Spatial) memakai Fragment.
    private val tabPages: List<View> by lazy {
        listOf(
            b.pageTrim, b.pageFormat, b.pageSpeed, b.pageEqMaster, b.pageStereo,
            b.pageLoudness, b.pageDinamika, b.pageResample, b.pageStereoPro,
            b.pageVokalPro, b.pageEfekSpesial, b.pageEchoReverb, b.pageFadeNoise
        )
    }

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

        // Editor audio bergantung penuh pada FFmpeg (pustaka native 64-bit).
        // Di HP 32-bit (mis. Android Go) pustaka itu tidak ada di APK varian
        // 32-bit: tutup dengan penjelasan, jangan sampai aplikasi tertutup
        // mendadak saat FFmpeg pertama kali dipanggil.
        if (!FfmpegSupport.guard(this)) return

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

        b.seekQuality.setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: android.widget.SeekBar?, p: Int, fromUser: Boolean) { b.tvQualityLabel.text = "Mutu Keluaran: $p%"; previewMgr.invalidatePreview() }
            override fun onStartTrackingTouch(sb: android.widget.SeekBar?) {}
            override fun onStopTrackingTouch(sb: android.widget.SeekBar?) {}
        })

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
                needMultiband = { needMultiband() },
                mbIntensity = { b.seekMbIntensity.progress }
            )
        }
        b.btnProcess.setOnClickListener { processAudio() }
        b.btnAudioExtras.setOnClickListener { showAudioExtras() }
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
        // Tampilkan halaman tab yang dipilih, sembunyikan lainnya.
        // Semua slider/checkbox sudah ter-bind sekali di onCreate lewat
        // AudioUiSetupHelper.bindSlidersToDirtyPreview(b) karena seluruh
        // halaman kini berada dalam satu hierarchy layout activity.
        tabPages.forEachIndexed { i, page ->
            page.visibility = if (i == position) View.VISIBLE else View.GONE
        }
        if (position == 13) {
            // Khusus Tab 3D/Spatial pakai Fragment di container tersendiri
            b.containerSpatial.visibility = View.VISIBLE
            if (!spatialTab.isAdded) {
                supportFragmentManager.beginTransaction()
                    .replace(R.id.containerSpatial, spatialTab)
                    .commit()
            }
        } else {
            b.containerSpatial.visibility = View.GONE
        }
    }

    // Callback dari Tab 3D/Spatial
    override fun onSpatialChanged(rotationHz: Float, intensity: Float, direction: String) {
        spatialFilter = spatialTab.getCurrentFilter()
        previewMgr.invalidatePreview()
    }

    private fun getFilters() = AudioFilterBuilder.buildFilters(b, sourceSampleRate, customEffectFilter + if(spatialFilter.isNotEmpty()) ",$spatialFilter" else "", Prefs(this).masteringRoom)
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

    // ===== ALAT TAMBAHAN (saran Lutfi): Gabung, Penanda Waktu, Nada Dering =====
    private val mergePicker = registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.size >= 2) showMergeModeDialog(uris)
        else if (uris.isNotEmpty()) Toast.makeText(this, "Pilih minimal 2 berkas audio untuk digabung.", Toast.LENGTH_LONG).show()
    }

    private fun showAudioExtras() {
        val options = arrayOf(
            "Gabung Berkas Audio (jeda hening / pudar silang)",
            "Penanda Titik Waktu",
            "Jadikan Nada Dering (dengan semua efek aktif)"
        )
        AlertDialog.Builder(this).setTitle("Alat Tambahan Audio").setItems(options) { _, which ->
            when (which) {
                0 -> mergePicker.launch(arrayOf("audio/*"))
                1 -> showMarkersDialog()
                2 -> makeRingtone()
            }
        }.show()
    }

    private fun showMergeModeDialog(uris: List<android.net.Uri>) {
        val modes = arrayOf("Jeda hening 2 detik antar berkas", "Pudar silang (crossfade) 2 detik")
        AlertDialog.Builder(this).setTitle("Cara Menggabung").setItems(modes) { _, which ->
            runMerge(uris, crossfade = which == 1)
        }.show()
    }

    private fun runMerge(uris: List<android.net.Uri>, crossfade: Boolean) {
        Toast.makeText(this, "Menggabungkan ${uris.size} berkas...", Toast.LENGTH_LONG).show()
        notif.showEdit("Menggabungkan Audio", "Sedang menggabung ${uris.size} berkas...")
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val inputs = uris.mapIndexed { i, uri ->
                    val f = File(cacheDir, "gabung_$i.${contentResolver.getType(uri)?.substringAfter('/') ?: "mp3"}")
                    contentResolver.openInputStream(uri)?.use { inp -> f.outputStream().use { out -> inp.copyTo(out) } }
                    f
                }
                val outDir = File(android.os.Environment.getExternalStorageDirectory(), "PlaProjects/Gabung_Audio").apply { mkdirs() }
                val outFile = File(outDir, "GABUNG_${System.currentTimeMillis()}.mp3")
                val cmd = StringBuilder()
                inputs.forEach { cmd.append("-i \"${it.absolutePath}\" ") }
                val graph = StringBuilder()
                if (crossfade) {
                    var last = "[0:a]"
                    for (i in 1 until inputs.size) {
                        val lbl = if (i == inputs.size - 1) "[aout]" else "[x$i]"
                        graph.append("${last}[$i:a]acrossfade=d=2:c1=tri:c2=tri$lbl;")
                        last = lbl
                    }
                    graph.setLength(graph.length - 1)
                    cmd.append("-filter_complex \"$graph\" -map \"[aout]\" ")
                } else {
                    for (i in inputs.indices) {
                        if (i < inputs.size - 1) graph.append("[$i:a]apad=pad_dur=2[p$i];") else graph.append("[$i:a]anull[p$i];")
                    }
                    graph.append(inputs.indices.joinToString("") { "[p$it]" })
                    graph.append("concat=n=${inputs.size}:v=0:a=1[aout]")
                    cmd.append("-filter_complex \"$graph\" -map \"[aout]\" ")
                }
                cmd.append("-c:a libmp3lame -b:a 192k \"${outFile.absolutePath}\"")
                val session = com.arthenica.ffmpegkit.FFmpegKit.execute(cmd.toString())
                val ok = com.arthenica.ffmpegkit.ReturnCode.isSuccess(session.returnCode)
                withContext(Dispatchers.Main) {
                    notif.hideEdit()
                    if (ok) {
                        notif.showFile("Penggabungan selesai", outFile.name, 0)
                        Toast.makeText(this@AudioEditorActivity, "Berhasil digabung: PlaProjects/Gabung_Audio/${outFile.name}", Toast.LENGTH_LONG).show()
                    } else Toast.makeText(this@AudioEditorActivity, "Gagal menggabungkan audio.", Toast.LENGTH_LONG).show()
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) { notif.hideEdit(); Toast.makeText(this@AudioEditorActivity, "Gagal: ${e.message}", Toast.LENGTH_LONG).show() }
            }
        }
    }

    private fun marksKey() = "marks_" + inputFile.absolutePath.hashCode()
    private fun loadMarks(): MutableList<Int> {
        val raw = getSharedPreferences("audio_marks", MODE_PRIVATE).getString(marksKey(), "") ?: ""
        return raw.split(",").mapNotNull { it.trim().toIntOrNull() }.toMutableList()
    }
    private fun saveMarks(marks: List<Int>) {
        getSharedPreferences("audio_marks", MODE_PRIVATE).edit().putString(marksKey(), marks.joinToString(",")).apply()
    }
    private fun fmtMs(ms: Int): String = String.format("%02d:%02d", ms / 60000, (ms % 60000) / 1000)

    private fun showMarkersDialog() {
        val marks = loadMarks()
        val options = arrayOf(
            "Tandai posisi pratinjau sekarang (${fmtMs(previewMgr.currentPositionMs())})",
            "Lihat semua penanda (${marks.size})",
            "Simpan penanda ke berkas teks",
            "Hapus semua penanda"
        )
        AlertDialog.Builder(this).setTitle("Penanda Titik Waktu — ${inputFile.name}").setItems(options) { _, which ->
            when (which) {
                0 -> { val m = loadMarks(); m.add(previewMgr.currentPositionMs()); m.sort(); saveMarks(m); Toast.makeText(this, "Penanda ditambahkan di ${fmtMs(m.last())}. Total ${m.size}.", Toast.LENGTH_SHORT).show() }
                1 -> {
                    val list = loadMarks()
                    AlertDialog.Builder(this).setTitle("Penanda Waktu")
                        .setMessage(if (list.isEmpty()) "Belum ada penanda. Putar pratinjau lalu tandai posisinya." else list.mapIndexed { i, ms -> "${i + 1}. ${fmtMs(ms)}" }.joinToString("\n"))
                        .setPositiveButton("Tutup", null).show()
                }
                2 -> {
                    val list = loadMarks()
                    val out = File(android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS), "penanda_${inputFile.nameWithoutExtension}.txt")
                    out.writeText("Penanda waktu untuk ${inputFile.name}\n" + list.joinToString("\n") { fmtMs(it) })
                    Toast.makeText(this, "Penanda disimpan: ${out.absolutePath}", Toast.LENGTH_LONG).show()
                }
                3 -> { saveMarks(emptyList()); Toast.makeText(this, "Semua penanda dihapus.", Toast.LENGTH_SHORT).show() }
            }
        }.show()
    }

    private fun makeRingtone() {
        previewMgr.release()
        val dir = android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_RINGTONES).apply { mkdirs() }
        val outFile = File(dir, "PLA_Nada_${System.currentTimeMillis()}.mp3")
        Toast.makeText(this, "Membuat nada dering...", Toast.LENGTH_LONG).show()
        AudioProcessHelper.renderAudio(
            context = this, inputFile = inputFile, outputFile = outFile,
            simpleFilters = getFilters(), hasMb = needMultiband(), mbIntensity = b.seekMbIntensity.progress,
            isTrim = b.cbTabTrim.isChecked, startTime = startTime, endTime = endTime,
            format = "mp3", bitDepth = "16-bit", qualityPercent = b.seekQuality.progress.coerceIn(10, 100),
            bitrate = "192k", sampleRate = "44100", removeMeta = false,
            onSuccess = { file ->
                runOnUiThread {
                    android.media.MediaScannerConnection.scanFile(this, arrayOf(file.absolutePath), arrayOf("audio/mpeg")) { _, uri ->
                        runOnUiThread {
                            try {
                                if (uri != null && android.provider.Settings.System.canWrite(this)) {
                                    android.media.RingtoneManager.setActualDefaultRingtoneUri(this, android.media.RingtoneManager.TYPE_RINGTONE, uri)
                                    Toast.makeText(this, "Nada dering dibuat dan DIPASANG sebagai nada dering utama.", Toast.LENGTH_LONG).show()
                                } else {
                                    Toast.makeText(this, "Nada dering dibuat di folder Ringtones. Untuk memasang, izinkan ubah pengaturan sistem.", Toast.LENGTH_LONG).show()
                                    try { startActivity(android.content.Intent(android.provider.Settings.ACTION_MANAGE_WRITE_SETTINGS, android.net.Uri.parse("package:$packageName"))) } catch (e: Exception) {}
                                }
                            } catch (e: Exception) { Toast.makeText(this, "Nada dering dibuat di folder Ringtones: ${file.name}", Toast.LENGTH_LONG).show() }
                        }
                    }
                }
            },
            onError = { err -> runOnUiThread { Toast.makeText(this, "Gagal membuat nada dering: $err", Toast.LENGTH_LONG).show() } }
        )
    }

    private fun processAudio() {
        try {
            previewMgr.release()
        } catch (_: Throwable) {}
        val idx = b.spinnerFormat.selectedItemPosition
        val fmt = com.pla.manajer.data.audio.AudioFormatConfig.FORMAT_IDS[idx.coerceIn(0, com.pla.manajer.data.audio.AudioFormatConfig.FORMAT_IDS.size - 1)]
        val ext = when (fmt) { "wav24" -> "wav"; "mp3vbr" -> "mp3"; "flac12" -> "flac"; else -> fmt }
        val outFile = AudioSystemHelper.getOutputFile(ext)

        b.btnProcess.isEnabled = false; b.tvProgress.text = "Sedang memproses... Mohon tunggu."

        try {
            AudioProcessHelper.renderAudio(
            context = this, inputFile = inputFile, outputFile = outFile,
            simpleFilters = getFilters(), hasMb = needMultiband(), mbIntensity = b.seekMbIntensity.progress,
            isTrim = b.cbTabTrim.isChecked, startTime = startTime, endTime = endTime,
            format = fmt, bitDepth = b.spinnerBitDepth.selectedItem.toString(), qualityPercent = b.seekQuality.progress.coerceIn(10, 100),
            bitrate = b.spinnerBitrate.selectedItem.toString(), sampleRate = b.spinnerSampleRate.selectedItem.toString(),
            removeMeta = b.cbRemoveMetadata.isChecked,
            onSuccess = { file -> runOnUiThread { b.btnProcess.isEnabled = true; notif.hideEdit(); AudioSystemHelper.registerToMediaStore(this, file, ext); b.tvProgress.text = "Berhasil disimpan di:\nPlaProjects/Edit_Audio/${file.name}"; Toast.makeText(this, "Audio berhasil diproses!", Toast.LENGTH_LONG).show() } },
            onError = { err -> runOnUiThread { b.btnProcess.isEnabled = true; notif.hideEdit(); b.tvProgress.text = "Gagal memproses audio."; Toast.makeText(this, "Gagal: $err", Toast.LENGTH_LONG).show() } }
            )
        } catch (t: Throwable) {
            // Ekspor tidak boleh menutup aplikasi: kegagalan apa pun —
            // termasuk Error dari pustaka native — menjadi pesan error.
            b.btnProcess.isEnabled = true
            notif.hideEdit()
            b.tvProgress.text = "Gagal memproses audio."
            Toast.makeText(this, "Gagal memulai ekspor: ${t.message ?: "kesalahan tak terduga"}", Toast.LENGTH_LONG).show()
        }
    }

    override fun onDestroy() { super.onDestroy(); previewMgr.release(); notif.hideEdit() }
}