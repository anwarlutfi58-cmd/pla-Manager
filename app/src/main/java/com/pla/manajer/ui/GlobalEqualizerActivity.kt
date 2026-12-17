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
            contentDescription = "Segarkan, semua kembali nol"
            setOnClickListener {
                prefs.resetEqualizerToNormal(freqs)
                resetUiActions.forEach { it() }
                if (!prefs.eqEnabled) {
                    // Setelan tetap dinormalkan; jujur bahwa efeknya
                    // sedang mati dan tidak dinyalakan diam-diam.
                    refreshStatus()
                    Toast.makeText(
                        this@GlobalEqualizerActivity,
                        "Semua kembali nol. Equalizer sedang mati.",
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
                    if (count >= 0) "Semua kembali nol, menempel di $count sesi."
                    else "Semua kembali nol.",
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

        // ===== CROSSOVER 4-WAY — arahan Bos 2026-12-17: judul
        // cukup "Crossover 4-Way" tanpa keterangan panjang. Empat
        // way terpisah (1W Subwoofer, 2W Bass, 3W Menengah, 4W
        // Tinggi), tiap way tepat dua penggeser: Frekuensi dan
        // Volume, persen dari nol naik sampai mentok. Frekuensi
        // memilih titik Hz dari awal wilayahnya (Subwoofer mulai
        // 20 Hz sampai 120 Hz, pengguna yang mengatur); volume
        // menaikkan suara wilayah way itu sendiri. Kenop kiri
        // mentok 0 persen adalah titik paling rendah way itu
        // (Subwoofer 20 Hz); volume dinaikkan kentara di situ.
        // Segarkan mengembalikan frekuensi DAN volume semuanya
        // 0 persen benar-benar nol.
        // Menggeser crossover harus terdengar: menyentuhnya
        // menyalakan efeknya sendiri bila masih mati dan
        // memastikan layanan jalan serta mesin menempel.
        val ensureCrossoverAudible: () -> Unit = {
            if (!prefs.eqEnabled) {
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
        val xoHeader = TextView(this).apply {
            text = "Crossover 4-Way"
            textSize = 18f
            setTextColor(Color.parseColor("#00BFA5"))
            setPadding(0, 32, 0, 8)
        }
        layout.addView(xoHeader)
        val xoFreqLabels = mutableListOf<TextView>()
        val xoFreqSeeks = mutableListOf<SeekBar>()
        val xoVolumeLabels = mutableListOf<TextView>()
        val xoVolumeSeeks = mutableListOf<SeekBar>()
        var refreshXoLabels: () -> Unit = {}
        for (way in 0..3) {
            val name = com.pla.manajer.util.CrossoverBands.NAMES[way]
            val wayTitle = "${way + 1}W $name"
            val range = com.pla.manajer.util.CrossoverBands.rangeLabel(
                way, com.pla.manajer.util.CrossoverBands.REGION_HIGH_GLOBAL
            )
            val heading = TextView(this).apply {
                text = "$wayTitle $range"
                contentDescription = "$wayTitle $range"
                textSize = 16f
                setTextColor(Color.WHITE)
                setPadding(0, 24, 0, 0)
            }
            layout.addView(heading)
            val freqLabel = TextView(this).apply {
                setTextColor(Color.WHITE)
                setPadding(0, 8, 0, 0)
            }
            xoFreqLabels.add(freqLabel)
            layout.addView(freqLabel)
            val freqSeek = SeekBar(this).apply {
                max = 100
                progress = prefs.getEqXoFreqPercent(way)
                keyProgressIncrement = 10
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                        if (fromUser) {
                            prefs.setEqXoFreqPercent(way, progress)
                            refreshXoLabels()
                            ensureCrossoverAudible()
                        }
                    }
                    override fun onStartTrackingTouch(sb: SeekBar?) {}
                    override fun onStopTrackingTouch(sb: SeekBar?) {}
                })
            }
            xoFreqSeeks.add(freqSeek)
            layout.addView(freqSeek)
            val volumeLabel = TextView(this).apply {
                setTextColor(Color.WHITE)
                setPadding(0, 8, 0, 0)
            }
            xoVolumeLabels.add(volumeLabel)
            layout.addView(volumeLabel)
            val volumeSeek = SeekBar(this).apply {
                max = 200
                progress = prefs.getEqXoVolumePercent(way)
                keyProgressIncrement = 10
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                        if (fromUser) {
                            prefs.setEqXoVolumePercent(way, progress)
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
        }
        refreshXoLabels = {
            for (way in 0..3) {
                val name = com.pla.manajer.util.CrossoverBands.NAMES[way]
                val wayTitle = "${way + 1}W $name"
                val freqPercent = prefs.getEqXoFreqPercent(way)
                val hz = com.pla.manajer.util.CrossoverBands.hzFor(
                    way, freqPercent, com.pla.manajer.util.CrossoverBands.REGION_HIGH_GLOBAL
                )
                val volumePercent = prefs.getEqXoVolumePercent(way)
                xoFreqLabels[way].text = "Frekuensi $wayTitle $freqPercent%, $hz Hz"
                xoFreqSeeks[way].contentDescription =
                    "Frekuensi $wayTitle $freqPercent persen, $hz Hz"
                xoVolumeLabels[way].text = "Volume $wayTitle $volumePercent%"
                xoVolumeSeeks[way].contentDescription =
                    "Volume $wayTitle $volumePercent persen"
            }
        }
        refreshXoLabels()
        resetUiActions.add {
            for (way in 0..3) {
                xoFreqSeeks[way].progress = 0
                xoVolumeSeeks[way].progress = 0
            }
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

    /** Status pendek equalizer global. */
    private fun refreshStatus() {
        val engine = com.pla.manajer.util.GlobalFxEngine
        val prefsOn = try { Prefs(this).eqEnabled } catch (_: Throwable) { false }
        val text = if (!prefsOn) {
            "Status: mati"
        } else {
            "Status: menyala, sesi global " +
                (if (engine.globalMixAttached()) "menempel" else "belum menempel") +
                ", aplikasi lain ${engine.externalSessionCount()}"
        }
        statusView?.text = text
        statusView?.contentDescription = text
    }
}