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
import com.pla.manajer.util.CompletionSound
import com.pla.manajer.util.DotFileDiagnostics
import com.pla.manajer.util.PlaAudioFx
import com.pla.manajer.util.PlaMediaPlayer
import com.pla.manajer.util.Prefs
import com.pla.manajer.util.RouteAdb
import com.pla.manajer.util.RouteBackends
import com.pla.manajer.util.RouteController
import com.pla.manajer.util.ShizukuRouteBackend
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

    /** Penyegar status Mode Lanjutan Pemisah Suara (hanya diisi saat
     * menu Suara yang dibuka): keadaan sambungan bisa berubah saat
     * halaman ini menunggu di latar (mis. sesudah pairing). */
    private var refreshSplitAction: (() -> Unit)? = null

    /** Penemu layanan penyambungan ADB (mDNS) yang sedang berjalan. */
    private var pairMdns: io.github.muntashirakon.adb.android.AdbMdns? = null

    private val shizukuPermListener = rikka.shizuku.Shizuku.OnRequestPermissionResultListener { requestCode, grantResult ->
        if (requestCode == com.pla.manajer.util.ShizukuRouteBackend.REQ) {
            if (grantResult == android.content.pm.PackageManager.PERMISSION_GRANTED) {
                Toast.makeText(this, "Izin Shizuku diberikan.", Toast.LENGTH_SHORT).show()
            }
            refreshSplitAction?.invoke()
        }
    }

    override fun onResume() {
        super.onResume()
        refreshUserHiddenListAction?.invoke()
        refreshSplitAction?.invoke()
    }

    override fun onDestroy() {
        try { rikka.shizuku.Shizuku.removeRequestPermissionResultListener(shizukuPermListener) } catch (_: Throwable) {}
        try { pairMdns?.stop() } catch (_: Throwable) {}
        pairMdns = null
        super.onDestroy()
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
        v.swShowHomeMiniPlayer.isChecked = prefs.showHomeMiniPlayer
        v.swShowHomeMiniPlayer.setOnCheckedChangeListener { _, isChecked ->
            prefs.showHomeMiniPlayer = isChecked
            Toast.makeText(this,
                if (isChecked) "Pemutar Terakhir DITAMPILKAN di Beranda (bila ada lagu yang terakhir diputar)." else "Pemutar Terakhir DISEMBUNYIKAN dari Beranda.",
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
        // Suara penanda selesai operasi berkas (paket Salin/Tempel):
        // bawaan MENYALA; bunyinya disintesis CompletionSound dan
        // hanya diputar saat operasi benar-benar berhasil.
        v.swSoundOpsComplete.isChecked = prefs.soundOpsComplete
        v.swSoundOpsComplete.setOnCheckedChangeListener { _, isChecked ->
            prefs.soundOpsComplete = isChecked
            Toast.makeText(this, if (isChecked) "Suara selesai operasi berkas AKTIF" else "Suara selesai operasi berkas MATI", Toast.LENGTH_SHORT).show()
            if (isChecked) CompletionSound.play(this)
        }
        bindAudioSeparator(v, prefs)
        bindSplitAdvanced(v, prefs)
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

    // ===== Pemisah Suara MODE LANJUTAN (aplikasi lain, lewat shell) =====
    // Meniru mekanisme SplitAudio (MIT) yang terbukti di HP Lutfi:
    // sebuah pembantu berjalan sebagai pengguna shell — didapat lewat
    // ADB bawaan (sambungan ADB ke HP sendiri lewat Debugging Nirkabel,
    // tanpa memasang apa pun) atau Shizuku bila ada — dan memasang
    // aturan keluaran AudioPolicy per aplikasi yang dicentang pengguna
    // ke dua kelompok: speaker HP atau speaker Bluetooth. Aturan mati
    // bersama proses pembantu, jadi suara tidak pernah bisu permanen.
    // Hanya Android 12+; di bawah itu bagian ini hanya berisi
    // penjelasan (Realme C30 Android 11 memang di luar syarat).
    private fun bindSplitAdvanced(v: SettingsSectionSoundBinding, prefs: Prefs) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            v.tvSplitAdvIntro.text =
                "Mode Lanjutan membutuhkan Android 12 atau lebih baru, karena jalan sambungan ADB nirkabel dan aturan suara per aplikasi yang dipakainya baru tersedia sejak Android 12. HP ini menjalankan Android yang lebih lama, jadi mode ini belum bisa dipakai di HP ini. Pilihan keluaran pemutar musik aplikasi ini di atas tetap bisa dipakai."
            v.tvSplitAdvIntro.contentDescription = v.tvSplitAdvIntro.text
            v.llSplitAdv.visibility = android.view.View.GONE
            return
        }
        v.llSplitAdv.visibility = android.view.View.VISIBLE
        v.tvSplitAdvIntro.text =
            "Mode ini memisahkan suara aplikasi lain satu per satu: aplikasi yang Anda centang ke speaker HP tetap di speaker, yang dicentang ke Bluetooth tetap di Bluetooth, sisanya mengikuti sistem. Caranya meniru aplikasi SplitAudio yang terbukti bekerja: sebuah pembantu kecil berjalan dengan hak pengatur sistem (shell) dan memasang aturan keluaran per aplikasi. Hak itu didapat lewat sambungan ADB bawaan ke HP sendiri (Debugging Nirkabel, disambungkan satu kali dengan kode penyambungan — tidak perlu memasang Shizuku), atau lewat Shizuku bila Anda memasangnya. Sifatnya masih percobaan dan hasilnya bisa berbeda menurut merek HP. Bila pembantu berhenti, semua suara kembali seperti semula."
        v.tvSplitAdvIntro.contentDescription = v.tvSplitAdvIntro.text

        // Saklar pengaktifan fitur (permintaan Lutfi 2026-12-06):
        // menyala = kartu Pemisah Suara tampil di Beranda, seperti
        // fitur sistem; dari kartu itu layanan dinyalakan/dimatikan.
        v.swSplitCard.isChecked = prefs.audioSplitCardEnabled
        v.swSplitCard.contentDescription = "Aktifkan Mode Lanjutan, kartu Pemisah Suara di Beranda"
        v.swSplitCard.setOnCheckedChangeListener { _, on ->
            prefs.audioSplitCardEnabled = on
            Toast.makeText(this,
                if (on) "Mode Lanjutan diaktifkan. Kartu Pemisah Suara sekarang muncul di Beranda."
                else "Kartu Pemisah Suara disembunyikan dari Beranda.",
                Toast.LENGTH_SHORT).show()
        }

        RouteAdb.init(this)
        try { rikka.shizuku.Shizuku.addRequestPermissionResultListener(shizukuPermListener) } catch (_: Throwable) {}

        // Nama tampilan tiap paket peluncur: dipakai ringkasan dua
        // kelompok dan baris-baris status per aplikasi.
        val labels = HashMap<String, String>()

        fun splitSummary(): String {
            val s = prefs.audioSplitSpeakerPkgs.size
            val b = prefs.audioSplitBtPkgs.size
            return if (!prefs.audioSplitEnabled) "Status: Pemisahan suara NONAKTIF: saklar mati."
            else "Status: Pemisahan suara AKTIF — $s aplikasi di speaker HP, $b aplikasi di speaker Bluetooth."
        }

        fun refreshStatusLine() {
            val t = splitSummary()
            v.tvSplitStatusLine.text = t
            v.tvSplitStatusLine.contentDescription = t
        }

        fun refreshConnStatus() {
            thread {
                val adbText = when {
                    RouteAdb.connected() -> "Sambungan ADB (tanpa Shizuku): Tersambung (jalur lokal, tanpa Wi-Fi)"
                    RouteAdb.paired() -> "Sambungan ADB (tanpa Shizuku): Terputus. Ketuk Sambung Ulang ADB untuk menyambung."
                    else -> "Sambungan ADB (tanpa Shizuku): Terputus. Ketuk untuk menyambung"
                }
                val shizukuText = when {
                    ShizukuRouteBackend.granted() -> "Shizuku: berjalan dan izin diberikan. Bila tersedia, Shizuku dipakai lebih dulu daripada ADB."
                    ShizukuRouteBackend.alive() -> "Shizuku: berjalan, tetapi izin untuk aplikasi ini belum diberikan. Ketuk tombol Shizuku untuk memberi izin."
                    ShizukuRouteBackend.installed(packageManager) -> "Shizuku: terpasang tetapi belum berjalan. Buka Shizuku dan nyalakan layanannya dulu."
                    else -> "Shizuku: tidak terpasang. Tidak apa-apa — jalan utama mode ini adalah ADB bawaan di atas, Shizuku hanya cadangan."
                }
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    v.tvAdbStatus.text = adbText; v.tvAdbStatus.contentDescription = adbText
                    v.tvShizukuStatus.text = shizukuText; v.tvShizukuStatus.contentDescription = shizukuText
                    val paired = RouteAdb.paired()
                    v.btnAdbPair.text = if (paired) "Sambung Ulang ADB" else "Sambungkan ADB (Pairing)"
                    v.btnAdbPair.contentDescription = if (paired)
                        "Sambung ulang ADB bawaan" else "Sambungkan ADB bawaan dengan kode penyambungan Debugging Nirkabel"
                }
            }
        }

        // Terapkan keadaan sekarang ke pembantu (atau matikan). Latar.
        fun applySplit(announce: Boolean) {
            thread {
                if (!prefs.audioSplitEnabled) {
                    RouteController.stop()
                    runOnUiThread { if (!isFinishing && !isDestroyed) refreshStatusLine() }
                    return@thread
                }
                val backend = RouteBackends.current()
                if (backend == null) {
                    runOnUiThread {
                        if (isFinishing || isDestroyed) return@runOnUiThread
                        refreshStatusLine()
                        if (announce) Toast.makeText(this,
                            "Belum ada sambungan pengatur sistem. Sambungkan ADB atau izinkan Shizuku dulu, lalu pilihan Anda diterapkan.",
                            Toast.LENGTH_LONG).show()
                    }
                    return@thread
                }
                val r = RouteController.apply(applicationContext, prefs)
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    refreshStatusLine()
                    if (announce) Toast.makeText(this,
                        if (r.first == 0) "Pemisahan suara diterapkan lewat ${backend.name}. Putar ulang suara aplikasi yang dipilih agar pengalihan berlaku."
                        else "Pemisahan suara belum bisa diterapkan (kode ${r.first}). Periksa sambungan ADB/Shizuku.",
                        Toast.LENGTH_LONG).show()
                }
            }
        }

        // ---- dua kelompok keluaran, masing-masing menunya sendiri ----
        // Meniru tangkapan layar rujukan (SplitAudio) yang dikirim Lutfi:
        // halaman ini hanya menampilkan dua baris kelompok berisi
        // ringkasan pilihan ("N aplikasi: nama, nama, dan lainnya");
        // mengetuknya membuka halaman pilih sendiri
        // (SplitAppPickerActivity) berisi daftar centang khusus
        // kelompok itu. Pilihan tetap disimpan di himpunan Prefs yang
        // sama dan diterapkan dengan cara yang sama.
        val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = try {
            packageManager.queryIntentActivities(launcherIntent, 0)
                .map { it.activityInfo.packageName to it.loadLabel(packageManager).toString() }
                .distinctBy { it.first }
                .sortedBy { it.second.lowercase() }
        } catch (_: Throwable) { emptyList() }
        for ((pkg, label) in apps) labels[pkg] = label

        fun groupSummary(pkgs: Set<String>): String {
            if (pkgs.isEmpty()) return "Belum ada aplikasi dipilih"
            val names = pkgs.map { labels[it] ?: it }.sortedBy { it.lowercase() }
            val shown = names.take(3).joinToString(", ")
            return if (names.size > 3) "${names.size} aplikasi: $shown, dan lainnya"
            else "${names.size} aplikasi: $shown"
        }

        fun refreshGroupSummaries() {
            val s = groupSummary(prefs.audioSplitSpeakerPkgs)
            v.tvSplitSpeakerSummary.text = s
            v.llSplitGroupSpeaker.contentDescription =
                "Aplikasi di speaker HP. $s. Ketuk untuk memilih aplikasi di speaker HP."
            val bt = groupSummary(prefs.audioSplitBtPkgs)
            v.tvSplitBtSummary.text = bt
            v.llSplitGroupBt.contentDescription =
                "Aplikasi di speaker Bluetooth. $bt. Ketuk untuk memilih aplikasi di speaker Bluetooth."
        }

        v.llSplitGroupSpeaker.setOnClickListener {
            startActivity(Intent(this, SplitAppPickerActivity::class.java)
                .putExtra(SplitAppPickerActivity.EXTRA_GROUP, SplitAppPickerActivity.GROUP_SPEAKER))
        }
        v.llSplitGroupBt.setOnClickListener {
            startActivity(Intent(this, SplitAppPickerActivity::class.java)
                .putExtra(SplitAppPickerActivity.EXTRA_GROUP, SplitAppPickerActivity.GROUP_BT))
        }

        refreshGroupSummaries()
        refreshSplitAction = { refreshConnStatus(); refreshStatusLine(); refreshGroupSummaries() }

        // ---- saklar utama ----
        v.swAudioSplit.isChecked = prefs.audioSplitEnabled
        v.swAudioSplit.contentDescription = "Pisahkan suara aplikasi, saklar utama Mode Lanjutan"
        v.swAudioSplit.setOnCheckedChangeListener { _, on ->
            prefs.audioSplitEnabled = on
            refreshStatusLine()
            if (!on) {
                thread { RouteController.stop() }
                Toast.makeText(this, "Pemisahan suara dimatikan. Semua aplikasi kembali mengikuti sistem.", Toast.LENGTH_SHORT).show()
            } else if (prefs.audioSplitMfConsent == 0) {
                // Persetujuan fokus audio ganda ditanyakan sekali, sebelum
                // pembantu pertama kali menyalakannya sendiri.
                androidx.appcompat.app.AlertDialog.Builder(this)
                    .setTitle("Fokus Audio Ganda")
                    .setMessage("Agar pesan suara atau video di aplikasi lain tidak menghentikan musik yang sedang diputar di Bluetooth, Android punya pengaturan bernama fokus audio ganda (beberapa aplikasi boleh bersuara bersamaan). Pembantu pemisah suara bisa menyalakannya untuk Anda. Panggilan telepon tetap menjeda semuanya. Nyalakan fokus audio ganda?")
                    .setPositiveButton("Setuju") { _, _ ->
                        prefs.audioSplitMfConsent = 1
                        applySplit(announce = true)
                    }
                    .setNegativeButton("Tidak") { _, _ ->
                        prefs.audioSplitMfConsent = 2
                        applySplit(announce = true)
                    }
                    .show()
            } else {
                applySplit(announce = true)
            }
        }

        // ---- tombol sambungan ADB ----
        v.btnAdbPair.setOnClickListener {
            if (RouteAdb.paired()) {
                Toast.makeText(this, "Menyambung ulang ADB…", Toast.LENGTH_SHORT).show()
                thread {
                    val ok = RouteAdb.ensure(15_000)
                    if (ok) RouteAdb.grantSecure()
                    runOnUiThread {
                        if (isFinishing || isDestroyed) return@runOnUiThread
                        Toast.makeText(this,
                            if (ok) "ADB tersambung." else "ADB belum tersambung. Pastikan Debugging Nirkabel menyala, lalu coba lagi.",
                            Toast.LENGTH_LONG).show()
                        refreshConnStatus()
                        if (ok && prefs.audioSplitEnabled) applySplit(announce = false)
                    }
                }
            } else {
                showAdbPairingDialog(prefs) { refreshConnStatus(); if (prefs.audioSplitEnabled) applySplit(announce = false) }
            }
        }
        v.btnWirelessSettings.setOnClickListener {
            try {
                startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS))
            } catch (_: Throwable) {
                try { startActivity(Intent(android.provider.Settings.ACTION_SETTINGS)) }
                catch (_: Throwable) { Toast.makeText(this, "Pengaturan Pengembang tidak bisa dibuka di HP ini.", Toast.LENGTH_SHORT).show() }
            }
        }

        // ---- tombol Shizuku ----
        v.btnShizuku.setOnClickListener {
            when {
                ShizukuRouteBackend.granted() -> {
                    Toast.makeText(this, "Shizuku sudah berjalan dan izin sudah diberikan.", Toast.LENGTH_SHORT).show()
                    if (prefs.audioSplitEnabled) applySplit(announce = false)
                }
                ShizukuRouteBackend.alive() -> ShizukuRouteBackend.request()
                ShizukuRouteBackend.installed(packageManager) -> {
                    val launch = packageManager.getLaunchIntentForPackage("moe.shizuku.privileged.api")
                    if (launch != null) startActivity(launch)
                    else Toast.makeText(this, "Aplikasi Shizuku tidak bisa dibuka.", Toast.LENGTH_SHORT).show()
                }
                else -> Toast.makeText(this,
                    "Shizuku tidak terpasang di HP ini. Tidak apa-apa — jalan utama mode ini adalah ADB bawaan, Shizuku hanya cadangan.",
                    Toast.LENGTH_LONG).show()
            }
            refreshConnStatus()
        }

        // ---- periksa status per aplikasi ----
        v.btnSplitStatus.setOnClickListener {
            thread {
                val backend = RouteBackends.current()
                if (backend == null) {
                    runOnUiThread { if (!isFinishing && !isDestroyed) Toast.makeText(this,
                        "Belum ada sambungan pengatur sistem. Sambungkan ADB atau izinkan Shizuku dulu.", Toast.LENGTH_LONG).show() }
                    return@thread
                }
                RouteController.deploy(applicationContext, prefs)
                val pid = RouteController.routerPid()
                val play = RouteController.playState()
                val lines = ArrayList<String>()
                lines += when {
                    !prefs.audioSplitEnabled -> "Status: Pemisahan suara NONAKTIF: saklar mati."
                    pid != null -> "Status: Pemisahan suara AKTIF (kebijakan terpasang, pembantu berjalan)."
                    else -> "Status: saklar menyala tetapi pembantu belum berjalan. Buka lagi halaman ini atau ganti satu centang untuk menyalakannya."
                }
                val checkedPkgs = (prefs.audioSplitSpeakerPkgs.map { it to "speaker" } +
                    prefs.audioSplitBtPkgs.map { it to "bt" }).sortedBy { labels[it.first] ?: it.first }
                if (checkedPkgs.isEmpty()) {
                    lines += "Belum ada aplikasi yang dicentang."
                }
                for ((pkg, targetGroup) in checkedPkgs) {
                    val label = labels[pkg] ?: pkg
                    val targetName = if (targetGroup == "speaker") "speaker HP" else "speaker Bluetooth"
                    val uid = try { packageManager.getApplicationInfo(pkg, 0).uid } catch (_: Throwable) { -1 }
                    val dev = if (uid >= 0) play[uid] else null
                    lines += when {
                        uid < 0 -> "- $label (target $targetName): aplikasinya sudah tidak terpasang."
                        dev == null -> "- $label (target $targetName): sedang tidak memutar suara."
                        targetGroup == "speaker" && dev == 2 -> "- $label (target speaker HP): sedang diputar di speaker HP. Sesuai."
                        targetGroup == "bt" && (dev == 8 || dev == 26 || dev == 27) -> "- $label (target speaker Bluetooth): sedang diputar di speaker Bluetooth. Sesuai."
                        else -> "- $label (target $targetName): sedang diputar di ${deviceTypeName(dev)}. TIDAK SESUAI — hentikan lalu putar ulang aplikasinya."
                    }
                }
                val text = lines.joinToString("\n")
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    v.tvSplitStatus.text = text
                    v.tvSplitStatus.contentDescription = text
                }
            }
        }

        refreshStatusLine()
        refreshConnStatus()
        // Bootstrap latar: bila sudah berpasangan, sambung ulang diam-diam;
        // bila saklar menyala dan ada backend, pastikan pembantu berjalan.
        thread {
            if (RouteAdb.paired() && !RouteAdb.connected()) {
                if (RouteAdb.ensure(15_000)) RouteAdb.grantSecure()
            }
            if (prefs.audioSplitEnabled && RouteBackends.current() != null) {
                if (RouteController.routerPid() == null) RouteController.apply(applicationContext, prefs)
            }
            runOnUiThread { if (!isFinishing && !isDestroyed) { refreshConnStatus(); refreshStatusLine() } }
        }
    }

    /** Nama sederhana jenis perangkat keluaran (kode AudioDeviceInfo). */
    private fun deviceTypeName(type: Int): String = when (type) {
        1 -> "speaker telinga"
        2 -> "speaker HP"
        3, 4 -> "headset kabel"
        7 -> "Bluetooth (jalur panggilan)"
        8, 26, 27 -> "speaker Bluetooth"
        11, 22 -> "perangkat USB"
        -1 -> "perangkat yang tidak terbaca"
        else -> "perangkat tipe $type"
    }

    /**
     * Dialog penyambungan ADB bawaan: langkah dipandu, kode 6 angka
     * diketik pengguna (pekerjaan pengguna satu kali), port ditemukan
     * otomatis lewat mDNS selama jendela kode di Debugging Nirkabel
     * terbuka; ada isian port manual sebagai cadangan.
     */
    private fun showAdbPairingDialog(prefs: Prefs, onConnected: () -> Unit) {
        val container = android.widget.LinearLayout(this)
        container.orientation = android.widget.LinearLayout.VERTICAL
        val pad = (16 * resources.displayMetrics.density).toInt()
        container.setPadding(pad, pad / 2, pad, 0)

        val tvSteps = android.widget.TextView(this)
        tvSteps.text = "Langkah menyambungkan (satu kali saja):\n" +
            "1. Ketuk tombol Buka Pengaturan Pengembang di halaman ini, buka Debugging Nirkabel, dan nyalakan.\n" +
            "2. Di halaman Debugging Nirkabel, ketuk \"Sambungkan perangkat dengan kode penyambungan\". Jendela berisi kode 6 angka dan nomor port akan tampil — biarkan jendela itu terbuka.\n" +
            "3. Kembali ke sini, ketik kode 6 angka itu di bawah ini, lalu ketuk Pasangkan. Port terisi otomatis bila ditemukan; bila tidak, ketik juga nomor port dari jendela kode itu."
        tvSteps.textSize = 13f
        container.addView(tvSteps)

        val etCode = android.widget.EditText(this)
        etCode.hint = "Kode penyambungan 6 angka"
        etCode.inputType = android.text.InputType.TYPE_CLASS_NUMBER
        etCode.contentDescription = "Kode penyambungan 6 angka"
        container.addView(etCode)

        val etPort = android.widget.EditText(this)
        etPort.hint = "Nomor port (bila tidak ditemukan otomatis)"
        etPort.inputType = android.text.InputType.TYPE_CLASS_NUMBER
        etPort.contentDescription = "Nomor port penyambungan"
        container.addView(etPort)

        val tvState = android.widget.TextView(this)
        tvState.text = "Mencari jendela penyambungan…"
        tvState.contentDescription = tvState.text
        tvState.textSize = 13f
        container.addView(tvState)

        var foundHost: String? = null
        var foundPort = -1
        try { pairMdns?.stop() } catch (_: Throwable) {}
        val mdns = io.github.muntashirakon.adb.android.AdbMdns(
            this, io.github.muntashirakon.adb.android.AdbMdns.SERVICE_TYPE_TLS_PAIRING
        ) { host, port ->
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (host != null && port > 0) {
                    foundHost = host.hostAddress; foundPort = port
                    tvState.text = "Jendela penyambungan ditemukan (port $port). Ketik kodenya, lalu ketuk Pasangkan."
                } else {
                    foundHost = null; foundPort = -1
                    tvState.text = "Mencari jendela penyambungan…"
                }
                tvState.contentDescription = tvState.text
            }
        }
        pairMdns = mdns
        try { mdns.start() } catch (_: Throwable) {
            tvState.text = "Pencarian otomatis tidak jalan di HP ini. Ketik kode dan nomor port dari jendela kode secara manual."
            tvState.contentDescription = tvState.text
        }

        val dialog = androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle("Sambungkan ADB")
            .setView(container)
            .setNegativeButton("Batal") { d, _ ->
                try { mdns.stop() } catch (_: Throwable) {}
                if (pairMdns === mdns) pairMdns = null
                d.dismiss()
            }
            .setPositiveButton("Pasangkan", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val code = etCode.text.toString().trim()
                val manualPort = etPort.text.toString().trim().toIntOrNull()
                val port = if (foundPort > 0) foundPort else (manualPort ?: -1)
                val host = foundHost ?: "127.0.0.1"
                if (code.length != 6 || !code.all { it.isDigit() }) {
                    tvState.text = "Kodenya harus 6 angka persis seperti di jendela penyambungan."
                    tvState.contentDescription = tvState.text
                    return@setOnClickListener
                }
                if (port <= 0) {
                    tvState.text = "Port belum ditemukan. Biarkan jendela kode terbuka, atau ketik nomor portnya secara manual."
                    tvState.contentDescription = tvState.text
                    return@setOnClickListener
                }
                tvState.text = "Sedang memasangkan…"
                tvState.contentDescription = tvState.text
                thread {
                    val err = RouteAdb.pair(host, port, code)
                    var ok = false
                    if (err == null) {
                        ok = RouteAdb.ensure(15_000)
                        if (ok) RouteAdb.grantSecure()
                    }
                    runOnUiThread {
                        if (isFinishing || isDestroyed) return@runOnUiThread
                        if (err == null && ok) {
                            try { mdns.stop() } catch (_: Throwable) {}
                            if (pairMdns === mdns) pairMdns = null
                            Toast.makeText(this, "ADB tersambung. Sesudah ini sambungan pulih sendiri sesudah HP dinyalakan ulang.", Toast.LENGTH_LONG).show()
                            dialog.dismiss()
                            onConnected()
                        } else {
                            tvState.text = "Penyambungan belum berhasil" +
                                (if (err != null) " ($err)" else " (sambungan belum jadi)") +
                                ". Periksa kodenya, pastikan jendela kode masih terbuka dan Debugging Nirkabel menyala, lalu coba lagi."
                            tvState.contentDescription = tvState.text
                        }
                    }
                }
            }
        }
        dialog.show()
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
