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
    // Urutan sesuai TabItem di XML; tab ke-14 (3D/Spatial) memakai Fragment.
    private val tabPages: List<View> by lazy {
        listOf(
            b.pageTrim, b.pageFormat, b.pageSpeed, b.pageEqMaster, b.pageStereo,
            b.pageLoudness, b.pageDinamika, b.pageResample, b.pageStereoPro,
            b.pageVokalPro, b.pageEfekSpesial, b.pageEchoReverb, b.pageFadeNoise
        )
    }

    private var sourceSampleRate = 44100
    // Keadaan kolom Simpan Sebagai: nama bawaan mengikuti pola baru
    // (judul + Mastering + rincian format) dan terus disegarkan selama
    // pengguna BELUM mengetik nama sendiri di kolom itu.
    private var saveNameEditedByUser = false
    private var settingSaveName = false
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

        // Setup UI Cerdas (Spinner Format Otomatis)
        detectSampleRate()
        AudioUiSetupHelper.setupSmartSpinners(this, b) { previewMgr.invalidatePreview() }

        // Kolom Simpan Sebagai: nama bawaan pola baru, disegarkan
        // setiap pilihan format/kedalaman/bitrate/laju berubah, dan
        // berhenti disegarkan begitu pengguna mengetik nama sendiri.
        b.etSaveName.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) { if (!settingSaveName) saveNameEditedByUser = true }
        })
        val nameListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: View?, pos: Int, id: Long) { refreshSaveNameDefault() }
            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) {}
        }
        b.spinnerBitDepth.onItemSelectedListener = nameListener
        b.spinnerBitrate.onItemSelectedListener = nameListener
        b.spinnerSampleRate.onItemSelectedListener = nameListener
        refreshSaveNameDefault()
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
        b.btnProcess.setOnClickListener { processAudio() }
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
            // Halaman Format ditampilkan: pastikan daftar Kedalaman
            // Bit, Bitrate, dan Laju Sampel yang terlihat BENAR-BENAR
            // sesuai format yang terpilih saat ini (mis. WAV = 8/16/
            // 24/32 bit + float dan laju sampai 192000), bukan daftar
            // format sebelumnya — jaring pemulihan bila callback
            // spinner Format tidak terpicu di perangkat pengguna.
            AudioUiSetupHelper.refreshFormatRules(this, b)
            // Nama bawaan di kolom Simpan Sebagai ikut disegarkan dari
            // pilihan format yang berlaku saat ini.
            refreshSaveNameDefault()
        }
        if (position == 2) {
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
                // Spinner Laju Sampel bawaan mengikuti laju berkas
                // sumber (bila format mengizinkan) agar ekspor tidak
                // me-resample tanpa perlu — pratinjau tidak pernah
                // me-resample, dan hasil simpan harus sama mutunya.
                withContext(Dispatchers.Main) {
                    AudioUiSetupHelper.selectSourceSampleRate(b, sourceSampleRate)
                    // Laju sumber kini pasti: segarkan nama bawaan agar
                    // angka laju pada pola "Ikuti Sumber" adalah laju
                    // sebenarnya dari berkas ini, bukan bawaan 44100.
                    refreshSaveNameDefault()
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
     * Dialog Crossover 4-Way: saklar utama + per way (gain ±15 dB,
     * saklar bisu, titik potong dalam rentang way-nya). Semua pilihan
     * langsung tersimpan di Prefs dan pratinjau dinyatakan tidak berlaku
     * agar putaran berikutnya memakai setelan baru — jalur yang sama
     * dipakai ekspor/simpan, jadi hasil simpan = yang didengar.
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

        fun cutoffSlider(title: String, key: String, def: Int, minHz: Int, maxHz: Int) {
            val current = prefs.getXoCutoff(key, def)
            val lbl = label("$title: $current Hz")
            layout.addView(lbl)
            layout.addView(android.widget.SeekBar(this).apply {
                max = maxHz - minHz
                progress = current - minHz
                contentDescription = "$title, $current hertz"
                setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(sb: android.widget.SeekBar?, progress: Int, fromUser: Boolean) {
                        if (fromUser) {
                            val hz = minHz + progress
                            prefs.setXoCutoff(key, hz)
                            lbl.text = "$title: $hz Hz"
                            contentDescription = "$title, $hz hertz"
                            previewMgr.invalidatePreview()
                        }
                    }
                    override fun onStartTrackingTouch(sb: android.widget.SeekBar?) {}
                    override fun onStopTrackingTouch(sb: android.widget.SeekBar?) {}
                })
            })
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
        layout.addView(label("Selama aktif, crossover menggantikan grafik multiband. Nonaktif = suara persis seperti sebelumnya.", 12f))

        val ranges = listOf(
            "20 Hz – 150 Hz", "60 Hz – 250 Hz", "300 Hz – 3 kHz", "4 kHz – 16 kHz"
        )
        for (way in 0..3) {
            val name = CrossoverConfig.WAY_NAMES[way]
            layout.addView(label("$name (${ranges[way]})", 16f))
            val gainLbl = label("Gain $name: ${prefs.getXoGain(way)} dB")
            layout.addView(gainLbl)
            layout.addView(android.widget.SeekBar(this).apply {
                max = 30
                progress = prefs.getXoGain(way) + 15
                contentDescription = "Gain $name, ${prefs.getXoGain(way)} desibel"
                setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(sb: android.widget.SeekBar?, progress: Int, fromUser: Boolean) {
                        if (fromUser) {
                            val db = progress - 15
                            prefs.setXoGain(way, db)
                            gainLbl.text = "Gain $name: $db dB"
                            contentDescription = "Gain $name, $db desibel"
                            previewMgr.invalidatePreview()
                        }
                    }
                    override fun onStartTrackingTouch(sb: android.widget.SeekBar?) {}
                    override fun onStopTrackingTouch(sb: android.widget.SeekBar?) {}
                })
            })
            layout.addView(android.widget.Switch(this).apply {
                text = "Bisu $name"
                contentDescription = "Saklar bisu $name"
                isChecked = prefs.getXoMute(way)
                setOnCheckedChangeListener { _, checked ->
                    prefs.setXoMute(way, checked)
                    previewMgr.invalidatePreview()
                }
            })
            when (way) {
                0 -> cutoffSlider("Titik potong atas Way 1 Subwoofer", "sub_top", 150, 20, 150)
                1 -> {
                    cutoffSlider("Titik potong bawah Way 2 Bass", "bass_low", 60, 60, 150)
                    cutoffSlider("Titik potong atas Way 2 Bass", "bass_top", 250, 150, 250)
                }
                2 -> {
                    cutoffSlider("Titik potong bawah Way 3 Menengah", "mid_low", 300, 300, 1000)
                    cutoffSlider("Titik potong atas Way 3 Menengah", "mid_top", 3000, 1000, 3000)
                }
                3 -> cutoffSlider("Titik potong bawah Way 4 Tinggi", "treble_low", 4000, 4000, 8000)
            }
        }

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

    // ===== Nama hasil simpan: pola baru Lutfi (2026-12-06) =====
    // "<Judul> Mastering <rincian format>.<ext>" — tanpa tanda kurung,
    // tanpa angka panjang. Rincian mengikuti pilihan format pengguna:
    // WAV/FLAC/AIFF memakai kedalaman bit + laju; MP3/AAC/M4A/Opus
    // memakai bitrate (+ laju bila dipilih eksplisit).

    private fun currentFormatId(): String {
        val idx = b.spinnerFormat.selectedItemPosition
        return com.pla.manajer.data.audio.AudioFormatConfig.FORMAT_IDS[idx.coerceIn(0, com.pla.manajer.data.audio.AudioFormatConfig.FORMAT_IDS.size - 1)]
    }

    private fun currentExt(fmt: String): String =
        when (fmt) { "wav24" -> "wav"; "mp3vbr" -> "mp3"; "flac12" -> "flac"; else -> fmt }

    private fun currentNameDetail(fmt: String): String = AudioSystemHelper.masteringDetail(
        fmt,
        b.spinnerBitDepth.selectedItem?.toString(),
        b.spinnerBitrate.selectedItem?.toString(),
        b.spinnerSampleRate.selectedItem?.toString(),
        sourceSampleRate
    )

    private fun generatedSaveFileName(): String {
        val fmt = currentFormatId()
        return AudioSystemHelper.masteringFileName(inputFile.nameWithoutExtension, currentExt(fmt), currentNameDetail(fmt))
    }

    /** Segarkan isi kolom Simpan Sebagai dengan nama bawaan pola baru —
     *  kecuali pengguna sudah mengetik nama sendiri di kolom itu. */
    private fun refreshSaveNameDefault() {
        if (saveNameEditedByUser) return
        val name = generatedSaveFileName()
        if (b.etSaveName.text.toString() != name) {
            settingSaveName = true
            b.etSaveName.setText(name)
            b.etSaveName.setSelection(name.length)
            settingSaveName = false
        }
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
            format = "mp3", bitDepth = "16-bit", qualityPercent = b.seekQuality.progress.coerceIn(10, 100),
            bitrate = "192k", sampleRate = "44100", removeMeta = false,
            reverb = reverbSpec(), sourceSampleRate = sourceSampleRate, vinylCrackle = vinylOn(),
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
            onError = { failure -> runOnUiThread { ExportErrorHelper.show(this, "Nada Dering Gagal", failure) } }
        )
    }

    private fun processAudio() {
        try {
            previewMgr.release()
        } catch (_: Throwable) {}
        // Jalur simpan membaca ketiga spinner pilihan format: pastikan
        // isinya sinkron dengan format terpilih sebelum dibaca (bila
        // belum sinkron, aturan format diterapkan sekarang; pilihan
        // pengguna di dalam format yang sama tidak ditimpa).
        AudioUiSetupHelper.refreshFormatRules(this, b)
        val fmt = currentFormatId()
        val ext = currentExt(fmt)
        // Nama hasil mengikuti pola baru Lutfi (2026-12-06): judul +
        // "Mastering" + rincian format terpilih, mis. "A Mastering 16
        // bit 44100 khz.wav" — tanpa tanda kurung, tanpa angka panjang
        // (sumber angka panjang lama: cap waktu yang disisipkan
        // getMasteringOutputFile bila nama sudah dipakai; kini nama
        // unik memakai akhiran angka pendek " (1)", " (2)").
        // Bila pengguna mengetik nama sendiri di kolom Simpan Sebagai,
        // nama ketikannya yang dipakai (ekstensi disesuaikan format).
        val typedName = b.etSaveName.text?.toString()?.trim().orEmpty()
        val outFile = if (saveNameEditedByUser && typedName.isNotEmpty())
            AudioSystemHelper.getOutputFileForName(typedName, ext)
        else
            AudioSystemHelper.getMasteringOutputFile(inputFile.nameWithoutExtension, ext, currentNameDetail(fmt))

        b.btnProcess.isEnabled = false; b.tvProgress.text = "Sedang memproses... Mohon tunggu."

        try {
            AudioProcessHelper.renderAudio(
            context = this, inputFile = inputFile, outputFile = outFile,
            simpleFilters = getFilters(), hasMb = needMultiband(), mbIntensity = b.seekMbIntensity.progress, xoConfig = crossoverConfig(),
            isTrim = b.cbTabTrim.isChecked, startTime = startTime, endTime = endTime,
            // Pembacaan spinner dijaga null dengan bawaan yang masuk
            // akal (bit depth bawaan UI 24-bit; bitrate 192k = bawaan
            // renderAudio; laju sampel mengikuti berkas sumber) — pola
            // .selectedItem.toString() tanpa penjagaan di baris inilah
            // yang membunuh ekspor dengan NullPointerException.
            format = fmt, bitDepth = b.spinnerBitDepth.selectedItem?.toString() ?: "24-bit", qualityPercent = b.seekQuality.progress.coerceIn(10, 100),
            bitrate = b.spinnerBitrate.selectedItem?.toString() ?: "192k",
            // Entri "Ikuti Sumber" pada spinner Laju Sampel
            // diterjemahkan di sini menjadi laju berkas sumber;
            // renderAudio lalu melewati -ar sama sekali karena laju
            // terpilih == laju sumber (tanpa resample diam-diam).
            sampleRate = (b.spinnerSampleRate.selectedItem?.toString() ?: sourceSampleRate.toString())
                .let { if (it == com.pla.manajer.data.audio.AudioFormatConfig.SOURCE_RATE_LABEL) sourceSampleRate.toString() else it },
            removeMeta = b.cbRemoveMetadata.isChecked,
            reverb = reverbSpec(), sourceSampleRate = sourceSampleRate, vinylCrackle = vinylOn(),
            onSuccess = { file -> runOnUiThread { b.btnProcess.isEnabled = true; notif.hideEdit(); AudioSystemHelper.registerToMediaStore(this, file, ext); b.tvProgress.text = "Berhasil disimpan di:\nPlaProjects/Edit_Audio/${file.name}"; Toast.makeText(this, "Audio berhasil diproses!", Toast.LENGTH_LONG).show() } },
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

    override fun onDestroy() { super.onDestroy(); previewMgr.release(); notif.hideEdit() }
}