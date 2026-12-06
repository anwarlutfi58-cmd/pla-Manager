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
import com.pla.manajer.service.GlobalEqualizerService
import com.pla.manajer.ui.GlobalEqualizerActivity
import com.pla.manajer.util.CompletionSound
import com.pla.manajer.util.MediaScannerHelper
import com.pla.manajer.util.MusicPlaybackService
import com.pla.manajer.util.NotificationHelper
import com.pla.manajer.util.PlaMediaPlayer
import com.pla.manajer.util.Prefs
import com.pla.manajer.util.RouteAdb
import com.pla.manajer.util.RouteBackends
import com.pla.manajer.util.RouteController
import com.pla.manajer.util.ShizukuRouteBackend
import com.pla.manajer.util.StorageHelper
import kotlin.concurrent.thread
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

class MainActivity : AppCompatActivity() {
    private lateinit var b: ActivityMainBinding
    private lateinit var prefs: Prefs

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

        // ===== KARTU PEMISAH SUARA (Mode Lanjutan) =====
        // Hanya tampil bila saklar "Aktifkan Mode Lanjutan" di layar
        // Pemisah Suara menyala (saklar itu kini tinggal di layar
        // Pemisah Suara sendiri, bukan di Pengaturan). Saklar di
        // kartu ini adalah saklar layanan yang sama dengan saklar
        // utama di layar Pemisah Suara (prefs.audioSplitEnabled), dan
        // mengetuk tombol Buka di kartu membuka layar itu.
        RouteAdb.init(this)
        b.btnSplitOpen.setOnClickListener {
            startActivity(Intent(this, AudioSplitActivity::class.java))
        }
        b.swSplitService.contentDescription = "Layanan Pemisah Suara"
        b.swSplitService.setOnCheckedChangeListener { _, on ->
            if (splitCardSuppress) return@setOnCheckedChangeListener
            prefs.audioSplitEnabled = on
            if (!on) {
                thread { RouteController.stop() }
                Toast.makeText(this, "Layanan pemisah suara dimatikan. Semua aplikasi kembali mengikuti sistem.", Toast.LENGTH_SHORT).show()
                refreshSplitCard()
            } else if (prefs.audioSplitMfConsent == 0) {
                // Persetujuan fokus audio ganda ditanyakan sekali,
                // sama seperti di layar Pemisah Suara.
                androidx.appcompat.app.AlertDialog.Builder(this)
                    .setTitle("Fokus Audio Ganda")
                    .setMessage("Agar pesan suara atau video di aplikasi lain tidak menghentikan musik yang sedang diputar di Bluetooth, Android punya pengaturan bernama fokus audio ganda (beberapa aplikasi boleh bersuara bersamaan). Pembantu pemisah suara bisa menyalakannya untuk Anda. Panggilan telepon tetap menjeda semuanya. Nyalakan fokus audio ganda?")
                    .setPositiveButton("Setuju") { _, _ ->
                        prefs.audioSplitMfConsent = 1
                        applySplitFromCard()
                    }
                    .setNegativeButton("Tidak") { _, _ ->
                        prefs.audioSplitMfConsent = 2
                        applySplitFromCard()
                    }
                    .show()
            } else {
                applySplitFromCard()
            }
        }

