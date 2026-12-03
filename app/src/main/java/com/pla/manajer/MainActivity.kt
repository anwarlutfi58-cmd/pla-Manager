package com.pla.manajer

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.provider.OpenableColumns
import android.view.View
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.pla.manajer.databinding.ActivityMainBinding
import com.pla.manajer.service.GlobalEqualizerService
import com.pla.manajer.ui.GlobalEqualizerActivity
import com.pla.manajer.util.MediaScannerHelper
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
        b.cardGlobalEq.setOnClickListener { startActivity(Intent(this, GlobalEqualizerActivity::class.java)) }

        // Tombol cari Beranda: dialog kata kunci lalu cari di File Manager
        // (memori internal), hasil langsung tersaring di kolom cari di sana.
        b.btnSearchMain.setOnClickListener {
            val input = android.widget.EditText(this).apply {
                hint = "Cari berkas..."
                contentDescription = "Cari berkas"
                setSingleLine()
            }
            android.app.AlertDialog.Builder(this)
                .setTitle("Cari Berkas")
                .setView(input)
                .setPositiveButton("Cari") { _, _ ->
                    val q = input.text.toString().trim()
                    startActivity(Intent(this, FileManagerActivity::class.java).apply {
                        putExtra("initial_path", Environment.getExternalStorageDirectory().absolutePath)
                        if (q.isNotEmpty()) putExtra("search_query", q)
                    })
                }
                .setNegativeButton("Batal", null).show()
        }

        refreshStorageInfo()
        loadCategoryStats()
        requestStorageAccessOnFirstLaunch()
    }

    override fun onResume() {
        super.onResume()
        // FIX: Kartu edit HANYA muncul JIKA user sudah mengaktifkannya di Pengaturan
        // Default: SEMUA TERSEMBUNYI (GONE)
        b.cardEditImage.visibility = if (prefs.showImageEditor) View.VISIBLE else View.GONE
        b.cardEditAudio.visibility = if (prefs.showAudioEditor) View.VISIBLE else View.GONE
        b.cardEditVideo.visibility = if (prefs.showVideoEditor) View.VISIBLE else View.GONE
        b.cardGithub.visibility = if (prefs.showGithubBuilder) View.VISIBLE else View.GONE

        if (prefs.eqEnabled) {
            b.cardGlobalEq.visibility = View.VISIBLE
        } else {
            b.cardGlobalEq.visibility = View.GONE
            try { stopService(Intent(this, GlobalEqualizerService::class.java)) } catch (_: Exception) {}
        }

        refreshStorageInfo()
        loadCategoryStats()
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