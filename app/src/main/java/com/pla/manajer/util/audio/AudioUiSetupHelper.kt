package com.pla.manajer.util.audio

import android.widget.ArrayAdapter
import androidx.appcompat.app.AppCompatActivity
import com.pla.manajer.data.audio.AudioFormatConfig
import com.pla.manajer.databinding.ActivityAudioEditorBinding

object AudioUiSetupHelper {

    /**
     * Laju sampel berkas sumber yang terakhir diketahui (diisi
     * AudioEditorActivity sesudah pemeriksaan berkas selesai). Dipakai
     * sebagai pilihan bawaan spinner Laju Sampel agar ekspor TIDAK
     * me-resample berkas tanpa perlu — dulu bawaannya selalu 44100
     * sehingga berkas 48000 Hz diam-diam diturunkan lajunya saat
     * disimpan, sementara pratinjau tidak pernah me-resample.
     */
    var knownSourceSampleRate: Int = 44100

    /**
     * Format terakhir yang aturannya benar-benar sudah diterapkan ke
     * ketiga spinner oleh applyFormatRules. Dipakai refreshFormatRules
     * untuk mendeteksi keadaan tidak sinkron (spinner Format sudah
     * berpindah tetapi callback-nya tidak terpicu) tanpa menimpa
     * pilihan kedalaman/bitrate/laju yang sudah diatur pengguna di
     * dalam format yang sama.
     */
    private var appliedFormatId: String? = null

    /**
     * Terapkan daftar pilihan satu format ke spinner Kedalaman Bit,
     * Bitrate, dan Laju Sampel: pasang adapter + pilih bawaan yang
     * aman. Dipakai saat penyiapan awal (format bawaan) dan setiap
     * format diganti pengguna.
     *
     * SEBAB PILIHAN DULU TIDAK LENGKAP (terbukti dari kode lama):
     * - Spinner Kedalaman Bit TIDAK PERNAH diatur fungsi ini — isinya
     *   daftar tetap ("16-bit","24-bit","32-bit") untuk semua format:
     *   tidak ada 8-bit, tidak ada float, dan untuk FLAC pilihan
     *   "24-bit" pun menipu (renderAudio memetakan selain "16-bit"
     *   ke s32 — untungnya encoder FLAC memang menulis maks 24 bit).
     * - Tangga bitrate disaring dari hanya empat calon (64/128/192/
     *   320k), jadi batas format sendiri pun tidak tercapai (AAC
     *   maks 256k tidak pernah tampil; Opus min 32k tidak tampil).
     * Kini ketiga spinner diisi dari AudioFormatConfig per format.
     * Pilihan yang tidak berlaku untuk format terpilih TIDAK dihapus
     * diam-diam: spinner-nya berisi satu entri penjelasan yang
     * terbaca TalkBack (mis. "Tidak berlaku (format terkompresi)").
     */
    private fun applyFormatRules(activity: AppCompatActivity, b: ActivityAudioEditorBinding, fmtId: String) {
        fun spinnerAdapter(items: Array<String>) =
            ArrayAdapter(activity, android.R.layout.simple_spinner_dropdown_item, items)

        // --- Kedalaman Bit ---
        val depths = AudioFormatConfig.BIT_DEPTHS[fmtId]
        if (depths != null) {
            b.spinnerBitDepth.adapter = spinnerAdapter(depths)
            val defDepth = depths.indexOf(AudioFormatConfig.DEFAULT_BIT_DEPTH[fmtId] ?: "24-bit")
            b.spinnerBitDepth.setSelection(if (defDepth >= 0) defDepth else 0)
            b.spinnerBitDepth.contentDescription = "Kedalaman bit"
        } else {
            b.spinnerBitDepth.adapter = spinnerAdapter(arrayOf(AudioFormatConfig.DEPTH_NA_LABEL))
            b.spinnerBitDepth.contentDescription =
                "Kedalaman bit tidak berlaku untuk format terkompresi. Pilihan ini aktif untuk format WAV, FLAC, dan AIFF."
        }

        // --- Bitrate ---
        val bitrates = AudioFormatConfig.BITRATES[fmtId]
        if (bitrates != null) {
            b.spinnerBitrate.adapter = spinnerAdapter(bitrates)
            // Pilihan bawaan HARUS bermutu tinggi (penegasan pengguna:
            // hasil simpan tidak boleh lebih buruk dari pratinjau).
            // Bitrate: dulu setSelection(0) = pilihan TERENDAH (MP3
            // bawaan 64k!) — itulah penggerus mutu utama hasil simpan,
            // karena pratinjau selalu 192k. Kini bawaan 192k (sama
            // dengan pratinjau) bila tersedia, kalau tidak tertinggi.
            val defBitrate = bitrates.indexOf("192k")
            b.spinnerBitrate.setSelection(if (defBitrate >= 0) defBitrate else bitrates.lastIndex)
            b.spinnerBitrate.contentDescription = "Bitrate"
        } else {
            val naLabel = if (fmtId == "mp3vbr") AudioFormatConfig.BITRATE_NA_VBR_LABEL
                else AudioFormatConfig.BITRATE_NA_LOSSLESS_LABEL
            b.spinnerBitrate.adapter = spinnerAdapter(arrayOf(naLabel))
            b.spinnerBitrate.contentDescription =
                if (fmtId == "mp3vbr") "Bitrate tidak berlaku untuk MP3 VBR; mutunya diatur penggeser Mutu."
                else "Bitrate tidak berlaku untuk format tanpa kompresi; mutunya ditentukan kedalaman bit dan laju sampel."
        }

        // --- Laju Sampel ---
        // Entri pertama selalu "Ikuti Sumber" dan itulah bawaannya:
        // ekspor tidak me-resample berkas tanpa diminta (dulu bawaan
        // 44100 menurunkan berkas 48000 Hz diam-diam saat disimpan).
        val rates = AudioFormatConfig.SAMPLE_RATES[fmtId] ?: arrayOf("44100", "48000")
        b.spinnerSampleRate.adapter = spinnerAdapter(arrayOf(AudioFormatConfig.SOURCE_RATE_LABEL) + rates)
        b.spinnerSampleRate.setSelection(0)
        b.spinnerSampleRate.contentDescription = "Laju sampel. Bawaan mengikuti laju berkas sumber, tanpa mengubah laju."

        appliedFormatId = fmtId
    }

