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
        // kelompok menyala tingkat 0 dB), lalu terapkan saat itu juga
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
        // 2026-12-11. Empat kelompok di atas 32 pita: tingkat kelompok
        // adalah geseran di atas penggeser pita anggotanya; saklar
        // kelompok mati meredam pita anggotanya sedalam alat izinkan
        // (-24 dB). Terpisah dari crossover editor audio.
        val xoHeader = TextView(this).apply {
            text = "─── Crossover 4-Way ───"
            setTextColor(Color.parseColor("#00BFA5"))
            setPadding(0, 32, 0, 8)
        }
        layout.addView(xoHeader)
        val xoInfo = TextView(this).apply {
            text = "Tingkat tiap kelompok menggeser pita anggotanya sekaligus. Kelompok yang dimatikan diredam sedalam yang alat langsung ini izinkan, 24 desibel — tidak sedalam crossover editor audio yang membuang pita dari campuran. Setelan ini hanya berbunyi bila saklar equalizer di atas menyala."
            textSize = 12f
            setTextColor(Color.GRAY)
            setPadding(0, 0, 0, 8)
        }
        layout.addView(xoInfo)
        val xoGroups = arrayOf(
            "Subwoofer" to "20–119 Hz",
            "Bass" to "149–453 Hz",
            "Menengah" to "566–3360 Hz",
            "Tinggi" to "4200–20000 Hz"
        )
        for (g in xoGroups.indices) {
            val (name, range) = xoGroups[g]
            val xoSwitch = Switch(this).apply {
                text = "$name ($range)"
                contentDescription = "Crossover $name, saklar"
                setTextColor(Color.WHITE)
                textSize = 16f
                isChecked = prefs.getEqXoOn(g)
                setOnCheckedChangeListener { _, checked ->
                    prefs.setEqXoOn(g, checked)
                    PlaAudioFx.applyAll()
                }
            }
            layout.addView(xoSwitch)
            val savedLevel = prefs.getEqXoLevel(g)
            val levelLabel = TextView(this).apply {
                text = "Tingkat $name: $savedLevel dB"
                setTextColor(Color.WHITE)
                setPadding(0, 8, 0, 0)
            }
            val levelSeek = SeekBar(this).apply {
                max = 30
                progress = savedLevel + 15
                contentDescription = "Tingkat Crossover $name, $savedLevel desibel"
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                        if (fromUser) {
                            val db = progress - 15
                            levelLabel.text = "Tingkat $name: $db dB"
                            contentDescription = "Tingkat Crossover $name, $db desibel"
                            prefs.setEqXoLevel(g, db)
                            PlaAudioFx.applyAll()
                        }
                    }
                    override fun onStartTrackingTouch(sb: SeekBar?) {}
                    override fun onStopTrackingTouch(sb: SeekBar?) {}
                })
            }
            layout.addView(levelLabel)
            layout.addView(levelSeek)
            resetUiActions.add {
                xoSwitch.isChecked = true
                levelSeek.progress = 15
                levelLabel.text = "Tingkat $name: 0 dB"
                levelSeek.contentDescription = "Tingkat Crossover $name, 0 desibel"
            }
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