        // ===== BILAH MINI PEMUTAR TERAKHIR DI BERANDA =====
        // Pengingat putar (permintaan Lutfi 2026-12-06): tombol
        // pemutar kecil di bawah kanan berisi lagu yang terakhir
        // diputar — ketuk judul/bilahnya membuka pemutar penuh,
        // ketuk tombolnya memutar/menjeda atau melanjutkan lagu
        // terakhir dari posisi tersimpan. Keadaan putar/jeda
        // mengikuti siaran MusicPlaybackService.
        b.miniPlayerHome.setOnClickListener { openFullPlayerFromHome() }
        b.tvMiniHomeTitle.setOnClickListener { openFullPlayerFromHome() }
        b.btnMiniHomePlay.setOnClickListener { onHomeMiniPlayClicked() }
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
        requestStorageAccessOnFirstLaunch()
    }

    override fun onDestroy() {
        if (homeMiniReceiverRegistered) {
            try { unregisterReceiver(homeMiniStateReceiver) } catch (_: Exception) {}
            homeMiniReceiverRegistered = false
        }
        super.onDestroy()
    }

    private var homeMiniReceiverRegistered = false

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
        if (!prefs.showHomeMiniPlayer || (current == null && !hasSaved)) {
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
        b.miniPlayerHome.visibility = View.VISIBLE
        setHomeBottomPadding(true)
        b.tvMiniHomeTitle.text = title
        b.tvMiniHomeTitle.contentDescription = "Buka pemutar, lagu terakhir: $title"
        b.miniPlayerHome.contentDescription = "Pemutar terakhir: $title. Ketuk untuk membuka pemutar."
        b.btnMiniHomePlay.setImageResource(if (playing) R.drawable.ic_pause else R.drawable.ic_play)
        b.btnMiniHomePlay.contentDescription = if (playing) "Jeda $title" else "Putar $title"
    }

    /** Bilah mengambang menutupi sudut isi Beranda; beri ruang bawah
     * tambahan pada isi hanya selama bilahnya tampil. */
    private fun setHomeBottomPadding(barShown: Boolean) {
        val d = resources.displayMetrics.density
        val side = (16 * d).toInt()
        b.homeContent.setPadding(side, side, side, if (barShown) (96 * d).toInt() else side)
    }

    /** Ketuk tombol putar/jeda bilah mini: pemutar hidup = putar/jeda
     * seperti biasa; pemutar belum hidup = lanjutkan lagu terakhir
     * dari simpanan, dari posisi terakhir yang tersimpan. */
    private fun onHomeMiniPlayClicked() {
        if (PlaMediaPlayer.currentFile != null) {
            sendPlayerCommand(NotificationHelper.ACTION_PLAY_PAUSE)
        } else {
            val path = prefs.lastPlayedPath
            if (path.isEmpty() || !File(path).exists()) { refreshMiniPlayer(); return }
            val i = Intent(this, MusicPlaybackService::class.java).apply {
                action = MusicPlaybackService.CMD_PLAY_LIST
                putStringArrayListExtra(MusicPlaybackService.EXTRA_PATHS, arrayListOf(path))
                putExtra(MusicPlaybackService.EXTRA_START_INDEX, 0)
                putExtra(MusicPlaybackService.EXTRA_START_POSITION, prefs.lastPlayedPosition)
            }
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) startForegroundService(i) else startService(i)
        }
        b.btnMiniHomePlay.postDelayed({ refreshMiniPlayer() }, 400)
    }

    private fun sendPlayerCommand(action: String) {
        val i = Intent(this, MusicPlaybackService::class.java).apply { this.action = action }
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) startForegroundService(i) else startService(i)
    }

    /** Ketuk judul/bilah mini: buka pemutar penuh pada lagu terakhir.
     * Bila pemutar belum hidup, posisi tersimpan ikut dikirim supaya
     * pemutar penuh juga melanjutkan dari titik terakhir. */
    private fun openFullPlayerFromHome() {
        val current = PlaMediaPlayer.currentFile
        val path = current?.absolutePath ?: prefs.lastPlayedPath
        if (path.isEmpty() || !File(path).exists()) { refreshMiniPlayer(); return }
        startActivity(Intent(this, AudioPlayerActivity::class.java).apply {
            putStringArrayListExtra("file_paths", arrayListOf(path))
            putExtra("start_path", path)
            if (current == null) putExtra(AudioPlayerActivity.EXTRA_START_POSITION_MS, prefs.lastPlayedPosition)
        })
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

        if (prefs.eqEnabled) {
            b.cardGlobalEq.visibility = View.VISIBLE
        } else {
            b.cardGlobalEq.visibility = View.GONE
            try { stopService(Intent(this, GlobalEqualizerService::class.java)) } catch (_: Exception) {}
        }

        // Tombol grid Pemisah Suara mengikuti saklar induk yang sama
        // dengan kartunya: mati = tombol DAN kartu sama-sama tidak
        // tampil di Beranda; menyala = keduanya tampil.
        b.cardAudioSplitButton.visibility =
            if (prefs.audioSplitCardEnabled) View.VISIBLE else View.GONE

        // Kartu Pemisah Suara: tampil hanya bila fitur diaktifkan di
        // layar Pemisah Suara (dan HP menjalankan Android 12+);
        // statusnya disegarkan tiap Beranda kembali tampil.
        refreshSplitCard()

        // Bilah mini Pemutar Terakhir: keadaan terakhir (lagu, posisi,
        // putar/jeda) diselaraskan tiap Beranda kembali tampil.
        refreshMiniPlayer()

        refreshStorageInfo()
        loadCategoryStats()
    }

    /** Penekan bunyi saklar kartu saat keadaannya diselaraskan dari
     * simpanan (bukan dari ketukan pengguna). */
    private var splitCardSuppress = false

    /**
     * Segarkan kartu Pemisah Suara di Beranda: tampil/sembunyi menurut
     * saklar pengaktifan di layar Pemisah Suara, selaraskan saklar
     * layanan, lalu periksa keadaan layanan + sambungan di latar
     * (termasuk sambung ulang ADB diam-diam dan memastikan pembantu
     * berjalan bila layanan menyala — bootstrap yang sama seperti di
     * layar Pemisah Suara).
     */
    private fun refreshSplitCard() {
        val show = prefs.audioSplitCardEnabled &&
            android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S
        b.cardAudioSplit.visibility = if (show) View.VISIBLE else View.GONE
        if (!show) return
        splitCardSuppress = true
        b.swSplitService.isChecked = prefs.audioSplitEnabled
        splitCardSuppress = false
        thread {
            if (RouteAdb.paired() && !RouteAdb.connected()) {
                if (RouteAdb.ensure(15_000)) RouteAdb.grantSecure()
            }
            val backend = RouteBackends.current()
            if (prefs.audioSplitEnabled && backend != null && RouteController.routerPid() == null) {
                RouteController.apply(applicationContext, prefs)
            }
            val pid = if (prefs.audioSplitEnabled && backend != null) RouteController.routerPid() else null
            val neverSetup = !RouteAdb.paired() && !ShizukuRouteBackend.granted()
            val status = when {
                !prefs.audioSplitEnabled -> "Status: Nonaktif. Nyalakan saklar Layanan Pemisah Suara di kartu ini untuk mengaktifkan."
                backend == null -> "Status: Aktif, tetapi sambungan pengatur sistem belum siap."
                pid != null -> "Status: Aktif (pembantu berjalan, tersambung lewat ${backend.name})."
                else -> "Status: Aktif (tersambung lewat ${backend.name}, pembantu belum berjalan)."
            }
            val conn = when {
                RouteAdb.connected() -> "Sambungan ADB: tersambung (jalur lokal)."
                backend != null -> "Sambungan: ${backend.name} siap."
                RouteAdb.paired() -> "Sambungan ADB: terputus, disambung ulang otomatis saat Beranda dibuka."
                else -> "Sambungan: belum pernah disambungkan."
            }
            val text = "$status $conn"
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                b.tvSplitCardStatus.text = text
                b.tvSplitCardStatus.contentDescription = text
                b.cardAudioSplit.contentDescription = "Kartu Pemisah Suara. $text"
                b.tvSplitCardNote.visibility = if (neverSetup) View.VISIBLE else View.GONE
            }
        }
    }

    /** Terapkan layanan pemisah suara dari kartu Beranda — jalan yang
     * sama dengan saklar utama di layar Pemisah Suara. */
    private fun applySplitFromCard() {
        thread {
            val backend = RouteBackends.current()
            if (backend == null) {
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    Toast.makeText(this,
                        "Belum ada sambungan pengatur sistem. Penyambungan pertama dilakukan di layar Pemisah Suara.",
                        Toast.LENGTH_LONG).show()
                    refreshSplitCard()
                }
                return@thread
            }
            val r = RouteController.apply(applicationContext, prefs)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                Toast.makeText(this,
                    if (r.first == 0) "Layanan pemisah suara diterapkan lewat ${backend.name}. Putar ulang suara aplikasi yang dipilih agar pengalihan berlaku."
                    else "Layanan pemisah suara belum bisa diterapkan (kode ${r.first}). Periksa sambungan lewat menu Pemisah Suara.",
                    Toast.LENGTH_LONG).show()
                refreshSplitCard()
            }
        }
    }

    private fun refreshStorageInfo() {
        b.tvInternalSize.text = StorageHelper.getInternalStorageInfo(this)
        b.tvSdSize.text = StorageHelper.getSdCardStorageInfo(this)
        // Label pembaca layar: nama area + angka terkininya, dibacakan jadi satu.
        b.cardInternal.contentDescription = "Memori Internal, ${b.tvInternalSize.text}"
        b.cardSdCard.contentDescription = "Kartu SD, ${b.tvSdSize.text}"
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
            // Metode per koleksi MediaStore (seperti File Manager+):
            // IMAGE/AUDIO/VIDEO dari koleksinya masing-masing, DOC/DOWNLOAD
            // dari lintasan Files — jumlah & ukuran tiap kategori konsisten.
            val all = MediaScannerHelper.getAllCategoryStats(this@MainActivity)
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