    /**
     * Sinkronkan ulang ketiga spinner (Kedalaman Bit, Bitrate, Laju
     * Sampel) dengan format yang SEDANG TERPILIH di spinner Format —
     * tetapi hanya bila aturan yang terpasang belum sesuai format itu.
     *
     * SEBAB DIPERLUKAN (laporan pengguna 2026-12-04): memilih WAV di
     * spinner Format tidak mengubah daftar kedalaman/laju yang tampil.
     * Pengisian daftar selama ini bergantung pada SATU picu saja —
     * onItemSelected spinner Format — tanpa jalan pemulihan bila picu
     * itu tidak terjadi pada pemakaian nyata di perangkat tertentu.
     * Kini halaman Format yang ditampilkan dan jalur simpan sama-sama
     * memanggil fungsi ini lebih dulu: bila format terpilih berbeda
     * dari format yang aturannya terpasang, aturan diterapkan saat itu
     * juga; bila sudah sama, pilihan pengguna di dalam format itu
     * TIDAK ditimpa.
     */
    fun refreshFormatRules(activity: AppCompatActivity, b: ActivityAudioEditorBinding) {
        val pos = b.spinnerFormat.selectedItemPosition
        if (pos < 0) return
        val fmtId = AudioFormatConfig.FORMAT_IDS[pos.coerceIn(0, AudioFormatConfig.FORMAT_IDS.size - 1)]
        if (fmtId != appliedFormatId) applyFormatRules(activity, b, fmtId)
    }

    /**
     * Catat laju sampel berkas sumber. Dipanggil AudioEditorActivity
     * sesudah pemeriksaan berkas selesai (di benang utama). Spinner
     * Laju Sampel TIDAK digeser paksa: entri "Ikuti Sumber" (bawaan)
     * diterjemahkan menjadi angka ini saat ekspor, dan pilihan angka
     * eksplisit pengguna tidak boleh ditimpa pemeriksaan berkas.
     */
    fun selectSourceSampleRate(b: ActivityAudioEditorBinding, sourceSampleRate: Int) {
        knownSourceSampleRate = sourceSampleRate
    }

