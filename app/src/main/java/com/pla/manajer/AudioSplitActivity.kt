package com.pla.manajer

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import com.pla.manajer.databinding.ActivityAudioSplitBinding
import com.pla.manajer.util.AdbPairingNotifier
import com.pla.manajer.util.AudioOutputRouter
import com.pla.manajer.util.PlaMediaPlayer
import com.pla.manajer.util.Prefs
import com.pla.manajer.util.RouteAdb
import com.pla.manajer.util.RouteBackends
import com.pla.manajer.util.RouteController
import com.pla.manajer.util.ShizukuRouteBackend
import kotlin.concurrent.thread

/**
 * Layar PEMISAH SUARA berdiri sendiri (permintaan Lutfi 2026-12-06):
 * fitur ini sederajat Edit Foto / Edit Audio / Equalizer Global —
 * layar penuhnya sendiri, TIDAK lagi menumpuk di Pengaturan > Suara
 * dan Equalizer. Isinya dipindah persis dari sana: pilihan keluaran
 * pemutar musik aplikasi ini (dasar) + Mode Lanjutan pemisahan
 * suara aplikasi lain (saklar pengaktifan kartu Beranda, saklar
 * utama layanan, status sambungan, dua menu kelompok aplikasi,
 * tombol Periksa Status). Simpanan Prefs yang dipakai sama persis,
 * jadi keadaan pengguna tidak berubah oleh perpindahan ini.
 *
 * Alur menyambungkan ADB juga diganti di ronde ini: tombol
 * Sambungkan ADB memasang NOTIFIKASI berisi kolom kode lalu membuka
 * Pengaturan Pengembang — kode diketik di notifikasi itu selagi
 * jendela kode di Debugging Nirkabel tetap terbuka (lihat
 * [AdbPairingNotifier]). Dialog isi kode di dalam aplikasi hanya
 * tinggal sebagai cadangan terakhir (tombol btnPairInApp).
 */
class AudioSplitActivity : AppCompatActivity() {

    private lateinit var b: ActivityAudioSplitBinding
    private lateinit var prefs: Prefs

    /** Penyegar tampilan (status sambungan, baris status, ringkasan
     * kelompok): keadaan bisa berubah saat layar ini menunggu di
     * latar — sesudah pairing lewat notifikasi, sesudah memilih
     * aplikasi di halaman pilih, atau sesudah izin Shizuku. */
    private var refreshAction: (() -> Unit)? = null

    /** Penemu layanan penyambungan ADB (mDNS) untuk dialog cadangan. */
    private var pairMdns: io.github.muntashirakon.adb.android.AdbMdns? = null

    private val shizukuPermListener = rikka.shizuku.Shizuku.OnRequestPermissionResultListener { requestCode, grantResult ->
        if (requestCode == ShizukuRouteBackend.REQ) {
            if (grantResult == PackageManager.PERMISSION_GRANTED) {
                Toast.makeText(this, "Izin Shizuku diberikan.", Toast.LENGTH_SHORT).show()
            }
            refreshAction?.invoke()
        }
    }

