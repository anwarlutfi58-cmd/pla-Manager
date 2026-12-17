package com.pla.manajer.ui

import android.content.Intent
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.widget.Button
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.pla.manajer.service.GlobalEqualizerService
import com.pla.manajer.util.PlaAudioFx
import com.pla.manajer.util.PlaMediaPlayer
import com.pla.manajer.util.Prefs

class GlobalEqualizerActivity : AppCompatActivity() {

    private val freqs = intArrayOf(
        20, 25, 31, 39, 49, 61, 76, 95, 119, 149, 186, 232, 290, 362, 453, 566,
        707, 883, 1100, 1380, 1720, 2150, 2690, 3360, 4200, 5250, 6560, 8200, 10250, 12810, 16010, 20000
    )

    private var statusView: TextView? = null
    private var eqServiceEnsured = false

    /** Pastikan layanan equalizer global benar-benar berjalan. */
    private fun ensureEqService() {
        if (eqServiceEnsured) return
        try {
            val intent = Intent(this, GlobalEqualizerService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(intent) else startService(intent)
            eqServiceEnsured = true
        } catch (_: Throwable) {
        }
    }

    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        PlaAudioFx.init(this)
        val prefs = Prefs(this)

        val scroll = android.widget.ScrollView(this)
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(32, 32, 32, 32)
            setBackgroundColor(Color.parseColor("#121212"))
        }
        scroll.addView(layout)

        val title = TextView(this).apply {
            text = "Equalizer 32 Band (Global)"
            textSize = 22f
            setTextColor(Color.parseColor("#00BFA5"))
            setPadding(0, 0, 0, 8)
        }
        layout.addView(title)

        val info = TextView(this).apply {
            text = "Bila dinyalakan, equalizer ini menempel ke suara seluruh HP: sesi campuran global dan setiap aplikasi yang mulai memutar (misalnya YouTube atau Spotify) ditempeli setelan yang sama lewat layanan yang berjalan di latar depan. Catatan jujur: sebagian merek/tipe HP membatasi efek antar-aplikasi untuk aplikasi pihak ketiga, jadi hasilnya di HP ini baru terbukti saat Anda mencobanya. Mematikan efek di sini tidak menghilangkan tombol Equalizer di Beranda; tampilnya tombol itu diatur dari Pengaturan."
            textSize = 12f
            setTextColor(Color.GRAY)
            setPadding(0, 0, 0, 8)
        }
        layout.addView(info)

        val status = TextView(this).apply {
            textSize = 13f
            setTextColor(Color.parseColor("#80CBC4"))
            setPadding(0, 0, 0, 16)
        }
        statusView = status
        layout.addView(status)

        // ===== SAKLAR EFEK ON/OFF (hanya efek; tombol Beranda diatur Pengaturan) =====
        val masterSwitch = Switch(this).apply {
            text = "Aktifkan Equalizer"
            contentDescription = "Saklar efek equalizer global"
            setTextColor(Color.WHITE)
            textSize = 16f
            isChecked = prefs.eqEnabled
            setOnCheckedChangeListener { _, checked ->
                prefs.eqEnabled = checked
                PlaAudioFx.applyAll()
                if (checked) {
                    try {
                        val intent = Intent(this@GlobalEqualizerActivity, GlobalEqualizerService::class.java)
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(intent) else startService(intent)
                        Toast.makeText(this@GlobalEqualizerActivity, "Equalizer global AKTIF untuk semua aplikasi", Toast.LENGTH_SHORT).show()
                    } catch (t: Throwable) {
                        Toast.makeText(this@GlobalEqualizerActivity, "Layanan equalizer gagal dimulai: ${t.message}", Toast.LENGTH_LONG).show()
                    }
                } else {
                    stopService(Intent(this@GlobalEqualizerActivity, GlobalEqualizerService::class.java))
                    Toast.makeText(this@GlobalEqualizerActivity, "Equalizer MATI.", Toast.LENGTH_SHORT).show()
                }
                refreshStatus()
            }
        }
        // Daftar pengembali tampilan kontrol ke normal, diisi saat
        // kontrol Bass Boost/Crossover/32 pita dibuat di bawah;
        // tombol Segarkan menjalankannya supaya layar ikut normal.
        val resetUiActions = mutableListOf<() -> Unit>()

