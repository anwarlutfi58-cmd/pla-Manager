package com.pla.manajer

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.pla.manajer.util.ApkBuilderHelper
import com.pla.manajer.util.FileUtils
import com.pla.manajer.util.GithubApiHelper
import com.pla.manajer.util.GithubFeatureHelper
import com.pla.manajer.util.MediaBrowser
import com.pla.manajer.util.NotificationHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Locale

class GithubRepoDetailActivity : AppCompatActivity() {

    private lateinit var token: String
    private var repoName: String = ""
    private var repoFullName: String = ""
    private var repoOwner: String = ""
    private var isRepoPrivate: Boolean = false
    private var repoHtmlUrl: String = ""

    private val pickFileLauncher = registerForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri != null) uploadFileToGithub(uri)
    }

    // Untuk menu 12: pilih APK yang akan diunggah ke rilis
    private val pickApkForReleaseLauncher = registerForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri != null) createReleaseAndUpload(uri)
    }
    private var pendingReleaseTag = ""
    private var pendingReleaseDraft = false
    private var pendingReleasePrerelease = false
    private var pendingReleaseName = ""
    private var pendingReleaseBody = ""

    // Keadaan kotak proses unggah folder proyek (menu 40)
    private var uploadDialog: AlertDialog? = null
    private var uploadProgressText: TextView? = null
    private var uploadProgressBar: ProgressBar? = null
    private var uploadDialogShowing = false
    @Volatile private var uploadStopRequested = false

    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        setContentView(R.layout.activity_github_repo_detail)

        token = com.pla.manajer.util.TokenStore.get(this)
        repoName = intent.getStringExtra("repo_name") ?: ""
        repoFullName = intent.getStringExtra("repo_full_name") ?: ""
        isRepoPrivate = intent.getBooleanExtra("repo_private", false)
        repoHtmlUrl = intent.getStringExtra("repo_url") ?: ""
        repoOwner = repoFullName.split("/").firstOrNull() ?: ""

        findViewById<TextView>(R.id.tvRepoName).text = "Repo: $repoName"
        findViewById<TextView>(R.id.tvRepoStatus).text = "Status: ${if (isRepoPrivate) "Privat" else "Publik"}\nNama lengkap: $repoFullName"

        setupButtons()
    }

    private fun setupButtons() {
        findViewById<Button>(R.id.btnBack).setOnClickListener { finish() }

        // 1. BUKA BERKAS
        checkProjectPin()
        findViewById<Button>(R.id.btn1).setOnClickListener {
            startActivity(Intent(this, GithubFileListActivity::class.java).apply {
                putExtra("owner", repoOwner)
                putExtra("repo", repoName)
            })
        }

        // 2. TAMBAH BERKAS TEKS
        findViewById<Button>(R.id.btn2).setOnClickListener { showAddTextFileDialog() }

        // 3. UNGGAH FILE DARI HP
        findViewById<Button>(R.id.btn3).setOnClickListener { pickFileLauncher.launch("*/*") }

        // 4. BANGUN APK
        findViewById<Button>(R.id.btn4).setOnClickListener { showBuildMethodDialog() }

        // 5. CEK STATUS PEMBANGUNAN (daftar run terbaru)
        findViewById<Button>(R.id.btn5).setOnClickListener { showLatestRunsDialog() }

        // 6. RIWAYAT PEMBANGUNAN (semua run)
        findViewById<Button>(R.id.btn6).setOnClickListener { showAllRunsDialog() }

        // 7. UNDUH APK TERBARU (langsung download dari artefak)
        findViewById<Button>(R.id.btn7).setOnClickListener { downloadLatestApk() }

        // 8. LIHAT WORKFLOW & LOG (log build terakhir)
        findViewById<Button>(R.id.btn8).setOnClickListener { showBuildLog() }

        // 9. HAPUS ARTEFAK (daftar artefak + hapus)
        findViewById<Button>(R.id.btn9).setOnClickListener { showArtifactsDialog() }

        // 10. LINDUNGI TANDA TANGAN ULANG (info + panduan)
        findViewById<Button>(R.id.btn10).setOnClickListener { showSignatureProtectionInfo() }

        // 11. KUNCI TERIKAT TANDA TANGAN (buat/pakai keystore)
        findViewById<Button>(R.id.btn11).setOnClickListener { askKeystoreQuestion("MANUAL") }

        // 12. BUAT RILIS & UNGGAH APK
        findViewById<Button>(R.id.btn12).setOnClickListener {
            val channels = arrayOf("Stabil (langsung terbit)", "Uji Coba (prarilis)", "Draf (belum terbit)")
            AlertDialog.Builder(this).setTitle("Saluran Rilis").setItems(channels) { _, which ->
                pendingReleaseDraft = which == 2
                pendingReleasePrerelease = which == 1
                showCreateReleaseDialog()
            }.show()
        }

        // 13. DAFTAR RILIS & HAPUS RILIS
        findViewById<Button>(R.id.btn13).setOnClickListener { showReleasesManageDialog() }

        // 14. RIWAYAT COMMIT (lihat & kembalikan)
        findViewById<Button>(R.id.btn14).setOnClickListener { showCommitsManageDialog() }

        // 15. SECRETS DAN VARIABLES (di dalam aplikasi via API, tanpa browser)
        findViewById<Button>(R.id.btn15).setOnClickListener { showSecretsDialog() }

        // 16. INFO REPOSITORI (lengkap dari API)
        findViewById<Button>(R.id.btn16).setOnClickListener { showRepoFullInfo() }

        // 17. UNDUH REPOSITORI (ZIP) — diunduh DI DALAM aplikasi via API
        findViewById<Button>(R.id.btn17).setOnClickListener { downloadRepoZipInApp() }

        // 18. UBAH STATUS PRIVASI
        findViewById<Button>(R.id.btn18).setOnClickListener { showPrivacyDialog() }

        // 19. GANTI NAMA REPOSITORI
        findViewById<Button>(R.id.btn19).setOnClickListener { showRenameDialog() }

        // 20. SALIN TAUTAN
        findViewById<Button>(R.id.btn20).setOnClickListener { copyLink() }

        // 21. BAGIKAN TAUTAN
        findViewById<Button>(R.id.btn21).setOnClickListener { shareLink() }

        // 22. SITUS WEB (GITHUB PAGES)
        findViewById<Button>(R.id.btn22).setOnClickListener { openPages() }

        // 23. TAUTAN REPOSITORI (ditampilkan & disalin di dalam aplikasi)
        findViewById<Button>(R.id.btn23).setOnClickListener { showLinksDialog() }

        // 24. HAPUS REPOSITORI
        findViewById<Button>(R.id.btn24).setOnClickListener { showDeleteConfirm() }

        // ===== MENU TAMBAHAN (saran Lutfi, semua di dalam aplikasi) =====
        findViewById<Button>(R.id.btn25).setOnClickListener { forkThisRepo() }
        findViewById<Button>(R.id.btn26).setOnClickListener { showAppPreview() }
        findViewById<Button>(R.id.btn27).setOnClickListener { restorePicker.launch(arrayOf("application/zip", "application/x-zip-compressed")) }
        findViewById<Button>(R.id.btn28).setOnClickListener { showBuildQueue() }
        findViewById<Button>(R.id.btn29).setOnClickListener { showPackageVersionDialog() }
        findViewById<Button>(R.id.btn30).setOnClickListener { iconPicker.launch("image/*") }
        findViewById<Button>(R.id.btn31).setOnClickListener { showPermissionsDialog() }
        findViewById<Button>(R.id.btn32).setOnClickListener { showBranches() }
        findViewById<Button>(R.id.btn33).setOnClickListener { showSignatureStatus() }
        findViewById<Button>(R.id.btn34).setOnClickListener { showScheduleDialog() }
        findViewById<Button>(R.id.btn35).setOnClickListener { showProWorkflowDialog() }
        findViewById<Button>(R.id.btn36).setOnClickListener { showCompareBuilds() }
        findViewById<Button>(R.id.btn37).setOnClickListener { showProToolsDialog() }
        findViewById<Button>(R.id.btn38).setOnClickListener { showAiMenu() }
        findViewById<Button>(R.id.btn39).setOnClickListener { showPinSettings() }
        // 40. UNGGAH FOLDER PROYEK KE REPO (baru)
        findViewById<Button>(R.id.btn40).setOnClickListener { showUploadFolderPicker() }
    }

    // ==========================================
    // MENU 5 & 6: STATUS & RIWAYAT BUILD
    // ==========================================
    private fun showLatestRunsDialog() {
        Toast.makeText(this, "Memuat status...", Toast.LENGTH_SHORT).show()
        lifecycleScope.launch {
            val runs = GithubApiHelper.getWorkflowRuns(token, repoOwner, repoName)
            if (runs.isNullOrEmpty()) {
                Toast.makeText(this@GithubRepoDetailActivity, "Belum ada build.", Toast.LENGTH_SHORT).show()
            } else {
                val latest = runs.take(3)
                val display = latest.mapIndexed { i, r ->
                    "${i + 1}. ${r.name}\n   Status: ${r.status} | Hasil: ${r.conclusion ?: "berjalan"}"
                }.toTypedArray()
                AlertDialog.Builder(this@GithubRepoDetailActivity)
                    .setTitle("Status Build Terbaru")
                    .setItems(display) { _, which -> showRunDetail(latest[which]) }
                    .setPositiveButton("Tutup", null).show()
            }
        }
    }

    private fun showAllRunsDialog() {
        Toast.makeText(this, "Memuat riwayat...", Toast.LENGTH_SHORT).show()
        lifecycleScope.launch {
            val runs = GithubApiHelper.getWorkflowRuns(token, repoOwner, repoName)
            if (runs.isNullOrEmpty()) {
                Toast.makeText(this@GithubRepoDetailActivity, "Belum ada build.", Toast.LENGTH_SHORT).show()
            } else {
                val display = runs.mapIndexed { i, r ->
                    "${i + 1}. ${r.name} - ${r.conclusion ?: r.status}"
                }.toTypedArray()
                AlertDialog.Builder(this@GithubRepoDetailActivity)
                    .setTitle("Riwayat Pembangunan (${runs.size})")
                    .setItems(display) { _, which -> showRunDetail(runs[which]) }
                    .setPositiveButton("Tutup", null).show()
            }
        }
    }

    // ==========================================
    // MENU 7: UNDUH APK TERBARU (LANGSUNG DOWNLOAD)
    // ==========================================
    private fun downloadLatestApk() {
        Toast.makeText(this, "Mencari APK terbaru...", Toast.LENGTH_LONG).show()
        lifecycleScope.launch {
            val artifacts = GithubApiHelper.getArtifacts(token, repoOwner, repoName)
            if (artifacts.isNullOrEmpty()) {
                Toast.makeText(this@GithubRepoDetailActivity, "Belum ada artefak. Bangun APK dulu (menu 4).", Toast.LENGTH_LONG).show()
                return@launch
            }
            val apkArtifact = artifacts.firstOrNull { !it.expired && it.name.contains("apk", true) }
                ?: artifacts.firstOrNull { !it.expired }
            if (apkArtifact == null || apkArtifact.downloadUrl.isEmpty()) {
                Toast.makeText(this@GithubRepoDetailActivity, "Tidak ada APK yang bisa diunduh.", Toast.LENGTH_LONG).show()
                return@launch
            }
            Toast.makeText(this@GithubRepoDetailActivity, "Mengunduh ${apkArtifact.name}...", Toast.LENGTH_SHORT).show()
            val apkFile = GithubFeatureHelper.downloadArtifactApk(this@GithubRepoDetailActivity, token, apkArtifact.downloadUrl, apkArtifact.name)
            if (apkFile != null) {
                val acts = arrayOf("Instal APK", "Bagikan APK", "Periksa Isi APK", "Verifikasi Sidik APK", "Tutup")
                AlertDialog.Builder(this@GithubRepoDetailActivity)
                    .setTitle("APK Berhasil Diunduh!")
                    .setMessage("Lokasi: ${apkFile.absolutePath}")
                    .setItems(acts) { _, which ->
                        when (which) {
                            0 -> installApk(apkFile)
                            1 -> shareApk(apkFile)
                            2 -> inspectApk(apkFile)
                            3 -> verifyApkSignature(apkFile)
                        }
                    }.show()
            } else {
                Toast.makeText(this@GithubRepoDetailActivity, "Gagal mengunduh APK.", Toast.LENGTH_LONG).show()
            }
        }
    }

    // ==========================================
    // MENU 8: LOG BUILD TERAKHIR
    // ==========================================
    private fun showBuildLog() {
        Toast.makeText(this, "Mengambil log build...", Toast.LENGTH_LONG).show()
        lifecycleScope.launch {
            val log = GithubFeatureHelper.getLatestRunLog(token, repoOwner, repoName)
            val explain = explainBuildLog(log)
            AlertDialog.Builder(this@GithubRepoDetailActivity)
                .setTitle("Log Build Terakhir")
                .setMessage(if (explain.isEmpty()) log else "$explain\n\n----- LOG ASLI -----\n$log")
                .setPositiveButton("Tutup", null).show()
        }
    }

    // ==========================================
    // MENU 9: HAPUS ARTEFAK
    // ==========================================
    private fun showArtifactsDialog() {
        Toast.makeText(this, "Memuat artefak...", Toast.LENGTH_SHORT).show()
        lifecycleScope.launch {
            val artifacts = GithubApiHelper.getArtifacts(token, repoOwner, repoName)
            if (artifacts.isNullOrEmpty()) {
                Toast.makeText(this@GithubRepoDetailActivity, "Tidak ada artefak.", Toast.LENGTH_SHORT).show()
                return@launch
            }
            val display = artifacts.mapIndexed { i, a ->
                val sizeKb = a.sizeBytes / 1024
                "${i + 1}. ${a.name} ($sizeKb KB)${if (a.expired) " [KADALUARSA]" else ""}"
            }.toTypedArray()
            AlertDialog.Builder(this@GithubRepoDetailActivity)
                .setTitle("Artefak Build (${artifacts.size}) - Ketuk untuk hapus")
                .setItems(display) { _, which ->
                    val target = artifacts[which]
                    AlertDialog.Builder(this@GithubRepoDetailActivity)
                        .setTitle("Hapus Artefak?")
                        .setMessage("Hapus '${target.name}' permanen?")
                        .setPositiveButton("HAPUS") { _, _ ->
                            lifecycleScope.launch {
                                val ok = GithubApiHelper.deleteArtifact(token, repoOwner, repoName, target.id)
                                Toast.makeText(this@GithubRepoDetailActivity, if (ok) "Berhasil dihapus" else "Gagal menghapus", Toast.LENGTH_SHORT).show()
                            }
                        }
                        .setNegativeButton("Batal", null).show()
                }
                .setPositiveButton("Tutup", null).show()
        }
    }

    // ==========================================
    // MENU 10: INFO PERLINDUNGAN TANDA TANGAN
    // ==========================================
    private fun showSignatureProtectionInfo() {
        val msg = """
            Agar APK tidak bisa ditandatangani ulang oleh orang lain:
            
            1. Simpan kunci (keystore) di GitHub Secrets, JANGAN di repo publik.
            2. Gunakan password kuat untuk keystore.
            3. Jangan pernah membagikan file .jks/.keystore.
            4. Aktifkan "App Signing by Google Play" jika publish ke Play Store.
            
            PLA Manajer menyimpan kunci lokal di folder privat aplikasi (aman).
        """.trimIndent()
        AlertDialog.Builder(this)
            .setTitle("Lindungi dari Tanda Tangan Ulang")
            .setMessage(msg)
            .setPositiveButton("Lihat Secrets & Variables") { _, _ -> showSecretsDialog() }
            .setNegativeButton("Tutup", null).show()
    }

    // ==========================================
    // MENU 4 & 11: BANGUN APK & KUNCI TANDA TANGAN
    // ==========================================
    private fun showBuildMethodDialog() {
        val options = arrayOf("Bangun dari File ZIP", "Bangun dari Kode yang Sudah Ada")
        AlertDialog.Builder(this)
            .setTitle("Pilih Metode Bangun APK")
            .setItems(options) { _, which ->
                askKeystoreQuestion(if (which == 0) "ZIP" else "KODE")
            }.show()
    }

    private fun askKeystoreQuestion(method: String) {
        AlertDialog.Builder(this)
            .setTitle("Kunci Keamanan (Keystore)")
            .setMessage("Gunakan kunci dari GitHub Secrets, atau buat kunci sendiri yang disimpan di aplikasi PLA?")
            .setPositiveButton("Buat Kunci Sendiri") { _, _ -> showCreateKeystoreDialog(method) }
            .setNegativeButton("Gunakan GitHub Secrets") { _, _ -> uploadWorkflowAndTriggerBuild() }
            .show()
    }

    private fun showCreateKeystoreDialog(method: String) {
        val layout = android.widget.LinearLayout(this).apply { orientation = android.widget.LinearLayout.VERTICAL; setPadding(50, 20, 50, 20) }
        val etAlias = EditText(this).apply { hint = "Nama Alias (contoh: mykey)" }
        val etPass = EditText(this).apply { hint = "Password Kunci" }
        layout.addView(etAlias); layout.addView(etPass)

        AlertDialog.Builder(this)
            .setTitle("Buat Kunci Sendiri")
            .setView(layout)
            .setPositiveButton("Simpan & Bangun") { _, _ ->
                val alias = etAlias.text.toString().ifEmpty { "plakey" }
                val pass = etPass.text.toString().ifEmpty { "password123" }
                ApkBuilderHelper.generateKeystoreLocally(this, alias, pass)
                Toast.makeText(this, "Kunci disimpan. Memulai Build...", Toast.LENGTH_SHORT).show()
                uploadWorkflowAndTriggerBuild()
            }
            .setNegativeButton("Batal", null).show()
    }

    private fun uploadWorkflowAndTriggerBuild() {
        Toast.makeText(this, "Menyiapkan workflow di GitHub...", Toast.LENGTH_SHORT).show()
        lifecycleScope.launch {
            val success = ApkBuilderHelper.setupBuildWorkflow(token, repoOwner, repoName, true)
            if (success) {
                Toast.makeText(this@GithubRepoDetailActivity, "Workflow dipasang! Memantau build sampai selesai.", Toast.LENGTH_LONG).show()
                enqueueBuild()
                watchBuildProgress()
            } else {
                Toast.makeText(this@GithubRepoDetailActivity, "Gagal memasang workflow.", Toast.LENGTH_SHORT).show()
            }
        }
    }

    // ==========================================
    // MENU 12: BUAT RILIS & UNGGAH APK
    // ==========================================
    private fun showCreateReleaseDialog() {
        val layout = android.widget.LinearLayout(this).apply { orientation = android.widget.LinearLayout.VERTICAL; setPadding(50, 20, 50, 20) }
        val etTag = EditText(this).apply { hint = "Tag versi (contoh: v1.0.0)" }
        val etName = EditText(this).apply { hint = "Nama rilis (contoh: Rilis Perdana)" }
        val etBody = EditText(this).apply { hint = "Catatan rilis (opsional)" }
        layout.addView(etTag); layout.addView(etName); layout.addView(etBody)

        AlertDialog.Builder(this)
            .setTitle("Buat Rilis Baru")
            .setView(layout)
            .setPositiveButton("Lanjut: Pilih APK") { _, _ ->
                val tag = etTag.text.toString().trim()
                val name = etName.text.toString().trim().ifEmpty { tag }
                val body = etBody.text.toString()
                if (tag.isEmpty()) {
                    Toast.makeText(this, "Tag versi wajib diisi", Toast.LENGTH_SHORT).show()
                } else {
                    pendingReleaseTag = tag
                    pendingReleaseName = name
                    pendingReleaseBody = body
                    pickApkForReleaseLauncher.launch("application/vnd.android.package-archive")
                }
            }
            .setNegativeButton("Batal", null).show()
    }

    private fun createReleaseAndUpload(apkUri: Uri) {
        Toast.makeText(this, "Membuat rilis & mengunggah APK...", Toast.LENGTH_LONG).show()
        lifecycleScope.launch {
            val releaseId = GithubApiHelper.createReleaseEx(token, repoOwner, repoName, pendingReleaseTag, pendingReleaseName, pendingReleaseBody, pendingReleaseDraft, pendingReleasePrerelease)
            if (releaseId == null) {
                Toast.makeText(this@GithubRepoDetailActivity, "Gagal membuat rilis.", Toast.LENGTH_LONG).show()
                return@launch
            }
            val bytes = contentResolver.openInputStream(apkUri)?.readBytes()
            if (bytes == null) {
                Toast.makeText(this@GithubRepoDetailActivity, "Gagal membaca APK.", Toast.LENGTH_LONG).show()
                return@launch
            }
            val fileName = "pla-${pendingReleaseTag}.apk"
            val ok = GithubApiHelper.uploadReleaseAsset(token, repoOwner, repoName, releaseId, fileName, bytes)
            if (ok) {
                Toast.makeText(this@GithubRepoDetailActivity, "✅ Rilis $pendingReleaseTag dibuat & APK diunggah!", Toast.LENGTH_LONG).show()
            } else {
                Toast.makeText(this@GithubRepoDetailActivity, "Rilis dibuat tapi gagal unggah APK.", Toast.LENGTH_LONG).show()
            }
        }
    }

    // ==========================================
    // MENU 13: DAFTAR RILIS & HAPUS RILIS
    // ==========================================
    private fun showReleasesManageDialog() {
        Toast.makeText(this, "Memuat rilis...", Toast.LENGTH_SHORT).show()
        lifecycleScope.launch {
            val releases = GithubApiHelper.getReleasesFull(token, repoOwner, repoName)
            if (releases.isNullOrEmpty()) {
                Toast.makeText(this@GithubRepoDetailActivity, "Belum ada rilis.", Toast.LENGTH_SHORT).show()
                return@launch
            }
            val display = releases.mapIndexed { i, r ->
                "${i + 1}. ${r.tag} - ${r.name.ifEmpty { "(tanpa nama)" }}"
            }.toTypedArray()
            AlertDialog.Builder(this@GithubRepoDetailActivity)
                .setTitle("Daftar Rilis (${releases.size}) - Ketuk untuk hapus")
                .setNeutralButton("Rollback: Hapus Rilis Terbaru") { _, _ ->
                    val latest = releases.first()
                    AlertDialog.Builder(this@GithubRepoDetailActivity)
                        .setTitle("Rollback Rilis")
                        .setMessage("Hapus rilis terbaru '${latest.tag}' agar rilis sebelumnya menjadi yang terbaru lagi? Tag versi tidak ikut terhapus.")
                        .setPositiveButton("Ya, Rollback") { _, _ ->
                            lifecycleScope.launch {
                                val ok = GithubApiHelper.deleteRelease(token, repoOwner, repoName, latest.id)
                                Toast.makeText(this@GithubRepoDetailActivity, if (ok) "Rollback selesai: rilis ${latest.tag} dihapus." else "Gagal rollback.", Toast.LENGTH_LONG).show()
                            }
                        }
                        .setNegativeButton("Batal", null).show()
                }
                .setItems(display) { _, which ->
                    val target = releases[which]
                    AlertDialog.Builder(this@GithubRepoDetailActivity)
                        .setTitle("Rilis ${target.tag}")
                        .setMessage("Pilih tindakan untuk rilis ini — semua di dalam aplikasi.")
                        .setPositiveButton("Lihat & Unduh Aset") { _, _ -> showReleaseDetail(target) }
                        .setNegativeButton("Batal", null)
                        .setNeutralButton("HAPUS") { _, _ ->
                            lifecycleScope.launch {
                                val ok = GithubApiHelper.deleteRelease(token, repoOwner, repoName, target.id)
                                Toast.makeText(this@GithubRepoDetailActivity, if (ok) "Rilis dihapus" else "Gagal menghapus", Toast.LENGTH_SHORT).show()
                            }
                        }
                        .show()
                }
                .setPositiveButton("Tutup", null).show()
        }
    }

    // ==========================================
    // MENU 14: RIWAYAT COMMIT & KEMBALIKAN
    // ==========================================
    private fun showCommitsManageDialog() {
        Toast.makeText(this, "Memuat riwayat commit...", Toast.LENGTH_SHORT).show()
        lifecycleScope.launch {
            val commits = GithubApiHelper.getRepoCommitsFull(token, repoOwner, repoName)
            if (commits.isNullOrEmpty()) {
                Toast.makeText(this@GithubRepoDetailActivity, "Belum ada commit.", Toast.LENGTH_SHORT).show()
                return@launch
            }
            val sdf = SimpleDateFormat("dd MMM yyyy HH:mm", Locale.getDefault())
            val display = commits.mapIndexed { i, c ->
                val date = try { sdf.format(java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).parse(c.date)!!) } catch (_: Exception) { c.date }
                "${i + 1}. ${c.sha.take(7)} - ${c.message.take(40)}\n   $date"
            }.toTypedArray()
            AlertDialog.Builder(this@GithubRepoDetailActivity)
                .setTitle("Riwayat Commit (${commits.size})")
                .setItems(display) { _, which ->
                    val target = commits[which]
                    Toast.makeText(this@GithubRepoDetailActivity, "Memuat detail commit...", Toast.LENGTH_SHORT).show()
                    lifecycleScope.launch {
                        val detail = GithubApiHelper.getCommitDetail(token, repoOwner, repoName, target.sha)
                        AlertDialog.Builder(this@GithubRepoDetailActivity)
                            .setTitle("Detail Commit")
                            .setMessage(detail)
                            .setPositiveButton("Tutup", null).show()
                    }
                }
                .setPositiveButton("Tutup", null).show()
        }
    }

    // ==========================================
    // MENU 16: INFO REPO LENGKAP
    // ==========================================
    private fun showRepoFullInfo() {
        Toast.makeText(this, "Memuat info...", Toast.LENGTH_SHORT).show()
        lifecycleScope.launch {
            val info = GithubApiHelper.getRepoDetailInfo(token, repoOwner, repoName)
            AlertDialog.Builder(this@GithubRepoDetailActivity)
                .setTitle("Info Repositori")
                .setMessage(info)
                .setPositiveButton("Tutup", null).show()
        }
    }

    // ==========================================
    // FUNGSI DASAR LAINNYA
    // ==========================================
    private fun showAddTextFileDialog() {
        val layout = android.widget.LinearLayout(this).apply { orientation = android.widget.LinearLayout.VERTICAL; setPadding(50, 20, 50, 20) }
        val etName = EditText(this).apply { hint = "Nama file (contoh: catatan.txt)" }
        val etContent = EditText(this).apply { hint = "Isi teks..." }
        layout.addView(etName); layout.addView(etContent)

        AlertDialog.Builder(this).setTitle("Tambah Berkas Teks").setView(layout)
            .setPositiveButton("Unggah") { _, _ ->
                val name = etName.text.toString().trim()
                val content = etContent.text.toString()
                if (name.isNotEmpty()) {
                    lifecycleScope.launch {
                        val success = GithubFeatureHelper.uploadFile(token, repoOwner, repoName, name, content.toByteArray())
                        Toast.makeText(this@GithubRepoDetailActivity, if (success) "Berhasil diunggah!" else "Gagal mengunggah", Toast.LENGTH_SHORT).show()
                    }
                }
            }.setNegativeButton("Batal", null).show()
    }

    private fun uploadFileToGithub(uri: Uri) {
        Toast.makeText(this, "Mengunggah...", Toast.LENGTH_SHORT).show()
        lifecycleScope.launch {
            try {
                var fileName = "file_${System.currentTimeMillis()}"
                contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                    val nameIndex = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                    if (cursor.moveToFirst()) fileName = cursor.getString(nameIndex)
                }
                val bytes = contentResolver.openInputStream(uri)?.readBytes() ?: return@launch
                val success = GithubFeatureHelper.uploadFile(token, repoOwner, repoName, fileName, bytes)
                Toast.makeText(this@GithubRepoDetailActivity, if (success) "Berhasil diunggah!" else "Gagal mengunggah", Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                Toast.makeText(this@GithubRepoDetailActivity, "Error: ${e.message}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun showPrivacyDialog() {
        AlertDialog.Builder(this).setTitle("Ubah Status Privasi")
            .setMessage("Ubah '$repoName' menjadi ${if (isRepoPrivate) "PUBLIK" else "PRIVAT"}?")
            .setPositiveButton("Ya, Ubah") { _, _ ->
                lifecycleScope.launch {
                    val success = GithubApiHelper.changePrivacy(token, repoOwner, repoName, !isRepoPrivate)
                    if (success) { Toast.makeText(this@GithubRepoDetailActivity, "Berhasil diubah", Toast.LENGTH_SHORT).show(); finish() }
                    else Toast.makeText(this@GithubRepoDetailActivity, "Gagal mengubah", Toast.LENGTH_SHORT).show()
                }
            }.setNegativeButton("Batal", null).show()
    }

    private fun showRenameDialog() {
        val input = EditText(this).apply { setText(repoName) }
        AlertDialog.Builder(this).setTitle("Ganti Nama Repositori").setView(input)
            .setPositiveButton("Simpan") { _, _ ->
                val newName = input.text.toString().trim()
                if (newName.isNotEmpty() && newName != repoName) {
                    lifecycleScope.launch {
                        val success = GithubApiHelper.renameRepo(token, repoOwner, repoName, newName)
                        if (success) { Toast.makeText(this@GithubRepoDetailActivity, "Berhasil diganti", Toast.LENGTH_SHORT).show(); finish() }
                        else Toast.makeText(this@GithubRepoDetailActivity, "Gagal mengganti nama", Toast.LENGTH_SHORT).show()
                    }
                }
            }.setNegativeButton("Batal", null).show()
    }

    private fun showDeleteConfirm() {
        val input = EditText(this).apply { hint = "Ketik nama repo '$repoName' untuk konfirmasi" }
        AlertDialog.Builder(this).setTitle("⚠️ HAPUS REPOSITORI PERMANEN")
            .setMessage("Tindakan ini TIDAK BISA dibatalkan. Semua kode, rilis, dan riwayat akan hilang selamanya.")
            .setView(input)
            .setPositiveButton("HAPUS PERMANEN") { _, _ ->
                if (input.text.toString().trim() == repoName) {
                    lifecycleScope.launch {
                        val success = GithubApiHelper.deleteRepo(token, repoOwner, repoName)
                        if (success) { Toast.makeText(this@GithubRepoDetailActivity, "Repositori dihapus", Toast.LENGTH_LONG).show(); finish() }
                        else Toast.makeText(this@GithubRepoDetailActivity, "Gagal menghapus (cek permission token)", Toast.LENGTH_LONG).show()
                    }
                } else {
                    Toast.makeText(this, "Nama tidak cocok. Pembatalan.", Toast.LENGTH_SHORT).show()
                }
            }.setNegativeButton("Batal", null).show()
    }

    private fun copyLink() {
        val clipboard = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("Repo URL", repoHtmlUrl))
        Toast.makeText(this, "Tautan disalin", Toast.LENGTH_SHORT).show()
    }

    private fun shareLink() {
        val share = Intent(Intent.ACTION_SEND).apply { type = "text/plain"; putExtra(Intent.EXTRA_TEXT, repoHtmlUrl) }
        startActivity(Intent.createChooser(share, "Bagikan via"))
    }


    // ===== FUNGSI MENU TAMBAHAN 25-34 + antrean + penjelasan log =====

    private val restorePicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) restoreProjectFromZip(uri)
    }
    private val iconPicker = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) uploadCroppedIcon(uri)
    }
    private var pendingReplaceRelease: GithubApiHelper.ReleaseFull? = null
    private var pendingReplaceAsset: GithubApiHelper.AssetInfo? = null
    private val replaceAssetPicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val rel = pendingReplaceRelease; val asset = pendingReplaceAsset
        if (uri != null && rel != null && asset != null) replaceReleaseAsset(rel, asset, uri)
        pendingReplaceRelease = null; pendingReplaceAsset = null
    }

    private fun b64(bytes: ByteArray): String = android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP)
    private fun unb64(text: String): String = String(android.util.Base64.decode(text, android.util.Base64.DEFAULT), Charsets.UTF_8)

    private fun forkThisRepo() {
        AlertDialog.Builder(this).setTitle("Duplikat Repositori")
            .setMessage("Buat salinan (fork) repo $repoName ke akunmu sendiri?")
            .setPositiveButton("Duplikat") { _, _ ->
                lifecycleScope.launch {
                    val ok = GithubApiHelper.forkRepo(token, repoOwner, repoName)
                    Toast.makeText(this@GithubRepoDetailActivity, if (ok) "Fork dibuat. Tunggu beberapa saat lalu cek daftar repo." else "Gagal membuat fork.", Toast.LENGTH_LONG).show()
                }
            }.setNegativeButton("Batal", null).show()
    }

    private fun showAppPreview() {
        Toast.makeText(this, "Memuat pratinjau...", Toast.LENGTH_SHORT).show()
        lifecycleScope.launch {
            val stringsB64 = GithubApiHelper.getFileContentBase64(token, repoOwner, repoName, "app/src/main/res/values/strings.xml")
            val appName = stringsB64?.let {
                Regex("<string name=\"app_name\">([^<]+)</string>").find(unb64(it))?.groupValues?.get(1)
            } ?: "(app_name tidak ditemukan di strings.xml)"
            val icons = GithubApiHelper.getRepoContents(token, repoOwner, repoName, "app/src/main/res")
                ?.filter { it.name.startsWith("mipmap") }?.map { it.name } ?: emptyList()
            AlertDialog.Builder(this@GithubRepoDetailActivity)
                .setTitle("Pratinjau Aplikasi")
                .setMessage("Nama aplikasi: $appName\nRepo: $repoOwner/$repoName\n\nFolder ikon: ${if (icons.isEmpty()) "tidak ditemukan" else icons.joinToString(", ")}\n\nIkon yang dipakai bernama ic_launcher di folder mipmap. Ganti lewat menu 30 (Unggah & Potong Ikon).")
                .setPositiveButton("Tutup", null).show()
        }
    }

    private fun restoreProjectFromZip(uri: Uri) {
        Toast.makeText(this, "Memulihkan proyek dari ZIP... ini bisa lama.", Toast.LENGTH_LONG).show()
        lifecycleScope.launch(Dispatchers.IO) {
            var okCount = 0; var failCount = 0
            try {
                contentResolver.openInputStream(uri)?.use { stream ->
                    val zip = java.util.zip.ZipInputStream(stream)
                    var entry = zip.nextEntry
                    while (entry != null) {
                        if (!entry.isDirectory) {
                            val rawPath = entry.name
                            // Buang folder akar tunggal dari ZIP GitHub (nama-repo-cabang/)
                            val parts = rawPath.split("/")
                            val path = if (parts.size > 1 && !rawPath.contains("/src/") && false) rawPath else if (parts.size > 1 && parts[0].contains("-")) parts.drop(1).joinToString("/") else rawPath
                            if (path.isNotEmpty() && !path.startsWith(".git")) {
                                val bytes = zip.readBytes()
                                val ok = GithubApiHelper.upsertFile(token, repoOwner, repoName, path, b64(bytes), "Pulihkan proyek dari cadangan ZIP")
                                if (ok) okCount++ else failCount++
                            }
                        }
                        zip.closeEntry(); entry = zip.nextEntry
                    }
                }
            } catch (e: Exception) { }
            withContext(Dispatchers.Main) {
                Toast.makeText(this@GithubRepoDetailActivity, "Pemulihan selesai: $okCount berkas terunggah, $failCount gagal.", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun enqueueBuild() {
        val prefs = getSharedPreferences("build_queue", MODE_PRIVATE)
        val set = (prefs.getStringSet("queue", emptySet()) ?: emptySet()).toMutableSet()
        set.add("$repoOwner/$repoName")
        prefs.edit().putStringSet("queue", set).apply()
    }

    private fun showBuildQueue() {
        val prefs = getSharedPreferences("build_queue", MODE_PRIVATE)
        val set = prefs.getStringSet("queue", emptySet()) ?: emptySet()
        if (set.isEmpty()) {
            AlertDialog.Builder(this).setTitle("Antrean Pembuatan").setMessage("Antrean kosong. Bangun APK dari menu 4 untuk menambahkan.").setPositiveButton("Tutup", null).show()
            return
        }
        Toast.makeText(this, "Memeriksa antrean...", Toast.LENGTH_SHORT).show()
        lifecycleScope.launch {
            val sb = StringBuilder()
            for (item in set) {
                val pr = item.split("/")
                if (pr.size == 2) {
                    val st = GithubApiHelper.getLatestRunState(token, pr[0], pr[1])
                    sb.append("• $item: ${st?.status ?: "tidak diketahui"}${st?.conclusion?.let { " ($it)" } ?: ""}\n")
                }
            }
            AlertDialog.Builder(this@GithubRepoDetailActivity)
                .setTitle("Antrean Pembuatan")
                .setMessage(sb.toString())
                .setPositiveButton("Tutup", null)
                .setNeutralButton("Bersihkan Antrean") { _, _ -> prefs.edit().remove("queue").apply() }
                .show()
        }
    }

    private fun showPackageVersionDialog() {
        Toast.makeText(this, "Memuat build.gradle...", Toast.LENGTH_SHORT).show()
        lifecycleScope.launch {
            var path = "app/build.gradle"
            var b64 = GithubApiHelper.getFileContentBase64(token, repoOwner, repoName, path)
            if (b64 == null) { path = "app/build.gradle.kts"; b64 = GithubApiHelper.getFileContentBase64(token, repoOwner, repoName, path) }
            if (b64 == null) { Toast.makeText(this@GithubRepoDetailActivity, "app/build.gradle tidak ditemukan.", Toast.LENGTH_LONG).show(); return@launch }
            val text = unb64(b64)
            val appId = Regex("applicationId\\s*=?\\s*\"([^\"]+)\"").find(text)?.groupValues?.get(1) ?: ""
            val vCode = Regex("versionCode\\s*=?\\s*(\\d+)").find(text)?.groupValues?.get(1) ?: "1"
            val vName = Regex("versionName\\s*=?\\s*\"([^\"]+)\"").find(text)?.groupValues?.get(1) ?: "1.0"
            val layout = android.widget.LinearLayout(this@GithubRepoDetailActivity).apply { orientation = android.widget.LinearLayout.VERTICAL; setPadding(50, 20, 50, 0) }
            val etId = EditText(this@GithubRepoDetailActivity).apply { setText(appId); hint = "Nama paket (applicationId)"; contentDescription = "Nama paket aplikasi" }
            val etCode = EditText(this@GithubRepoDetailActivity).apply { setText(vCode); hint = "Kode versi (angka)"; inputType = android.text.InputType.TYPE_CLASS_NUMBER; contentDescription = "Kode versi" }
            val etName = EditText(this@GithubRepoDetailActivity).apply { setText(vName); hint = "Nama versi (mis. 1.1)"; contentDescription = "Nama versi" }
            layout.addView(etId); layout.addView(etCode); layout.addView(etName)
            AlertDialog.Builder(this@GithubRepoDetailActivity)
                .setTitle("Nama Paket & Versi")
                .setView(layout)
                .setPositiveButton("Simpan") { _, _ ->
                    var nt = text
                    if (appId.isNotEmpty()) nt = nt.replace(appId, etId.text.toString().trim())
                    nt = Regex("(versionCode\\s*=?\\s*)\\d+").replace(nt, "$1${etCode.text.toString().trim()}")
                    nt = Regex("(versionName\\s*=?\\s*\")[^\"]*(\")").replace(nt, "$1${etName.text.toString().trim()}$2")
                    lifecycleScope.launch {
                        val ok = GithubApiHelper.upsertFile(token, repoOwner, repoName, path, b64(nt.toByteArray(Charsets.UTF_8)), "Atur nama paket & versi dari PLA Manajer")
                        Toast.makeText(this@GithubRepoDetailActivity, if (ok) "Nama paket & versi disimpan." else "Gagal menyimpan.", Toast.LENGTH_LONG).show()
                    }
                }
                .setNegativeButton("Batal", null).show()
        }
    }

    private fun uploadCroppedIcon(uri: Uri) {
        Toast.makeText(this, "Memproses ikon (potong persegi)...", Toast.LENGTH_SHORT).show()
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val bmp = contentResolver.openInputStream(uri)?.use { android.graphics.BitmapFactory.decodeStream(it) }
                    ?: throw Exception("gambar tidak terbaca")
                val side = minOf(bmp.width, bmp.height)
                val cropped = android.graphics.Bitmap.createBitmap(bmp, (bmp.width - side) / 2, (bmp.height - side) / 2, side, side)
                val scaled = android.graphics.Bitmap.createScaledBitmap(cropped, 512, 512, true)
                val stream = java.io.ByteArrayOutputStream()
                scaled.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, stream)
                val bytes = stream.toByteArray()
                val ok1 = GithubApiHelper.upsertFile(token, repoOwner, repoName, "app/src/main/res/mipmap-xxxhdpi/ic_launcher.png", b64(bytes), "Ganti ikon aplikasi dari PLA Manajer")
                val ok2 = GithubApiHelper.upsertFile(token, repoOwner, repoName, "app/src/main/res/mipmap-xxxhdpi/ic_launcher_round.png", b64(bytes), "Ganti ikon bulat aplikasi dari PLA Manajer")
                withContext(Dispatchers.Main) {
                    Toast.makeText(this@GithubRepoDetailActivity, if (ok1 || ok2) "Ikon terunggah (terpotong persegi 512x512)." else "Gagal mengunggah ikon.", Toast.LENGTH_LONG).show()
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) { Toast.makeText(this@GithubRepoDetailActivity, "Gagal: ${e.message}", Toast.LENGTH_LONG).show() }
            }
        }
    }

    private fun showPermissionsDialog() {
        Toast.makeText(this, "Memuat AndroidManifest...", Toast.LENGTH_SHORT).show()
        lifecycleScope.launch {
            val b64 = GithubApiHelper.getFileContentBase64(token, repoOwner, repoName, "app/src/main/AndroidManifest.xml")
            if (b64 == null) { Toast.makeText(this@GithubRepoDetailActivity, "AndroidManifest.xml tidak ditemukan.", Toast.LENGTH_LONG).show(); return@launch }
            val text = unb64(b64)
            val all = listOf(
                "android.permission.INTERNET" to "Internet",
                "android.permission.ACCESS_NETWORK_STATE" to "Status jaringan",
                "android.permission.CAMERA" to "Kamera",
                "android.permission.RECORD_AUDIO" to "Rekam suara (mikrofon)",
                "android.permission.READ_EXTERNAL_STORAGE" to "Baca penyimpanan",
                "android.permission.WRITE_EXTERNAL_STORAGE" to "Tulis penyimpanan",
                "android.permission.ACCESS_FINE_LOCATION" to "Lokasi presisi",
                "android.permission.VIBRATE" to "Getar",
                "android.permission.WAKE_LOCK" to "Cegah layar tidur",
                "android.permission.FOREGROUND_SERVICE" to "Layanan latar depan",
                "android.permission.POST_NOTIFICATIONS" to "Notifikasi"
            )
            val labels = all.map { it.second }.toTypedArray()
            val checked = BooleanArray(all.size) { i -> text.contains(all[i].first) }
            AlertDialog.Builder(this@GithubRepoDetailActivity)
                .setTitle("Atur Izin Aplikasi")
                .setMultiChoiceItems(labels, checked) { _, which, isChecked -> checked[which] = isChecked }
                .setPositiveButton("Simpan") { _, _ ->
                    var nt = text
                    for ((perm, _) in all) {
                        nt = nt.replace(Regex("\\s*<uses-permission[^>]*${Regex.escape(perm)}[^>]*/>"), "")
                    }
                    val insert = all.filterIndexed { i, _ -> checked[i] }.joinToString("\n    ") { "<uses-permission android:name=\"${it.first}\" />" }
                    nt = if (insert.isEmpty()) nt else nt.replace("<application", "    $insert\n    <application")
                    lifecycleScope.launch {
                        val ok = GithubApiHelper.upsertFile(token, repoOwner, repoName, "app/src/main/AndroidManifest.xml", b64(nt.toByteArray(Charsets.UTF_8)), "Atur izin aplikasi dari PLA Manajer")
                        Toast.makeText(this@GithubRepoDetailActivity, if (ok) "Izin aplikasi disimpan." else "Gagal menyimpan izin.", Toast.LENGTH_LONG).show()
                    }
                }
                .setNegativeButton("Batal", null).show()
        }
    }

    private fun showBranches() {
        Toast.makeText(this, "Memuat cabang...", Toast.LENGTH_SHORT).show()
        lifecycleScope.launch {
            val branches = GithubApiHelper.getBranches(token, repoOwner, repoName)
            AlertDialog.Builder(this@GithubRepoDetailActivity)
                .setTitle("Daftar Cabang (Branch)")
                .setMessage(if (branches.isNullOrEmpty()) "Tidak ada data cabang." else branches.mapIndexed { i, br -> "${i + 1}. $br" }.joinToString("\n"))
                .setPositiveButton("Tutup", null).show()
        }
    }

    private fun showSignatureStatus() {
        Toast.makeText(this, "Memeriksa status tanda tangan...", Toast.LENGTH_SHORT).show()
        lifecycleScope.launch {
            val text = GithubApiHelper.getSecretsAndVariables(token, repoOwner, repoName)
            val hasKeystore = text.contains("KEYSTORE", true) || text.contains("SIGNING", true) || text.contains("KEY_", true)
            val msg = "Status tanda tangan repo ini: ${if (hasKeystore) "keystore/rahasia penandatanganan TERDETEKSI di Secrets." else "belum ada rahasia keystore terdeteksi."}\n\nMenu 10 melindungi aplikasi dari tanda tangan ulang dan menu 11 mengunci aplikasi ke satu tanda tangan — keduanya mengelola sisi GitHub-nya dari dalam aplikasi.\n\nCatatan jujur: membuat berkas keystore BARU dari nol di HP tidak bisa dilakukan di dalam aplikasi ini karena Android tidak menyediakan alat pembuat sertifikat (keytool) dan proyek ini tidak membawa pustaka kriptografi sertifikat; keystore dibuat sekali di komputer/GitHub Actions, sesudah itu seluruh pengelolaannya berjalan di aplikasi.\n\n$text"
            AlertDialog.Builder(this@GithubRepoDetailActivity)
                .setTitle("Tanda Tangan Aplikasi")
                .setMessage(msg)
                .setPositiveButton("Tutup", null).show()
        }
    }

    private fun showScheduleDialog() {
        val options = arrayOf("1 jam lagi", "6 jam lagi", "Besok pukul 07.00")
        AlertDialog.Builder(this).setTitle("Jadwalkan Pembuatan").setItems(options) { _, which ->
            val now = System.currentTimeMillis()
            val trigger = when (which) {
                0 -> now + 3600_000L
                1 -> now + 6 * 3600_000L
                else -> {
                    val cal = java.util.Calendar.getInstance().apply { add(java.util.Calendar.DAY_OF_YEAR, 1); set(java.util.Calendar.HOUR_OF_DAY, 7); set(java.util.Calendar.MINUTE, 0); set(java.util.Calendar.SECOND, 0) }
                    cal.timeInMillis
                }
            }
            val intent = Intent(this, BuildScheduleReceiver::class.java).apply {
                putExtra("owner", repoOwner); putExtra("repo", repoName)
            }
            val pi = android.app.PendingIntent.getBroadcast(this, (repoOwner + repoName).hashCode(), intent, android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE)
            val am = getSystemService(ALARM_SERVICE) as android.app.AlarmManager
            am.setAndAllowWhileIdle(android.app.AlarmManager.RTC_WAKEUP, trigger, pi)
            val fmt = SimpleDateFormat("dd MMM yyyy HH:mm", Locale("id"))
            Toast.makeText(this, "Pembuatan dijadwalkan: ${fmt.format(java.util.Date(trigger))}. Aplikasi akan memicu build GitHub pada jam itu.", Toast.LENGTH_LONG).show()
        }.show()
    }

    private fun replaceReleaseAsset(rel: GithubApiHelper.ReleaseFull, asset: GithubApiHelper.AssetInfo, uri: Uri) {
        Toast.makeText(this, "Mengganti berkas rilis...", Toast.LENGTH_LONG).show()
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val bytes = contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: throw Exception("berkas tidak terbaca")
                val name = asset.name
                val del = GithubApiHelper.deleteReleaseAsset(token, repoOwner, repoName, asset.id)
                val up = if (del) GithubApiHelper.uploadAssetToRelease(token, rel.uploadUrl, name, bytes) else false
                withContext(Dispatchers.Main) {
                    Toast.makeText(this@GithubRepoDetailActivity, if (up) "Berkas rilis '$name' berhasil diganti." else "Gagal mengganti berkas rilis.", Toast.LENGTH_LONG).show()
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) { Toast.makeText(this@GithubRepoDetailActivity, "Gagal: ${e.message}", Toast.LENGTH_LONG).show() }
            }
        }
    }

    private fun explainBuildLog(log: String): String {
        val hints = mutableListOf<String>()
        val low = log.lowercase()
        when {
            low.contains("compilation error") || low.contains("e: file:") -> hints.add("Penjelasan sederhana: ada KESALAHAN DI KODE program sehingga build berhenti. Baris yang diawali 'e: file:' menunjukkan berkas dan baris yang salah.")
            low.contains("could not resolve") || low.contains("failed to resolve") -> hints.add("Penjelasan sederhana: ada PUSTAKA (dependency) yang gagal diunduh — biasanya internet server atau nama pustaka salah tulis di build.gradle.")
            low.contains("aapt") || low.contains("resource linking failed") -> hints.add("Penjelasan sederhana: ada masalah pada BERKAS TAMPILAN (layout/gambar) — nama berkas atau isi XML ada yang tidak cocok.")
            low.contains("keystore") || low.contains("signing") -> hints.add("Penjelasan sederhana: masalah pada TANDA TANGAN aplikasi (keystore) — periksa menu 10/11 dan Secrets.")
            low.contains("success") -> hints.add("Penjelasan sederhana: build terakhir BERHASIL. Hasilnya ada di menu 7 (Unduh APK terbaru).")
        }
        return if (hints.isEmpty()) "" else "📖 " + hints.joinToString("\n")
    }

    // ===== MENU PROFESIONAL 35-37 =====

    private fun showProWorkflowDialog() {
        val options = arrayOf(
            "Jalur Build Bertahap (periksa → bangun → terbitkan)",
            "Build Varian Bersamaan (Debug + Release paralel)",
            "Cache Build Cerdas (Gradle disimpan antar build)",
            "Pilih Lingkungan Build (pengembangan/pengujian/produksi)",
            "Mode Hemat Build (manual saja + cache + batalkan antrean lama)"
        )
        AlertDialog.Builder(this).setTitle("Workflow Profesional").setItems(options) { _, which ->
            val yaml = when (which) {
                0 -> ApkBuilderHelper.stagedWorkflowYaml()
                1 -> ApkBuilderHelper.matrixWorkflowYaml()
                2 -> ApkBuilderHelper.cachedWorkflowYaml()
                3 -> ApkBuilderHelper.envWorkflowYaml()
                else -> hematWorkflowYaml()
            }
            Toast.makeText(this, "Memasang workflow...", Toast.LENGTH_LONG).show()
            lifecycleScope.launch {
                val ok = ApkBuilderHelper.installWorkflowYaml(token, repoOwner, repoName, yaml, "Pasang workflow profesional dari PLA Manajer")
                Toast.makeText(this@GithubRepoDetailActivity, if (ok) "Workflow terpasang & build dipicu oleh push ini." else "Gagal memasang workflow.", Toast.LENGTH_LONG).show()
                if (ok) { enqueueBuild(); watchBuildProgress() }
            }
        }.show()
    }

    private fun hematWorkflowYaml(): String = """
name: Build Hemat PLA
on:
  workflow_dispatch:
concurrency:
  group: build-hemat
  cancel-in-progress: true
jobs:
  bangun:
    runs-on: ubuntu-latest
    steps:
      - uses: actions/checkout@v3
      - name: Cache Gradle
        uses: actions/cache@v3
        with:
          path: |
            ~/.gradle/caches
            ~/.gradle/wrapper
          key: gradle-hemat-${'$'}{{ runner.os }}
      - name: set up JDK 17
        uses: actions/setup-java@v3
        with:
          java-version: '17'
          distribution: 'temurin'
      - name: Build Release
        run: |
          chmod +x ./gradlew
          ./gradlew assembleRelease
      - name: Upload APK
        uses: actions/upload-artifact@v4
        with:
          name: APK-Hemat
          path: app/build/outputs/apk/
""".trimIndent()

    private fun showCompareBuilds() {
        Toast.makeText(this, "Memuat riwayat build...", Toast.LENGTH_SHORT).show()
        lifecycleScope.launch {
            val runs = GithubApiHelper.getWorkflowRuns(token, repoOwner, repoName)
            if (runs.isNullOrEmpty() || runs.size < 2) {
                Toast.makeText(this@GithubRepoDetailActivity, "Perlu minimal 2 build untuk dibandingkan.", Toast.LENGTH_LONG).show()
                return@launch
            }
            val labels = runs.map { "#${it.id} • ${it.createdAt} • ${it.conclusion ?: it.status}" }.toTypedArray()
            AlertDialog.Builder(this@GithubRepoDetailActivity).setTitle("Pilih Build PERTAMA").setItems(labels) { _, first ->
                AlertDialog.Builder(this@GithubRepoDetailActivity).setTitle("Pilih Build KEDUA").setItems(labels) { _, second ->
                    if (first == second) { Toast.makeText(this@GithubRepoDetailActivity, "Pilih dua build yang berbeda.", Toast.LENGTH_SHORT).show(); return@setItems }
                    lifecycleScope.launch {
                        val a = GithubApiHelper.getRunById(token, repoOwner, repoName, runs[first].id)
                        val b = GithubApiHelper.getRunById(token, repoOwner, repoName, runs[second].id)
                        fun dur(st: GithubApiHelper.RunState?): String {
                            if (st == null) return "-"
                            return try {
                                val f = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }
                                val d = (f.parse(st.updatedAt)!!.time - f.parse(st.createdAt)!!.time) / 1000
                                "${d / 60} menit ${d % 60} detik"
                            } catch (e: Exception) { "-" }
                        }
                        val msg = "BUILD PERTAMA (#${runs[first].id})\nHasil: ${a?.conclusion ?: a?.status ?: "-"}\nDurasi: ${dur(a)}\nCabang: ${a?.branch ?: "-"}\n\nBUILD KEDUA (#${runs[second].id})\nHasil: ${b?.conclusion ?: b?.status ?: "-"}\nDurasi: ${dur(b)}\nCabang: ${b?.branch ?: "-"}"
                        AlertDialog.Builder(this@GithubRepoDetailActivity).setTitle("Perbandingan Dua Build").setMessage(msg).setPositiveButton("Tutup", null).show()
                    }
                }.show()
            }.show()
        }
    }

    private fun verifyApkSignature(apkFile: File) {
        lifecycleScope.launch(Dispatchers.IO) {
            val text = try {
                val md = java.security.MessageDigest.getInstance("SHA-256")
                apkFile.inputStream().use { input ->
                    val buf = ByteArray(8192)
                    var n = input.read(buf)
                    while (n > 0) { md.update(buf, 0, n); n = input.read(buf) }
                }
                val sha = md.digest().joinToString("") { "%02x".format(it) }
                val zip = java.util.zip.ZipFile(apkFile)
                val certs = zip.entries().toList().map { it.name }.filter { it.startsWith("META-INF/") && (it.endsWith(".RSA") || it.endsWith(".DSA") || it.endsWith(".EC")) }
                "Sidik berkas APK (SHA-256):\n$sha\n\nSertifikat tanda tangan di dalam APK: ${if (certs.isEmpty()) "TIDAK ditemukan (APK belum ditandatangani skema v1)" else certs.joinToString(", ")}\n\nCatatan: sidik ini adalah sidik BERKAS. Bila dua APK punya sidik berkas sama, isinya persis sama. Tanda tangan yang konsisten antar versi membuat pembaruan bisa dipasang di atas versi lama."
            } catch (e: Exception) { "Gagal memverifikasi: ${e.message}" }
            withContext(Dispatchers.Main) {
                AlertDialog.Builder(this@GithubRepoDetailActivity).setTitle("Verifikasi Sidik APK").setMessage(text).setPositiveButton("Tutup", null).show()
            }
        }
    }

    private fun showProToolsDialog() {
        val options = arrayOf(
            "Ekspor Laporan Build (simpan teks)",
            "Kirim Status Build Terakhir",
            "Pemeriksa Kesiapan Rilis",
            "Nomor Versi Otomatis (naikkan versi)",
            "Optimasi Ukuran Otomatis (minify + shrink)",
            "Arsip Hasil Build Berlabel",
            "Mode Draf Luring (simpan otomatis & pulihkan)",
            "Audit Keamanan Proyek",
            "Cari Teks di Seluruh Proyek",
            "Statistik Proyek",
            "Pengingat Jadwal Rilis",
            "Salin Pengaturan Proyek ke Repo Lain",
            "Sunting Kode Langsung (pilih berkas)"
        )
        AlertDialog.Builder(this).setTitle("Alat Profesional").setItems(options) { _, which ->
            when (which) {
                0 -> exportBuildReport()
                1 -> sendBuildStatus()
                2 -> releaseReadinessCheck()
                3 -> autoVersionBump()
                4 -> optimizeSize()
                5 -> archiveBuildLabeled()
                6 -> showOfflineDraft()
                7 -> securityAudit()
                8 -> searchProjectText()
                9 -> showProjectStats()
                10 -> showReleaseReminder()
                11 -> copyProjectSettings()
                12 -> pickFileForCodeEdit()
            }
        }.show()
    }

    private fun exportBuildReport() {
        Toast.makeText(this, "Menyusun laporan...", Toast.LENGTH_SHORT).show()
        lifecycleScope.launch {
            val runs = GithubApiHelper.getWorkflowRuns(token, repoOwner, repoName) ?: emptyList()
            val releases = GithubApiHelper.getReleasesFull(token, repoOwner, repoName) ?: emptyList()
            val artifacts = GithubApiHelper.getArtifacts(token, repoOwner, repoName) ?: emptyList()
            val sb = StringBuilder()
            sb.append("LAPORAN BUILD PLA MANAJER\nRepo: $repoOwner/$repoName\nDibuat: ${SimpleDateFormat("dd MMM yyyy HH:mm", Locale("id")).format(java.util.Date())}\n\n")
            sb.append("RIWAYAT BUILD (${runs.size}):\n")
            runs.forEach { sb.append("• ${it.createdAt} — ${it.name}: ${it.conclusion ?: it.status}\n") }
            sb.append("\nRILIS (${releases.size}):\n")
            releases.forEach { sb.append("• ${it.tag} — ${it.name}\n") }
            sb.append("\nARTEFAK (${artifacts.size}):\n")
            artifacts.forEach { sb.append("• ${it.name} (${it.sizeBytes / 1024} KB)${if (it.expired) " [kadaluwarsa]" else ""}\n") }
            val dir = File(android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS), "PLA_Laporan").apply { mkdirs() }
            val f = File(dir, "laporan_build_${repoName}_${System.currentTimeMillis()}.txt")
            f.writeText(sb.toString())
            AlertDialog.Builder(this@GithubRepoDetailActivity)
                .setTitle("Laporan Build Diekspor")
                .setMessage("Tersimpan di: ${f.absolutePath}")
                .setPositiveButton("Bagikan") { _, _ ->
                    val send = Intent(Intent.ACTION_SEND).apply { type = "text/plain"; putExtra(Intent.EXTRA_TEXT, sb.toString()) }
                    startActivity(Intent.createChooser(send, "Kirim Laporan Build"))
                }
                .setNegativeButton("Tutup", null).show()
        }
    }

    private fun sendBuildStatus() {
        lifecycleScope.launch {
            val st = GithubApiHelper.getLatestRunState(token, repoOwner, repoName)
            val text = if (st == null) "Belum ada build untuk $repoOwner/$repoName."
                else "Status build terakhir $repoOwner/$repoName: ${st.status}${st.conclusion?.let { " ($it)" } ?: ""}, cabang ${st.branch}, mulai ${st.createdAt}."
            val send = Intent(Intent.ACTION_SEND).apply { type = "text/plain"; putExtra(Intent.EXTRA_TEXT, text) }
            startActivity(Intent.createChooser(send, "Kirim Status Build"))
        }
    }

    private fun releaseReadinessCheck() {
        Toast.makeText(this, "Memeriksa kesiapan rilis...", Toast.LENGTH_SHORT).show()
        lifecycleScope.launch {
            val runs = GithubApiHelper.getWorkflowRuns(token, repoOwner, repoName)
            val artifacts = GithubApiHelper.getArtifacts(token, repoOwner, repoName)
            val manifest = GithubApiHelper.getFileContentBase64(token, repoOwner, repoName, "app/src/main/AndroidManifest.xml")
            val gradle = GithubApiHelper.getFileContentBase64(token, repoOwner, repoName, "app/build.gradle")
                ?: GithubApiHelper.getFileContentBase64(token, repoOwner, repoName, "app/build.gradle.kts")
            val icons = GithubApiHelper.getRepoContents(token, repoOwner, repoName, "app/src/main/res")?.any { it.name.startsWith("mipmap") } ?: false
            fun mark(ok: Boolean) = if (ok) "✓" else "✗"
            val lastOk = runs?.firstOrNull()?.conclusion == "success"
            val msg = "Pemeriksa Kesiapan Rilis — $repoName\n\n" +
                "${mark(!runs.isNullOrEmpty())} Ada riwayat build\n" +
                "${mark(lastOk)} Build terakhir berhasil\n" +
                "${mark(!artifacts.isNullOrEmpty())} Ada artefak hasil build\n" +
                "${mark(manifest != null)} AndroidManifest.xml ada\n" +
                "${mark(gradle != null)} build.gradle ada\n" +
                "${mark(icons)} Folder ikon (mipmap) ada\n\n" +
                if (lastOk && !artifacts.isNullOrEmpty() && manifest != null) "Kesimpulan: SIAP RILIS." else "Kesimpulan: belum sepenuhnya siap — perbaiki tanda ✗ dulu."
            AlertDialog.Builder(this@GithubRepoDetailActivity).setTitle("Kesiapan Rilis").setMessage(msg).setPositiveButton("Tutup", null).show()
        }
    }

    private fun autoVersionBump() {
        Toast.makeText(this, "Memuat build.gradle...", Toast.LENGTH_SHORT).show()
        lifecycleScope.launch {
            var path = "app/build.gradle"
            var b64 = GithubApiHelper.getFileContentBase64(token, repoOwner, repoName, path)
            if (b64 == null) { path = "app/build.gradle.kts"; b64 = GithubApiHelper.getFileContentBase64(token, repoOwner, repoName, path) }
            if (b64 == null) { Toast.makeText(this@GithubRepoDetailActivity, "build.gradle tidak ditemukan.", Toast.LENGTH_LONG).show(); return@launch }
            val text = unb64(b64)
            val code = Regex("versionCode\\s*=?\\s*(\\d+)").find(text)?.groupValues?.get(1)?.toIntOrNull() ?: 1
            val name = Regex("versionName\\s*=?\\s*\"([^\"]+)\"").find(text)?.groupValues?.get(1) ?: "1.0"
            val parts = name.split(".").toMutableList()
            val lastIdx = parts.lastIndex
            parts[lastIdx] = ((parts[lastIdx].toIntOrNull() ?: 0) + 1).toString()
            val newName = parts.joinToString(".")
            AlertDialog.Builder(this@GithubRepoDetailActivity)
                .setTitle("Nomor Versi Otomatis")
                .setMessage("Versi sekarang: $name (kode $code)\nVersi baru: $newName (kode ${code + 1})\n\nNaikkan otomatis?")
                .setPositiveButton("Naikkan") { _, _ ->
                    var nt = Regex("(versionCode\\s*=?\\s*)\\d+").replace(text, "$1${code + 1}")
                    nt = Regex("(versionName\\s*=?\\s*\")[^\"]*(\")").replace(nt, "$1$newName$2")
                    lifecycleScope.launch {
                        val ok = GithubApiHelper.upsertFile(token, repoOwner, repoName, path, b64(nt.toByteArray(Charsets.UTF_8)), "Naikkan versi otomatis ke $newName (${code + 1})")
                        Toast.makeText(this@GithubRepoDetailActivity, if (ok) "Versi dinaikkan ke $newName (kode ${code + 1})." else "Gagal menaikkan versi.", Toast.LENGTH_LONG).show()
                    }
                }
                .setNegativeButton("Batal", null).show()
        }
    }

    private fun optimizeSize() {
        AlertDialog.Builder(this).setTitle("Optimasi Ukuran Otomatis")
            .setMessage("Mengaktifkan minifyEnabled + shrinkResources pada build rilis di build.gradle proyek ini (kode & sumber daya tak terpakai dibuang saat build, APK lebih kecil). Bisa dibatalkan dengan mengubah kembali ke false.")
            .setPositiveButton("Aktifkan") { _, _ ->
                lifecycleScope.launch {
                    var path = "app/build.gradle"
                    var b64c = GithubApiHelper.getFileContentBase64(token, repoOwner, repoName, path)
                    if (b64c == null) { path = "app/build.gradle.kts"; b64c = GithubApiHelper.getFileContentBase64(token, repoOwner, repoName, path) }
                    if (b64c == null) { Toast.makeText(this@GithubRepoDetailActivity, "build.gradle tidak ditemukan.", Toast.LENGTH_LONG).show(); return@launch }
                    var nt = unb64(b64c)
                    nt = nt.replace("minifyEnabled false", "minifyEnabled true").replace("isMinifyEnabled = false", "isMinifyEnabled = true")
                    nt = nt.replace("shrinkResources false", "shrinkResources true").replace("isShrinkResources = false", "isShrinkResources = true")
                    val ok = GithubApiHelper.upsertFile(token, repoOwner, repoName, path, b64(nt.toByteArray(Charsets.UTF_8)), "Optimasi ukuran otomatis dari PLA Manajer")
                    Toast.makeText(this@GithubRepoDetailActivity, if (ok) "Optimasi ukuran diaktifkan di $path." else "Gagal mengaktifkan optimasi.", Toast.LENGTH_LONG).show()
                }
            }
            .setNegativeButton("Batal", null).show()
    }

    private fun archiveBuildLabeled() {
        val et = EditText(this).apply { hint = "Label arsip (mis. v1.2 stabil)"; contentDescription = "Label arsip build" }
        AlertDialog.Builder(this).setTitle("Arsip Hasil Build Berlabel").setView(et)
            .setPositiveButton("Unduh & Arsipkan") { _, _ ->
                val label = et.text.toString().trim().replace(Regex("[^A-Za-z0-9._-]"), "_").ifEmpty { "tanpa_label" }
                Toast.makeText(this, "Mengunduh artefak terbaru...", Toast.LENGTH_LONG).show()
                lifecycleScope.launch {
                    val artifacts = GithubApiHelper.getArtifacts(token, repoOwner, repoName)
                    val art = artifacts?.firstOrNull { !it.expired }
                    if (art == null || art.downloadUrl.isEmpty()) { Toast.makeText(this@GithubRepoDetailActivity, "Tidak ada artefak untuk diarsipkan.", Toast.LENGTH_LONG).show(); return@launch }
                    val apk = GithubFeatureHelper.downloadArtifactApk(this@GithubRepoDetailActivity, token, art.downloadUrl, art.name)
                    if (apk == null) { Toast.makeText(this@GithubRepoDetailActivity, "Gagal mengunduh artefak.", Toast.LENGTH_LONG).show(); return@launch }
                    val dir = File(android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS), "PLA_Arsip").apply { mkdirs() }
                    val dest = File(dir, "${repoName}_${label}.apk")
                    apk.copyTo(dest, overwrite = true)
                    Toast.makeText(this@GithubRepoDetailActivity, "Arsip tersimpan: ${dest.absolutePath}", Toast.LENGTH_LONG).show()
                }
            }
            .setNegativeButton("Batal", null).show()
    }

    private fun showOfflineDraft() {
        val prefs = getSharedPreferences("offline_draft", MODE_PRIVATE)
        val key = "draft_${repoOwner}_$repoName"
        val et = EditText(this).apply {
            setText(prefs.getString(key, ""))
            hint = "Draf luring: catatan rilis / rencana versi. Tersimpan OTOMATIS di HP ini saat mengetik, tanpa internet."
            contentDescription = "Draf luring proyek"
            minLines = 5
        }
        et.addTextChangedListener(object : android.text.TextWatcher {
            override fun afterTextChanged(s: android.text.Editable?) { prefs.edit().putString(key, s?.toString() ?: "").apply() }
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        })
        AlertDialog.Builder(this).setTitle("Mode Draf Luring — $repoName")
            .setMessage("Draf tersimpan otomatis di perangkat dan dipulihkan saat dibuka lagi, walau tanpa internet.")
            .setView(et)
            .setPositiveButton("Terapkan ke Catatan Rilis") { _, _ ->
                pendingReleaseBody = et.text.toString()
                Toast.makeText(this, "Draf dimuat sebagai catatan rilis. Buka menu 12 untuk membuat rilisnya.", Toast.LENGTH_LONG).show()
            }
            .setNegativeButton("Tutup", null).show()
    }

    private fun securityAudit() {
        Toast.makeText(this, "Mengaudit keamanan proyek...", Toast.LENGTH_SHORT).show()
        lifecycleScope.launch {
            val info = GithubApiHelper.getRepoDetailInfo(token, repoOwner, repoName)
            val secrets = GithubApiHelper.getSecretsAndVariables(token, repoOwner, repoName)
            val secretCount = secrets.lines().count { it.startsWith("•") && !it.contains("belum ada") }
            val manifestB64 = GithubApiHelper.getFileContentBase64(token, repoOwner, repoName, "app/src/main/AndroidManifest.xml")
            val perms = manifestB64?.let {
                Regex("android.permission.[A-Z_]+").findAll(unb64(it)).map { m -> m.value }.distinct().toList()
            } ?: emptyList()
            val sensitive = perms.filter { it.contains("LOCATION") || it.contains("CAMERA") || it.contains("RECORD") || it.contains("SMS") || it.contains("CONTACTS") }
            val msg = "AUDIT KEAMANAN — $repoName\n\n$info\n\nRahasia (secrets) terdaftar: $secretCount nama (nilai tidak pernah terbaca).\n\nIzin di manifest (${perms.size}):\n${perms.joinToString("\n") { "• $it" }}\n\nIzin sensitif yang perlu alasan jelas: ${if (sensitive.isEmpty()) "tidak ada" else sensitive.joinToString(", ")}\n\nSaran: simpan token hanya di Secrets GitHub, aktifkan rilis bertahap (menu 12 saluran Draf/Uji Coba) untuk proyek penting."
            AlertDialog.Builder(this@GithubRepoDetailActivity).setTitle("Audit Keamanan Proyek").setMessage(msg).setPositiveButton("Tutup", null).show()
        }
    }

    private fun searchProjectText() {
        val et = EditText(this).apply { hint = "Teks yang dicari di seluruh proyek"; contentDescription = "Teks pencarian proyek" }
        AlertDialog.Builder(this).setTitle("Cari Teks di Seluruh Proyek").setView(et)
            .setPositiveButton("Cari") { _, _ ->
                val q = et.text.toString().trim()
                if (q.isEmpty()) return@setPositiveButton
                Toast.makeText(this, "Mencari \"$q\"...", Toast.LENGTH_SHORT).show()
                lifecycleScope.launch {
                    val results = GithubApiHelper.searchCode(token, repoOwner, repoName, q)
                    if (results.isNullOrEmpty()) {
                        Toast.makeText(this@GithubRepoDetailActivity, "Tidak ditemukan (atau pencarian kode belum terindeks GitHub).", Toast.LENGTH_LONG).show()
                        return@launch
                    }
                    AlertDialog.Builder(this@GithubRepoDetailActivity)
                        .setTitle("Ditemukan di ${results.size} berkas")
                        .setItems(results.toTypedArray()) { _, which -> openCodeEditor(results[which]) }
                        .setNegativeButton("Tutup", null).show()
                }
            }
            .setNegativeButton("Batal", null).show()
    }

    private fun showProjectStats() {
        Toast.makeText(this, "Menghitung statistik...", Toast.LENGTH_SHORT).show()
        lifecycleScope.launch {
            val stats = GithubApiHelper.getRepoStats(token, repoOwner, repoName)
            AlertDialog.Builder(this@GithubRepoDetailActivity).setTitle("Statistik Proyek — $repoName").setMessage(stats).setPositiveButton("Tutup", null).show()
        }
    }

    private fun showReleaseReminder() {
        val options = arrayOf("Besok", "3 hari lagi", "7 hari lagi")
        AlertDialog.Builder(this).setTitle("Pengingat Jadwal Rilis").setItems(options) { _, which ->
            val days = intArrayOf(1, 3, 7)[which]
            val trigger = System.currentTimeMillis() + days * 24 * 3600_000L
            val intent = Intent(this, BuildScheduleReceiver::class.java).apply {
                action = "com.pla.manajer.REMIND_RELEASE"
                putExtra("owner", repoOwner); putExtra("repo", repoName)
            }
            val pi = android.app.PendingIntent.getBroadcast(this, ("remind" + repoOwner + repoName).hashCode(), intent, android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE)
            val am = getSystemService(ALARM_SERVICE) as android.app.AlarmManager
            am.setAndAllowWhileIdle(android.app.AlarmManager.RTC_WAKEUP, trigger, pi)
            Toast.makeText(this, "Pengingat rilis dipasang $days hari lagi untuk $repoName.", Toast.LENGTH_LONG).show()
        }.show()
    }

    private fun copyProjectSettings() {
        val et = EditText(this).apply { hint = "Repo tujuan (format: pemilik/nama-repo)"; contentDescription = "Repo tujuan salin pengaturan" }
        AlertDialog.Builder(this).setTitle("Salin Pengaturan Proyek").setView(et)
            .setPositiveButton("Salin") { _, _ ->
                val parts = et.text.toString().trim().split("/")
                if (parts.size != 2) { Toast.makeText(this, "Format harus pemilik/nama-repo.", Toast.LENGTH_SHORT).show(); return@setPositiveButton }
                Toast.makeText(this, "Menyalin workflow & build.gradle...", Toast.LENGTH_LONG).show()
                lifecycleScope.launch {
                    var okCount = 0
                    for (path in listOf(".github/workflows/build.yml", "app/build.gradle", "gradle.properties")) {
                        val content = GithubApiHelper.getFileContentBase64(token, repoOwner, repoName, path) ?: continue
                        if (GithubApiHelper.upsertFile(token, parts[0], parts[1], path, content, "Salin pengaturan dari $repoOwner/$repoName")) okCount++
                    }
                    Toast.makeText(this@GithubRepoDetailActivity, "Selesai: $okCount berkas pengaturan tersalin ke ${parts[1]}.", Toast.LENGTH_LONG).show()
                }
            }
            .setNegativeButton("Batal", null).show()
    }

    private fun pickFileForCodeEdit() {
        Toast.makeText(this, "Memuat daftar berkas...", Toast.LENGTH_SHORT).show()
        lifecycleScope.launch {
            val files = GithubApiHelper.getRepoContents(token, repoOwner, repoName, "")
            if (files.isNullOrEmpty()) { Toast.makeText(this@GithubRepoDetailActivity, "Tidak ada berkas.", Toast.LENGTH_SHORT).show(); return@launch }
            val fileOnly = files.filter { it.type == "file" }
            AlertDialog.Builder(this@GithubRepoDetailActivity)
                .setTitle("Pilih Berkas untuk Disunting")
                .setItems(fileOnly.map { it.name }.toTypedArray()) { _, which -> openCodeEditor(fileOnly[which].path) }
                .setNegativeButton("Batal", null).show()
        }
    }

    private fun openCodeEditor(path: String) {
        val intent = Intent(this, GithubCodeEditActivity::class.java).apply {
            putExtra("owner", repoOwner); putExtra("repo", repoName); putExtra("path", path)
        }
        startActivity(intent)
    }

    // ===== ASISTEN AI PROYEK (menu 38) — tanpa kunci API terpisah =====
    // Memakai GitHub Models dengan token GitHub pengguna sendiri yang
    // sudah tersimpan untuk pembuat aplikasi (lihat AiHelper).

    private val chatHistory = mutableListOf<com.pla.manajer.util.AiHelper.Msg>()
    private val voiceLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val text = result.data?.getStringArrayListExtra(android.speech.RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
        if (!text.isNullOrEmpty()) runAiCommand(text)
        else Toast.makeText(this, "Perintah suara tidak terbaca.", Toast.LENGTH_SHORT).show()
    }

    private fun aiSys() = "Kamu asisten di dalam aplikasi PLA Manajer untuk proyek GitHub $repoOwner/$repoName. Jawab Bahasa Indonesia, singkat, jelas, ramah untuk pengguna tunanetra (tanpa tabel rumit)."

    private fun showAiMenu() {
        val options = arrayOf(
            "Pilih Model AI (saat ini: ${com.pla.manajer.util.AiHelper.selectedModel(this)})",
            "Perintah AI Langsung (ketik bahasa biasa)",
            "Perintah Suara",
            "Obrolan AI dalam Proyek",
            "AI Pembuat Aplikasi dari Deskripsi",
            "AI Pemecah Error Build Terakhir",
            "AI Penulis Rilis & Deskripsi (dari commit)",
            "AI Pemeriksa Kode (pilih berkas)",
            "AI Pemberi Nama & Ikon",
            "AI Penerjemah Aplikasi (strings ke Inggris)"
        )
        AlertDialog.Builder(this).setTitle("Asisten AI Proyek").setItems(options) { _, which ->
            when (which) {
                0 -> showAiModelPicker()
                1 -> {
                    val et = EditText(this).apply { hint = "Tulis perintahmu, mis. 'buatkan catatan rilis dari commit terakhir'"; contentDescription = "Perintah AI" }
                    AlertDialog.Builder(this).setTitle("Perintah AI Langsung").setView(et)
                        .setPositiveButton("Jalankan") { _, _ -> runAiCommand(et.text.toString()) }
                        .setNegativeButton("Batal", null).show()
                }
                2 -> {
                    try {
                        val intent = Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                            putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL, android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                            putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE, "id-ID")
                            putExtra(android.speech.RecognizerIntent.EXTRA_PROMPT, "Ucapkan perintah untuk proyek ini")
                        }
                        voiceLauncher.launch(intent)
                    } catch (e: Exception) { Toast.makeText(this, "Perintah suara tidak tersedia di perangkat ini.", Toast.LENGTH_LONG).show() }
                }
                3 -> showAiChat()
                4 -> aiBuildFromDescription()
                5 -> aiFixBuildError()
                6 -> aiWriteReleaseNotes()
                7 -> aiReviewCode()
                8 -> aiNameAndIcon()
                9 -> aiTranslateApp()
            }
        }.show()
    }

    private fun runAiCommand(command: String) {
        if (command.isBlank()) return
        Toast.makeText(this, "AI memproses perintah...", Toast.LENGTH_LONG).show()
        lifecycleScope.launch {
            val result = com.pla.manajer.util.AiHelper.ask(this@GithubRepoDetailActivity, token, aiSys(), "Perintah pengguna: $command\n\nJawab dengan penjelasan + langkah konkret memakai menu-menu PLA Manajer (menu bernomor di halaman repo). Bila perintahnya adalah membuat teks (nama, deskripsi, catatan), langsung tulis teksnya.")
            result.fold(
                onSuccess = { answer ->
                    AlertDialog.Builder(this@GithubRepoDetailActivity).setTitle("Jawaban AI").setMessage(answer).setPositiveButton("Tutup", null).show()
                },
                onFailure = { e -> showAiError(e) }
            )
        }
    }

    private fun showAiError(e: Throwable) {
        // Penjelasan dibedakan per penyebab (jaringan ≠ token ≠ kuota),
        // lihat AiHelper.explain — tidak lagi menyalahkan token untuk
        // semua jenis kegagalan.
        AlertDialog.Builder(this)
            .setTitle("AI Belum Bisa Dipakai")
            .setMessage(com.pla.manajer.util.AiHelper.explain(e))
            .setPositiveButton("Tutup", null).show()
    }

    /** Pemilih model AI: daftar dari katalog resmi GitHub Models bila
     *  bisa diambil (sama dengan situsnya), kalau tidak daftar bawaan. */
    private fun showAiModelPicker() {
        Toast.makeText(this, "Mengambil daftar model...", Toast.LENGTH_SHORT).show()
        lifecycleScope.launch {
            val catalog = com.pla.manajer.util.AiHelper.fetchCatalog(token)
            val models = catalog.getOrElse { com.pla.manajer.util.AiHelper.FALLBACK_MODELS }
            val fromCatalog = catalog.isSuccess
            val current = com.pla.manajer.util.AiHelper.selectedModel(this@GithubRepoDetailActivity)
            val labels = models.map { if (it.id == current) "✓ ${it.label}" else it.label }.toTypedArray()
            AlertDialog.Builder(this@GithubRepoDetailActivity)
                .setTitle(if (fromCatalog) "Pilih Model AI (dari katalog GitHub Models)" else "Pilih Model AI (daftar bawaan — katalog daring gagal diambil)")
                .setItems(labels) { _, which ->
                    com.pla.manajer.util.Prefs(this@GithubRepoDetailActivity).aiModel = models[which].id
                    Toast.makeText(this@GithubRepoDetailActivity, "Model AI: ${models[which].label}", Toast.LENGTH_LONG).show()
                }
                .setNegativeButton("Batal", null).show()
        }
    }

    private fun showAiChat() {
        val et = EditText(this).apply { hint = "Pesan untuk AI tentang proyek ini"; contentDescription = "Pesan obrolan AI" }
        AlertDialog.Builder(this).setTitle("Obrolan AI — $repoName").setView(et)
            .setPositiveButton("Kirim") { _, _ ->
                val text = et.text.toString()
                if (text.isBlank()) return@setPositiveButton
                if (chatHistory.isEmpty()) chatHistory.add(com.pla.manajer.util.AiHelper.Msg("system", aiSys()))
                chatHistory.add(com.pla.manajer.util.AiHelper.Msg("user", text))
                Toast.makeText(this, "AI menjawab...", Toast.LENGTH_SHORT).show()
                lifecycleScope.launch {
                    val result = com.pla.manajer.util.AiHelper.chat(this@GithubRepoDetailActivity, token, chatHistory)
                    result.fold(
                        onSuccess = { answer ->
                            chatHistory.add(com.pla.manajer.util.AiHelper.Msg("assistant", answer))
                            AlertDialog.Builder(this@GithubRepoDetailActivity).setTitle("AI").setMessage(answer)
                                .setPositiveButton("Lanjut Mengobrol") { _, _ -> showAiChat() }
                                .setNegativeButton("Tutup", null).show()
                        },
                        onFailure = { e -> showAiError(e) }
                    )
                }
            }
            .setNegativeButton("Tutup", null).show()
    }

    private fun aiBuildFromDescription() {
        val et = EditText(this).apply { hint = "Jelaskan aplikasimu, mis. 'aplikasi catatan harian sederhana dengan pengingat'"; contentDescription = "Deskripsi aplikasi"; minLines = 3 }
        AlertDialog.Builder(this).setTitle("AI Pembuat Aplikasi dari Deskripsi").setView(et)
            .setPositiveButton("Buatkan") { _, _ ->
                val desc = et.text.toString()
                if (desc.isBlank()) return@setPositiveButton
                Toast.makeText(this, "AI menyusun proyek...", Toast.LENGTH_LONG).show()
                lifecycleScope.launch {
                    val result = com.pla.manajer.util.AiHelper.ask(this@GithubRepoDetailActivity, token, aiSys(),
                        "Deskripsi aplikasi: $desc\n\nBuat jawaban dengan format PERSIS:\nNAMA: <nama aplikasi>\nPAKET: <nama paket, mis. com.contoh.app>\nREADME:\n<isi README.md lengkap dalam markdown>")
                    result.fold(
                        onSuccess = { answer ->
                            val appName = Regex("NAMA:\\s*(.+)").find(answer)?.groupValues?.get(1)?.trim() ?: repoName
                            val readme = answer.substringAfter("README:", answer)
                            val okReadme = GithubApiHelper.upsertFile(token, repoOwner, repoName, "README.md", b64(readme.toByteArray(Charsets.UTF_8)), "README dari AI (deskripsi aplikasi)")
                            val stringsB64 = GithubApiHelper.getFileContentBase64(token, repoOwner, repoName, "app/src/main/res/values/strings.xml")
                            var okName = false
                            if (stringsB64 != null) {
                                val st = unb64(stringsB64)
                                val nt = if (st.contains("app_name")) Regex("(<string name=\"app_name\">)[^<]*(</string>)").replace(st, "$1$appName$2")
                                    else st.replace("</resources>", "    <string name=\"app_name\">$appName</string>\n</resources>")
                                okName = GithubApiHelper.upsertFile(token, repoOwner, repoName, "app/src/main/res/values/strings.xml", b64(nt.toByteArray(Charsets.UTF_8)), "Nama aplikasi dari AI: $appName")
                            }
                            AlertDialog.Builder(this@GithubRepoDetailActivity)
                                .setTitle("Proyek Disusun AI")
                                .setMessage("Nama aplikasi: $appName\nREADME.md: ${if (okReadme) "terunggah" else "gagal"}\nNama di strings.xml: ${if (okName) "diperbarui" else "tidak ditemukan/dilewati"}\n\nIsi lengkap jawaban AI:\n$answer")
                                .setPositiveButton("Tutup", null).show()
                        },
                        onFailure = { e -> showAiError(e) }
                    )
                }
            }
            .setNegativeButton("Batal", null).show()
    }

    private fun aiFixBuildError() {
        Toast.makeText(this, "AI membaca log build terakhir...", Toast.LENGTH_LONG).show()
        lifecycleScope.launch {
            val log = GithubFeatureHelper.getLatestRunLog(token, repoOwner, repoName)
            val result = com.pla.manajer.util.AiHelper.ask(this@GithubRepoDetailActivity, token, aiSys(),
                "Ini log build yang gagal:\n${log.take(6000)}\n\nJelaskan penyebabnya dengan bahasa sederhana, lalu langkah perbaikannya satu per satu. Akhiri dengan baris: BERKAS: <path berkas yang paling mungkin salah, atau ->")
            result.fold(
                onSuccess = { answer ->
                    val file = Regex("BERKAS:\\s*(\\S+)").find(answer)?.groupValues?.get(1)
                    val dlg = AlertDialog.Builder(this@GithubRepoDetailActivity)
                        .setTitle("AI Pemecah Error Build")
                        .setMessage(answer)
                        .setNegativeButton("Tutup", null)
                    if (file != null && file != "-" && file.endsWith(".yml")) {
                        dlg.setPositiveButton("Perbaiki Otomatis: Pasang Ulang Workflow") { _, _ ->
                            lifecycleScope.launch {
                                val ok = ApkBuilderHelper.setupBuildWorkflow(token, repoOwner, repoName, true)
                                Toast.makeText(this@GithubRepoDetailActivity, if (ok) "Workflow dipasang ulang & build dipicu." else "Gagal memasang ulang workflow.", Toast.LENGTH_LONG).show()
                                if (ok) watchBuildProgress()
                            }
                        }
                    } else if (file != null && file != "-") {
                        dlg.setPositiveButton("Buka Berkas di Editor Kode") { _, _ -> openCodeEditor(file) }
                    }
                    dlg.show()
                },
                onFailure = { e -> showAiError(e) }
            )
        }
    }

    private fun aiWriteReleaseNotes() {
        Toast.makeText(this, "AI menulis dari riwayat commit...", Toast.LENGTH_LONG).show()
        lifecycleScope.launch {
            val commits = GithubApiHelper.getRepoCommitsFull(token, repoOwner, repoName) ?: emptyList()
            val commitText = commits.take(20).joinToString("\n") { "• ${it.message}" }
            val result = com.pla.manajer.util.AiHelper.ask(this@GithubRepoDetailActivity, token, aiSys(),
                "Tulis catatan rilis (release notes) Bahasa Indonesia yang rapi dari commit berikut:\n$commitText\n\nHanya tulis catatan rilisnya saja.")
            result.fold(
                onSuccess = { notes ->
                    AlertDialog.Builder(this@GithubRepoDetailActivity)
                        .setTitle("Catatan Rilis dari AI")
                        .setMessage(notes)
                        .setPositiveButton("Pakai untuk Rilis Baru") { _, _ ->
                            pendingReleaseBody = notes
                            val channels = arrayOf("Stabil (langsung terbit)", "Uji Coba (prarilis)", "Draf (belum terbit)")
                            AlertDialog.Builder(this@GithubRepoDetailActivity).setTitle("Saluran Rilis").setItems(channels) { _, which ->
                                pendingReleaseDraft = which == 2
                                pendingReleasePrerelease = which == 1
                                showCreateReleaseDialog()
                            }.show()
                        }
                        .setNegativeButton("Tutup", null).show()
                },
                onFailure = { e -> showAiError(e) }
            )
        }
    }

    private fun aiReviewCode() {
        Toast.makeText(this, "Memuat daftar berkas...", Toast.LENGTH_SHORT).show()
        lifecycleScope.launch {
            val files = GithubApiHelper.getRepoContents(token, repoOwner, repoName, "")?.filter { it.type == "file" } ?: emptyList()
            if (files.isEmpty()) { Toast.makeText(this@GithubRepoDetailActivity, "Tidak ada berkas.", Toast.LENGTH_SHORT).show(); return@launch }
            AlertDialog.Builder(this@GithubRepoDetailActivity)
                .setTitle("AI Pemeriksa Kode — Pilih Berkas")
                .setItems(files.map { it.name }.toTypedArray()) { _, which ->
                    val path = files[which].path
                    Toast.makeText(this@GithubRepoDetailActivity, "AI memeriksa $path...", Toast.LENGTH_LONG).show()
                    lifecycleScope.launch {
                        val content = GithubApiHelper.getFileContentBase64(token, repoOwner, repoName, path)?.let { unb64(it) } ?: ""
                        if (content.isEmpty()) { Toast.makeText(this@GithubRepoDetailActivity, "Berkas tidak terbaca.", Toast.LENGTH_SHORT).show(); return@launch }
                        val result = com.pla.manajer.util.AiHelper.ask(this@GithubRepoDetailActivity, token, aiSys(),
                            "Periksa berkas kode $path berikut. Beri ringkasan fungsi, masalah yang ditemukan, dan saran perbaikan (Bahasa Indonesia sederhana):\n\n${content.take(6000)}")
                        result.fold(
                            onSuccess = { answer -> AlertDialog.Builder(this@GithubRepoDetailActivity).setTitle("Hasil Periksa AI — $path").setMessage(answer).setPositiveButton("Tutup", null).show() },
                            onFailure = { e -> showAiError(e) }
                        )
                    }
                }
                .setNegativeButton("Batal", null).show()
        }
    }

    private fun aiNameAndIcon() {
        val et = EditText(this).apply { hint = "Tema aplikasimu, mis. 'pijat panggilan Lamongan'"; contentDescription = "Tema aplikasi" }
        AlertDialog.Builder(this).setTitle("AI Pemberi Nama & Ikon").setView(et)
            .setPositiveButton("Minta Saran") { _, _ ->
                val theme = et.text.toString()
                if (theme.isBlank()) return@setPositiveButton
                Toast.makeText(this, "AI memikirkan nama...", Toast.LENGTH_SHORT).show()
                lifecycleScope.launch {
                    val result = com.pla.manajer.util.AiHelper.ask(this@GithubRepoDetailActivity, token, aiSys(),
                        "Tema aplikasi: $theme\n\nBeri 5 saran nama aplikasi (satu per baris, hanya namanya saja, tanpa nomor).")
                    result.fold(
                        onSuccess = { answer ->
                            val names = answer.lines().map { it.trim().trimStart('•', '-', ' ') }.filter { it.isNotEmpty() }.take(5)
                            if (names.isEmpty()) { Toast.makeText(this@GithubRepoDetailActivity, "AI tidak memberi saran.", Toast.LENGTH_SHORT).show(); return@fold }
                            AlertDialog.Builder(this@GithubRepoDetailActivity)
                                .setTitle("Pilih Nama (ikon huruf akan dibuat)")
                                .setItems(names.toTypedArray()) { _, which ->
                                    val chosen = names[which]
                                    lifecycleScope.launch(Dispatchers.IO) {
                                        val initials = chosen.split(" ").take(2).joinToString("") { it.take(1).uppercase() }.ifEmpty { "A" }
                                        val bmp = android.graphics.Bitmap.createBitmap(512, 512, android.graphics.Bitmap.Config.ARGB_8888)
                                        val c = android.graphics.Canvas(bmp)
                                        c.drawColor(android.graphics.Color.rgb(25, 118, 210))
                                        val paint = android.graphics.Paint().apply { color = android.graphics.Color.WHITE; textSize = 220f; isFakeBoldText = true; textAlign = android.graphics.Paint.Align.CENTER }
                                        c.drawText(initials, 256f, 330f, paint)
                                        val stream = java.io.ByteArrayOutputStream()
                                        bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, stream)
                                        val bytes = stream.toByteArray()
                                        val ok1 = GithubApiHelper.upsertFile(token, repoOwner, repoName, "app/src/main/res/mipmap-xxxhdpi/ic_launcher.png", b64(bytes), "Ikon huruf dari AI: $chosen")
                                        val stringsB64 = GithubApiHelper.getFileContentBase64(token, repoOwner, repoName, "app/src/main/res/values/strings.xml")
                                        if (stringsB64 != null) {
                                            val st = unb64(stringsB64)
                                            val nt = if (st.contains("app_name")) Regex("(<string name=\"app_name\">)[^<]*(</string>)").replace(st, "$1$chosen$2") else st
                                            GithubApiHelper.upsertFile(token, repoOwner, repoName, "app/src/main/res/values/strings.xml", b64(nt.toByteArray(Charsets.UTF_8)), "Nama aplikasi dari AI: $chosen")
                                        }
                                        withContext(Dispatchers.Main) {
                                            Toast.makeText(this@GithubRepoDetailActivity, if (ok1) "Nama '$chosen' dipasang + ikon huruf terunggah." else "Gagal mengunggah ikon.", Toast.LENGTH_LONG).show()
                                        }
                                    }
                                }
                                .setNegativeButton("Batal", null).show()
                        },
                        onFailure = { e -> showAiError(e) }
                    )
                }
            }
            .setNegativeButton("Batal", null).show()
    }

    private fun aiTranslateApp() {
        Toast.makeText(this, "AI menerjemahkan strings.xml...", Toast.LENGTH_LONG).show()
        lifecycleScope.launch {
            val stringsB64 = GithubApiHelper.getFileContentBase64(token, repoOwner, repoName, "app/src/main/res/values/strings.xml")
            if (stringsB64 == null) { Toast.makeText(this@GithubRepoDetailActivity, "strings.xml tidak ditemukan.", Toast.LENGTH_LONG).show(); return@launch }
            val content = unb64(stringsB64)
            val result = com.pla.manajer.util.AiHelper.ask(this@GithubRepoDetailActivity, token, aiSys(),
                "Terjemahkan nilai teks di strings.xml Android berikut ke Bahasa Inggris. Keluarkan HANYA isi XML lengkapnya (mulai <resources>), tanpa penjelasan:\n\n${content.take(6000)}")
            result.fold(
                onSuccess = { translated ->
                    val xml = translated.substringAfter("<resources>").let { "<resources>$it" }.substringBefore("</resources>") + "</resources>"
                    lifecycleScope.launch {
                        val ok = GithubApiHelper.upsertFile(token, repoOwner, repoName, "app/src/main/res/values-en/strings.xml", b64(xml.toByteArray(Charsets.UTF_8)), "Terjemahan Inggris dari AI")
                        Toast.makeText(this@GithubRepoDetailActivity, if (ok) "Terjemahan tersimpan di values-en/strings.xml." else "Gagal menyimpan terjemahan.", Toast.LENGTH_LONG).show()
                    }
                },
                onFailure = { e -> showAiError(e) }
            )
        }
    }

    // ===== KUNCI PROYEK DENGAN PIN (menu 39) =====

    private fun pinHash(pin: String): String {
        val md = java.security.MessageDigest.getInstance("SHA-256")
        return md.digest(("pla_pin_" + pin).toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
    }

    private fun showPinSettings() {
        val prefs = getSharedPreferences("project_pin", MODE_PRIVATE)
        val hasPin = !prefs.getString("pin_hash", null).isNullOrEmpty()
        val et = EditText(this).apply { hint = if (hasPin) "PIN baru (atau kosongkan lewat tombol Hapus)" else "Buat PIN proyek (angka/huruf)"; contentDescription = "PIN proyek"; inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD }
        val dlg = AlertDialog.Builder(this)
            .setTitle("Kunci Proyek dengan PIN")
            .setMessage(if (hasPin) "Proyek ini SUDAH terkunci PIN. PIN diminta setiap membuka halaman repo ini." else "Pasang PIN agar halaman proyek ini tidak bisa dibuka sembarang orang.")
            .setView(et)
            .setPositiveButton("Simpan PIN") { _, _ ->
                val pin = et.text.toString()
                if (pin.length >= 4) {
                    prefs.edit().putString("pin_hash", pinHash(pin)).apply()
                    Toast.makeText(this, "PIN proyek dipasang.", Toast.LENGTH_SHORT).show()
                } else Toast.makeText(this, "PIN minimal 4 karakter.", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Batal", null)
        if (hasPin) dlg.setNeutralButton("Hapus PIN") { _, _ -> prefs.edit().remove("pin_hash").apply(); Toast.makeText(this, "PIN proyek dihapus.", Toast.LENGTH_SHORT).show() }
        dlg.show()
    }

    private fun checkProjectPin() {
        val prefs = getSharedPreferences("project_pin", MODE_PRIVATE)
        val hash = prefs.getString("pin_hash", null)
        if (hash.isNullOrEmpty()) return
        val et = EditText(this).apply { hint = "Masukkan PIN proyek"; contentDescription = "Masukkan PIN proyek"; inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD }
        AlertDialog.Builder(this)
            .setTitle("Proyek Terkunci")
            .setMessage("Masukkan PIN untuk membuka proyek $repoName.")
            .setView(et)
            .setCancelable(false)
            .setPositiveButton("Buka") { _, _ ->
                if (pinHash(et.text.toString()) != hash) {
                    Toast.makeText(this, "PIN salah. Halaman ditutup.", Toast.LENGTH_LONG).show()
                    finish()
                }
            }
            .setNegativeButton("Tutup") { _, _ -> finish() }
            .show()
    }

    private fun openPages() {
        Toast.makeText(this, "Memuat status Pages...", Toast.LENGTH_SHORT).show()
        lifecycleScope.launch {
            val info = GithubApiHelper.getPagesInfo(token, repoOwner, repoName)
            AlertDialog.Builder(this@GithubRepoDetailActivity)
                .setTitle("Situs Web (GitHub Pages)")
                .setMessage(info)
                .setPositiveButton("Tutup", null).show()
        }
    }

    // ===== DALAM APLIKASI: secrets, unduh ZIP, tautan, detail run/commit/rilis =====
    private fun showSecretsDialog() {
        Toast.makeText(this, "Memuat secrets & variables...", Toast.LENGTH_SHORT).show()
        lifecycleScope.launch {
            val text = GithubApiHelper.getSecretsAndVariables(token, repoOwner, repoName)
            AlertDialog.Builder(this@GithubRepoDetailActivity)
                .setTitle("Secrets dan Variables")
                .setMessage(text)
                .setPositiveButton("Tutup", null).show()
        }
    }

    private fun downloadRepoZipInApp() {
        Toast.makeText(this, "Mengunduh ZIP repositori...", Toast.LENGTH_LONG).show()
        lifecycleScope.launch {
            val f = GithubApiHelper.downloadRepoZip(this@GithubRepoDetailActivity, token, repoOwner, repoName)
            if (f != null) {
                NotificationHelper(this@GithubRepoDetailActivity).showFile("Unduhan selesai", f.name, 0)
                com.pla.manajer.util.CompletionSound.play(this@GithubRepoDetailActivity)
                AlertDialog.Builder(this@GithubRepoDetailActivity)
                    .setTitle("ZIP Berhasil Diunduh")
                    .setMessage("Lokasi: ${f.absolutePath}\n\nEkstrak menjadi proyek lokal di folder PlaProjects supaya bisa dikerjakan di HP?")
                    .setPositiveButton("Ekstrak ke Proyek Lokal") { _, _ -> extractRepoZipToProject(f) }
                    .setNegativeButton("Tutup", null).show()
            } else Toast.makeText(this@GithubRepoDetailActivity, "Gagal mengunduh ZIP.", Toast.LENGTH_LONG).show()
        }
    }

    // ==========================================
    // EKSTRAK ZIP REPO KE PROYEK LOKAL (lanjutan menu 17)
    // ==========================================

    /** Ekstrak ZIP repo yang baru diunduh ke PlaProjects/<nama repo>.
     *  ZIP dari GitHub punya satu folder akar (pemilik-repo-sha): isinya
     *  yang menjadi proyek, bukan folder akarnya. Bila folder tujuan
     *  sudah ada, dipakai akhiran angka menaik seperti aturan nama
     *  aplikasi ini ("<nama> (1)", "(2)", ...) — tidak menimpa diam-diam. */
    private fun extractRepoZipToProject(zipFile: File) {
        Toast.makeText(this, "Mengekstrak ZIP ke proyek lokal...", Toast.LENGTH_LONG).show()
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                var tempDir: File? = null
                try {
                    val tmp = File(cacheDir, "ekstrak_repo_${System.currentTimeMillis()}").apply { mkdirs() }
                    tempDir = tmp
                    FileUtils.unzip(zipFile, tmp)
                    val children = tmp.listFiles()?.toList().orEmpty()
                    val contentRoot = if (children.size == 1 && children[0].isDirectory) children[0] else tmp
                    val projectsRoot = File(Environment.getExternalStorageDirectory(), "PlaProjects").apply { mkdirs() }
                    var target = File(projectsRoot, repoName)
                    var n = 1
                    while (target.exists()) { target = File(projectsRoot, "$repoName ($n)"); n++ }
                    target.mkdirs()
                    var count = 0
                    contentRoot.walkTopDown().forEach { if (it.isFile) count++ }
                    contentRoot.listFiles()?.forEach { child -> FileUtils.copy(child, File(target, child.name)) }
                    Pair(count, target.name)
                } catch (e: Exception) { null }
                finally { tempDir?.let { try { FileUtils.deleteRecursive(it) } catch (_: Exception) {} } }
            }
            if (result != null) {
                Toast.makeText(this@GithubRepoDetailActivity, "Ekstrak selesai: ${result.first} berkas ke PlaProjects/${result.second}", Toast.LENGTH_LONG).show()
                com.pla.manajer.util.CompletionSound.play(this@GithubRepoDetailActivity)
                AlertDialog.Builder(this@GithubRepoDetailActivity)
                    .setTitle("Ekstrak Selesai")
                    .setMessage("${result.first} berkas diekstrak ke folder PlaProjects/${result.second}.")
                    .setPositiveButton("Tutup", null).show()
            } else Toast.makeText(this@GithubRepoDetailActivity, "Gagal mengekstrak ZIP.", Toast.LENGTH_LONG).show()
        }
    }

    // ==========================================
    // MENU 40: UNGGAH FOLDER PROYEK KE REPO
    // ==========================================

    /** Langkah 1: daftar folder proyek di PlaProjects + pilihan telusur. */
    private fun showUploadFolderPicker() {
        val projectsRoot = File(Environment.getExternalStorageDirectory(), "PlaProjects")
        val projects = if (projectsRoot.isDirectory)
            projectsRoot.listFiles()?.filter { it.isDirectory }?.sortedBy { it.name.lowercase() } ?: emptyList()
        else emptyList()
        val labels = mutableListOf<String>()
        val actions = mutableListOf<() -> Unit>()
        projects.forEach { p -> labels.add("Proyek: ${p.name}"); actions.add { confirmAndUploadFolder(p) } }
        labels.add("Telusuri Memori Internal…")
        actions.add { val r = Environment.getExternalStorageDirectory(); browseFolderForUpload(r, r) }
        val sd = MediaBrowser.getSdCard(this)
        if (sd != null) { labels.add("Telusuri Kartu SD…"); actions.add { browseFolderForUpload(sd, sd) } }
        AlertDialog.Builder(this)
            .setTitle("Pilih Folder Proyek")
            .setItems(labels.toTypedArray()) { _, which -> actions.getOrNull(which)?.invoke() }
            .setNegativeButton("Batal", null)
            .show()
    }

    /** Telusur folder demi folder (berkas mentah, pola aplikasi ini).
     *  [root] adalah akar tempat telusur dimulai (memori internal atau
     *  kartu SD); tombol naik hanya muncul di bawah akar itu. */
    private fun browseFolderForUpload(dir: File, root: File) {
        val labels = mutableListOf<String>()
        val actions = mutableListOf<() -> Unit>()
        labels.add("Pilih folder ini (${dir.name})"); actions.add { confirmAndUploadFolder(dir) }
        val parent = dir.parentFile
        if (parent != null && dir.absolutePath != root.absolutePath &&
            dir.absolutePath.startsWith(root.absolutePath)) {
            labels.add("Naik ke folder atas (${parent.name})"); actions.add { browseFolderForUpload(parent, root) }
        }
        val subDirs = dir.listFiles()?.filter { it.isDirectory && it.name != ".git" }
            ?.sortedBy { it.name.lowercase() }.orEmpty()
        subDirs.forEach { sub -> labels.add(sub.name); actions.add { browseFolderForUpload(sub, root) } }
        AlertDialog.Builder(this)
            .setTitle("Telusuri Folder: ${dir.name}")
            .setItems(labels.toTypedArray()) { _, which -> actions.getOrNull(which)?.invoke() }
            .setNegativeButton("Batal", null)
            .show()
    }

    /** Kumpulkan berkas folder secara rekursif; folder .git dilewati. */
    private fun collectFolderEntries(folder: File): List<Pair<String, File>> {
        if (folder.name == ".git") return emptyList()
        val out = mutableListOf<Pair<String, File>>()
        folder.walkTopDown().onEnter { dir -> dir == folder || dir.name != ".git" }.forEach { f ->
            if (f.isFile) {
                val rel = f.relativeTo(folder).invariantSeparatorsPath
                if (rel.isNotEmpty()) out.add(rel to f)
            }
        }
        return out.sortedBy { it.first.lowercase() }
    }

    /** Langkah 2: konfirmasi jumlah berkas sebelum mengunggah. */
    private fun confirmAndUploadFolder(folder: File) {
        Toast.makeText(this, "Memindai isi folder...", Toast.LENGTH_SHORT).show()
        lifecycleScope.launch {
            val entries = withContext(Dispatchers.IO) { collectFolderEntries(folder) }
            if (entries.isEmpty()) {
                Toast.makeText(this@GithubRepoDetailActivity, "Folder kosong atau hanya berisi folder .git. Tidak ada berkas untuk diunggah.", Toast.LENGTH_LONG).show()
                return@launch
            }
            AlertDialog.Builder(this@GithubRepoDetailActivity)
                .setTitle("Unggah Folder Proyek")
                .setMessage("Folder: ${folder.name}\nLokasi: ${folder.absolutePath}\n\n${entries.size} berkas akan diunggah ke repo $repoOwner/$repoName. Berkas dengan jalur yang sama di repo akan diperbarui. Isi folder .git dilewati.")
                .setPositiveButton("Unggah") { _, _ -> uploadFolderEntries(folder.name, entries) }
                .setNegativeButton("Batal", null)
                .show()
        }
    }

    /** Kotak proses unggahan — gaya yang sama dengan mesin transfer berkas. */
    private fun showUploadProgress(folderName: String) {
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(56, 32, 56, 8)
        }
        val tv = TextView(this).apply {
            text = "Menyiapkan unggahan…"
            textSize = 15f
            contentDescription = "Kemajuan unggahan"
        }
        val bar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progress = 0
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                .apply { topMargin = 24 }
            contentDescription = "Bilah kemajuan unggahan"
        }
        container.addView(tv)
        container.addView(bar)
        uploadProgressText = tv
        uploadProgressBar = bar
        val d = AlertDialog.Builder(this)
            .setTitle("Mengunggah folder $folderName")
            .setView(container)
            .setPositiveButton("Sembunyikan") { _, _ ->
                // Kotak ditutup, unggahan TETAP jalan di latar.
                uploadDialogShowing = false
            }
            .setNegativeButton("Berhenti") { _, _ ->
                // Berhenti = menghentikan unggahan; yang sudah terunggah tetap tinggal.
                uploadStopRequested = true
            }
            .setCancelable(false)
            .create()
        d.setOnDismissListener { uploadDialogShowing = false }
        uploadDialog = d
        d.show()
        uploadDialogShowing = true
    }

    private fun updateUploadProgress(index: Int, total: Int, relPath: String) {
        val percent = if (total > 0) ((index - 1) * 100) / total else 0
        uploadProgressText?.text = "Berkas $index dari $total: $relPath\nKe: $repoOwner/$repoName ($percent%)"
        uploadProgressBar?.progress = percent
        uploadProgressText?.announceForAccessibility("Berkas $index dari $total: ${relPath.substringAfterLast('/')}")
    }

    /** Langkah 3: unggah satu per satu lewat upsertFile yang sudah ada. */
    private fun uploadFolderEntries(folderName: String, entries: List<Pair<String, File>>) {
        uploadStopRequested = false
        showUploadProgress(folderName)
        lifecycleScope.launch {
            var okCount = 0
            val failures = mutableListOf<String>()
            var stopped = false
            for ((i, entry) in entries.withIndex()) {
                if (uploadStopRequested) { stopped = true; break }
                val (relPath, file) = entry
                updateUploadProgress(i + 1, entries.size, relPath)
                // API isi berkas GitHub menolak berkas di atas sekitar 1 MB;
                // jangan dibaca/diunggah — catat alasannya langsung.
                if (file.length() > 1_000_000L) {
                    failures.add("$relPath — berkas terlalu besar (batas unggah sekitar 1 MB per berkas)")
                    continue
                }
                val bytes = withContext(Dispatchers.IO) { try { file.readBytes() } catch (e: Exception) { null } }
                if (bytes == null) { failures.add("$relPath — berkas tidak bisa dibaca"); continue }
                val ok = GithubApiHelper.upsertFile(token, repoOwner, repoName, relPath, b64(bytes), "Unggah folder proyek dari aplikasi")
                if (ok) okCount++ else failures.add("$relPath — gagal terhubung ke GitHub (periksa internet atau izin token)")
            }
            try { uploadDialog?.dismiss() } catch (_: Exception) {}
            uploadDialog = null
            uploadDialogShowing = false
            uploadProgressText = null
            uploadProgressBar = null
            if (isFinishing || isDestroyed) return@launch
            val sb = StringBuilder()
            sb.append("Berhasil diunggah: $okCount dari ${entries.size} berkas ke repo $repoOwner/$repoName.")
            if (stopped) sb.append("\nUnggahan dihentikan olehmu. Berkas yang sudah terunggah tetap tinggal di repo.")
            if (failures.isNotEmpty()) {
                sb.append("\n\nGagal/dilewati (${failures.size}):")
                failures.take(12).forEach { sb.append("\n• $it") }
                if (failures.size > 12) sb.append("\n• …dan ${failures.size - 12} berkas lainnya")
            }
            AlertDialog.Builder(this@GithubRepoDetailActivity)
                .setTitle(if (stopped) "Unggahan Dihentikan" else "Unggahan Selesai")
                .setMessage(sb.toString())
                .setPositiveButton("Tutup", null)
                .show()
            Toast.makeText(this@GithubRepoDetailActivity, "Unggah folder: $okCount berhasil, ${failures.size} gagal.", Toast.LENGTH_LONG).show()
            if (!stopped && failures.isEmpty() && okCount > 0) com.pla.manajer.util.CompletionSound.play(this@GithubRepoDetailActivity)
        }
    }

    private fun showLinksDialog() {
        val pagesUrl = if (repoName.endsWith(".github.io")) "https://$repoName" else "https://$repoOwner.github.io/$repoName"
        AlertDialog.Builder(this)
            .setTitle("Tautan Repositori")
            .setMessage("Repo: $repoHtmlUrl\n\nSitus (Pages): $pagesUrl")
            .setPositiveButton("Salin Tautan Repo") { _, _ -> copyLink() }
            .setNegativeButton("Tutup", null).show()
    }

    private fun showRunDetail(r: GithubApiHelper.RunInfo) {
        AlertDialog.Builder(this)
            .setTitle(r.name)
            .setMessage("Status: ${r.status}\nHasil: ${r.conclusion ?: "masih berjalan"}\nDibuat: ${r.createdAt}\n\nDetail lengkap langkah build ada di menu 8 (Lihat workflow dan log) — semua di dalam aplikasi.")
            .setPositiveButton("Jalankan Ulang") { _, _ ->
                lifecycleScope.launch {
                    val ok = GithubApiHelper.rerunRun(token, repoOwner, repoName, r.id)
                    Toast.makeText(this@GithubRepoDetailActivity, if (ok) "Build dijalankan ulang." else "Gagal menjalankan ulang.", Toast.LENGTH_LONG).show()
                    if (ok) watchBuildProgress()
                }
            }
            .setNeutralButton("Batalkan Build") { _, _ ->
                lifecycleScope.launch {
                    val ok = GithubApiHelper.cancelRun(token, repoOwner, repoName, r.id)
                    Toast.makeText(this@GithubRepoDetailActivity, if (ok) "Permintaan batal dikirim." else "Gagal membatalkan (mungkin sudah selesai).", Toast.LENGTH_LONG).show()
                }
            }
            .setNegativeButton("Tutup", null).show()
    }

    private fun shareApk(apkFile: File) {
        try {
            val uri = androidx.core.content.FileProvider.getUriForFile(this, "$packageName.provider", apkFile)
            val send = Intent(Intent.ACTION_SEND).apply {
                type = "application/vnd.android.package-archive"
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(send, "Bagikan APK"))
        } catch (e: Exception) { Toast.makeText(this, "Gagal membagikan: ${e.message}", Toast.LENGTH_LONG).show() }
    }

    private fun inspectApk(apkFile: File) {
        lifecycleScope.launch(Dispatchers.IO) {
            val text = try {
                val zip = java.util.zip.ZipFile(apkFile)
                val names = zip.entries().toList().map { it.name }
                val dex = names.count { it.startsWith("classes") && it.endsWith(".dex") }
                val libs = names.filter { it.startsWith("lib/") }.map { it.split("/").getOrNull(1) }.distinct()
                val resCount = names.count { it.startsWith("res/") }
                val entries = zip.entries().toList()
                fun sizeOf(pred: (String) -> Boolean) = entries.filter { pred(it.name) }.sumOf { it.size } / 1024
                val dexKb = sizeOf { it.startsWith("classes") && it.endsWith(".dex") }
                val libKb = sizeOf { it.startsWith("lib/") }
                val resKb = sizeOf { it.startsWith("res/") }
                val assetsKb = sizeOf { it.startsWith("assets/") }
                val totalKb = apkFile.length() / 1024
                val otherKb = (totalKb - dexKb - libKb - resKb - assetsKb).coerceAtLeast(0)
                "Isi APK ${apkFile.name}:\n\n• Total berkas: ${names.size}\n• Berkas kode (dex): $dex\n• Pustaka native: ${if (libs.isEmpty()) "tidak ada" else libs.joinToString(", ")}\n• Berkas tampilan (res): $resCount\n• AndroidManifest.xml: ${if (names.contains("AndroidManifest.xml")) "ada" else "tidak ada"}\n\nPETA UKURAN (total $totalKb KB):\n• Kode (dex): $dexKb KB\n• Pustaka native: $libKb KB\n• Tampilan (res): $resKb KB\n• Aset: $assetsKb KB\n• Lainnya: $otherKb KB"
            } catch (e: Exception) { "Gagal memeriksa APK: ${e.message}" }
            withContext(Dispatchers.Main) {
                AlertDialog.Builder(this@GithubRepoDetailActivity).setTitle("Isi APK").setMessage(text).setPositiveButton("Tutup", null).show()
            }
        }
    }

    private fun showReleaseDetail(r: GithubApiHelper.ReleaseInfo) {
        lifecycleScope.launch {
            val detailed = GithubApiHelper.getReleasesDetailed(token, repoOwner, repoName)
            val full = detailed?.firstOrNull { it.id == r.id }
            if (full == null) {
                Toast.makeText(this@GithubRepoDetailActivity, "Gagal memuat detail rilis.", Toast.LENGTH_SHORT).show()
                return@launch
            }
            val bodyText = full.body.ifEmpty { "(tanpa catatan rilis)" }
            if (full.assets.isEmpty()) {
                AlertDialog.Builder(this@GithubRepoDetailActivity)
                    .setTitle("${full.tag} - ${full.name}")
                    .setMessage("$bodyText\n\nRilis ini tidak punya berkas aset.")
                    .setPositiveButton("Tutup", null).show()
            } else {
                val labels = full.assets.map { "${it.name} (${it.sizeBytes / 1024} KB, diunduh ${it.downloadCount}x)" }.toTypedArray()
                AlertDialog.Builder(this@GithubRepoDetailActivity)
                    .setTitle("${full.tag} - ${full.name}")
                    .setMessage("$bodyText\n\nKetuk aset untuk mengunduh di dalam aplikasi:")
                    .setItems(labels) { _, which ->
                        val asset = full.assets[which]
                        val acts = arrayOf("Unduh berkas ini", "Ganti berkas ini", "Hapus berkas ini")
                        AlertDialog.Builder(this@GithubRepoDetailActivity)
                            .setTitle(asset.name)
                            .setItems(acts) { _, ai ->
                                when (ai) {
                                    0 -> downloadAssetFile(asset)
                                    1 -> { pendingReplaceRelease = full; pendingReplaceAsset = asset; replaceAssetPicker.launch(arrayOf("*/*")) }
                                    2 -> lifecycleScope.launch {
                                        val ok = GithubApiHelper.deleteReleaseAsset(token, repoOwner, repoName, asset.id)
                                        Toast.makeText(this@GithubRepoDetailActivity, if (ok) "Berkas dihapus dari rilis." else "Gagal menghapus berkas.", Toast.LENGTH_LONG).show()
                                    }
                                }
                            }.show()
                    }
                    .setPositiveButton("Tutup", null).show()
            }
        }
    }

    private fun downloadAssetFile(asset: GithubApiHelper.AssetInfo) {
        Toast.makeText(this, "Mengunduh ${asset.name}...", Toast.LENGTH_LONG).show()
        lifecycleScope.launch {
            val f = GithubApiHelper.downloadReleaseAsset(this@GithubRepoDetailActivity, token, asset)
            if (f != null) {
                NotificationHelper(this@GithubRepoDetailActivity).showFile("Unduhan selesai", f.name, 0)
                com.pla.manajer.util.CompletionSound.play(this@GithubRepoDetailActivity)
                val isApk = f.name.endsWith(".apk", true)
                val acts = arrayOf("Instal APK", "Bagikan APK", "Periksa Isi APK", "Tutup")
                AlertDialog.Builder(this@GithubRepoDetailActivity)
                    .setTitle("Berhasil Diunduh")
                    .setMessage("Lokasi: ${f.absolutePath}")
                    .setItems(if (isApk) acts else arrayOf("Tutup")) { _, which ->
                        when (which) {
                            0 -> if (isApk) installApk(f)
                            1 -> shareApk(f)
                            2 -> inspectApk(f)
                        }
                    }.show()
            } else Toast.makeText(this@GithubRepoDetailActivity, "Gagal mengunduh aset.", Toast.LENGTH_LONG).show()
        }
    }

    private fun installApk(apkFile: File) {
        try {
            val uri = androidx.core.content.FileProvider.getUriForFile(this, "$packageName.provider", apkFile)
            val installIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            startActivity(installIntent)
        } catch (e: Exception) {
            Toast.makeText(this, "Izinkan instal dari sumber tidak dikenal di Pengaturan.", Toast.LENGTH_LONG).show()
        }
    }

    // Status MENUNGGU + DURASI selama build berjalan, notifikasi saat selesai.
    private fun watchBuildProgress() {
        val startMs = System.currentTimeMillis()
        val tv = TextView(this).apply {
            text = "Menunggu build dimulai di GitHub...\nSudah berjalan: 00:00"
            setPadding(50, 30, 50, 10)
            contentDescription = "Status menunggu pembangunan APK"
        }
        val dlg = AlertDialog.Builder(this)
            .setTitle("Pembangunan APK Berjalan")
            .setView(tv)
            .setNegativeButton("Tutup (build tetap berjalan)", null)
            .create()
        dlg.show()
        lifecycleScope.launch {
            var done: String? = null
            while (done == null) {
                kotlinx.coroutines.delay(5000)
                val elapsed = (System.currentTimeMillis() - startMs) / 1000
                val mmss = String.format("%02d:%02d", elapsed / 60, elapsed % 60)
                val state = GithubApiHelper.getLatestRunState(token, repoOwner, repoName)
                if (state != null && state.status == "completed") {
                    done = state.conclusion ?: "selesai"
                    tv.text = "Build selesai: ${done.uppercase()}\nTotal durasi tunggu: $mmss"
                } else {
                    tv.text = "Build sedang berjalan di GitHub (status: ${state?.status ?: "menunggu"})...\nSudah berjalan: $mmss"
                }
                if (!dlg.isShowing && done == null) break
            }
            if (done != null) {
                NotificationHelper(this@GithubRepoDetailActivity)
                    .showFile("Pembangunan APK selesai", "Hasil: ${done.uppercase()} untuk $repoName", 0)
                // Uji dasar otomatis setelah build (kartu profesional no. 5)
                var ujiText = ""
                if (done == "success") {
                    val arts = GithubApiHelper.getArtifacts(token, repoOwner, repoName)
                    val hasApk = !arts.isNullOrEmpty() && arts.any { !it.expired && it.sizeBytes > 0 }
                    ujiText = "\n\nUji dasar otomatis: artefak hasil build ${if (hasApk) "ADA dan tidak kosong — LOLOS" else "tidak ditemukan — PERIKSA menu 9"}."
                }
                if (dlg.isShowing) {
                    AlertDialog.Builder(this@GithubRepoDetailActivity)
                        .setTitle("Pembangunan Selesai")
                        .setMessage("Hasil: ${done.uppercase()}$ujiText\n\nUnduh hasilnya dari menu 7 (Unduh APK terbaru) — tetap di dalam aplikasi.")
                        .setPositiveButton("Tutup") { _, _ -> dlg.dismiss() }
                        .setNeutralButton("Kirim Status") { _, _ -> sendBuildStatus() }
                        .show()
                }
            }
        }
    }
}