    /** Izin notifikasi untuk alur pairing: hasilnya melanjutkan alur
     * (diberikan → pasang notifikasi + buka Pengaturan Pengembang;
     * ditolak → tawarkan dialog cadangan di dalam aplikasi). */
    private val notifPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            launchNotificationPairing()
        } else {
            Toast.makeText(this,
                "Izin notifikasi belum diberikan, jadi kolom kode di notifikasi tidak bisa tampil. Sebagai cadangan, kode diisi di dalam aplikasi — tetapi ingat, keluar dari jendela kode di Debugging Nirkabel biasanya membatalkan penyambungan.",
                Toast.LENGTH_LONG).show()
            showAdbPairingDialog { refreshAction?.invoke() }
        }
    }

    override fun onResume() {
        super.onResume()
        refreshAction?.invoke()
    }

    override fun onDestroy() {
        try { rikka.shizuku.Shizuku.removeRequestPermissionResultListener(shizukuPermListener) } catch (_: Throwable) {}
        try { pairMdns?.stop() } catch (_: Throwable) {}
        pairMdns = null
        super.onDestroy()
    }

    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        b = ActivityAudioSplitBinding.inflate(layoutInflater)
        setContentView(b.root)
        b.fabBack.setOnClickListener { finish() }
        prefs = Prefs(this)
        bindAudioSeparator()
        bindSplitAdvanced()
    }

    // ===== Pemisah Suara DASAR =====
    // Pilihan keluaran untuk PEMUTAR MUSIK aplikasi ini sendiri
    // (Ikuti Sistem / Speaker HP / Bluetooth), diterapkan lewat
    // AudioOutputRouter.setPreferredDevice ke MediaPlayer pemutar
    // kita. Untuk aplikasi LAIN, Android mengunci pengaturannya ke
    // sistem/OEM (izin MODIFY_AUDIO_ROUTING berlevel
    // signature|privileged) — yang bisa kami sediakan di HP Samsung
    // hanyalah tombol pintasan ke Suara Aplikasi Terpisah bawaannya,
    // selain Mode Lanjutan di bawah.
    private fun bindAudioSeparator() {
        fun refreshBluetoothStatus() {
            val name = AudioOutputRouter.connectedBluetoothName(this)
            val text = when {
                name != null -> "Perangkat Bluetooth tersambung: $name"
                prefs.playerOutputMode == AudioOutputRouter.MODE_BLUETOOTH ->
                    "Belum ada perangkat Bluetooth yang tersambung. Pilihan Bluetooth tetap tersimpan dan berlaku begitu Bluetooth tersambung."
                else -> "Belum ada perangkat Bluetooth yang tersambung."
            }
            b.tvBluetoothStatus.text = text
            b.tvBluetoothStatus.contentDescription = text
        }

        when (prefs.playerOutputMode) {
            AudioOutputRouter.MODE_SPEAKER -> b.rbOutputSpeaker.isChecked = true
            AudioOutputRouter.MODE_BLUETOOTH -> b.rbOutputBluetooth.isChecked = true
            else -> b.rbOutputSystem.isChecked = true
        }
        b.rbOutputSystem.contentDescription = "Keluaran pemutar musik: Ikuti Sistem, bawaan"
        b.rbOutputSpeaker.contentDescription = "Keluaran pemutar musik: Speaker HP"
        b.rbOutputBluetooth.contentDescription = "Keluaran pemutar musik: Bluetooth"

        b.rgPlayerOutput.setOnCheckedChangeListener { _, checkedId ->
            val mode = when (checkedId) {
                b.rbOutputSpeaker.id -> AudioOutputRouter.MODE_SPEAKER
                b.rbOutputBluetooth.id -> AudioOutputRouter.MODE_BLUETOOTH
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
            b.btnSeparateAppSound.visibility = android.view.View.VISIBLE
            b.btnSeparateAppSound.setOnClickListener {
                try {
                    startActivity(samsungIntent)
                } catch (t: Throwable) {
                    Toast.makeText(this, "Halaman Suara Aplikasi Terpisah tidak bisa dibuka di HP ini.", Toast.LENGTH_SHORT).show()
                }
            }
            b.tvSeparateAppSoundNote.text =
                "Untuk mengatur keluaran suara APLIKASI LAIN (misalnya TalkBack tetap di speaker sementara aplikasi musik lain di Bluetooth), pakai tombol di atas: itu membuka Suara Aplikasi Terpisah, fitur bawaan Samsung. Pengaturannya dilakukan di sana, bukan di aplikasi ini. Atau pakai Mode Lanjutan di bawah, yang bekerja dari aplikasi ini."
        } else {
            b.btnSeparateAppSound.visibility = android.view.View.GONE
            b.tvSeparateAppSoundNote.text =
                "HP ini tidak menyediakan Suara Aplikasi Terpisah (fitur bawaan Samsung). Untuk aplikasi lain, pakai Mode Lanjutan di bawah ini."
        }
        b.tvSeparateAppSoundNote.contentDescription = b.tvSeparateAppSoundNote.text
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
    private fun bindSplitAdvanced() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            b.tvSplitAdvIntro.text =
                "Mode Lanjutan membutuhkan Android 12 atau lebih baru, karena jalan sambungan ADB nirkabel dan aturan suara per aplikasi yang dipakainya baru tersedia sejak Android 12. HP ini menjalankan Android yang lebih lama, jadi mode ini belum bisa dipakai di HP ini. Pilihan keluaran pemutar musik aplikasi ini di atas tetap bisa dipakai."
            b.tvSplitAdvIntro.contentDescription = b.tvSplitAdvIntro.text
            b.llSplitAdv.visibility = android.view.View.GONE
            return
        }
        b.llSplitAdv.visibility = android.view.View.VISIBLE
        b.tvSplitAdvIntro.text =
            "Mode ini memisahkan suara aplikasi lain satu per satu: aplikasi yang Anda centang ke speaker HP tetap di speaker, yang dicentang ke Bluetooth tetap di Bluetooth, sisanya mengikuti sistem. Caranya meniru aplikasi SplitAudio yang terbukti bekerja: sebuah pembantu kecil berjalan dengan hak pengatur sistem (shell) dan memasang aturan keluaran per aplikasi. Hak itu didapat lewat sambungan ADB bawaan ke HP sendiri (Debugging Nirkabel, disambungkan satu kali dengan kode penyambungan — tidak perlu memasang Shizuku), atau lewat Shizuku bila Anda memasangnya. Sifatnya masih percobaan dan hasilnya bisa berbeda menurut merek HP. Bila pembantu berhenti, semua suara kembali seperti semula."
        b.tvSplitAdvIntro.contentDescription = b.tvSplitAdvIntro.text

        // Petunjuk alur pairing BARU (notifikasi), langkah demi langkah.
        val steps = "Cara menyambungkan ADB (satu kali saja):\n" +
            "1. Ketuk tombol Sambungkan ADB di bawah. Aplikasi memasang notifikasi berisi kolom kode, lalu membuka Pengaturan Pengembang.\n" +
            "2. Di sana buka Debugging Nirkabel dan nyalakan. Lalu ketuk \"Sambungkan perangkat dengan kode penyambungan\" sampai kode 6 angka tampil.\n" +
            "3. JANGAN keluar dari layar kode itu. Tarik tirai notifikasi dari atas layar, ketik kode 6 angka itu di kolom pada notifikasi PLA Manajer, lalu ketuk Kirim Kode.\n" +
            "4. Aplikasi memasangkan dan menyambung sendiri di latar. Hasilnya diberitahu lewat notifikasi; sesudah tersambung, kembali ke layar ini.\n" +
            "Bila Debugging Nirkabel belum menyala, tombol itu tetap membuka Pengaturan Pengembang — nyalakan dulu di sana, tampilkan kodenya, lalu isi lewat notifikasi seperti di atas."
        b.tvPairingSteps.text = steps
        b.tvPairingSteps.contentDescription = steps

        // Saklar pengaktifan fitur (permintaan Lutfi 2026-12-06):
        // menyala = kartu Pemisah Suara tampil di Beranda, seperti
        // fitur sistem; dari kartu itu layanan dinyalakan/dimatikan.
        b.swSplitCard.isChecked = prefs.audioSplitCardEnabled
        b.swSplitCard.contentDescription = "Aktifkan Mode Lanjutan, kartu Pemisah Suara di Beranda"
        b.swSplitCard.setOnCheckedChangeListener { _, on ->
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
            val bt = prefs.audioSplitBtPkgs.size
            return if (!prefs.audioSplitEnabled) "Status: Pemisahan suara NONAKTIF: saklar mati."
            else "Status: Pemisahan suara AKTIF — $s aplikasi di speaker HP, $bt aplikasi di speaker Bluetooth."
        }

        fun refreshStatusLine() {
            val t = splitSummary()
            b.tvSplitStatusLine.text = t
            b.tvSplitStatusLine.contentDescription = t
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
                    b.tvAdbStatus.text = adbText; b.tvAdbStatus.contentDescription = adbText
                    b.tvShizukuStatus.text = shizukuText; b.tvShizukuStatus.contentDescription = shizukuText
                    val paired = RouteAdb.paired()
                    b.btnAdbPair.text = if (paired) "Sambung Ulang ADB" else "Sambungkan ADB (Pairing)"
                    b.btnAdbPair.contentDescription = if (paired)
                        "Sambung ulang ADB bawaan" else "Sambungkan ADB bawaan: pasang notifikasi kolom kode dan buka Pengaturan Pengembang"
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
        // layar ini hanya menampilkan dua baris kelompok berisi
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
            b.tvSplitSpeakerSummary.text = s
            b.llSplitGroupSpeaker.contentDescription =
                "Aplikasi di speaker HP. $s. Ketuk untuk memilih aplikasi di speaker HP."
            val bt = groupSummary(prefs.audioSplitBtPkgs)
            b.tvSplitBtSummary.text = bt
            b.llSplitGroupBt.contentDescription =
                "Aplikasi di speaker Bluetooth. $bt. Ketuk untuk memilih aplikasi di speaker Bluetooth."
        }

        b.llSplitGroupSpeaker.setOnClickListener {
            startActivity(Intent(this, SplitAppPickerActivity::class.java)
                .putExtra(SplitAppPickerActivity.EXTRA_GROUP, SplitAppPickerActivity.GROUP_SPEAKER))
        }
        b.llSplitGroupBt.setOnClickListener {
            startActivity(Intent(this, SplitAppPickerActivity::class.java)
                .putExtra(SplitAppPickerActivity.EXTRA_GROUP, SplitAppPickerActivity.GROUP_BT))
        }

        refreshGroupSummaries()
        refreshAction = { refreshConnStatus(); refreshStatusLine(); refreshGroupSummaries() }

        // ---- saklar utama ----
        b.swAudioSplit.isChecked = prefs.audioSplitEnabled
        b.swAudioSplit.contentDescription = "Pisahkan suara aplikasi, saklar utama Mode Lanjutan"
        b.swAudioSplit.setOnCheckedChangeListener { _, on ->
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
        b.btnAdbPair.setOnClickListener {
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
                startNotificationPairing()
            }
        }
        b.btnWirelessSettings.setOnClickListener { openDeveloperSettings() }
        // Cadangan terakhir: dialog isi kode di dalam aplikasi (alur lama).
        b.btnPairInApp.setOnClickListener {
            showAdbPairingDialog { refreshConnStatus(); if (prefs.audioSplitEnabled) applySplit(announce = false) }
        }

        // ---- tombol Shizuku ----
        b.btnShizuku.setOnClickListener {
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
        b.btnSplitStatus.setOnClickListener {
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
                    else -> "Status: saklar menyala tetapi pembantu belum berjalan. Buka lagi layar ini atau ganti satu centang untuk menyalakannya."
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
                    b.tvSplitStatus.text = text
                    b.tvSplitStatus.contentDescription = text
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

    // ===== ALUR PAIRING BARU: kode diisi lewat NOTIFIKASI =====

    /** Buka layar Opsi Pengembang di Pengaturan Android. */
    private fun openDeveloperSettings() {
        try {
            startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS))
        } catch (_: Throwable) {
            try { startActivity(Intent(android.provider.Settings.ACTION_SETTINGS)) }
            catch (_: Throwable) { Toast.makeText(this, "Pengaturan Pengembang tidak bisa dibuka di HP ini.", Toast.LENGTH_SHORT).show() }
        }
    }

    /**
     * Alur utama menyambungkan ADB (permintaan Lutfi 2026-12-06):
     * aplikasi TIDAK menyuruh mengisi apa pun di dalam aplikasi.
     * Ia memasang notifikasi berisi kolom kode, lalu langsung
     * mengarahkan pengguna ke layar Opsi Pengembang / Debugging
     * Nirkabel. Kode diketik di notifikasi selagi jendela kode tetap
     * terbuka; pemasangan berjalan di latar dan hasilnya diberitahu
     * lewat notifikasi. Izin notifikasi (Android 13+) diminta dulu
     * bila belum ada, karena tanpa itu kolom kodenya tidak tampil.
     */
    private fun startNotificationPairing() {
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            Toast.makeText(this,
                "Alur sambungan ini mengisi kode lewat notifikasi, jadi aplikasi perlu izin notifikasi. Izinkan pada permintaan yang muncul, lalu alur dilanjutkan otomatis.",
                Toast.LENGTH_LONG).show()
            notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            return
        }
        launchNotificationPairing()
    }

    private fun launchNotificationPairing() {
        AdbPairingNotifier.showCodeEntry(this)
        Toast.makeText(this,
            "Notifikasi berisi kolom kode sudah dipasang. Sekarang dibuka Pengaturan Pengembang: buka Debugging Nirkabel, nyalakan, tampilkan kode penyambungan, lalu tarik tirai notifikasi dan ketik kodenya di notifikasi PLA Manajer — jangan keluar dari layar kode itu.",
            Toast.LENGTH_LONG).show()
        openDeveloperSettings()
    }

    /**
     * CADANGAN TERAKHIR — dialog penyambungan ADB lama: kode 6 angka
     * diketik di DALAM aplikasi. Dipertahankan hanya sebagai cadangan
     * (mis. izin notifikasi ditolak); alur utamanya adalah kolom kode
     * di notifikasi, karena keluar dari jendela kode di Debugging
     * Nirkabel untuk membuka dialog ini biasanya membatalkan
     * penyambungan. Port ditemukan otomatis lewat mDNS selama jendela
     * kode terbuka; ada isian port manual sebagai cadangan.
     */
    private fun showAdbPairingDialog(onConnected: () -> Unit) {
        val container = android.widget.LinearLayout(this)
        container.orientation = android.widget.LinearLayout.VERTICAL
        val pad = (16 * resources.displayMetrics.density).toInt()
        container.setPadding(pad, pad / 2, pad, 0)

        val tvSteps = android.widget.TextView(this)
        tvSteps.text = "Ini alur CADANGAN. Alur utama yang disarankan adalah tombol Sambungkan ADB (kode diisi lewat notifikasi, tanpa keluar dari jendela kode).\n" +
            "Langkah cadangan:\n" +
            "1. Buka Pengaturan Pengembang, buka Debugging Nirkabel, dan nyalakan.\n" +
            "2. Di halaman Debugging Nirkabel, ketuk \"Sambungkan perangkat dengan kode penyambungan\". Jendela berisi kode 6 angka dan nomor port akan tampil.\n" +
            "3. Kembali ke sini SECEPATNYA (jendela kode bisa tertutup dan kodenya kedaluwarsa), ketik kode 6 angka itu di bawah ini, lalu ketuk Pasangkan. Port terisi otomatis bila ditemukan; bila tidak, ketik juga nomor port dari jendela kode itu."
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
            .setTitle("Sambungkan ADB (Cadangan)")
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
}