        // Tombol Segarkan di sebelah saklar on/off. Rancangan awal
        // (2026-12-11) hanya memasang ulang efek dengan setelan yang
        // sama, sehingga band tidak pernah kembali normal — laporan
        // Lutfi 2026-12-16. Sekarang Segarkan = kembalikan SEMUA ke
        // normal (32 pita 0 dB, Bass Boost 0, Crossover 4-Way semua
        // kelompok menyala volume 0 persen benar-benar nol), lalu terapkan
        // ke sesi audio aktif. Saklar utama tidak diubah keadaannya.
        val refreshButton = Button(this).apply {
            text = "Segarkan"
            contentDescription = "Segarkan equalizer, kembalikan semua band ke normal"
            setOnClickListener {
                prefs.resetEqualizerToNormal(freqs)
                resetUiActions.forEach { it() }
                if (!prefs.eqEnabled) {
                    // Setelan tetap dinormalkan; jujur bahwa efeknya
                    // sedang mati dan tidak dinyalakan diam-diam.
                    refreshStatus()
                    Toast.makeText(
                        this@GlobalEqualizerActivity,
                        "Equalizer dikembalikan ke normal. Efeknya sedang mati; nyalakan saklarnya bila ingin mendengarnya.",
                        Toast.LENGTH_LONG
                    ).show()
                    return@setOnClickListener
                }
                // Pastikan layanan berjalan (mendaftarkan penerima sesi
                // aplikasi lain + menempel sesi global), lalu pasang
                // ulang efek di semua sesi yang dikenal dengan setelan
                // normal yang baru.
                try {
                    val intent = Intent(this@GlobalEqualizerActivity, GlobalEqualizerService::class.java)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(intent) else startService(intent)
                } catch (_: Throwable) {
                }
                val count = com.pla.manajer.util.GlobalFxEngine.refreshAttachedSessions()
                // Pemutar internal: bila sesi global tidak menempel,
                // tempeli sesi pemutarnya sendiri (satu lagu satu rantai
                // dijaga PlaAudioFx).
                if (PlaMediaPlayer.audioSessionId > 0) {
                    PlaAudioFx.attach(PlaMediaPlayer.audioSessionId)
                }
                PlaAudioFx.applyAll()
                refreshStatus()
                Toast.makeText(
                    this@GlobalEqualizerActivity,
                    if (count >= 0) "Equalizer dikembalikan ke normal, menempel di $count sesi."
                    else "Equalizer dikembalikan ke normal.",
                    Toast.LENGTH_LONG
                ).show()
            }
        }
        val switchRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            addView(masterSwitch, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(refreshButton)
        }
        layout.addView(switchRow)

        // ===== BASS BOOST =====
        val bassLabel = TextView(this).apply {
            text = "Bass Boost: ${prefs.bassBoost / 10}%"
            setTextColor(Color.WHITE)
            setPadding(0, 24, 0, 0)
        }
        val bassSeek = SeekBar(this).apply {
            max = 1000
            progress = prefs.bassBoost
            contentDescription = "Penggeser Bass Boost, ${prefs.bassBoost / 10} persen"
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                    if (fromUser) {
                        prefs.bassBoost = progress
                        bassLabel.text = "Bass Boost: ${progress / 10}%"
                        contentDescription = "Penggeser Bass Boost, ${progress / 10} persen"
                        PlaAudioFx.applyAll()
                    }
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        }
        layout.addView(bassLabel)
        layout.addView(bassSeek)
        resetUiActions.add {
            bassSeek.progress = 0
            bassLabel.text = "Bass Boost: 0%"
            bassSeek.contentDescription = "Penggeser Bass Boost, 0 persen"
        }