    fun setupSmartSpinners(activity: AppCompatActivity, b: ActivityAudioEditorBinding, onMasteringRoomChanged: () -> Unit = {}) {
        // Adapter Format
        b.spinnerFormat.adapter = ArrayAdapter(activity, android.R.layout.simple_spinner_dropdown_item, AudioFormatConfig.FORMAT_LABELS)
        b.spinnerFormat.contentDescription = "Format"

        // PERBAIKAN NPE EKSPOR (jejak asli dari HP pengguna): adapter
        // Bitrate & Sample Rate WAJIB terpasang sejak onCreate — TIDAK
        // boleh hanya di dalam callback spinnerFormat seperti sebelumnya.
        // Callback onItemSelected baru berjalan saat spinnerFormat ikut
        // ter-layout, padahal spinnerFormat berada di halaman tab Format
        // yang berstatus GONE selama tab lain yang aktif; akibatnya
        // callback tidak pernah berjalan, kedua spinner itu tidak pernah
        // beradapter, selectedItem-nya null, dan ekspor mati dengan
        // NullPointerException di processAudio SEBELUM FFmpeg sempat
        // jalan — persis pada pemakaian tombol Ekspor yang diketuk tanpa
        // pernah membuka tab Format. Kini aturan format bawaan (indeks 0)
        // diterapkan langsung di sini; callback hanya memperbarui.
        applyFormatRules(activity, b, AudioFormatConfig.FORMAT_IDS[0])

        // Listener Cerdas: Saat Format Berubah
        b.spinnerFormat.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: android.view.View?, pos: Int, id: Long) {
                val fmtId = AudioFormatConfig.FORMAT_IDS[pos.coerceIn(0, AudioFormatConfig.FORMAT_IDS.size - 1)]
                applyFormatRules(activity, b, fmtId)
            }
            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) {}
        }

        // Spinner Lain (Static)
        b.spinnerQuality.adapter = ArrayAdapter(activity, android.R.layout.simple_spinner_dropdown_item, arrayOf("Kualitas Rendah", "Normal", "Tinggi"))
        b.spinnerSaveAs.adapter = ArrayAdapter(activity, android.R.layout.simple_spinner_dropdown_item, arrayOf("Simpan Normal", "Nada Dering", "Alarm", "Notifikasi"))
        // Adapter spinnerBitDepth TIDAK dipasang di sini lagi: isinya
        // kini per format dan dipasang applyFormatRules di atas (dulu
        // daftar tetap 16/24/32-bit untuk semua format — salah satu
        // sebab pilihan kedalaman terasa tidak lengkap).

        // Spinner laju Resample (tab Resample): adapter ini SEBELUMNYA
        // TIDAK PERNAH dipasang di mana pun — tidak ada .adapter= di kode
        // dan tidak ada android:entries di layout — sehingga
        // selectedItem-nya selalu null dan pembangun filter menulis
        // "aresample=null": perintah FFmpeg tidak valid yang menggagalkan
        // pratinjau maupun ekspor setiap tab Resample dinyalakan.
        b.spinnerResampleRate.adapter = ArrayAdapter(activity, android.R.layout.simple_spinner_dropdown_item, AudioFormatConfig.RESAMPLE_RATES)
        b.spinnerResampleRate.setSelection(AudioFormatConfig.RESAMPLE_RATES.indexOf("44100").coerceAtLeast(0))

        // Pilihan ruangan mastering (butir 10b): tersimpan di Prefs.
        b.spinnerMasterRoom.adapter = ArrayAdapter(activity, android.R.layout.simple_spinner_dropdown_item, com.pla.manajer.logic.audio.AudioFilterBuilder.MASTERING_ROOMS)
        b.spinnerMasterRoom.setSelection(com.pla.manajer.util.Prefs(activity).masteringRoom.coerceIn(0, com.pla.manajer.logic.audio.AudioFilterBuilder.MASTERING_ROOMS.size - 1))
        b.spinnerMasterRoom.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: android.view.View?, pos: Int, id: Long) {
                com.pla.manajer.util.Prefs(activity).masteringRoom = pos
                // Ruangan mastering mengubah spec Gema: pratinjau lama
                // WAJIB dinyatakan tidak berlaku. Dulu perubahan ini
                // tidak membatalkan pratinjau, sehingga yang didengar
                // pengguna adalah ruangan LAMA sementara ekspor memakai
                // ruangan BARU — salah satu sebab bunyi simpan berbeda
                // dari pratinjau.
                onMasteringRoomChanged()
            }
            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) {}
        }
    }

    fun resetAllCheckboxes(b: ActivityAudioEditorBinding) {
        val allCbs = listOf(
            b.cbTabTrim, b.cbTabFormat, b.cbTabSpeed, b.cbTabEq, b.cbTabStereo, 
            b.cbTabLoudness, b.cbTabDinamika, b.cbTabResample, b.cbTabStereoPro, 
            b.cbTabVokal, b.cbTabEfekSpesial, b.cbTabEchoReverb, b.cbTabFade,
            b.cbRemoveWatermark, b.cbRemoveMetadata, b.cbNormalizeLufs, b.cbNormalizePeak, 
            b.cbAgc, b.cbCompressor, b.cbMultiband, b.cbSoxResample, b.cbStereoEnhancer, 
            b.cbStereoWidener, b.cbVocalDoubler, b.cbWhisper, b.cbBreathControl, b.cbDeEsser, 
            b.cbChorus, b.cbRobotVoice, b.cbChipmunk, b.cbDeepVoice, b.cbTelephone, b.cbRadio, 
            b.cb8DAudio, b.cbTapeStop, b.cbVinylCrackle, b.cbNoiseReduction, b.cbHighPass, 
            b.cbDeClick, b.cbSilenceRemove, b.cbEchoAktif, b.cbReverbAktif, b.cbGate, b.cbKaraoke, b.cbSwapChannels, b.cbHumRemover,
            b.cbPitchDynamics, b.cbVolumeAktif, b.cbEqAktif, b.cbMasteringAktif, b.cbLimiterAktif, b.cbAutoLimiter,
            b.cbPanAktif, b.cbStereoWidthAktif, b.cbAutoTuneAktif, b.cbFadeAktif
        )
        allCbs.forEach { it.isChecked = false }
    }

    /**
     * Segarkan SEMUA label nilai agar selalu sama dengan posisi
     * penggeser & rumus pembangun filter. SEBELUMNYA label-label ini
     * teks statis bawaan layout yang TIDAK pernah diperbarui kode —
     * pengguna mendengar angka yang tidak berubah walau penggeser
     * digeser (dan beberapa tidak cocok dengan rumusnya, mis. label
     * threshold/ratio kompresor). Kini diperbarui setiap geseran.
     * Rumus di sini WAJIB sama dengan AudioFilterBuilder.
     */
    fun refreshValueLabels(b: ActivityAudioEditorBinding) {
        fun fmt1(v: Double): String =
            if (v == v.toLong().toDouble()) v.toLong().toString()
            else String.format(java.util.Locale.US, "%.1f", v)
        b.tvQualityLabel.text = "Mutu Keluaran: ${b.seekQuality.progress}%"
        b.tvTempoLabel.text = "Kecepatan: " + String.format(java.util.Locale.US, "%.2fx", (b.seekTempo.progress + 50) / 100f)
        val semis = (b.seekPitch.progress - 50) / 10f
        b.tvPitchLabel.text = if (semis == 0f) "Nada: 0 (Tetap)" else "Nada: ${fmt1(semis.toDouble())} semitone"
        b.tvVolumeLabel.text = "Volume: ${b.seekVolume.progress}%"
        b.tvMasterLabel.text = "Mastering: ${b.seekMaster.progress}%"
        b.tvLimiterLabel.text = "Limiter: ${b.seekLimiter.progress}%"
        b.tvPanningLabel.text = "Panning (Kiri/Kanan): ${b.seekPanning.progress - 100}"
        b.tvStereoLabel.text = "Stereo Width (Pelebaran): ${b.seekStereo.progress}%"
        b.tvCompThresholdLabel.text = "Threshold: ${fmt1(b.seekCompThreshold.progress * 0.6 - 60)} dB"
        b.tvCompRatioLabel.text = "Ratio: ${fmt1(1 + b.seekCompRatio.progress * 0.09)}:1"
        b.tvCompAttackLabel.text = "Attack: ${(b.seekCompAttack.progress * 2).coerceIn(1, 200)} ms"
        b.tvCompReleaseLabel.text = "Release: ${(b.seekCompRelease.progress * 10).coerceIn(50, 1000)} ms"
        b.tvMbIntensityLabel.text = "Intensitas: ${b.seekMbIntensity.progress}%"
        b.tvEnhancerIntensityLabel.text = "Intensitas Enhancer: ${b.seekEnhancerIntensity.progress}%"
        b.tvWidenerMidLabel.text = "Mid Level: ${b.seekWidenerMid.progress * 2}%"
        b.tvWidenerSideLabel.text = "Side Level: ${b.seekWidenerSide.progress * 2}%"
        b.tvAutoTuneLabel.text = "Auto-Tune Ringan: ${b.seekAutoTune.progress}%"
        b.tvEchoDelayLabel.text = "Delay (Jeda): ${b.seekEchoDelay.progress} ms"
        b.tvEchoFeedbackLabel.text = "Feedback (Ulangan): ${b.seekEchoFeedback.progress}%"
        b.tvReverbRoomLabel.text = "Ukuran Ruangan: ${b.seekReverbRoom.progress}%"
        b.tvReverbDampingLabel.text = "Kelembutan Gema: ${b.seekReverbDamping.progress}%"
        b.tvFadeInLabel.text = "Fade In: ${b.seekFadeIn.progress} Detik"
        b.tvFadeOutLabel.text = "Fade Out: ${b.seekFadeOut.progress} Detik"
    }

    fun bindSlidersToDirtyPreview(b: ActivityAudioEditorBinding, onDirty: () -> Unit) {
        val listener = object : android.widget.SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: android.widget.SeekBar?, progress: Int, fromUser: Boolean) {
                refreshValueLabels(b); onDirty()
                // Halaman Nada & Kecepatan: kotak pengaktifnya tereset
                // mati setiap editor dibuka, sehingga dulu penggeser
                // bisa digeser dan labelnya berubah tetapi suaranya
                // TIDAK berubah sama sekali — halaman terasa mati dan
                // pengguna tidak tahu sebabnya (tidak ada penjelasan
                // yang terbaca). Kini menggeser penggeser nada/kecepatan
                // dengan tangan otomatis mencentang kotak pengaktifnya
                // dan mengumumkannya lewat TalkBack.
                if (fromUser && (sb === b.seekTempo || sb === b.seekPitch) && !b.cbTabSpeed.isChecked) {
                    b.cbTabSpeed.isChecked = true
                    b.cbTabSpeed.announceForAccessibility("Nada dan Kecepatan aktif")
                }
            }
            override fun onStartTrackingTouch(sb: android.widget.SeekBar?) {}
            override fun onStopTrackingTouch(sb: android.widget.SeekBar?) {}
        }
        // seekComp* DITAMBAHKAN: sebelumnya keempat penggeser kompresor
        // tidak terdaftar di sini sehingga menggesernya bahkan tidak
        // menandai pratinjau kotor.
        val seekBars = listOf(b.seekTempo, b.seekPitch, b.seekVolume, b.seekMaster, b.seekLimiter,
               b.seekPanning, b.seekStereo, b.seekMbIntensity, b.seekEnhancerIntensity,
               b.seekWidenerMid, b.seekWidenerSide, b.seekEchoDelay, b.seekEchoFeedback,
               b.seekReverbRoom, b.seekReverbDamping, b.seekFadeIn, b.seekFadeOut, b.seekAutoTune, b.seekQuality,
               b.seekCompThreshold, b.seekCompRatio, b.seekCompAttack, b.seekCompRelease)
        seekBars.forEach { it.setOnSeekBarChangeListener(listener) }
        refreshValueLabels(b)
        
        val eqBars = listOf(b.eq31, b.eq44, b.eq60, b.eq80, b.eq150, b.eq250, b.eq360, b.eq460, 
                            b.eq700, b.eq900, b.eq1500, b.eq2500, b.eq4000, b.eq6000, b.eq8000, b.eq12000)
        eqBars.forEach { it.setOnSeekBarChangeListener(listener) }
        
        val allCbs = listOf(
            b.cbTabTrim, b.cbTabFormat, b.cbTabSpeed, b.cbTabEq, b.cbTabStereo, 
            b.cbTabLoudness, b.cbTabDinamika, b.cbTabResample, b.cbTabStereoPro, 
            b.cbTabVokal, b.cbTabEfekSpesial, b.cbTabEchoReverb, b.cbTabFade,
            b.cbRemoveWatermark, b.cbRemoveMetadata, b.cbNormalizeLufs, b.cbNormalizePeak, 
            b.cbAgc, b.cbCompressor, b.cbMultiband, b.cbSoxResample, b.cbStereoEnhancer, 
            b.cbStereoWidener, b.cbVocalDoubler, b.cbWhisper, b.cbBreathControl, b.cbDeEsser, 
            b.cbChorus, b.cbRobotVoice, b.cbChipmunk, b.cbDeepVoice, b.cbTelephone, b.cbRadio, 
            b.cb8DAudio, b.cbTapeStop, b.cbVinylCrackle, b.cbNoiseReduction, b.cbHighPass, 
            b.cbDeClick, b.cbSilenceRemove, b.cbEchoAktif, b.cbReverbAktif, b.cbGate, b.cbKaraoke, b.cbSwapChannels, b.cbHumRemover,
            b.cbPitchDynamics, b.cbVolumeAktif, b.cbEqAktif, b.cbMasteringAktif, b.cbLimiterAktif, b.cbAutoLimiter,
            b.cbPanAktif, b.cbStereoWidthAktif, b.cbAutoTuneAktif, b.cbFadeAktif
        )
        allCbs.forEach { it.setOnClickListener { onDirty() } }
    }
}