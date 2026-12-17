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
import com.pla.manajer.logic.audio.CrossoverConfig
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
    // Urutan sesuai TabItem di XML; tab terakhir (3D/Spatial) memakai
    // Fragment. Halaman Format TIDAK ada lagi di daftar ini (dihapus
    // 2026-12-06): pilihan format pindah ke menu Ekspor.
    private val tabPages: List<View> by lazy {
        listOf(
            b.pageTrim, b.pageSpeed, b.pageEqMaster, b.pageStereo,
            b.pageLoudness, b.pageDinamika, b.pageResample, b.pageStereoPro,
            b.pageVokalPro, b.pageEfekSpesial, b.pageEchoReverb, b.pageFadeNoise
        )
    }

    private var sourceSampleRate = 44100
    private var sourceDurationSec = 0.0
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

        // Setup UI (spinner Resample + ruangan Mastering). Spinner
        // pilihan format TIDAK disiapkan di sini lagi: mereka tinggal
        // di menu Ekspor dan disiapkan saat menu itu dibuka.
        detectSampleRate()
        AudioUiSetupHelper.setupSmartSpinners(this, b) { previewMgr.invalidatePreview() }

        AudioUiSetupHelper.resetAllCheckboxes(b)
        AudioUiSetupHelper.bindSlidersToDirtyPreview(b) { previewMgr.invalidatePreview() }

        // Sesi editor baru: bebaskan kunci jalur nada sesi sebelumnya,
        // lalu mulai pemeriksaan dukungan rubberband dari daftar filter
        // pustaka yang benar-benar termuat (satu kali, di latar). Hasil
        // tidak pasti dianggap didukung; tidak ada label "tidak
        // mendukung" yang mematikan bagian Nada & Kecepatan. Keputusan
        // jalur nada dibekukan pada pemakaian pertama sesi ini (lihat
        // RubberbandRuntime) agar pratinjau dan ekspor tidak pernah
        // memakai jalur yang berbeda di tengah jalan.
        com.pla.manajer.util.RubberbandRuntime.beginSession()
        com.pla.manajer.util.RubberbandRuntime.resolveAsync()

        // Kotak batas durasi pratinjau: pilihan pengguna yang TERLIHAT
        // dan tersimpan; bawaan TIDAK dicentang = pratinjau penuh.
        // Diatur sesudah resetAllCheckboxes agar tidak ikut tereset.
        b.cbPreviewLimit60.isChecked = Prefs(this).previewLimit60
        b.cbPreviewLimit60.setOnCheckedChangeListener { _, checked ->
            Prefs(this).previewLimit60 = checked
            previewMgr.invalidatePreview()
        }

        // Setup Tab & Load Konten Awal
        setupTabs()
        loadTabContent(0) // Muat Tab Pertama (Potong) saat dibuka

        // Time Pickers
        b.btnPickStartTime.setOnClickListener { AudioUiHelper.showTimePicker(this, "Waktu Mulai", startTime) { startTime = it; b.btnPickStartTime.text = it; previewMgr.invalidatePreview() } }
        b.btnPickEndTime.setOnClickListener { AudioUiHelper.showTimePicker(this, "Waktu Selesai", endTime) { endTime = it; b.btnPickEndTime.text = it; previewMgr.invalidatePreview() } }

        // Tombol Lanjutan. Pilihan efek dari menu ini WAJIB membatalkan
        // pratinjau lama (dulu tidak: pratinjau memutar berkas lama
        // tanpa efek menu, ekspor memakainya — bunyi berbeda).
        AudioProMenuHelper.attachAdvancedToolsButton(null, this, inputFile, notif) { filter -> customEffectFilter = filter; previewMgr.invalidatePreview() }
        AudioProMenuHelper.attachAudioProButton(null, this, inputFile, notif) { filter -> customEffectFilter = filter; previewMgr.invalidatePreview() }

        // Aksi Utama
        b.btnPreviewAudio.setOnClickListener { 
            previewMgr.playPause(
                hasFilter = { hasAnyFilter() },
                getFilters = { getFilters() },
                needMultiband = { needMultiband() },
                mbIntensity = { b.seekMbIntensity.progress },
                xoConfig = { crossoverConfig() },
                reverbSpec = { reverbSpec() },
                sampleRate = { sourceSampleRate },
                vinyl = { vinylOn() },
                limit60 = { b.cbPreviewLimit60.isChecked },
                isTrim = { b.cbTabTrim.isChecked },
                trimStart = { startTime },
                trimEnd = { endTime },
                durationSec = { sourceDurationSec }
            )
        }
        b.btnProcess.setOnClickListener { showExportDialog() }
        // Deretan alat tersendiri di atas: tiap alat tombolnya sendiri,
        // berlabel namanya sendiri (bukan lagi satu tombol bundel).
        b.btnToolMerge.setOnClickListener { mergePicker.launch(arrayOf("audio/*")) }
        b.btnToolMarkers.setOnClickListener { showMarkersDialog() }
        b.btnToolRingtone.setOnClickListener { makeRingtone() }
        b.btnToolCrossover.setOnClickListener { showCrossoverDialog() }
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
        if (position == 1) {
            // Halaman Nada & Kecepatan dibuka: beri tahu pengguna mesin
            // nada mana yang dipakai, dengan kata sehari-hari, dan
            // umumkan lewat TalkBack. Memanggil isAvailable() di sini
            // sekaligus MEMBEKUKAN jalur nada sesi ini, jadi keterangan
            // ini adalah jalur yang sungguhan dipakai pratinjau dan
            // ekspor sesudahnya — tidak berubah di tengah jalan.
            val info = if (com.pla.manajer.util.RubberbandRuntime.isAvailable())
                "Mesin nada yang dipakai: mesin bermutu tinggi. Nada digeser dengan bersih dan suara tetap jernih."
            else
                "Mesin nada yang dipakai: mesin cadangan, karena mesin bermutu tinggi tidak ada di HP ini. Nada dan kecepatan tetap bisa diubah seperti biasa."
            b.tvSpeedInfo.text = info
            b.tvSpeedInfo.announceForAccessibility(info)
        }
        if (position == 12) {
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

    private fun getFilters() = AudioFilterBuilder.buildFilters(b, sourceSampleRate, customEffectFilter + if(spatialFilter.isNotEmpty()) ",$spatialFilter" else "", Prefs(this).masteringRoom, sourceDurationSec)

    /**
     * Spec Gema konvolusi yang aktif, atau null. Prioritas: penggeser
     * Gema tab Echo & Reverb (saklarnya sendiri menyala); bila tidak,
     * preset ruangan mastering bila mastering menyala. Dipakai sama
     * oleh pratinjau dan ekspor.
     */
    private fun reverbSpec(): AudioFilterBuilder.ReverbSpec? {
        if (b.cbTabEchoReverb.isChecked && b.cbReverbAktif.isChecked && b.seekReverbRoom.progress > 0) {
            return AudioFilterBuilder.reverbSpecFromSliders(b.seekReverbRoom.progress, b.seekReverbDamping.progress)
        }
        val room = Prefs(this).masteringRoom
        if (b.cbTabEq.isChecked && b.cbMasteringAktif.isChecked && b.seekMaster.progress > 0 && room in 1..4) {
            return AudioFilterBuilder.reverbSpecForMasteringRoom(room)
        }
        return null
    }
    private fun needMultiband() = b.cbTabDinamika.isChecked && b.cbMultiband.isChecked
    /** Konfigurasi Crossover 4-Way bila alatnya dinyalakan; null = nonaktif (rantai seperti biasa). */
    private fun crossoverConfig(): CrossoverConfig? {
        val prefs = Prefs(this)
        return if (prefs.xoEnabled) CrossoverConfig.load(prefs) else null
    }
    /** Vinyl Crackle aktif (tahap grafik derau, bukan rantai serial). */
    private fun vinylOn() = b.cbTabEfekSpesial.isChecked && b.cbVinylCrackle.isChecked

    private fun hasAnyFilter() = getFilters().isNotEmpty() || needMultiband() || customEffectFilter.isNotEmpty() || spatialFilter.isNotEmpty() || crossoverConfig() != null || reverbSpec() != null || vinylOn()

    private fun detectSampleRate() {
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val session = com.arthenica.ffmpegkit.FFprobeKit.getMediaInformation(inputFile.absolutePath)
                val sr = session?.mediaInformation?.streams?.firstOrNull { it.type == "audio" }?.sampleRate
                if (!sr.isNullOrBlank()) sourceSampleRate = sr.toIntOrNull() ?: 44100
                // Durasi dipakai menghitung titik mulai fade keluar
                // (sebelumnya fade keluar tidak pernah bekerja).
                val dur = session?.mediaInformation?.duration
                if (!dur.isNullOrBlank()) sourceDurationSec = dur.toDoubleOrNull() ?: 0.0
                // Laju berkas sumber dicatat: menu Ekspor
                // menerjemahkan pilihan "Ikuti Sumber" menjadi angka
                // ini (ekspor tidak me-resample tanpa perlu —
                // pratinjau tidak pernah me-resample, dan hasil
                // simpan harus sama mutunya), dan angka ini pula yang
                // tertulis pada nama hasil untuk pilihan itu.
                withContext(Dispatchers.Main) {
                    AudioUiSetupHelper.selectSourceSampleRate(b, sourceSampleRate)
                }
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
            } catch (e: Exception) { withContext(Dispatchers.Main) { b.tvLoudnessResult.text = ExportErrorHelper.fromThrowable(e, "Pengukuran loudness").userMessage } }
        }
    }

    // ===== ALAT TAMBAHAN (saran Lutfi): Gabung, Penanda Waktu, Nada Dering =====
    private val mergePicker = registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.size >= 2) showMergeModeDialog(uris)
        else if (uris.isNotEmpty()) Toast.makeText(this, "Pilih minimal 2 berkas audio untuk digabung.", Toast.LENGTH_LONG).show()
    }

    /**
     * Dialog Crossover 4-Way: saklar utama + per way (volume sendiri-sendiri dalam persen, rentang frekuensi tertulis,
     * saklar pita — NYALA berarti pita itu ikut terdengar, MATI berarti
     * pita itu dikeluarkan dari campuran; titik potong dalam rentang
     * way-nya). Semua pilihan langsung tersimpan di Prefs dan pratinjau
     * dinyatakan tidak berlaku agar putaran berikutnya memakai setelan
     * baru — jalur yang sama dipakai ekspor/simpan, jadi hasil simpan
     * = yang didengar. (Saklar pita dulu berlabel "Bisu" dengan logika
     * terbalik — nyala = pita hilang — yang membingungkan; kini
     * semantiknya lurus mengikuti cara pengguna berpikir. Simpanan
     * Prefs tetap memakai kunci bisu lama, dibalik di lapisan dialog
     * ini saja, jadi setelan pengguna lama tidak berubah arti.)
     */
    private fun showCrossoverDialog() {
        val prefs = Prefs(this)
        val scroll = android.widget.ScrollView(this)
        val layout = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setPadding(40, 24, 40, 24)
        }
        scroll.addView(layout)

        fun label(text: String, size: Float = 14f): android.widget.TextView =
            android.widget.TextView(this).apply {
                this.text = text
                textSize = size
                setPadding(0, 18, 0, 4)
            }

        val headingLabels = mutableListOf<android.widget.TextView>()
        val volumeLabels = mutableListOf<android.widget.TextView>()
        val volumeSeeks = mutableListOf<android.widget.SeekBar>()
        val waySwitches = mutableListOf<android.widget.Switch>()
        var refreshRanges: () -> Unit = {}
        // Menggeser crossover harus terdengar: bila saklar induk
        // mati, setelan hanya tersimpan dan graf pratinjau tanpa
        // crossover (laporan Bos 2026-12-17 tidak berubah sama
        // sekali). Kendali crossover menyalakan induknya sendiri.
        var ensureXoAudible: () -> Unit = {}
        var midTopLabel: android.widget.TextView? = null
        var midTopSeek: android.widget.SeekBar? = null

        fun rangeOf(way: Int): String {
            val cfg = CrossoverConfig.load(prefs)
            return when (way) {
                0 -> "20–${cfg.subTop} Hz"
                1 -> "${cfg.bassLow}–${cfg.bassTop} Hz"
                2 -> "${cfg.midLow}–${cfg.midTop} Hz"
                else -> "${cfg.trebleLow}–16000 Hz"
            }
        }

        // Penggeser frekuensi terbaca PERSEN dan Hz (penjelasan
        // Bos 2026-12-17): satuan penggeser persen perjalanan,
        // satu strip TalkBack = 10 persen dan wilayah suaranya
        // benar-benar berubah. Mis. Subwoofer 10 persen = 30 Hz.
        fun cutoffSlider(title: String, key: String, def: Int, minHz: Int, maxHz: Int): Pair<android.widget.TextView, android.widget.SeekBar> {
            fun hzToPercent(hz: Int): Int =
                ((hz - minHz) * 100.0 / (maxHz - minHz)).toInt().coerceIn(0, 100)
            fun percentToHz(percent: Int): Int =
                minHz + kotlin.math.round(percent.coerceIn(0, 100) * (maxHz - minHz) / 100.0).toInt()
            val current = prefs.getXoCutoff(key, def).coerceIn(minHz, maxHz)
            val lbl = label("$title ${hzToPercent(current)}%, $current Hz")
            layout.addView(lbl)
            val seek = android.widget.SeekBar(this).apply {
                max = 100
                progress = hzToPercent(current)
                keyProgressIncrement = 10
                contentDescription = "$title ${hzToPercent(current)} persen, $current Hz"
                setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(sb: android.widget.SeekBar?, progress: Int, fromUser: Boolean) {
                        if (fromUser) {
                            val hz = percentToHz(progress)
                            prefs.setXoCutoff(key, hz)
                            lbl.text = "$title $progress%, $hz Hz"
                            contentDescription = "$title $progress persen, $hz Hz"
                            refreshRanges()
                            ensureXoAudible()
                            previewMgr.invalidatePreview()
                        }
                    }
                    override fun onStartTrackingTouch(sb: android.widget.SeekBar?) {}
                    override fun onStopTrackingTouch(sb: android.widget.SeekBar?) {}
                })
            }
            layout.addView(seek)
            return lbl to seek
        }

        val master = android.widget.Switch(this).apply {
            text = "Aktifkan Crossover 4-Way"
            contentDescription = "Saklar Crossover 4-Way"
            isChecked = prefs.xoEnabled
            setOnCheckedChangeListener { _, checked ->
                prefs.xoEnabled = checked
                previewMgr.invalidatePreview()
                Toast.makeText(this@AudioEditorActivity, if (checked) "Crossover 4-Way AKTIF" else "Crossover 4-Way MATI", Toast.LENGTH_SHORT).show()
            }
        }
        layout.addView(master)
        ensureXoAudible = {
            if (!prefs.xoEnabled) {
                prefs.xoEnabled = true
                master.isChecked = true
            }
        }
        val resetXo = android.widget.Button(this).apply {
            text = "Segarkan Crossover 0%"
            contentDescription = "Segarkan Crossover, semua volume kembali 0 persen"
            setOnClickListener {
                prefs.resetXoVolumesToZero()
                for (seek in volumeSeeks) seek.progress = 0
                refreshRanges()
                ensureXoAudible()
                previewMgr.invalidatePreview()
                Toast.makeText(this@AudioEditorActivity, "Crossover kembali 0 persen", Toast.LENGTH_SHORT).show()
            }
        }
        layout.addView(resetXo)

        for (way in 0..3) {
            val name = CrossoverConfig.WAY_NAMES[way]
            val heading = label(name, 16f)
            headingLabels.add(heading)
            layout.addView(heading)
            val volumeLbl = label("")
            volumeLabels.add(volumeLbl)
            layout.addView(volumeLbl)
            val volumeSeek = android.widget.SeekBar(this).apply {
                // Volume persen dari nol: 0 datar di ujung kiri, 100 penuh, mentok 200.
                max = 200
                progress = prefs.getXoVolumePercent(way)
                keyProgressIncrement = 10
                setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(sb: android.widget.SeekBar?, progress: Int, fromUser: Boolean) {
                        if (fromUser) {
                            prefs.setXoVolumePercent(way, progress)
                            refreshRanges()
                            ensureXoAudible()
                    previewMgr.invalidatePreview()
                        }
                    }
                    override fun onStartTrackingTouch(sb: android.widget.SeekBar?) {}
                    override fun onStopTrackingTouch(sb: android.widget.SeekBar?) {}
                })
            }
            volumeSeeks.add(volumeSeek)
            layout.addView(volumeSeek)
            val waySwitch = android.widget.Switch(this).apply {
                // Semantik lurus: saklar NYALA = pita terdengar.
                // Simpanan lama berbentuk "bisu", jadi dibalik di sini.
                isChecked = !prefs.getXoMute(way)
                setOnCheckedChangeListener { _, checked ->
                    prefs.setXoMute(way, !checked)
                    ensureXoAudible()
                    previewMgr.invalidatePreview()
                    if ((0..3).all { prefs.getXoMute(it) }) {
                        Toast.makeText(this@AudioEditorActivity, "Semua pita mati", Toast.LENGTH_LONG).show()
                    }
                }
            }
            waySwitches.add(waySwitch)
            layout.addView(waySwitch)
            when (way) {
                0 -> cutoffSlider("Frekuensi Subwoofer", "sub_top", 120, 20, 120)
                1 -> {
                    cutoffSlider("Frekuensi Bass bawah", "bass_low", 80, 20, 300)
                    cutoffSlider("Frekuensi Bass atas", "bass_top", 250, 100, 1000)
                }
                2 -> {
                    cutoffSlider("Frekuensi Menengah bawah", "mid_low", 300, 150, 950)
                    val (lbl, seek) = cutoffSlider("Frekuensi Menengah atas", "mid_top", 950, 300, 950)
                    midTopLabel = lbl
                    midTopSeek = seek
                }
                3 -> cutoffSlider("Frekuensi Tinggi", "treble_low", 1000, 1000, 8000)
            }
        }

        refreshRanges = {
            val cfg = CrossoverConfig.load(prefs)
            val midTopPercent = ((cfg.midTop - 300) * 100.0 / 650).toInt().coerceIn(0, 100)
            midTopSeek?.progress = midTopPercent
            midTopLabel?.text = "Frekuensi Menengah atas $midTopPercent%, ${cfg.midTop} Hz"
            midTopSeek?.contentDescription = "Frekuensi Menengah atas $midTopPercent persen, ${cfg.midTop} Hz"
            for (way in 0..3) {
                val name = CrossoverConfig.WAY_NAMES[way]
                val range = rangeOf(way)
                val percent = prefs.getXoVolumePercent(way)
                headingLabels[way].text = "$name $range"
                headingLabels[way].contentDescription = "$name $range"
                volumeLabels[way].text = "Volume $name $range: $percent%"
                volumeSeeks[way].contentDescription =
                    "Volume $name $range, $percent persen"
                waySwitches[way].text = "$name $range"
                waySwitches[way].contentDescription = "$name $range, saklar"
            }
        }
        refreshRanges()

        AlertDialog.Builder(this)
            .setTitle("Crossover 4-Way")
            .setView(scroll)
            .setPositiveButton("Selesai", null)
            .show()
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
                // Nama hasil gabung mengikuti judul berkas pertama —
                // BUKAN "GABUNG_<cap waktu>" seperti dulu (angka
                // panjang belasan digit yang tidak diinginkan).
                val firstTitle = uris.firstOrNull()?.let { displayTitleOf(it) }
                val mergeName = if (firstTitle != null) "Gabungan ${AudioSystemHelper.sanitizeFileBase(firstTitle)}.mp3" else "Gabungan Audio.mp3"
                val outFile = AudioSystemHelper.uniqueFile(outDir, mergeName)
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
                    } else {
                        val logs = try { session.allLogsAsString } catch (t: Throwable) { null }
                        val trace = try { session.failStackTrace } catch (t: Throwable) { null }
                        ExportErrorHelper.show(this@AudioEditorActivity, "Gabung Audio Gagal", ExportErrorHelper.fromFfmpeg(logs, trace, "Gabung audio"))
                    }
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) { notif.hideEdit(); ExportErrorHelper.show(this@AudioEditorActivity, "Gabung Audio Gagal", ExportErrorHelper.fromThrowable(e, "Gabung audio")) }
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

    // ===== MENU EKSPOR (perintah Lutfi 2026-12-06) =====
    // Pilihan format TIDAK lagi berupa halaman/tab di editor. Saat
    // tombol "Proses & Simpan Audio" diketuk, menu Ekspor ini muncul
    // berisi dalam satu tempat: Format + Kedalaman Bit + Bitrate +
    // Laju Sampel (aturan dan tangga persis AudioFormatConfig lewat
    // AudioUiSetupHelper.applyFormatRules — isinya tidak diubah,
    // hanya tempatnya; sejak 2026-12-10 baris isian yang tidak
    // berlaku untuk format terpilih hilang sepenuhnya dari menu,
    // mis. Kedalaman Bit untuk MP3), penggeser Mutu, kotak Hapus
    // Metadata, kolom
    // nama hasil pola "<Judul> Mastering <rincian format>.<ext>"
    // (berubah langsung mengikuti pilihan format; berhenti berubah
    // begitu pengguna mengetik nama sendiri), dan tombol SIMPAN.
    // Batal menutup menu tanpa mengekspor apa pun. Pilihan yang
    // dipakai menyimpan disimpan ke Prefs dan menjadi bawaan menu
    // berikutnya; pratinjau tidak membaca pilihan format sama sekali
    // (ia me-render grafik filter bersama pada 192k seperti
    // sebelumnya), jadi hilangnya halaman Format tidak mengubah
    // bunyi pratinjau sedikit pun.

    private fun exportExt(fmt: String): String =
        when (fmt) { "wav24" -> "wav"; "mp3vbr" -> "mp3"; "flac12" -> "flac"; else -> fmt }

    private fun showExportDialog() {
        val prefs = Prefs(this)
        val view = layoutInflater.inflate(R.layout.dialog_audio_export, null)
        val spFormat = view.findViewById<android.widget.Spinner>(R.id.spinnerExportFormat)
        val spDepth = view.findViewById<android.widget.Spinner>(R.id.spinnerExportBitDepth)
        val spBitrate = view.findViewById<android.widget.Spinner>(R.id.spinnerExportBitrate)
        val spRate = view.findViewById<android.widget.Spinner>(R.id.spinnerExportSampleRate)
        val seekQuality = view.findViewById<android.widget.SeekBar>(R.id.seekExportQuality)
        val tvQuality = view.findViewById<android.widget.TextView>(R.id.tvExportQualityLabel)
        val cbMeta = view.findViewById<android.widget.CheckBox>(R.id.cbExportRemoveMeta)
        val etName = view.findViewById<android.widget.EditText>(R.id.etExportName)
        // Wadah baris Kedalaman Bit & Bitrate ikut diserahkan:
        // applyFormatRules meng-GONE-kan baris yang tidak berlaku
        // untuk format terpilih (2026-12-10, permintaan Lutfi —
        // untuk MP3 baris Kedalaman Bit hilang sepenuhnya, bukan
        // tampil berisi "Tidak berlaku").
        val rowDepth = view.findViewById<android.view.View>(R.id.rowExportBitDepth)
        val rowBitrate = view.findViewById<android.view.View>(R.id.rowExportBitrate)
        val spinnerSet = AudioUiSetupHelper.FormatSpinnerSet(spDepth, spBitrate, spRate, rowDepth, rowBitrate)

        // Keadaan kolom nama: nama bawaan mengikuti pola dan terus
        // disegarkan selama pengguna BELUM mengetik nama sendiri.
        var nameEditedByUser = false
        var settingName = false

        fun fmtId(): String {
            val idx = spFormat.selectedItemPosition
            return com.pla.manajer.data.audio.AudioFormatConfig.FORMAT_IDS[idx.coerceIn(0, com.pla.manajer.data.audio.AudioFormatConfig.FORMAT_IDS.size - 1)]
        }
        fun refreshNameDefault() {
            if (nameEditedByUser) return
            val fmt = fmtId()
            val detail = AudioSystemHelper.masteringDetail(
                fmt,
                spDepth.selectedItem?.toString(),
                spBitrate.selectedItem?.toString(),
                spRate.selectedItem?.toString(),
                sourceSampleRate
            )
            val name = AudioSystemHelper.masteringFileName(inputFile.nameWithoutExtension, exportExt(fmt), detail)
            if (etName.text.toString() != name) {
                settingName = true
                etName.setText(name)
                etName.setSelection(name.length)
                settingName = false
            }
        }

        // --- Isi awal dari pilihan terakhir yang tersimpan ---
        spFormat.adapter = android.widget.ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, com.pla.manajer.data.audio.AudioFormatConfig.FORMAT_LABELS)
        val savedFmtIdx = com.pla.manajer.data.audio.AudioFormatConfig.FORMAT_IDS.indexOf(prefs.exportFormatId)
        spFormat.setSelection(if (savedFmtIdx >= 0) savedFmtIdx else 0)
        AudioUiSetupHelper.applyFormatRules(this, spinnerSet, fmtId())
        // Pulihkan pilihan terakhir di dalam format itu bila labelnya
        // masih ada di tangga format ini; kalau tidak, bawaan aturan
        // format yang berlaku (sama seperti halaman lama).
        AudioUiSetupHelper.selectSpinnerLabel(spDepth, prefs.exportBitDepth)
        AudioUiSetupHelper.selectSpinnerLabel(spBitrate, prefs.exportBitrate)
        AudioUiSetupHelper.selectSpinnerLabel(spRate, prefs.exportSampleRate)
        seekQuality.progress = prefs.exportQuality
        tvQuality.text = "Mutu Keluaran: ${seekQuality.progress}%"
        cbMeta.isChecked = prefs.exportRemoveMeta

        // --- Kabel interaksi ---
        etName.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) { if (!settingName) nameEditedByUser = true }
        })
        val subListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: android.widget.AdapterView<*>?, v: View?, pos: Int, id: Long) { refreshNameDefault() }
            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) {}
        }
        spDepth.onItemSelectedListener = subListener
        spBitrate.onItemSelectedListener = subListener
        spRate.onItemSelectedListener = subListener
        // Penjaga: spinner Format juga memanggil pendengarnya sekali
        // saat menu pertama kali ditata (pilihan awal) — itu BUKAN
        // penggantian format dan tidak boleh menimpa pilihan terakhir
        // yang baru dipulihkan di atas. Aturan format hanya diterapkan
        // ulang bila formatnya SUNGGUHAN berubah.
        var appliedFmtId = fmtId()
        spFormat.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: android.widget.AdapterView<*>?, v: View?, pos: Int, id: Long) {
                val f = fmtId()
                if (f != appliedFmtId) {
                    appliedFmtId = f
                    // Format diganti: terapkan tangga format barunya
                    // (kedalaman/bitrate/laju kembali ke bawaan format
                    // itu — perilaku yang sama dengan halaman lama).
                    AudioUiSetupHelper.applyFormatRules(this@AudioEditorActivity, spinnerSet, f)
                }
                refreshNameDefault()
            }
            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) {}
        }
        seekQuality.setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: android.widget.SeekBar?, p: Int, fromUser: Boolean) { tvQuality.text = "Mutu Keluaran: $p%" }
            override fun onStartTrackingTouch(sb: android.widget.SeekBar?) {}
            override fun onStopTrackingTouch(sb: android.widget.SeekBar?) {}
        })
        refreshNameDefault()

        AlertDialog.Builder(this)
            .setTitle("Ekspor Audio")
            .setView(view)
            .setPositiveButton("Simpan") { _, _ ->
                val fmt = fmtId()
                val depthLabel = spDepth.selectedItem?.toString()
                val bitrateLabel = spBitrate.selectedItem?.toString()
                val rateLabel = spRate.selectedItem?.toString()
                val quality = seekQuality.progress
                val removeMeta = cbMeta.isChecked
                val typedName = etName.text?.toString()?.trim().orEmpty()
                // Pilihan ini menjadi bawaan menu Ekspor berikutnya
                // dan bawaan jalur lain (mutu Nada Dering).
                prefs.exportFormatId = fmt
                prefs.exportBitDepth = depthLabel.orEmpty()
                prefs.exportBitrate = bitrateLabel.orEmpty()
                prefs.exportSampleRate = rateLabel ?: com.pla.manajer.data.audio.AudioFormatConfig.SOURCE_RATE_LABEL
                prefs.exportQuality = quality
                prefs.exportRemoveMeta = removeMeta
                runExport(fmt, depthLabel, bitrateLabel, rateLabel, quality, removeMeta, typedName, nameEditedByUser)
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    /** Judul berkas pertama dari URI pemilih (untuk nama hasil Gabung). */
    private fun displayTitleOf(uri: android.net.Uri): String? {
        return try {
            contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0)?.substringBeforeLast('.')?.takeIf { it.isNotBlank() } else null
            }
        } catch (e: Exception) { null }
    }

    private fun makeRingtone() {
        previewMgr.release()
        val dir = android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_RINGTONES).apply { mkdirs() }
        // Nada dering adalah hasil olahan mastering yang sama dengan
        // ekspor utama (semua efek aktif): namanya mengikuti pola baru
        // yang sama — judul + "Mastering" + rincian format tetapnya
        // (MP3 192 kbps) — dan nama uniknya memakai akhiran angka
        // pendek, BUKAN cap waktu (dulu nama kedua dan seterusnya
        // disisipi System.currentTimeMillis() belasan digit).
        val ringDetail = AudioSystemHelper.masteringDetail(
            "mp3", null, "192k",
            com.pla.manajer.data.audio.AudioFormatConfig.SOURCE_RATE_LABEL, sourceSampleRate
        )
        val ringName = AudioSystemHelper.masteringFileName(inputFile.nameWithoutExtension, "mp3", ringDetail)
        val outFile = AudioSystemHelper.uniqueFile(dir, ringName)
        Toast.makeText(this, "Membuat nada dering...", Toast.LENGTH_LONG).show()
        AudioProcessHelper.renderAudio(
            context = this, inputFile = inputFile, outputFile = outFile,
            simpleFilters = getFilters(), hasMb = needMultiband(), mbIntensity = b.seekMbIntensity.progress, xoConfig = crossoverConfig(),
            isTrim = b.cbTabTrim.isChecked, startTime = startTime, endTime = endTime,
            format = "mp3", bitDepth = "16-bit", qualityPercent = Prefs(this).exportQuality.coerceIn(10, 100),
            bitrate = "192k", sampleRate = "44100", removeMeta = false,
            reverb = reverbSpec(), sourceSampleRate = sourceSampleRate, vinylCrackle = vinylOn(),
            onSuccess = { file ->
                runOnUiThread {
                    android.media.MediaScannerConnection.scanFile(this, arrayOf(file.absolutePath), arrayOf("audio/mpeg")) { _, uri ->
                        runOnUiThread {
                            CompletionSound.play(this)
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
            onError = { failure -> runOnUiThread { ExportErrorHelper.show(this, "Nada Dering Gagal", failure) } }
        )
    }

    /**
     * Jalankan ekspor dengan pilihan dari MENU EKSPOR (dulu bernama
     * processAudio dan membaca spinner di halaman Format; halaman itu
     * kini tidak ada — semua nilai datang sebagai parameter dari
     * menu, jadi jalur simpan tidak menyentuh spinner halaman mana
     * pun dan kelas NPE ekspor lama hilang oleh konstruksi).
     */
    private fun runExport(fmt: String, depthLabel: String?, bitrateLabel: String?, rateLabel: String?, quality: Int, removeMeta: Boolean, typedName: String, nameEditedByUser: Boolean) {
        try {
            previewMgr.release()
        } catch (_: Throwable) {}
        val ext = exportExt(fmt)
        // Nama hasil mengikuti pola Lutfi (2026-12-06): judul +
        // "Mastering" + rincian format terpilih, mis. "A Mastering 16
        // bit 44100 khz.wav" — tanpa tanda kurung, tanpa angka panjang
        // (nama unik memakai akhiran angka pendek " (1)", " (2)").
        // Bila pengguna mengetik nama sendiri di kolom nama menu
        // Ekspor, nama ketikannya yang dipakai (ekstensi disesuaikan
        // format).
        val detail = AudioSystemHelper.masteringDetail(fmt, depthLabel, bitrateLabel, rateLabel, sourceSampleRate)
        val outFile = if (nameEditedByUser && typedName.isNotEmpty())
            AudioSystemHelper.getOutputFileForName(typedName, ext)
        else
            AudioSystemHelper.getMasteringOutputFile(inputFile.nameWithoutExtension, ext, detail)

        b.btnProcess.isEnabled = false; b.tvProgress.text = "Sedang memproses... Mohon tunggu."

        try {
            AudioProcessHelper.renderAudio(
            context = this, inputFile = inputFile, outputFile = outFile,
            simpleFilters = getFilters(), hasMb = needMultiband(), mbIntensity = b.seekMbIntensity.progress, xoConfig = crossoverConfig(),
            isTrim = b.cbTabTrim.isChecked, startTime = startTime, endTime = endTime,
            // Nilai dari menu dijaga null dengan bawaan yang masuk
            // akal (bit depth bawaan UI 24-bit; bitrate 192k = bawaan
            // renderAudio; laju sampel mengikuti berkas sumber).
            format = fmt, bitDepth = depthLabel ?: "24-bit", qualityPercent = quality.coerceIn(10, 100),
            bitrate = bitrateLabel ?: "192k",
            // Entri "Ikuti Sumber" pada pilihan Laju Sampel
            // diterjemahkan di sini menjadi laju berkas sumber;
            // renderAudio lalu melewati -ar sama sekali karena laju
            // terpilih == laju sumber (tanpa resample diam-diam).
            sampleRate = (rateLabel ?: sourceSampleRate.toString())
                .let { if (it == com.pla.manajer.data.audio.AudioFormatConfig.SOURCE_RATE_LABEL) sourceSampleRate.toString() else it },
            removeMeta = removeMeta,
            reverb = reverbSpec(), sourceSampleRate = sourceSampleRate, vinylCrackle = vinylOn(),
            onSuccess = { file -> runOnUiThread { b.btnProcess.isEnabled = true; notif.hideEdit(); AudioSystemHelper.registerToMediaStore(this, file, ext); b.tvProgress.text = "Berhasil disimpan di:\nPlaProjects/Edit_Audio/${file.name}"; Toast.makeText(this, "Audio berhasil diproses!", Toast.LENGTH_LONG).show(); CompletionSound.play(this) } },
            onError = { failure -> runOnUiThread { b.btnProcess.isEnabled = true; notif.hideEdit(); b.tvProgress.text = failure.userMessage; ExportErrorHelper.show(this, "Ekspor Audio Gagal", failure) } }
            )
        } catch (t: Throwable) {
            // Ekspor tidak boleh menutup aplikasi: kegagalan apa pun —
            // termasuk Error dari pustaka native — menjadi pesan error
            // Bahasa Indonesia (bukan e.message mentah berbahasa Inggris).
            b.btnProcess.isEnabled = true
            notif.hideEdit()
            val failure = ExportErrorHelper.fromThrowable(t, "Ekspor audio")
            b.tvProgress.text = failure.userMessage
            ExportErrorHelper.show(this, "Ekspor Audio Gagal", failure)
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        // Pelepasan pratinjau (batalkan sesi FFmpeg + lepas MediaPlayer
        // + hapus berkas pratinjau) kini dikerjakan benang latar
        // SESUDAH halaman tertutup, bukan sinkron di utas utama saat
        // halaman sedang ditutup — pekerjaan native itu ikut menahan
        // transisi keluar editor (keluhan Lutfi 2026-12-10: keluar
        // dari edit audio memuat beberapa detik). Perilaku akhirnya
        // sama: pratinjau berhenti dan berkas sementaranya terhapus;
        // nama berkas pratinjau unik per pembangunan (cap waktu), jadi
        // penghapusan di latar tidak bisa menyentuh pratinjau sesi
        // editor berikutnya. Penjaga isInitialized juga menutup celah
        // lama: onCreate bisa selesai lebih awal (jaga FFmpeg / tanpa
        // berkas) sebelum previewMgr sempat dibuat, dan onDestroy
        // lama akan runtuh memanggilnya.
        if (::previewMgr.isInitialized) {
            val mgr = previewMgr
            Thread { try { mgr.release() } catch (_: Throwable) {} }.start()
        }
        notif.hideEdit()
    }
}