        // ===== CROSSOVER 4-WAY (langsung) — permintaan Lutfi
        // 2026-12-11, diarahkan lagi 2026-12-17: tiap kelompok punya
        // VOLUME sendiri-sendiri dan rentang frekuensinya tertulis.
        // Subwoofer selalu mulai 20 Hz, batas atas bawaan 120 Hz dan
        // bisa digeser 20–150 Hz. Susunan bawaan: Bass 80–250
        // (tumpukan 80–120 dengan Subwoofer disengaja), Menengah
        // 300–950, Tinggi mulai 1000 Hz dan batas bawahnya
        // bisa digeser 1000–8000 Hz; Menengah menyesuaikan supaya
        // tidak tumpang tindih. Volume kelompok
        // adalah geseran di atas penggeser pita anggotanya; saklar
        // kelompok mati meredam pita anggotanya sedalam alat izinkan
        // (-24 dB). Terpisah dari crossover editor audio.
        // Menggeser kendali crossover HARUS terdengar (laporan Bos
        // 2026-12-17: digeser tidak berubah sama sekali). Sebabnya:
        // bila saklar induk mati, penggeser hanya menyimpan Prefs
        // dan applyAll justru melepas semua sesi; bila saklar
        // menyala tetapi layanan belum jalan (mis. sesudah update),
        // tidak ada sesi yang ditempeli. Sekarang menyentuh
        // crossover menyalakan efeknya, memastikan layanan jalan
        // dan mesin menempel, baru menerapkan setelan.
        val ensureCrossoverAudible: () -> Unit = {
            if (!prefs.eqEnabled) {
                // Memicu pendengar saklar: menyimpan keadaan,
                // memulai layanan, dan mengumumkan ke pengguna.
                masterSwitch.isChecked = true
            } else {
                ensureEqService()
            }
            if (PlaMediaPlayer.audioSessionId > 0) {
                PlaAudioFx.attach(PlaMediaPlayer.audioSessionId)
            }
            PlaAudioFx.applyAll()
            refreshStatus()
        }
        // Penggeser frekuensi crossover terbaca PERSEN dan Hz
        // (penjelasan Bos 2026-12-17): dinaikkan satu strip harus
        // jelas sedang mengatur frekuensi berapa dan suaranya
        // benar-benar berubah. Satuan penggeser adalah persen
        // perjalanan; satu strip TalkBack = 10 persen.
        fun hzToPercent(hz: Int, minHz: Int, maxHz: Int): Int =
            ((hz - minHz) * 100.0 / (maxHz - minHz)).toInt().coerceIn(0, 100)
        fun percentToHz(percent: Int, minHz: Int, maxHz: Int): Int =
            minHz + kotlin.math.round(percent.coerceIn(0, 100) * (maxHz - minHz) / 100.0).toInt()
        val xoHeader = TextView(this).apply {
            text = "─── Crossover 4-Way ───"
            setTextColor(Color.parseColor("#00BFA5"))
            setPadding(0, 32, 0, 8)
        }
        layout.addView(xoHeader)
        val xoNames = arrayOf("Subwoofer", "Bass", "Menengah", "Tinggi")
        val xoSwitches = mutableListOf<Switch>()
        val xoVolumeLabels = mutableListOf<TextView>()
        val xoVolumeSeeks = mutableListOf<SeekBar>()
        var xoSubTopLabel: TextView? = null
        var xoSubTopSeek: SeekBar? = null
        var xoTrebleLowLabel: TextView? = null
        var xoTrebleLowSeek: SeekBar? = null
        var xoMidLowLabel: TextView? = null
        var xoMidLowSeek: SeekBar? = null
        var xoBassLowLabel: TextView? = null
        var xoBassLowSeek: SeekBar? = null
        var xoBassTopLabel: TextView? = null
        var xoBassTopSeek: SeekBar? = null
        var refreshXoLabels: () -> Unit = {}
        for (g in xoNames.indices) {
            val name = xoNames[g]
            val xoSwitch = Switch(this).apply {
                setTextColor(Color.WHITE)
                textSize = 16f
                isChecked = prefs.getEqXoOn(g)
                setOnCheckedChangeListener { _, checked ->
                    prefs.setEqXoOn(g, checked)
                    ensureCrossoverAudible()
                }
            }
            xoSwitches.add(xoSwitch)
            layout.addView(xoSwitch)
            val volumeLabel = TextView(this).apply {
                setTextColor(Color.WHITE)
                setPadding(0, 8, 0, 0)
            }
            xoVolumeLabels.add(volumeLabel)
            layout.addView(volumeLabel)
            val volumeSeek = SeekBar(this).apply {
                // Volume persen dari nol: 0 datar di ujung kiri, 100 penuh, mentok 200.
                max = 200
                progress = prefs.getEqXoVolumePercent(g)
                keyProgressIncrement = 10
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                        if (fromUser) {
                            prefs.setEqXoVolumePercent(g, progress)
                            refreshXoLabels()
                            ensureCrossoverAudible()
                        }
                    }
                    override fun onStartTrackingTouch(sb: SeekBar?) {}
                    override fun onStopTrackingTouch(sb: SeekBar?) {}
                })
            }
            xoVolumeSeeks.add(volumeSeek)
            layout.addView(volumeSeek)
            if (g == 0) {
                val cutoffLabel = TextView(this).apply {
                    setTextColor(Color.WHITE)
                    setPadding(0, 8, 0, 0)
                }
                xoSubTopLabel = cutoffLabel
                layout.addView(cutoffLabel)
                val cutoffSeek = SeekBar(this).apply {
                    // 0 persen = 20 Hz, 10 persen = 30 Hz, mentok
                    // 100 persen = 120 Hz.
                    max = 100
                    progress = hzToPercent(prefs.getEqXoSubTop(), 20, 120)
                    keyProgressIncrement = 10
                    setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                        override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                            if (fromUser) {
                                prefs.setEqXoSubTop(percentToHz(progress, 20, 120))
                                refreshXoLabels()
                                ensureCrossoverAudible()
                            }
                        }
                        override fun onStartTrackingTouch(sb: SeekBar?) {}
                        override fun onStopTrackingTouch(sb: SeekBar?) {}
                    })
                }
                xoSubTopSeek = cutoffSeek
                layout.addView(cutoffSeek)
            }
            if (g == 1) {
                val bassLowLabel = TextView(this).apply {
                    setTextColor(Color.WHITE)
                    setPadding(0, 8, 0, 0)
                }
                xoBassLowLabel = bassLowLabel
                layout.addView(bassLowLabel)
                val bassLowSeek = SeekBar(this).apply {
                    max = 100
                    progress = hzToPercent(prefs.getEqXoBassLow(), 20, 300)
                    keyProgressIncrement = 10
                    setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                        override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                            if (fromUser) {
                                prefs.setEqXoBassLow(percentToHz(progress, 20, 300))
                                refreshXoLabels()
                                ensureCrossoverAudible()
                            }
                        }
                        override fun onStartTrackingTouch(sb: SeekBar?) {}
                        override fun onStopTrackingTouch(sb: SeekBar?) {}
                    })
                }
                xoBassLowSeek = bassLowSeek
                layout.addView(bassLowSeek)
                val bassTopLabel = TextView(this).apply {
                    setTextColor(Color.WHITE)
                    setPadding(0, 8, 0, 0)
                }
                xoBassTopLabel = bassTopLabel
                layout.addView(bassTopLabel)
                val bassTopSeek = SeekBar(this).apply {
                    max = 100
                    progress = hzToPercent(prefs.getEqXoBassTop(), 100, 1000)
                    keyProgressIncrement = 10
                    setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                        override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                            if (fromUser) {
                                prefs.setEqXoBassTop(percentToHz(progress, 100, 1000))
                                refreshXoLabels()
                                ensureCrossoverAudible()
                            }
                        }
                        override fun onStartTrackingTouch(sb: SeekBar?) {}
                        override fun onStopTrackingTouch(sb: SeekBar?) {}
                    })
                }
                xoBassTopSeek = bassTopSeek
                layout.addView(bassTopSeek)
            }
            if (g == 2) {
                val cutoffLabel = TextView(this).apply {
                    setTextColor(Color.WHITE)
                    setPadding(0, 8, 0, 0)
                }
                xoMidLowLabel = cutoffLabel
                layout.addView(cutoffLabel)
                val cutoffSeek = SeekBar(this).apply {
                    max = 100
                    progress = hzToPercent(prefs.getEqXoMidLow(), 150, 950)
                    keyProgressIncrement = 10
                    setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                        override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                            if (fromUser) {
                                prefs.setEqXoMidLow(percentToHz(progress, 150, 950))
                                refreshXoLabels()
                                ensureCrossoverAudible()
                            }
                        }
                        override fun onStartTrackingTouch(sb: SeekBar?) {}
                        override fun onStopTrackingTouch(sb: SeekBar?) {}
                    })
                }
                xoMidLowSeek = cutoffSeek
                layout.addView(cutoffSeek)
            }
            if (g == 3) {
                val cutoffLabel = TextView(this).apply {
                    setTextColor(Color.WHITE)
                    setPadding(0, 8, 0, 0)
                }
                xoTrebleLowLabel = cutoffLabel
                layout.addView(cutoffLabel)
                val cutoffSeek = SeekBar(this).apply {
                    max = 100
                    progress = hzToPercent(prefs.getEqXoTrebleLow(), 1000, 8000)
                    keyProgressIncrement = 10
                    setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                        override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                            if (fromUser) {
                                prefs.setEqXoTrebleLow(percentToHz(progress, 1000, 8000))
                                refreshXoLabels()
                                ensureCrossoverAudible()
                            }
                        }
                        override fun onStartTrackingTouch(sb: SeekBar?) {}
                        override fun onStopTrackingTouch(sb: SeekBar?) {}
                    })
                }
                xoTrebleLowSeek = cutoffSeek
                layout.addView(cutoffSeek)
            }
        }
        refreshXoLabels = {
            val subTop = prefs.getEqXoSubTop()
            val trebleLow = prefs.getEqXoTrebleLow()
            val midLow = prefs.getEqXoMidLow()
            val bassLow = prefs.getEqXoBassLow()
            val bassTop = prefs.getEqXoBassTop()
            for (g in xoNames.indices) {
                val name = xoNames[g]
                val range = com.pla.manajer.util.GlobalFxEngine
                    .xoGroupRangeLabel(g, subTop, trebleLow, midLow, bassLow, bassTop)
                val percent = prefs.getEqXoVolumePercent(g)
                xoSwitches[g].text = "$name $range"
                xoSwitches[g].contentDescription = "$name $range, saklar"
                xoVolumeLabels[g].text = "Volume $name $range: $percent%"
                xoVolumeSeeks[g].contentDescription =
                    "Volume $name $range, $percent persen"
            }
            xoSubTopLabel?.text = "Frekuensi Subwoofer ${hzToPercent(subTop, 20, 120)}%, $subTop Hz"
            xoSubTopSeek?.contentDescription = "Frekuensi Subwoofer ${hzToPercent(subTop, 20, 120)} persen, $subTop Hz"
            xoBassLowLabel?.text = "Frekuensi Bass bawah ${hzToPercent(bassLow, 20, 300)}%, $bassLow Hz"
            xoBassLowSeek?.contentDescription = "Frekuensi Bass bawah ${hzToPercent(bassLow, 20, 300)} persen, $bassLow Hz"
            xoBassTopLabel?.text = "Frekuensi Bass atas ${hzToPercent(bassTop, 100, 1000)}%, $bassTop Hz"
            xoBassTopSeek?.contentDescription = "Frekuensi Bass atas ${hzToPercent(bassTop, 100, 1000)} persen, $bassTop Hz"
            xoMidLowLabel?.text = "Frekuensi Menengah bawah ${hzToPercent(midLow, 150, 950)}%, $midLow Hz"
            xoMidLowSeek?.contentDescription = "Frekuensi Menengah bawah ${hzToPercent(midLow, 150, 950)} persen, $midLow Hz"
            xoTrebleLowLabel?.text = "Frekuensi Tinggi ${hzToPercent(trebleLow, 1000, 8000)}%, $trebleLow Hz"
            xoTrebleLowSeek?.contentDescription = "Frekuensi Tinggi ${hzToPercent(trebleLow, 1000, 8000)} persen, $trebleLow Hz"
        }
        refreshXoLabels()
        resetUiActions.add {
            for (g in xoNames.indices) {
                xoSwitches[g].isChecked = true
                xoVolumeSeeks[g].progress = 0
            }
            xoSubTopSeek?.progress = 100
            xoBassLowSeek?.progress = 21
            xoBassTopSeek?.progress = 17
            xoMidLowSeek?.progress = 19
            xoTrebleLowSeek?.progress = 0
            refreshXoLabels()
        }

        val divider = TextView(this).apply {
            text = "─── 32 Band Frekuensi ───"
            setTextColor(Color.parseColor("#00BFA5"))
            setPadding(0, 32, 0, 8)
        }
        layout.addView(divider)

        // ===== 32 SLIDER FREKUENSI =====
        for (i in freqs.indices) {
            val freqText = if (freqs[i] >= 1000) "${freqs[i] / 1000} kHz" else "${freqs[i]} Hz"
            val saved = prefs.getEqLevel(freqs[i])

            val label = TextView(this).apply {
                text = "$freqText : $saved dB"
                setTextColor(Color.WHITE)
                setPadding(0, 16, 0, 0)
            }

            val seekBar = SeekBar(this).apply {
                max = 30
                progress = saved + 15
                contentDescription = "Pita $freqText, $saved desibel"
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                        if (fromUser) {
                            val db = progress - 15
                            label.text = "$freqText : $db dB"
                            contentDescription = "Pita $freqText, $db desibel"
                            prefs.setEqLevel(freqs[i], db)
                            PlaAudioFx.applyAll()
                        }
                    }
                    override fun onStartTrackingTouch(sb: SeekBar?) {}
                    override fun onStopTrackingTouch(sb: SeekBar?) {}
                })
            }
            layout.addView(label)
            layout.addView(seekBar)
            resetUiActions.add {
                seekBar.progress = 15
                label.text = "$freqText : 0 dB"
                seekBar.contentDescription = "Pita $freqText, 0 desibel"
            }
        }

        setContentView(scroll)
    }

    override fun onResume() {
        super.onResume()
        // Saklar menyala tetapi layanan mati (sesudah update/HP
        // mulai ulang) berarti tidak ada sesi ditempeli dan semua
        // penggeser diam — hidupkan layanannya lagi di sini.
        if (Prefs(this).eqEnabled) ensureEqService()
        if (PlaMediaPlayer.audioSessionId > 0) {
            PlaAudioFx.attach(PlaMediaPlayer.audioSessionId)
        }
        refreshStatus()
    }

    /** Status keadaan equalizer global — juga dibacakan TalkBack. */
    private fun refreshStatus() {
        val engine = com.pla.manajer.util.GlobalFxEngine
        val prefsOn = try { Prefs(this).eqEnabled } catch (_: Throwable) { false }
        val pkgs = engine.attachedPackages()
        val text = buildString {
            append("Status: ")
            append(if (prefsOn) "equalizer global MENYALA" else "equalizer global MATI")
            append(". Mesin: ")
            append(engine.engineLabel())
            append(". Sesi campuran global: ")
            append(if (engine.globalMixAttached()) "menempel" else "belum menempel")
            append(". Sesi aplikasi lain yang ditempeli: ")
            append(engine.externalSessionCount())
            if (pkgs.isNotEmpty()) {
                append(" (")
                append(pkgs.joinToString(", "))
                append(")")
            }
            append(".")
        }
        statusView?.text = text
        statusView?.contentDescription = text
    }
}