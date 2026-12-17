package com.pla.manajer

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.provider.OpenableColumns
import android.view.View
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.pla.manajer.databinding.ActivityMainBinding
import com.pla.manajer.ui.GlobalEqualizerActivity
import com.pla.manajer.util.CompletionSound
import com.pla.manajer.util.LastQueueStore
import com.pla.manajer.util.MediaScannerHelper
import com.pla.manajer.util.MusicPlaybackService
import com.pla.manajer.util.NotificationHelper
import com.pla.manajer.util.PlaMediaPlayer
import com.pla.manajer.util.Prefs
import com.pla.manajer.util.StorageHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

class MainActivity : AppCompatActivity() {
    private lateinit var b: ActivityMainBinding
    private lateinit var prefs: Prefs

    companion object {
        // Bilah pemutar terakhir ditutup pengguna untuk SESI ini
        // (tombol tutup pada bilah, permintaan Lutfi 2026-12-11):
        // bilah sembunyi sampai lagu LAIN diputar. Saklar Pengaturan
        // "Tampilkan Pemutar Terakhir di Beranda" tetap pengatur
        // permanennya. Keadaan ini sengaja hanya di memori proses.
        var homeMiniDismissedPath: String = ""
    }

    private val pickImageLauncher = registerForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        uri?.let { handleSelectedFile(it, ImageEditorActivity::class.java) }
    }
    private val pickAudioLauncher = registerForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        uri?.let { handleSelectedFile(it, AudioEditorActivity::class.java) }
    }

    // ===== IZIN PENYIMPANAN SAAT PERTAMA DIBUKA (ronde uji HP) =====
    // Dulu izin baru diminta saat pengguna mengetuk Memori Telepon/Kartu
    // SD (di FileManagerActivity). Sekarang diminta di Beranda pada
    // peluncuran pertama, dengan penjelasan dulu; mengetuk kartu memori
    // sesudahnya tidak lagi memicu permintaan izin.
    private val mediaPermLauncher = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        maybeRequestAllFilesAccess()
    }
    private val allFilesPermLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { }

    private fun storageAccessComplete(): Boolean {
        val allFiles = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R)
            Environment.isExternalStorageManager()
        else checkSelfPermission(android.Manifest.permission.READ_EXTERNAL_STORAGE) == android.content.pm.PackageManager.PERMISSION_GRANTED
        val media = if (android.os.Build.VERSION.SDK_INT >= 33) listOf(
            android.Manifest.permission.READ_MEDIA_IMAGES,
            android.Manifest.permission.READ_MEDIA_AUDIO,
            android.Manifest.permission.READ_MEDIA_VIDEO
        ).all { checkSelfPermission(it) == android.content.pm.PackageManager.PERMISSION_GRANTED } else true
        return allFiles && media
    }

    private fun requestStorageAccessOnFirstLaunch() {
        if (storageAccessComplete()) return
        if (prefs.storagePermRequested) return
        prefs.storagePermRequested = true
        androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle("Izin Penyimpanan")
            .setMessage("PLA Manajer perlu izin membaca memori telepon dan kartu SD agar bisa menampilkan berkas, gambar, audio, video, dokumen, dan unduhanmu. Izin ini diminta sekali di awal, supaya nanti membuka Memori Telepon atau Kartu SD langsung jalan tanpa ditanya lagi.")
            .setPositiveButton("Izinkan") { _, _ -> doRequestStorageAccess() }
            .setNegativeButton("Nanti Saja", null)
            .show()
    }

    private fun doRequestStorageAccess() {
        when {
            android.os.Build.VERSION.SDK_INT >= 33 -> mediaPermLauncher.launch(arrayOf(
                android.Manifest.permission.READ_MEDIA_IMAGES,
                android.Manifest.permission.READ_MEDIA_AUDIO,
                android.Manifest.permission.READ_MEDIA_VIDEO
            ))
            android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R -> maybeRequestAllFilesAccess()
            else -> mediaPermLauncher.launch(arrayOf(
                android.Manifest.permission.READ_EXTERNAL_STORAGE,
                android.Manifest.permission.WRITE_EXTERNAL_STORAGE
            ))
        }
    }

    private fun maybeRequestAllFilesAccess() {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R && !Environment.isExternalStorageManager()) {
            try {
                allFilesPermLauncher.launch(Intent(android.provider.Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION).apply { data = Uri.parse("package:$packageName") })
            } catch (_: Exception) {
                try { allFilesPermLauncher.launch(Intent(android.provider.Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)) } catch (_: Exception) {}
            }
        }
    }

    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        b = ActivityMainBinding.inflate(layoutInflater)
        setContentView(b.root)
        prefs = Prefs(this)
        PlaMediaPlayer.init(this)

        b.cardInternal.setOnClickListener { openFileManager(Environment.getExternalStorageDirectory().absolutePath) }
        b.cardSdCard.setOnClickListener { openSdCard() }
        b.cardImages.setOnClickListener { openMedia("IMAGE") }
        b.cardAudio.setOnClickListener { openMedia("AUDIO") }
        b.cardVideos.setOnClickListener { openMedia("VIDEO") }
        b.cardDocuments.setOnClickListener { openMedia("DOC") }
        b.cardDownloads.setOnClickListener { openFileManager(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS).absolutePath) }
        b.cardApps.setOnClickListener { startActivity(Intent(this, AppManagerActivity::class.java)) }
        b.cardProjects.setOnClickListener { startActivity(Intent(this, ProjectManagerActivity::class.java)) }
        b.cardFavorites.setOnClickListener { startActivity(Intent(this, FavoritesActivity::class.java)) }
        b.cardTrash.setOnClickListener { startActivity(Intent(this, TrashActivity::class.java)) }
        b.cardSettings.setOnClickListener { startActivity(Intent(this, SettingsActivity::class.java)) }
        b.cardCloud.setOnClickListener { startActivity(Intent(this, CloudActivity::class.java)) }
        b.cardGithub.setOnClickListener { startActivity(Intent(this, GithubBuilderActivity::class.java)) }
        b.cardEditImage.setOnClickListener { pickImageLauncher.launch("image/*") }
        b.cardEditAudio.setOnClickListener { pickAudioLauncher.launch("audio/*") }
        b.cardEditVideo.setOnClickListener { startActivity(Intent(this, VideoEditorActivity::class.java)) }
        b.cardTxtPdf.setOnClickListener { startActivity(Intent(this, TxtPdfActivity::class.java)) }
        b.cardGlobalEq.setOnClickListener { startActivity(Intent(this, GlobalEqualizerActivity::class.java)) }
        // Pemisah Suara berdiri sendiri: tombol grid ini membuka layar
        // Pemisah Suara penuhnya sendiri. ATURAN BERANDA (Lutfi,
        // ditegaskan lagi 2026-12-06): fitur yang BELUM diaktifkan
        // tidak tampil di Beranda — tombol ini hanya muncul bila
        // saklar induk "Aktifkan Pemisah Suara" menyala (Pengaturan >
        // Suara dan Equalizer, atau layar Pemisah Suara; kunci Prefs
        // yang sama). Keadaannya diselaraskan di onResume.
        b.cardAudioSplitButton.setOnClickListener { startActivity(Intent(this, AudioSplitActivity::class.java)) }

        b.btnRefresh.setOnClickListener { refreshFromButton() }

        // ===== BILAH MINI PEMUTAR TERAKHIR DI BERANDA =====
        // Pengingat putar (permintaan Lutfi 2026-12-06): tombol
        // pemutar kecil di bawah kanan berisi lagu yang terakhir
        // diputar — ketuk judul/bilahnya membuka pemutar penuh,
        // ketuk tombolnya memutar/menjeda atau melanjutkan lagu
        // terakhir dari posisi tersimpan. Keadaan putar/jeda
        // mengikuti siaran MusicPlaybackService.
        b.miniPlayerHome.setOnClickListener { openFullPlayerFromHome() }
        b.miniHomeText.setOnClickListener { openFullPlayerFromHome() }
        b.btnMiniHomePrev.setOnClickListener { onHomeMiniSkipClicked(-1) }
        b.btnMiniHomePlay.setOnClickListener { onHomeMiniPlayClicked() }
        b.btnMiniHomeNext.setOnClickListener { onHomeMiniSkipClicked(1) }
        b.btnMiniHomeClose.setOnClickListener {
            // Tutup untuk sesi ini saja: sembunyi sampai lagu lain
            // diputar; putar yang sedang berjalan tidak dihentikan.
            homeMiniDismissedPath = PlaMediaPlayer.currentFile?.absolutePath ?: prefs.lastPlayedPath
            refreshMiniPlayer()
        }
        try {
            val f = IntentFilter().apply {
                addAction(AudioPlayerActivity.ACTION_STATE_CHANGED)
                addAction(AudioPlayerActivity.ACTION_FINISHED)
            }
            ContextCompat.registerReceiver(this, homeMiniStateReceiver, f, ContextCompat.RECEIVER_NOT_EXPORTED)
            homeMiniReceiverRegistered = true
        } catch (_: Exception) {}

        refreshStorageInfo()
        loadCategoryStats()
        // Alur izin awal (permintaan Lutfi 2026-12-10): pada PEMASANGAN
        // BARU, halaman Izin Aplikasi tampil sekali dan mengumpulkan
        // SEMUA izin di awal — dialog izin penyimpanan lama di bawah
        // dilewati untuk peluncuran itu karena halaman izin sudah
        // memuat izin penyimpanannya. Pemasangan lama yang naik versi
        // tidak diganggu: penandanya dianggap selesai diam-diam dan
        // halaman izin dibuka dari Pengaturan > Izin Aplikasi.
        if (!maybeShowPermissionOnboarding()) requestStorageAccessOnFirstLaunch()
    }

    /**
     * Mengembalikan true bila halaman Izin Aplikasi baru saja
     * diluncurkan (pemasangan baru). Penanda [Prefs.permOnboardingDone]
     * selalu ditulis pada pemeriksaan pertama, jadi halaman ini tidak
     * pernah muncul otomatis dua kali. Pemasangan baru dikenali dari
     * waktu pasang == waktu perbarui pada info paket.
     */
    private fun maybeShowPermissionOnboarding(): Boolean {
        if (prefs.permOnboardingDone) return false
        prefs.permOnboardingDone = true
        val freshInstall = try {
            val info = packageManager.getPackageInfo(packageName, 0)
            info.firstInstallTime == info.lastUpdateTime
        } catch (_: Exception) { false }
        if (!freshInstall) return false
        // Halaman izin memuat izin penyimpanan juga, jadi dialog izin
        // penyimpanan lama ditandai sudah diminta untuk pemasangan ini.
        prefs.storagePermRequested = true
        startActivity(Intent(this, PermissionsActivity::class.java))
        return true
    }

    override fun onDestroy() {
        if (homeMiniReceiverRegistered) {
            try { unregisterReceiver(homeMiniStateReceiver) } catch (_: Exception) {}
            homeMiniReceiverRegistered = false
        }
        super.onDestroy()
    }

    private var homeMiniReceiverRegistered = false

    // Penyembuhan angka antrean bilah mini (tindak lanjut keluhan
    // Lutfi 2026-12-11): catatan lama hanya berisi satu lagu tanpa
    // konteks, jadi angka "Lagu X dari N" membeku di 1 walau foldernya
    // berisi 900+ lagu. Selama angkanya masih 1, bilah mini memulihkan
    // konteksnya sendiri dari folder lagu itu di latar (sekali jalan
    // per lagu; lagu yang foldernya memang satu lagu diingat supaya
    // tidak dicacah berulang tiap siaran keadaan).
    private var homeMiniHealInFlightPath = ""
    private var homeMiniHealSinglePath = ""

    /** Siaran keadaan putar dari MusicPlaybackService: segarkan
     * bilah mini Beranda supaya ikon dan judulnya selalu sebenarnya. */
    private val homeMiniStateReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            when (intent?.action) {
                AudioPlayerActivity.ACTION_STATE_CHANGED,
                AudioPlayerActivity.ACTION_FINISHED -> refreshMiniPlayer()
            }
        }
    }

    /**
     * Segarkan bilah mini Pemutar Terakhir. Syarat tampil: saklar
     * "Pemutar Terakhir di Beranda" menyala DAN (pemutar masih hidup
     * di proses ini ATAU ada simpanan lagu terakhir yang berkasnya
     * masih ada). Saklar mati = bilah tidak muncul sama sekali.
     */
    private fun refreshMiniPlayer() {
        val current = PlaMediaPlayer.currentFile
        val savedPath = prefs.lastPlayedPath
        val savedFile = if (savedPath.isNotEmpty()) File(savedPath) else null
        val hasSaved = savedFile != null && savedFile.exists()
        val currentPath = current?.absolutePath ?: savedPath
        // Ditutup pengguna untuk sesi ini: tetap sembunyi selama
        // lagunya masih lagu yang sama; lagu lain yang diputar
        // membatalkan penutupan itu dan bilah muncul lagi.
        if (homeMiniDismissedPath.isNotEmpty() && currentPath != homeMiniDismissedPath) {
            homeMiniDismissedPath = ""
        }
        if (!prefs.showHomeMiniPlayer || (current == null && !hasSaved) ||
            (homeMiniDismissedPath.isNotEmpty() && currentPath == homeMiniDismissedPath)
        ) {
            b.miniPlayerHome.visibility = View.GONE
            setHomeBottomPadding(false)
            return
        }
        val title: String
        val playing: Boolean
        if (current != null) {
            title = current.name
            playing = PlaMediaPlayer.isPlaying
        } else {
            title = prefs.lastPlayedTitle.ifEmpty { savedFile!!.name }
            playing = false
        }
        // Kedudukan antrean dari konteks tersimpan (diperbarui layanan
        // tiap lagu berganti) — baris kedua bilah, menggantikan
        // pengulangan judul yang dulu terbaca dua-tiga kali.
        val total = prefs.lastQueueTotal
        // Angka masih 1 (atau belum ada): catatan lama tanpa konteks.
        // Sembuhkan dari folder lagu itu di latar — pengguna tidak
        // boleh diharuskan memutar ulang manual dari folder/kategori
        // hanya supaya jumlahnya benar.
        if (total <= 1) healHomeMiniQueue(currentPath)
        val queueLine = if (total > 0) "Lagu ${prefs.lastQueueIndex + 1} dari $total" else ""
        b.miniPlayerHome.visibility = View.VISIBLE
        setHomeBottomPadding(true)
        b.tvMiniHomeTitle.text = title
        b.tvMiniHomeQueue.text = queueLine
        b.tvMiniHomeQueue.visibility = if (queueLine.isEmpty()) View.GONE else View.VISIBLE
        // Satu pengumuman TalkBack untuk seluruh blok teks: judul
        // disebut SATU kali, lalu kedudukan antreannya.
        b.miniHomeText.contentDescription =
            "Pemutar terakhir: $title." + (if (queueLine.isNotEmpty()) " $queueLine." else "") +
                " Ketuk untuk membuka pemutar."
        b.btnMiniHomePlay.setImageResource(if (playing) R.drawable.ic_pause else R.drawable.ic_play)
        b.btnMiniHomePlay.contentDescription = if (playing) "Jeda" else "Putar"
    }

    /**
     * Sembuhkan konteks antrean bilah mini dari folder lagu [path]
     * (catatan lama satu lagu). Berjalan di latar; sesudahnya bilah
     * disegarkan sehingga angka "Lagu X dari N" langsung sebenarnya.
     * Folder yang memang hanya berisi satu lagu diingat di
     * [homeMiniHealSinglePath] supaya tidak dicacah berulang-ulang.
     */
    private fun healHomeMiniQueue(path: String) {
        if (path.isEmpty() || !File(path).exists()) return
        if (homeMiniHealInFlightPath == path || homeMiniHealSinglePath == path) return
        homeMiniHealInFlightPath = path
        lifecycleScope.launch {
            val restored = withContext(Dispatchers.IO) {
                try { LastQueueStore.restoreQueue(this@MainActivity, path) } catch (_: Exception) { null }
            }
            homeMiniHealInFlightPath = ""
            // Sesi yang sedang berjalan (putar/jeda) ikut dinaikkan
            // menjadi antrean utuh di tempat — tidak ada jalur yang
            // memegang antrean satu lagu terpisah dari sesi yang sama.
            if (restored != null && restored.first.size > 1 &&
                PlaMediaPlayer.currentFile?.absolutePath == path
            ) {
                sendUpdateQueue(restored.first, restored.second)
            }
            if (restored == null || restored.first.size <= 1) {
                homeMiniHealSinglePath = path
            } else if (homeMiniHealSinglePath == path) {
                homeMiniHealSinglePath = ""
            }
            refreshMiniPlayer()
        }
    }

    /** Bilah mengambang menutupi sudut isi Beranda; beri ruang bawah
     * tambahan pada isi hanya selama bilahnya tampil. */
    private fun setHomeBottomPadding(barShown: Boolean) {
        val d = resources.displayMetrics.density
        val side = (16 * d).toInt()
        b.homeContent.setPadding(side, side, side, if (barShown) (96 * d).toInt() else side)
    }

    /** Ketuk tombol putar/jeda bilah mini: pemutar hidup = putar/jeda
     * seperti biasa; pemutar belum hidup = lanjutkan dari simpanan —
     * antrean UTUH dipulihkan dari konteksnya (folder asal / daftar
     * eksplisit), bukan satu lagu seperti dulu (keluhan Lutfi
     * 2026-12-11: folder 64 lagu terbaca 1). Sumber hilang = jatuh
     * jujur ke satu lagu. */
    private fun onHomeMiniPlayClicked() {
        val currentFile = PlaMediaPlayer.currentFile
        if (currentFile != null && (PlaMediaPlayer.isPlaying || prefs.lastQueueTotal > 1)) {
            sendPlayerCommand(NotificationHelper.ACTION_PLAY_PAUSE)
            b.btnMiniHomePlay.postDelayed({ refreshMiniPlayer() }, 400)
            return
        }
        // Pemutar belum hidup, ATAU hidup tetapi antreannya masih satu
        // lagu warisan catatan lama (sedang jeda): pulihkan antrean
        // UTUH dari konteks/foldernya dan mulai dari titik terakhir,
        // supaya lagu berikutnya benar-benar ada — bukan sekadar
        // melanjutkan antrean satu lagu itu.
        val path = currentFile?.absolutePath ?: prefs.lastPlayedPath
        if (path.isEmpty() || !File(path).exists()) { refreshMiniPlayer(); return }
        val startPosition = if (currentFile != null) PlaMediaPlayer.getCurrentPosition()
            else prefs.lastPlayedPosition
        lifecycleScope.launch {
            val restored = withContext(Dispatchers.IO) {
                try { LastQueueStore.restoreQueue(this@MainActivity, path) } catch (_: Exception) { null }
            }
            val queue = restored?.first ?: listOf(path)
            val index = restored?.second ?: 0
            if (currentFile != null) {
                // Sesi yang sama dinaikkan menjadi antrean utuh di
                // tempat lalu dilanjutkan — pemutarnya satu, lagu dan
                // titik jedanya tidak dimulai ulang.
                sendUpdateQueue(queue, index)
                sendPlayerCommand(MusicPlaybackService.CMD_RESUME)
            } else {
                val i = Intent(this@MainActivity, MusicPlaybackService::class.java).apply {
                    action = MusicPlaybackService.CMD_PLAY_LIST
                    putStringArrayListExtra(MusicPlaybackService.EXTRA_PATHS, ArrayList(queue))
                    putExtra(MusicPlaybackService.EXTRA_START_INDEX, index)
                    putExtra(MusicPlaybackService.EXTRA_START_POSITION, startPosition)
                }
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) startForegroundService(i) else startService(i)
            }
            b.btnMiniHomePlay.postDelayed({ refreshMiniPlayer() }, 400)
        }
    }

    /** Ketuk Sebelumnya/Berikutnya bilah mini (keluhan Lutfi
     * 2026-12-17: lagu sudah sampai nomor 25, pencet lagu sebelumnya
     * tidak bisa — bilah mini memang belum punya tombolnya, dan
     * layanan yang sudah berhenti sendiri kehilangan antreannya).
     * Pemutar masih hidup: perintah dikirim ke layanan yang sama
     * (layanan memulihkan antreannya sendiri bila instansinya baru).
     * Pemutar belum hidup: antrean UTUH dipulihkan dari konteksnya
     * dan lagu tujuan langsung diputar — kedudukan bergerak satu
     * dari nomor yang sedang tampil, bukan kembali ke nomor satu. */
    private fun onHomeMiniSkipClicked(delta: Int) {
        if (PlaMediaPlayer.currentFile != null) {
            sendPlayerCommand(
                if (delta < 0) NotificationHelper.ACTION_PREV
                else NotificationHelper.ACTION_NEXT
            )
            b.btnMiniHomePlay.postDelayed({ refreshMiniPlayer() }, 400)
            return
        }
        val path = prefs.lastPlayedPath
        if (path.isEmpty() || !File(path).exists()) { refreshMiniPlayer(); return }
        lifecycleScope.launch {
            val restored = withContext(Dispatchers.IO) {
                try { LastQueueStore.restoreQueue(this@MainActivity, path) } catch (_: Exception) { null }
            }
            val queue = restored?.first ?: listOf(path)
            val index = restored?.second ?: 0
            val target = when {
                queue.size <= 1 -> 0
                prefs.playerShuffle -> queue.indices.random()
                delta < 0 -> if (index > 0) index - 1 else queue.size - 1
                else -> if (index < queue.size - 1) index + 1 else 0
            }
            val i = Intent(this@MainActivity, MusicPlaybackService::class.java).apply {
                action = MusicPlaybackService.CMD_PLAY_LIST
                putStringArrayListExtra(MusicPlaybackService.EXTRA_PATHS, ArrayList(queue))
                putExtra(MusicPlaybackService.EXTRA_START_INDEX, target)
            }
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) startForegroundService(i) else startService(i)
            b.btnMiniHomePlay.postDelayed({ refreshMiniPlayer() }, 400)
        }
    }

    /** Naikkan antrean sesi pemutar yang sedang berjalan menjadi
     * [queue] di tempat, tanpa menginterupsi lagu sekarang. */
    private fun sendUpdateQueue(queue: List<String>, index: Int) {
        val i = Intent(this, MusicPlaybackService::class.java).apply {
            action = MusicPlaybackService.CMD_UPDATE_QUEUE
            putStringArrayListExtra(MusicPlaybackService.EXTRA_PATHS, ArrayList(queue))
            putExtra(MusicPlaybackService.EXTRA_START_INDEX, index)
        }
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) startForegroundService(i) else startService(i)
    }

    private fun sendPlayerCommand(action: String) {
        val i = Intent(this, MusicPlaybackService::class.java).apply { this.action = action }
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) startForegroundService(i) else startService(i)
    }

    /** Ketuk judul/bilah mini: buka pemutar penuh pada lagu terakhir
     * dengan antrean UTUH hasil pemulihan konteks (kedudukan lagu
     * dipertahankan lewat "start_index", tanpa rotasi). Bila pemutar
     * belum hidup, posisi tersimpan ikut dikirim supaya pemutar penuh
     * juga melanjutkan dari titik terakhir. */
    private fun openFullPlayerFromHome() {
        val current = PlaMediaPlayer.currentFile
        val path = current?.absolutePath ?: prefs.lastPlayedPath
        if (path.isEmpty() || !File(path).exists()) { refreshMiniPlayer(); return }
        val startPosition = if (current == null) prefs.lastPlayedPosition else 0
        lifecycleScope.launch {
            val restored = withContext(Dispatchers.IO) {
                try { LastQueueStore.restoreQueue(this@MainActivity, path) } catch (_: Exception) { null }
            }
            val queue = restored?.first ?: listOf(path)
            val index = restored?.second ?: 0
            startActivity(Intent(this@MainActivity, AudioPlayerActivity::class.java).apply {
                putStringArrayListExtra("file_paths", ArrayList(queue))
                putExtra("start_path", path)
                putExtra("start_index", index)
                if (current == null) putExtra(AudioPlayerActivity.EXTRA_START_POSITION_MS, startPosition)
            })
        }
    }

    override fun onResume() {
        super.onResume()
        // FIX: Kartu edit HANYA muncul JIKA user sudah mengaktifkannya di Pengaturan
        // Default: SEMUA TERSEMBUNYI (GONE)
        b.cardEditImage.visibility = if (prefs.showImageEditor) View.VISIBLE else View.GONE
        b.cardEditAudio.visibility = if (prefs.showAudioEditor) View.VISIBLE else View.GONE
        b.cardEditVideo.visibility = if (prefs.showVideoEditor) View.VISIBLE else View.GONE
        b.cardTxtPdf.visibility = if (prefs.showTxtPdf) View.VISIBLE else View.GONE
        b.cardGithub.visibility = if (prefs.showGithubBuilder) View.VISIBLE else View.GONE
        // Kartu Beranda yang diatur pengguna di Pengaturan > Tampilan
        // Beranda. Bawaan semuanya tampil; saklar mati = kartu hilang
        // dari Beranda saat Beranda dibuka kembali.
        b.cardCloud.visibility = if (prefs.showHomeCloud) View.VISIBLE else View.GONE
        b.cardTrash.visibility = if (prefs.showHomeTrash) View.VISIBLE else View.GONE
        b.cardFavorites.visibility = if (prefs.showHomeFavorites) View.VISIBLE else View.GONE
        b.cardProjects.visibility = if (prefs.showHomeProjects) View.VISIBLE else View.GONE

        // Tombol Equalizer mengikuti HANYA saklar Pengaturan
        // (showEqualizerOnHome). Keadaan efek equalizer tidak ikut
        // menentukan tampilnya tombol, dan menyembunyikan tombol
        // tidak menghentikan layanan efek (perintah Lutfi 2026-12-11).
        b.cardGlobalEq.visibility =
            if (prefs.showEqualizerOnHome) View.VISIBLE else View.GONE

        // Tombol grid Pemisah Suara mengikuti saklar induk
        // "Aktifkan Pemisah Suara": mati = tombol tidak tampil di
        // Beranda; menyala = tombol tampil. Tombol ini SATU-SATUNYA
        // wujud fitur ini di Beranda (perintah Lutfi 2026-12-06:
        // tidak ada kartu Pemisah Suara di Beranda; saklar layanan
        // hanya ada di layar Pemisah Suara).
        b.cardAudioSplitButton.visibility =
            if (prefs.audioSplitCardEnabled) View.VISIBLE else View.GONE

        // Bilah mini Pemutar Terakhir: keadaan terakhir (lagu, posisi,
        // putar/jeda) diselaraskan tiap Beranda kembali tampil.
        refreshMiniPlayer()

        refreshStorageInfo()
        loadCategoryStats()
    }

    private var storageJob: kotlinx.coroutines.Job? = null

    private fun refreshStorageInfo() {
        // Angka penyimpanan diambil di LATAR, bukan lagi sinkron di
        // utas utama. Cara lama memanggil StorageStatsManager
        // (getTotalBytes/getFreeBytes untuk volume internal DAN kartu
        // SD — empat panggilan IPC ke layanan sistem, plus pencacahan
        // volume) tepat di onResume, jadi SETIAP kembali ke Beranda —
        // dari Equalizer, dari editor audio, dari Memori Telepon /
        // Kartu SD — utas utama tertahan menunggu layanan sistem
        // menjawab sebelum Beranda bisa digambar/dibacakan TalkBack.
        // Itulah jeda "memuat" beberapa detik saat keluar dari layar-
        // layar itu (keluhan Lutfi 2026-12-10). Kini angka terakhir
        // yang tampil tetap di layar dulu, lalu diganti begitu hasil
        // latar tiba — angka akhirnya sama persis.
        storageJob?.cancel()
        storageJob = lifecycleScope.launch {
            val (internal, sd) = withContext(Dispatchers.IO) {
                Pair(
                    StorageHelper.getInternalStorageInfo(this@MainActivity),
                    StorageHelper.getSdCardStorageInfo(this@MainActivity)
                )
            }
            b.tvInternalSize.text = internal
            b.tvSdSize.text = sd
            // Label pembaca layar: nama area + angka terkininya, dibacakan jadi satu.
            b.cardInternal.contentDescription = "Memori Internal, $internal"
            b.cardSdCard.contentDescription = "Kartu SD, $sd"
        }
    }

    private var statsJob: kotlinx.coroutines.Job? = null

    private fun loadCategoryStats() {
        // Serialkan hitung ulang: pekerjaan sebelumnya DIBATALKAN dulu.
        // Sebelumnya onCreate dan onResume sama-sama meluncurkan hitungan
        // tanpa pembatalan, jadi hasil lama bisa selesai belakangan dan
        // menimpa angka terbaru di layar (angka terasa "tidak berubah"
        // setelah saklar tersembunyi diganti). Preferensi saklar dibaca
        // di dalam MediaScannerHelper pada saat hitungan berjalan.
        statsJob?.cancel()
        statsJob = lifecycleScope.launch(Dispatchers.IO) {
            // Keadaan sembunyi ditangkap SEBELUM hitungan berjalan
            // (dipakai pemeriksaan ulang di bawah).
            val hiddenStateAtStart = Prefs(this@MainActivity).let { it.hiddenPaths to it.showHiddenFiles }
            // Metode per koleksi MediaStore (seperti File Manager+):
            // IMAGE/AUDIO/VIDEO dari koleksinya masing-masing, DOC/DOWNLOAD
            // dari lintasan Files — jumlah & ukuran tiap kategori konsisten.
            var all = MediaScannerHelper.getAllCategoryStats(this@MainActivity)
            // Jaminan keadaan sembunyi TERBARU (gejala Lutfi 2026-12-10:
            // sesudah menyembunyikan berkas, angka Beranda tidak
            // bergerak): hitungan di HP berpustaka besar berjalan lama,
            // jadi keadaan sembunyi (isi hidden_paths + saklar titik)
            // diperiksa ulang sesudah hitungan selesai — bila berubah
            // SELAGI hitungan berjalan, hasil pertama sudah basi dan
            // dihitung ulang sekali, supaya angka yang tampil selalu
            // sesuai keadaan sembunyi saat ini, bukan yang lalu.
            val hiddenNow = Prefs(this@MainActivity).let { it.hiddenPaths to it.showHiddenFiles }
            if (hiddenNow != hiddenStateAtStart) {
                all = MediaScannerHelper.getAllCategoryStats(this@MainActivity)
            }
            applyStats(all)
        }
    }

    /**
     * Tombol Segarkan Beranda: angka Beranda selama ini memang dihitung
     * ulang tiap onResume, tetapi hanya dari MediaStore apa adanya —
     * berkas salinan aplikasi lain / kabel data yang belum diindeks
     * pemindai sistem tidak menggerakkan angka sama sekali. Tombol ini
     * memicu pemindaian ulang lebih dulu, lalu menghitung ulang semua
     * kategori dan melaporkan selisih berkas barunya.
     */
    private fun refreshFromButton() {
        b.btnRefresh.isEnabled = false
        statsJob?.cancel()
        statsJob = lifecycleScope.launch {
            try {
                val before = withContext(Dispatchers.IO) {
                    MediaScannerHelper.getAllCategoryStats(this@MainActivity)
                }
                val beforeTotal = before.values.sumOf { it.count }
                com.pla.manajer.util.MediaRescanHelper.rescan(this@MainActivity)
                val after = withContext(Dispatchers.IO) {
                    MediaScannerHelper.getAllCategoryStats(this@MainActivity)
                }
                applyStats(after)
                refreshStorageInfo()
                val added = after.values.sumOf { it.count } - beforeTotal
                Toast.makeText(
                    this@MainActivity,
                    if (added > 0) "Disegarkan — $added berkas baru ditemukan" else "Disegarkan",
                    Toast.LENGTH_SHORT
                ).show()
                CompletionSound.play(this@MainActivity)
            } finally {
                b.btnRefresh.isEnabled = true
            }
        }
    }

    private suspend fun applyStats(all: Map<String, MediaScannerHelper.Stats>) {
            val img = all["IMAGE"] ?: MediaScannerHelper.Stats(0L, 0)
            val aud = all["AUDIO"] ?: MediaScannerHelper.Stats(0L, 0)
            val vid = all["VIDEO"] ?: MediaScannerHelper.Stats(0L, 0)
            val doc = all["DOC"] ?: MediaScannerHelper.Stats(0L, 0)
            val dl = all["DOWNLOAD"] ?: MediaScannerHelper.Stats(0L, 0)

            withContext(Dispatchers.Main) {
                b.tvImageStats.text = "${StorageHelper.formatSize(img.size)} (${img.count})"
                b.tvAudioStats.text = "${StorageHelper.formatSize(aud.size)} (${aud.count})"
                b.tvVideoStats.text = "${StorageHelper.formatSize(vid.size)} (${vid.count})"
                b.tvDocStats.text = "${StorageHelper.formatSize(doc.size)} (${doc.count})"
                b.tvDownloadStats.text = "${StorageHelper.formatSize(dl.size)} (${dl.count})"
                b.tvAppStats.text = "Ketuk untuk lihat"
                // Label pembaca layar untuk kartu kategori: nama + statistiknya.
                b.cardImages.contentDescription = "Gambar, ${b.tvImageStats.text}"
                b.cardAudio.contentDescription = "Audio, ${b.tvAudioStats.text}"
                b.cardVideos.contentDescription = "Video, ${b.tvVideoStats.text}"
                b.cardDocuments.contentDescription = "Dokumen, ${b.tvDocStats.text}"
                b.cardDownloads.contentDescription = "Download, ${b.tvDownloadStats.text}"
                b.cardApps.contentDescription = "Aplikasi, ${b.tvAppStats.text}"
            }
    }

    private fun openFileManager(path: String) { startActivity(Intent(this, FileManagerActivity::class.java).putExtra("initial_path", path)) }
    private fun openMedia(type: String) { startActivity(Intent(this, MediaManagerActivity::class.java).putExtra("media_type", type)) }
    private fun openSdCard() {
        val dirs = getExternalFilesDirs(null)
        if (dirs.size > 1 && dirs[1] != null) { var sd = dirs[1]!!.absolutePath; val idx = sd.indexOf("/Android"); if (idx != -1) sd = sd.substring(0, idx); openFileManager(sd) }
        else Toast.makeText(this, "SD tidak ada", Toast.LENGTH_SHORT).show()
    }
    private fun handleSelectedFile(uri: Uri, targetActivity: Class<*>) {
        try {
            var fileName = "temp_file"
            contentResolver.query(uri, null, null, null, null)?.use { cursor -> val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME); if (cursor.moveToFirst()) fileName = cursor.getString(nameIndex) }
            val tempFile = File(cacheDir, fileName)
            contentResolver.openInputStream(uri)?.use { input -> FileOutputStream(tempFile).use { output -> input.copyTo(output) } }
            startActivity(Intent(this, targetActivity).putExtra("file_path", tempFile.absolutePath))
        } catch (e: Exception) { Toast.makeText(this, "Gagal: ${e.message}", Toast.LENGTH_SHORT).show() }
    }
}