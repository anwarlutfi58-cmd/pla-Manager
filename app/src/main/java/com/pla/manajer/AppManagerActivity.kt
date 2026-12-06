package com.pla.manajer

import android.app.AlertDialog
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.google.android.material.tabs.TabLayout
import com.pla.manajer.adapter.AppAdapter
import com.pla.manajer.databinding.ActivityAppManagerBinding
import com.pla.manajer.databinding.DialogAppActionBinding
import com.pla.manajer.util.CompletionSound
import com.pla.manajer.util.Prefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream

class AppManagerActivity : AppCompatActivity() {
    private lateinit var b: ActivityAppManagerBinding
    private lateinit var adapter: AppAdapter
    private lateinit var prefs: Prefs

    private var allApps: List<ApplicationInfo> = emptyList()
    private var userApps: List<ApplicationInfo> = emptyList()
    private var showGithubTab = false

    // Jalur kabar HAPUS APLIKASI (perintah Lutfi 2026-12-06): tombol
    // Hapus membuka dialog sistem yang TIDAK mengembalikan hasil,
    // jadi selesainya penghapusan didengar lewat siaran
    // ACTION_PACKAGE_REMOVED yang dicocokkan dengan paket yang sedang
    // diminta pengguna untuk dihapus. Bila pengguna membatalkan dialog
    // sistem, tidak ada siaran yang cocok — tidak ada nada, dan daftar
    // tidak berubah. EXTRA_REPLACING dikecualikan: itu pembaruan
    // aplikasi, bukan penghapusan.
    private var pendingRemovalPkg: String? = null

