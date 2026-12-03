package com.pla.manajer

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.pla.manajer.util.ApkBuilderHelper
import com.pla.manajer.util.GithubApiHelper
import com.pla.manajer.util.GithubFeatureHelper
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
    private var pendingReleaseName = ""
    private var pendingReleaseBody = ""

    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        setContentView(R.layout.activity_github_repo_detail)

        token = getSharedPreferences("PlaPrefs", MODE_PRIVATE).getString("github_token", "") ?: ""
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
        findViewById<Button>(R.id.btn12).setOnClickListener { showCreateReleaseDialog() }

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
                val acts = arrayOf("Instal APK", "Bagikan APK", "Periksa Isi APK", "Tutup")
                AlertDialog.Builder(this@GithubRepoDetailActivity)
                    .setTitle("APK Berhasil Diunduh!")
                    .setMessage("Lokasi: ${apkFile.absolutePath}")
                    .setItems(acts) { _, which ->
                        when (which) {
                            0 -> installApk(apkFile)
                            1 -> shareApk(apkFile)
                            2 -> inspectApk(apkFile)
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
            val releaseId = GithubApiHelper.createRelease(token, repoOwner, repoName, pendingReleaseTag, pendingReleaseName, pendingReleaseBody)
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
            getSharedPreferences("pla_builder", MODE_PRIVATE).edit().putString("token", token).apply()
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
                AlertDialog.Builder(this@GithubRepoDetailActivity)
                    .setTitle("ZIP Berhasil Diunduh")
                    .setMessage("Lokasi: ${f.absolutePath}")
                    .setPositiveButton("Tutup", null).show()
            } else Toast.makeText(this@GithubRepoDetailActivity, "Gagal mengunduh ZIP.", Toast.LENGTH_LONG).show()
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
                "Isi APK ${apkFile.name}:\n\n• Total berkas: ${names.size}\n• Berkas kode (dex): $dex\n• Pustaka native: ${if (libs.isEmpty()) "tidak ada" else libs.joinToString(", ")}\n• Berkas tampilan (res): $resCount\n• AndroidManifest.xml: ${if (names.contains("AndroidManifest.xml")) "ada" else "tidak ada"}\n• Ukuran: ${apkFile.length() / 1024} KB"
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
                if (dlg.isShowing) {
                    AlertDialog.Builder(this@GithubRepoDetailActivity)
                        .setTitle("Pembangunan Selesai")
                        .setMessage("Hasil: ${done.uppercase()}\n\nUnduh hasilnya dari menu 7 (Unduh APK terbaru) — tetap di dalam aplikasi.")
                        .setPositiveButton("Tutup") { _, _ -> dlg.dismiss() }
                        .show()
                }
            }
        }
    }
}