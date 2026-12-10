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
     * Kumpulan tiga spinner pilihan format di MENU EKSPOR editor
     * audio (Kedalaman Bit, Bitrate, Laju Sampel). Sejak 2026-12-06
     * pilihan format TIDAK lagi tinggal di halaman/tab editor —
     * halaman Format dihapus atas perintah Lutfi — melainkan di menu
     * Ekspor yang muncul saat tombol Simpan diketuk. Menu itu dibuat
     * baru setiap kali dibuka, jadi aturan format selalu diterapkan
     * segar di sana dan tidak ada lagi keadaan tidak sinkron warisan
     * halaman (dulu daftar kedalaman/laju bisa tertinggal dari format
     * terpilih karena pengisiannya bergantung pada satu callback
     * spinner di halaman yang berstatus GONE).
     */
    class FormatSpinnerSet(
        val bitDepth: android.widget.Spinner,
        val bitrate: android.widget.Spinner,
        val sampleRate: android.widget.Spinner,
        /** Wadah sebaris (label + spinner) Kedalaman Bit dan Bitrate
         *  di layout menu Ekspor: yang diatur tampil/hilang adalah
         *  WADAHNYA, supaya labelnya ikut hilang dan TalkBack tidak
         *  mampir sama sekali ke isian yang tidak berlaku. */
        val bitDepthRow: android.view.View? = null,
        val bitrateRow: android.view.View? = null
    )

    /**
     * Terapkan daftar pilihan satu format ke spinner Kedalaman Bit,
     * Bitrate, dan Laju Sampel: pasang adapter + pilih bawaan yang
     * aman. Dipakai menu Ekspor saat dibuka (format bawaan = pilihan
     * terakhir yang tersimpan) dan setiap format diganti pengguna di
     * menu itu.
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
     *
     * PERILAKU BARIS (2026-12-10, permintaan Lutfi): isian yang
     * tidak berlaku untuk format terpilih kini HILANG SEPENUHNYA —
     * wadah barisnya (label + spinner) berstatus GONE, jadi tidak
     * tampak dan tidak disinggahi TalkBack sama sekali. Sebelumnya
     * barisnya tetap tampil berisi satu entri penjelasan ("Tidak
     * berlaku (format terkompresi)"), dan Lutfi menolaknya: untuk
     * MP3 baris Kedalaman Bit mestinya tidak ada, karena MP3 itu
     * urusan bitrate. Adapter spinner yang tersembunyi tetap diisi
     * label pembawa lama itu supaya nilai yang dibaca jalur simpan
     * persis sama seperti sebelumnya (jalur itu memang mengabaikan
     * kedalaman untuk format terkompresi dan bitrate untuk format
     * lepas) — yang berubah hanya tampilannya, bukan mesinnya.
     */
    fun applyFormatRules(activity: AppCompatActivity, spinners: FormatSpinnerSet, fmtId: String) {
        fun spinnerAdapter(items: Array<String>) =
            ArrayAdapter(activity, android.R.layout.simple_spinner_dropdown_item, items)

        // --- Kedalaman Bit: hanya format lepas/lossless ---
        val depths = AudioFormatConfig.BIT_DEPTHS[fmtId]
        if (depths != null) {
            spinners.bitDepthRow?.visibility = android.view.View.VISIBLE
            spinners.bitDepth.adapter = spinnerAdapter(depths)
            val defDepth = depths.indexOf(AudioFormatConfig.DEFAULT_BIT_DEPTH[fmtId] ?: "24-bit")
            spinners.bitDepth.setSelection(if (defDepth >= 0) defDepth else 0)
            spinners.bitDepth.contentDescription = "Kedalaman bit"
        } else {
            spinners.bitDepthRow?.visibility = android.view.View.GONE
            spinners.bitDepth.adapter = spinnerAdapter(arrayOf(AudioFormatConfig.DEPTH_NA_LABEL))
            spinners.bitDepth.contentDescription =
                "Kedalaman bit tidak berlaku untuk format terkompresi. Pilihan ini aktif untuk format WAV, FLAC, dan AIFF."
        }

        // --- Bitrate: hanya format terkompresi ber-bitrate tetap ---
        val bitrates = AudioFormatConfig.BITRATES[fmtId]
        if (bitrates != null) {
            spinners.bitrateRow?.visibility = android.view.View.VISIBLE
            spinners.bitrate.adapter = spinnerAdapter(bitrates)
            // Pilihan bawaan HARUS bermutu tinggi (penegasan pengguna:
            // hasil simpan tidak boleh lebih buruk dari pratinjau).
            // Bitrate: dulu setSelection(0) = pilihan TERENDAH (MP3
            // bawaan 64k!) — itulah penggerus mutu utama hasil simpan,
            // karena pratinjau selalu 192k. Kini bawaan 192k (sama
            // dengan pratinjau) bila tersedia, kalau tidak tertinggi.
            val defBitrate = bitrates.indexOf("192k")
            spinners.bitrate.setSelection(if (defBitrate >= 0) defBitrate else bitrates.lastIndex)
            spinners.bitrate.contentDescription = "Bitrate"
        } else {
            spinners.bitrateRow?.visibility = android.view.View.GONE
            val naLabel = if (fmtId == "mp3vbr") AudioFormatConfig.BITRATE_NA_VBR_LABEL
                else AudioFormatConfig.BITRATE_NA_LOSSLESS_LABEL
            spinners.bitrate.adapter = spinnerAdapter(arrayOf(naLabel))
            spinners.bitrate.contentDescription =
                if (fmtId == "mp3vbr") "Bitrate tidak berlaku untuk MP3 VBR; mutunya diatur penggeser Mutu."
                else "Bitrate tidak berlaku untuk format tanpa kompresi; mutunya ditentukan kedalaman bit dan laju sampel."
        }

        // --- Laju Sampel ---
        // Daftarnya dari AudioFormatConfig.sampleRateOptions: entri
        // pertama "Ikuti Sumber" dan itulah bawaannya — ekspor tidak
        // me-resample berkas tanpa diminta (dulu bawaan 44100
        // menurunkan berkas 48000 Hz diam-diam saat disimpan) —
        // kecuali Opus yang jujur hanya "48000" (keluarannya memang
        // selalu 48000, "Ikuti Sumber" akan menipu).
        spinners.sampleRate.adapter = spinnerAdapter(AudioFormatConfig.sampleRateOptions(fmtId))
        spinners.sampleRate.setSelection(0)
        spinners.sampleRate.contentDescription = "Laju sampel. Bawaan mengikuti laju berkas sumber, tanpa mengubah laju."
    }

    /** Pilih entri berlabel [label] pada spinner bila label itu ada
     *  di adapter-nya saat ini; kembalikan true bila berhasil. Dipakai
     *  menu Ekspor untuk memulihkan pilihan terakhir yang tersimpan
     *  sesudah aturan format diterapkan. */
    fun selectSpinnerLabel(spinner: android.widget.Spinner, label: String?): Boolean {
        if (label.isNullOrEmpty()) return false
        val adapter = spinner.adapter ?: return false
        for (i in 0 until adapter.count) {
            if (adapter.getItem(i)?.toString() == label) {
                spinner.setSelection(i)
                return true
            }
        }
        return false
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
        // Spinner Format/Kedalaman/Bitrate/Laju TIDAK lagi disiapkan
        // di sini: sejak 2026-12-06 keempatnya tinggal di MENU EKSPOR
        // (halaman Format editor dihapus atas perintah Lutfi) dan
        // disiapkan segar setiap menu itu dibuka oleh
        // AudioEditorActivity.showExportDialog lewat applyFormatRules.
        // Dengan itu kelas NPE ekspor lama (spinner halaman GONE yang
        // adapter-nya tidak pernah terpasang sehingga selectedItem
        // null) hilang oleh konstruksi: jalur simpan tidak lagi
        // membaca spinner halaman mana pun.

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
            b.cbTabTrim, b.cbTabSpeed, b.cbTabEq, b.cbTabStereo,
            b.cbTabLoudness, b.cbTabDinamika, b.cbTabResample, b.cbTabStereoPro,
            b.cbTabVokal, b.cbTabEfekSpesial, b.cbTabEchoReverb, b.cbTabFade,
            b.cbRemoveWatermark, b.cbNormalizeLufs, b.cbNormalizePeak,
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
        // Label Mutu Keluaran TIDAK lagi diperbarui di sini: penggeser
        // Mutu pindah ke menu Ekspor dan labelnya diperbarui di sana.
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
               b.seekReverbRoom, b.seekReverbDamping, b.seekFadeIn, b.seekFadeOut, b.seekAutoTune,
               b.seekCompThreshold, b.seekCompRatio, b.seekCompAttack, b.seekCompRelease)
        seekBars.forEach { it.setOnSeekBarChangeListener(listener) }
        refreshValueLabels(b)
        
        val eqBars = listOf(b.eq31, b.eq44, b.eq60, b.eq80, b.eq150, b.eq250, b.eq360, b.eq460, 
                            b.eq700, b.eq900, b.eq1500, b.eq2500, b.eq4000, b.eq6000, b.eq8000, b.eq12000)
        eqBars.forEach { it.setOnSeekBarChangeListener(listener) }
        
        val allCbs = listOf(
            b.cbTabTrim, b.cbTabSpeed, b.cbTabEq, b.cbTabStereo,
            b.cbTabLoudness, b.cbTabDinamika, b.cbTabResample, b.cbTabStereoPro,
            b.cbTabVokal, b.cbTabEfekSpesial, b.cbTabEchoReverb, b.cbTabFade,
            b.cbRemoveWatermark, b.cbNormalizeLufs, b.cbNormalizePeak,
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