    private val packageRemovedReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val pkg = intent?.data?.schemeSpecificPart ?: return
            val replacing = intent.getBooleanExtra(Intent.EXTRA_REPLACING, false)
            if (!replacing && pkg == pendingRemovalPkg) {
                pendingRemovalPkg = null
                CompletionSound.play(this@AppManagerActivity)
                loadApps()
            }
        }
    }
    // Urutan memakai preferensi BERSAMA (Prefs.sortMode) dengan arti kanonis yang sama
    // di semua halaman: 0=nama A-Z, 1=nama Z-A, 2=terbaru, 3=terlama, 4=terbesar,
    // 5=terkecil. Sebelumnya halaman ini memakai variabel lokal yang selalu mulai
    // dari 0, jadi pilihan urutan dari halaman lain tidak berlaku di sini.

    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        b = ActivityAppManagerBinding.inflate(layoutInflater)
        setContentView(b.root)
        prefs = Prefs(this)
        showGithubTab = prefs.showGithubBuilder

        b.fabBack.setOnClickListener { finish() }
        b.btnSortApps.setOnClickListener { showSortDialog() }
        b.btnRefreshApps.setOnClickListener { refreshFromButton() }

        adapter = AppAdapter(packageManager) { app -> showActionDialog(app) }
        b.recyclerApps.layoutManager = LinearLayoutManager(this)
        b.recyclerApps.adapter = adapter

        b.tabLayout.addTab(b.tabLayout.newTab().setText("SEMUA"))
        b.tabLayout.addTab(b.tabLayout.newTab().setText("DIUNDUH"))
        if (showGithubTab) b.tabLayout.addTab(b.tabLayout.newTab().setText("BUAT APK"))

        b.tabLayout.addOnTabSelectedListener(object : TabLayout.OnTabSelectedListener {
            override fun onTabSelected(tab: TabLayout.Tab?) {
                when (tab?.position) {
                    0 -> { applySortAndSubmit(allApps); updateCount(allApps.size) }
                    1 -> { applySortAndSubmit(userApps); updateCount(userApps.size) }
                    2 -> { if (showGithubTab) { startActivity(Intent(this@AppManagerActivity, GithubBuilderActivity::class.java)); b.tabLayout.getTabAt(0)?.select() } }
                }
            }
            override fun onTabUnselected(tab: TabLayout.Tab?) {}
            override fun onTabReselected(tab: TabLayout.Tab?) { if (tab?.position == 2 && showGithubTab) startActivity(Intent(this@AppManagerActivity, GithubBuilderActivity::class.java)) }
        })

        loadApps()

        ContextCompat.registerReceiver(
            this, packageRemovedReceiver,
            IntentFilter(Intent.ACTION_PACKAGE_REMOVED).apply { addDataScheme("package") },
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
    }

    override fun onDestroy() {
        try { unregisterReceiver(packageRemovedReceiver) } catch (_: Exception) {}
        super.onDestroy()
    }

    private fun updateCount(count: Int) {
        b.tvAppCount.text = "$count aplikasi terinstal"
    }

    private fun showSortDialog() {
        val options = arrayOf("Nama (A-Z)", "Nama (Z-A)", "Waktu Instal (Terbaru)", "Waktu Instal (Terlama)", "Ukuran (Terbesar)", "Ukuran (Terkecil)")
        AlertDialog.Builder(this).setTitle("Urutkan Aplikasi")
            .setSingleChoiceItems(options, prefs.sortMode) { dialog, which ->
                prefs.sortMode = which
                val current = if (b.tabLayout.selectedTabPosition == 1) userApps else allApps
                applySortAndSubmit(current)
                dialog.dismiss()
            }.setNegativeButton("Batal", null).show()
    }

    private fun applySortAndSubmit(apps: List<ApplicationInfo>) {
        val pm = packageManager
        val sorted = when (prefs.sortMode) {
            1 -> apps.sortedByDescending { pm.getApplicationLabel(it).toString().lowercase() }
            2 -> apps.sortedByDescending { try { pm.getPackageInfo(it.packageName, 0).lastUpdateTime } catch (_: Exception) { 0L } }
            3 -> apps.sortedBy { try { pm.getPackageInfo(it.packageName, 0).lastUpdateTime } catch (_: Exception) { 0L } }
            4 -> apps.sortedByDescending { File(it.sourceDir).length() }
            5 -> apps.sortedBy { File(it.sourceDir).length() }
            else -> apps.sortedBy { pm.getApplicationLabel(it).toString().lowercase() }
        }
        adapter.submit(sorted)
    }

    private fun loadApps() {
        lifecycleScope.launch {
            withContext(Dispatchers.IO) {
                val pm = packageManager
                val apps = pm.getInstalledApplications(0)
                allApps = apps
                userApps = apps.filter { (it.flags and ApplicationInfo.FLAG_SYSTEM) == 0 }
            }
            submitCurrentTab()
        }
    }

    private fun submitCurrentTab() {
        val tab = b.tabLayout.selectedTabPosition
        if (tab == 1) { applySortAndSubmit(userApps); updateCount(userApps.size) }
        else { applySortAndSubmit(allApps); updateCount(allApps.size) }
    }

    /**
     * Tombol Segarkan: tanya ulang daftar aplikasi terinstal ke sistem
     * saat itu juga (aplikasi yang baru dipasang/dicopot selagi halaman
     * ini di latar langsung tercermin), lalu umumkan hasilnya.
     */
    private fun refreshFromButton() {
        b.btnRefreshApps.isEnabled = false
        lifecycleScope.launch {
            try {
                val before = allApps.size
                withContext(Dispatchers.IO) {
                    val pm = packageManager
                    val apps = pm.getInstalledApplications(0)
                    allApps = apps
                    userApps = apps.filter { (it.flags and ApplicationInfo.FLAG_SYSTEM) == 0 }
                }
                submitCurrentTab()
                val added = allApps.size - before
                Toast.makeText(
                    this@AppManagerActivity,
                    if (added > 0) "Disegarkan — $added aplikasi baru ditemukan" else "Disegarkan",
                    Toast.LENGTH_SHORT
                ).show()
                CompletionSound.play(this@AppManagerActivity)
            } finally {
                b.btnRefreshApps.isEnabled = true
            }
        }
    }

    // onResume pertama dilewati: onCreate baru saja memuat daftar.
    private var firstResume = true

    override fun onResume() {
        super.onResume()
        // Pemeriksaan segar RINGAN: dulu halaman ini memuat daftar
        // aplikasi HANYA sekali di onCreate, jadi aplikasi yang dipasang
        // atau dicopot selagi halaman ini hidup di latar tidak pernah
        // tercermin sampai halaman dibuat ulang. Sekarang daftar ditanya
        // ulang di latar dan tampilan hanya ditukar bila himpunan paket
        // benar-benar berubah (tidak ada kedip bila tidak ada perubahan).
        if (firstResume) { firstResume = false; return }
        if (!::adapter.isInitialized) return
        lifecycleScope.launch {
            val fresh = withContext(Dispatchers.IO) { packageManager.getInstalledApplications(0) }
            val oldPkgs = allApps.map { it.packageName }.toHashSet()
            val newPkgs = fresh.map { it.packageName }.toHashSet()
            if (oldPkgs != newPkgs) {
                allApps = fresh
                userApps = fresh.filter { (it.flags and ApplicationInfo.FLAG_SYSTEM) == 0 }
                submitCurrentTab()
            }
        }
    }

    private fun showActionDialog(app: ApplicationInfo) {
        val db = DialogAppActionBinding.inflate(layoutInflater)
        val dialog = AlertDialog.Builder(this).setTitle(packageManager.getApplicationLabel(app)).setView(db.root).setNegativeButton("Tutup", null).create()
        db.actionOpen.setOnClickListener { val i = packageManager.getLaunchIntentForPackage(app.packageName); if (i != null) startActivity(i) else Toast.makeText(this, "Tidak bisa dibuka", Toast.LENGTH_SHORT).show(); dialog.dismiss() }
        db.actionShare.setOnClickListener { dialog.dismiss(); shareApk(app) }
        db.actionDelete.setOnClickListener { pendingRemovalPkg = app.packageName; startActivity(Intent(Intent.ACTION_DELETE).apply { data = Uri.parse("package:${app.packageName}") }); dialog.dismiss() }
        db.actionBackup.setOnClickListener { dialog.dismiss(); backupApk(app) }
        dialog.show()
    }

    private fun shareApk(app: ApplicationInfo) {
        lifecycleScope.launch {
            try {
                val apkFile = File(app.sourceDir); val appName = packageManager.getApplicationLabel(app).toString().replace(" ", "_"); val cacheApk = File(cacheDir, "$appName.apk")
                withContext(Dispatchers.IO) { FileInputStream(apkFile).use { input -> FileOutputStream(cacheApk).use { output -> input.copyTo(output) } } }
                val uri = FileProvider.getUriForFile(this@AppManagerActivity, "$packageName.provider", cacheApk)
                startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply { type = "application/vnd.android.package-archive"; putExtra(Intent.EXTRA_STREAM, uri); clipData = ClipData.newRawUri("APK", uri); addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION) }, "Bagikan APK via"))
                CompletionSound.play(this@AppManagerActivity)
            } catch (e: Exception) { Toast.makeText(this@AppManagerActivity, "Gagal: ${e.message}", Toast.LENGTH_SHORT).show() }
        }
    }

    private fun backupApk(app: ApplicationInfo) {
        val appName = packageManager.getApplicationLabel(app).toString().replace(" ", "_"); val apkFile = File(app.sourceDir)
        val backupDir = File(Environment.getExternalStorageDirectory(), "PlaProjects/Backup_Aplikasi"); if (!backupDir.exists()) backupDir.mkdirs()
        val destFile = File(backupDir, "$appName.apk")
        Toast.makeText(this, "Mencadangkan $appName...", Toast.LENGTH_SHORT).show()
        lifecycleScope.launch {
            try { withContext(Dispatchers.IO) { FileInputStream(apkFile).use { input -> FileOutputStream(destFile).use { output -> input.copyTo(output) } } }; Toast.makeText(this@AppManagerActivity, "Berhasil dicadangkan ke:\n${destFile.absolutePath}", Toast.LENGTH_LONG).show(); CompletionSound.play(this@AppManagerActivity) }
            catch (e: Exception) { Toast.makeText(this@AppManagerActivity, "Gagal: ${e.message}", Toast.LENGTH_SHORT).show() }
        }
    }
}