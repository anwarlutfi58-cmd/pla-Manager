package com.pla.manajer

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.widget.SeekBar
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.pla.manajer.databinding.ActivitySettingsSectionBinding
import com.pla.manajer.databinding.SettingsSectionEditorBinding
import com.pla.manajer.databinding.SettingsSectionFeaturesBinding
import com.pla.manajer.databinding.SettingsSectionFiledetailBinding
import com.pla.manajer.databinding.SettingsSectionHiddenBinding
import com.pla.manajer.databinding.SettingsSectionHomeBinding
import com.pla.manajer.databinding.SettingsSectionSoundBinding
import com.pla.manajer.service.GlobalEqualizerService
import com.pla.manajer.util.AudioOutputRouter
import com.pla.manajer.util.DotFileDiagnostics
import com.pla.manajer.util.PlaAudioFx
import com.pla.manajer.util.PlaMediaPlayer
import com.pla.manajer.util.Prefs
import kotlin.concurrent.thread

/**
 * Halaman satu menu Pengaturan. Dibuka dari daftar menu di
 * [SettingsActivity]; isinya hanya pengaturan milik menu itu.
 * Semua logika saklar/pilihan di sini DIPINDAH persis dari
 * SettingsActivity lama — perilaku dan nilai simpanan tidak berubah,
 * hanya tempat tampilnya yang berpindah ke halaman menunya sendiri.
 */
class SettingsSectionActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_SECTION = "section"
        const val SECTION_HOME = "home"
        const val SECTION_FEATURES = "features"
        const val SECTION_HIDDEN = "hidden"
        const val SECTION_FILE_DETAIL = "file_detail"
        const val SECTION_SOUND = "sound"
        const val SECTION_EDITOR = "editor"
    }

    private lateinit var b: ActivitySettingsSectionBinding

    /** Teks hasil "Periksa Berkas Titik" terakhir (untuk tombol Salin). */
    private var dotCheckResultText: String? = null

    /** Penyegar daftar "Berkas Tersembunyi oleh Tombol" (hanya diisi
     * saat menu Berkas Tersembunyi yang dibuka); dipanggil lagi dari
     * onResume karena butir bisa disembunyikan dari halaman lain saat
     * halaman ini menunggu di latar. */
    private var refreshUserHiddenListAction: (() -> Unit)? = null

    override fun onResume() {
        super.onResume()
        refreshUserHiddenListAction?.invoke()
    }

    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        b = ActivitySettingsSectionBinding.inflate(layoutInflater)
        setContentView(b.root)
        b.fabBack.setOnClickListener { finish() }

        val prefs = Prefs(this)
        PlaAudioFx.init(this)

        when (intent.getStringExtra(EXTRA_SECTION)) {
            SECTION_FEATURES -> { b.tvSectionTitle.text = "Fitur dan Editor"; bindFeatures(prefs) }
            SECTION_HIDDEN -> { b.tvSectionTitle.text = "Berkas Tersembunyi"; bindHidden(prefs) }
            SECTION_FILE_DETAIL -> { b.tvSectionTitle.text = "Rincian Berkas"; bindFileDetail(prefs) }
            SECTION_SOUND -> { b.tvSectionTitle.text = "Suara dan Equalizer"; bindSound(prefs) }
            SECTION_EDITOR -> { b.tvSectionTitle.text = "Editor Teks dan Aksesibilitas"; bindEditor(prefs) }
            else -> { b.tvSectionTitle.text = "Tampilan Beranda"; bindHome(prefs) }
        }
        // Judul halaman diumumkan TalkBack sebagai nama halaman ini.
        b.tvSectionTitle.contentDescription = "Menu ${b.tvSectionTitle.text}"
    }

    // ===== Menu Tampilan Beranda =====
    // Bawaan semuanya TAMPIL (keadaan Beranda tidak berubah); saklar
    // mati menyembunyikan kartunya dari Beranda saja — halamannya
    // sendiri tetap ada dan bisa dibuka dari tempat lain.
    private fun bindHome(prefs: Prefs) {
        val v = SettingsSectionHomeBinding.inflate(layoutInflater, b.sectionContainer, true)
        v.swShowHomeCloud.isChecked = prefs.showHomeCloud
        v.swShowHomeCloud.setOnCheckedChangeListener { _, isChecked ->
            prefs.showHomeCloud = isChecked
            Toast.makeText(this,
                if (isChecked) "Kartu Cloud DITAMPILKAN di Beranda." else "Kartu Cloud DISEMBUNYIKAN dari Beranda.",
                Toast.LENGTH_SHORT).show()
        }
        v.swShowHomeTrash.isChecked = prefs.showHomeTrash
        v.swShowHomeTrash.setOnCheckedChangeListener { _, isChecked ->
            prefs.showHomeTrash = isChecked
            Toast.makeText(this,
                if (isChecked) "Kartu Sampah DITAMPILKAN di Beranda." else "Kartu Sampah DISEMBUNYIKAN dari Beranda.",
                Toast.LENGTH_SHORT).show()
        }
        v.swShowHomeFavorites.isChecked = prefs.showHomeFavorites
        v.swShowHomeFavorites.setOnCheckedChangeListener { _, isChecked ->
            prefs.showHomeFavorites = isChecked
            Toast.makeText(this,
                if (isChecked) "Kartu Favorit DITAMPILKAN di Beranda." else "Kartu Favorit DISEMBUNYIKAN dari Beranda.",
                Toast.LENGTH_SHORT).show()
        }
        v.swShowHomeProjects.isChecked = prefs.showHomeProjects
        v.swShowHomeProjects.setOnCheckedChangeListener { _, isChecked ->
            prefs.showHomeProjects = isChecked
            Toast.makeText(this,
                if (isChecked) "Kartu Proyek DITAMPILKAN di Beranda." else "Kartu Proyek DISEMBUNYIKAN dari Beranda.",
                Toast.LENGTH_SHORT).show()
        }
    }

    // ===== Menu Fitur dan Editor =====
    private fun bindFeatures(prefs: Prefs) {
        val v = SettingsSectionFeaturesBinding.inflate(layoutInflater, b.sectionContainer, true)
        v.swShowImageEditor.isChecked = prefs.showImageEditor
        v.swShowAudioEditor.isChecked = prefs.showAudioEditor
        v.swShowVideoEditor.isChecked = prefs.showVideoEditor
        v.swShowGithubBuilder.isChecked = prefs.showGithubBuilder

        v.swShowImageEditor.setOnCheckedChangeListener { _, isChecked -> prefs.showImageEditor = isChecked }
        v.swShowAudioEditor.setOnCheckedChangeListener { _, isChecked -> prefs.showAudioEditor = isChecked }
        v.swShowVideoEditor.setOnCheckedChangeListener { _, isChecked -> prefs.showVideoEditor = isChecked }
        v.swShowGithubBuilder.setOnCheckedChangeListener { _, isChecked -> prefs.showGithubBuilder = isChecked }

        v.swShowTxtPdf.isChecked = prefs.showTxtPdf
        v.swShowTxtPdf.setOnCheckedChangeListener { _, isChecked ->
            prefs.showTxtPdf = isChecked
            Toast.makeText(this,
                if (isChecked) "PLA TXT ke PDF AKTIF: kartunya tampil di Beranda dan pilihan Ubah ke PDF muncul di halaman berkas."
                else "PLA TXT ke PDF NONAKTIF: kartunya disembunyikan dari Beranda dan pilihan Ubah ke PDF tidak muncul di halaman berkas.",
                Toast.LENGTH_LONG).show()
        }
    }

    // ===== Menu Berkas Tersembunyi =====
    // Arah saklar BARU (permintaan Lutfi 2026-12-05): saklar ini
    // saklar SEMBUNYIKAN — NYALA = berkas/folder titik MENGHILANG,
    // MATI = semuanya tampil berkumpul. Ia mengikat Prefs.hideDotFiles,
    // yang nilainya kebalikan persis dari simpanan lama
    // (showHiddenFiles), jadi keadaan tampil pengguna tidak berubah
    // hanya karena arah saklar dibalik.
    private fun bindHidden(prefs: Prefs) {
        val v = SettingsSectionHiddenBinding.inflate(layoutInflater, b.sectionContainer, true)

        fun updateHideSwitchLabel(hide: Boolean) {
            v.swHideFiles.contentDescription =
                if (hide) "Sembunyikan berkas dan folder berawalan titik, aktif. Berkas titik sedang disembunyikan dan tidak terhitung."
                else "Sembunyikan berkas dan folder berawalan titik, nonaktif. Semua berkas ditampilkan, termasuk berkas titik, dan ikut terhitung."
        }

        v.swHideFiles.isChecked = prefs.hideDotFiles
        updateHideSwitchLabel(prefs.hideDotFiles)
        v.swHideFiles.setOnCheckedChangeListener { _, isChecked ->
            prefs.hideDotFiles = isChecked
            updateHideSwitchLabel(isChecked)
            Toast.makeText(this,
                if (isChecked) "Sembunyikan berkas titik AKTIF: berkas dan folder berawalan titik sekarang MENGHILANG — tidak tampil dan tidak terhitung di Beranda, kategori, dan penjelajah."
                else "Sembunyikan berkas titik NONAKTIF: semua berkas sekarang TAMPIL BERKUMPUL, termasuk berkas dan folder berawalan titik, dan ikut terhitung.",
                Toast.LENGTH_LONG).show()
        }

        // ===== Diagnostik "Periksa Berkas Titik" =====
        // HANYA MEMBACA: menjalankan DotFileDiagnostics di benang latar
        // dan menampilkan hasilnya sebagai teks. Tidak mengubah saklar,
        // saringan, atau angka apa pun — tujuannya mengumpulkan bukti
        // dari HP ini kenapa berkas titik tetap tampil/terhitung.
        v.btnCheckDotFiles.setOnClickListener {
            v.btnCheckDotFiles.isEnabled = false
            v.btnCopyDotCheck.isEnabled = false
            v.tvDotCheckResult.text = "Sedang memeriksa berkas titik… tunggu sebentar, pemeriksaan membaca seluruh daftar musik, gambar, dan video."
            val appContext = applicationContext
            thread {
                val result = try {
                    DotFileDiagnostics.run(appContext)
                } catch (e: Exception) {
                    "Pemeriksaan gagal jalan: ${e.message ?: "kesalahan tidak diketahui"}"
                }
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    dotCheckResultText = result
                    v.tvDotCheckResult.text = result
                    v.btnCheckDotFiles.isEnabled = true
                    v.btnCopyDotCheck.isEnabled = true
                    Toast.makeText(this,
                        "Pemeriksaan selesai. Hasilnya tampil di bawah tombol Periksa Berkas Titik — geser ke bawah untuk membacanya, atau ketuk Salin Hasil Pemeriksaan.",
                        Toast.LENGTH_LONG).show()
                }
            }
        }
        v.btnCopyDotCheck.setOnClickListener {
            val text = dotCheckResultText ?: return@setOnClickListener
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("Hasil Pemeriksaan Berkas Titik", text))
            Toast.makeText(this, "Hasil pemeriksaan disalin. Tempelkan ke chat untuk dikirim ke Mawar.", Toast.LENGTH_LONG).show()
        }

        // ===== Daftar "Berkas Tersembunyi oleh Tombol" =====
        // Jalan kembali dari tombol Sembunyikan di menu berkas/folder:
        // tiap jalur yang tercatat di Prefs.hiddenPaths tampil di sini
        // dengan tombol "Tampilkan Lagi". Nama berkas TIDAK pernah
        // diubah oleh fitur ini — yang dihapus dari daftar ini
        // hanyalah catatan jalurnya, dan butirnya muncul lagi persis
        // dengan nama aslinya. Entri yang berkasnya sudah tidak ada
        // tetap ditampilkan (bertanda jelas) dan tombolnya menghapus
        // catatan itu.
        fun refreshUserHiddenList() {
            v.layoutUserHiddenList.removeAllViews()
            val paths = prefs.hiddenPaths.sortedBy { it.lowercase() }
            if (paths.isEmpty()) {
                val tv = android.widget.TextView(this)
                tv.text = "Belum ada berkas atau folder yang disembunyikan dengan tombol."
                tv.textSize = 13f
                tv.contentDescription = "Belum ada berkas atau folder yang disembunyikan dengan tombol."
                v.layoutUserHiddenList.addView(tv)
                return
            }
            for (path in paths) {
                val file = java.io.File(path)
                val exists = file.exists()
                val isDir = exists && file.isDirectory
                val kind = if (isDir) "Folder" else "Berkas"
                val name = file.name.ifEmpty { path }
                val tv = android.widget.TextView(this)
                tv.text = buildString {
                    append("$kind: $name")
                    append("\n$path")
                    if (!exists) append("\n(berkas sudah tidak ada)")
                }
                tv.textSize = 13f
                tv.setPadding(0, 20, 0, 4)
                tv.contentDescription = buildString {
                    append("$kind $name. Jalur: $path. ")
                    append(
                        if (exists) "Sedang disembunyikan."
                        else "Berkas sudah tidak ada. Tombol Tampilkan Lagi akan menghapus catatan ini."
                    )
                }
                v.layoutUserHiddenList.addView(tv)

                val btn = com.google.android.material.button.MaterialButton(this)
                btn.text = "Tampilkan Lagi"
                btn.contentDescription =
                    if (exists) "Tampilkan lagi $kind $name"
                    else "Hapus catatan $kind $name yang sudah tidak ada"
                btn.layoutParams = android.widget.LinearLayout.LayoutParams(
                    android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                    android.view.ViewGroup.LayoutParams.WRAP_CONTENT
                )
                btn.setOnClickListener {
                    prefs.unhidePath(path)
                    Toast.makeText(this,
                        if (exists) "$kind $name ditampilkan lagi."
                        else "Catatan $kind $name dihapus.",
                        Toast.LENGTH_SHORT).show()
                    refreshUserHiddenList()
                }
                v.layoutUserHiddenList.addView(btn)
            }
        }
        refreshUserHiddenListAction = { refreshUserHiddenList() }
        refreshUserHiddenList()
    }

    // ===== Menu Rincian Berkas =====
    private fun bindFileDetail(prefs: Prefs) {
        val v = SettingsSectionFiledetailBinding.inflate(layoutInflater, b.sectionContainer, true)
        v.tvTrash.text = prefs.trashFolder
        v.switchDateTime.isChecked = prefs.showDateTime
        v.switchDateTime.setOnCheckedChangeListener { _, isChecked -> prefs.showDateTime = isChecked }
    }

    // ===== Menu Suara dan Equalizer: saklar utama EQ global =====
    private fun bindSound(prefs: Prefs) {
        val v = SettingsSectionSoundBinding.inflate(layoutInflater, b.sectionContainer, true)
        v.swEqualizer.isChecked = prefs.eqEnabled
        v.swEqualizer.setOnCheckedChangeListener { _, isChecked ->
            prefs.eqEnabled = isChecked
            PlaAudioFx.applyAll()
            if (isChecked) {
                val intent = Intent(this, GlobalEqualizerService::class.java)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(intent) else startService(intent)
                Toast.makeText(this, "Equalizer AKTIF. Kartu EQ muncul di beranda.", Toast.LENGTH_SHORT).show()
            } else {
                stopService(Intent(this, GlobalEqualizerService::class.java))
                Toast.makeText(this, "Equalizer MATI. Kartu EQ disembunyikan dari beranda.", Toast.LENGTH_SHORT).show()
            }
        }
        bindAudioSeparator(v, prefs)
    }

    // ===== Pemisah Suara (di menu Suara dan Equalizer) =====
    // Pilihan keluaran untuk PEMUTAR MUSIK aplikasi ini sendiri
    // (Ikuti Sistem / Speaker HP / Bluetooth), diterapkan lewat
    // AudioOutputRouter.setPreferredDevice ke MediaPlayer pemutar
    // kita. Untuk aplikasi LAIN, Android mengunci pengaturannya ke
    // sistem/OEM (izin MODIFY_AUDIO_ROUTING berlevel
    // signature|privileged) — yang bisa kami sediakan di HP Samsung
    // hanyalah tombol pintasan ke Suara Aplikasi Terpisah bawaannya.
    private fun bindAudioSeparator(v: SettingsSectionSoundBinding, prefs: Prefs) {
        fun refreshBluetoothStatus() {
            val name = AudioOutputRouter.connectedBluetoothName(this)
            val text = when {
                name != null -> "Perangkat Bluetooth tersambung: $name"
                prefs.playerOutputMode == AudioOutputRouter.MODE_BLUETOOTH ->
                    "Belum ada perangkat Bluetooth yang tersambung. Pilihan Bluetooth tetap tersimpan dan berlaku begitu Bluetooth tersambung."
                else -> "Belum ada perangkat Bluetooth yang tersambung."
            }
            v.tvBluetoothStatus.text = text
            v.tvBluetoothStatus.contentDescription = text
        }

        when (prefs.playerOutputMode) {
            AudioOutputRouter.MODE_SPEAKER -> v.rbOutputSpeaker.isChecked = true
            AudioOutputRouter.MODE_BLUETOOTH -> v.rbOutputBluetooth.isChecked = true
            else -> v.rbOutputSystem.isChecked = true
        }
        v.rbOutputSystem.contentDescription = "Keluaran pemutar musik: Ikuti Sistem, bawaan"
        v.rbOutputSpeaker.contentDescription = "Keluaran pemutar musik: Speaker HP"
        v.rbOutputBluetooth.contentDescription = "Keluaran pemutar musik: Bluetooth"

        v.rgPlayerOutput.setOnCheckedChangeListener { _, checkedId ->
            val mode = when (checkedId) {
                v.rbOutputSpeaker.id -> AudioOutputRouter.MODE_SPEAKER
                v.rbOutputBluetooth.id -> AudioOutputRouter.MODE_BLUETOOTH
                else -> AudioOutputRouter.MODE_SYSTEM
            }
            if (mode == prefs.playerOutputMode) return@setOnCheckedChangeListener
            prefs.playerOutputMode = mode
            // Berlaku saat itu juga untuk lagu yang sedang diputar,
            // dan untuk semua lagu berikutnya lewat PlaMediaPlayer.play.
            PlaMediaPlayer.reapplyOutputRoute()
            val label = when (mode) {
                AudioOutputRouter.MODE_SPEAKER -> "Speaker HP"
                AudioOutputRouter.MODE_BLUETOOTH -> "Bluetooth"
                else -> "Ikuti Sistem"
            }
            Toast.makeText(this, "Keluaran pemutar musik: $label", Toast.LENGTH_SHORT).show()
            refreshBluetoothStatus()
        }
        refreshBluetoothStatus()

        // Pintasan OEM: hanya tampil bila HP ini benar-benar punya
        // Suara Aplikasi Terpisah (paket multisound Samsung terdeteksi
        // dan ada jalan membukanya). Bila tidak ada, tombol disembunyikan
        // dan diganti teks penjelasan yang jujur.
        val samsungIntent = AudioOutputRouter.samsungSeparateAppSoundIntent(this)
        if (samsungIntent != null) {
            v.btnSeparateAppSound.visibility = android.view.View.VISIBLE
            v.btnSeparateAppSound.setOnClickListener {
                try {
                    startActivity(samsungIntent)
                } catch (t: Throwable) {
                    Toast.makeText(this, "Halaman Suara Aplikasi Terpisah tidak bisa dibuka di HP ini.", Toast.LENGTH_SHORT).show()
                }
            }
            v.tvSeparateAppSoundNote.text =
                "Untuk mengatur keluaran suara APLIKASI LAIN (misalnya TalkBack tetap di speaker sementara aplikasi musik lain di Bluetooth), pakai tombol di atas: itu membuka Suara Aplikasi Terpisah, fitur bawaan Samsung. Pengaturannya dilakukan di sana, bukan di aplikasi ini."
        } else {
            v.btnSeparateAppSound.visibility = android.view.View.GONE
            v.tvSeparateAppSoundNote.text =
                "HP ini tidak menyediakan Suara Aplikasi Terpisah (fitur bawaan Samsung). Android tidak mengizinkan aplikasi biasa mengatur keluaran suara aplikasi lain, jadi pemisahan untuk aplikasi lain hanya bisa bila merek HP menyediakannya di pengaturan sistem."
        }
        v.tvSeparateAppSoundNote.contentDescription = v.tvSeparateAppSoundNote.text
    }

    // ===== Menu Editor Teks dan Aksesibilitas =====
    private fun bindEditor(prefs: Prefs) {
        val v = SettingsSectionEditorBinding.inflate(layoutInflater, b.sectionContainer, true)
        v.seekFont.progress = prefs.editorFontSize
        v.tvFont.text = "Ukuran Font Editor: ${prefs.editorFontSize}"
        v.seekFont.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, p: Int, f: Boolean) {
                v.tvFont.text = "Ukuran Font Editor: $p"
                prefs.editorFontSize = p
            }
            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {}
        })

        v.swReader.isChecked = prefs.screenReaderHints
        v.swReader.setOnCheckedChangeListener { _, v2 -> prefs.screenReaderHints = v2 }

        bindAccentColors(v, prefs)
    }

    // ===== Warna Aksen Aplikasi (di menu Editor Teks dan
    // Aksesibilitas; permintaan Lutfi 2026-12-05: bebas memilih
    // antara 1 sampai 20 warna) =====
    // 20 tombol radio bernomor + bernama Bahasa Indonesia. Lingkaran
    // tiap tombol diwarnai warna itu sendiri sebagai petunjuk visual;
    // label TalkBack menyebut nomor, nama, dan keadaan terpilih.
    // Pilihan disimpan di Prefs.accentColorIndex dan diterapkan ke
    // seluruh aplikasi oleh PlaApp lewat overlay tema.
    private fun bindAccentColors(v: SettingsSectionEditorBinding, prefs: Prefs) {
        val buttons = ArrayList<com.google.android.material.radiobutton.MaterialRadioButton>()

        fun refreshAccentTexts(selectedIndex: Int) {
            val e = com.pla.manajer.util.AccentColors.entryAt(selectedIndex)
            v.tvAccentCurrent.text = "Warna aksen sekarang: Nomor ${e.number} — ${e.name}"
            v.tvAccentCurrent.contentDescription =
                "Warna aksen sekarang: Nomor ${e.number}, ${e.name}"
            buttons.forEachIndexed { i, rb ->
                val entry = com.pla.manajer.util.AccentColors.entryAt(i)
                rb.contentDescription =
                    if (i == selectedIndex) "Warna ${entry.number}, ${entry.name}, terpilih"
                    else "Warna ${entry.number}, ${entry.name}"
            }
        }

        com.pla.manajer.util.AccentColors.ENTRIES.forEachIndexed { i, e ->
            val rb = com.google.android.material.radiobutton.MaterialRadioButton(this)
            rb.id = android.view.View.generateViewId()
            rb.text = "${e.number}. ${e.name}"
            rb.buttonTintList = android.content.res.ColorStateList.valueOf(
                androidx.core.content.ContextCompat.getColor(this, e.colorRes)
            )
            rb.minHeight = (48 * resources.displayMetrics.density).toInt()
            rb.layoutParams = android.widget.RadioGroup.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT
            )
            v.rgAccent.addView(rb)
            buttons.add(rb)
        }

        val initialIndex = prefs.accentColorIndex
        refreshAccentTexts(initialIndex)
        v.rgAccent.check((buttons.getOrNull(initialIndex) ?: buttons[0]).id)

        v.rgAccent.setOnCheckedChangeListener { _, checkedId ->
            val idx = buttons.indexOfFirst { it.id == checkedId }
            if (idx < 0 || idx == prefs.accentColorIndex) return@setOnCheckedChangeListener
            prefs.accentColorIndex = idx
            refreshAccentTexts(idx)
            val e = com.pla.manajer.util.AccentColors.entryAt(idx)
            Toast.makeText(this,
                "Warna aksen diganti: Nomor ${e.number} — ${e.name}. Warna baru berlaku di seluruh aplikasi.",
                Toast.LENGTH_LONG).show()
            // Buat ulang halaman ini agar warna barunya langsung
            // terlihat; halaman lain menyusul lewat PlaApp.
            recreate()
        }
    }
}
