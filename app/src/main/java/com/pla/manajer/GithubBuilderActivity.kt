package com.pla.manajer

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.pla.manajer.util.ApkBuilderHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

class GithubBuilderActivity : AppCompatActivity() {

    private lateinit var layoutLogin: LinearLayout
    private lateinit var layoutMain: LinearLayout
    private lateinit var etToken: EditText

    private var token: String = ""
    private val client = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()

    private data class RepoItem(val name: String, val fullName: String, val isPrivate: Boolean, val htmlUrl: String)

    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        setContentView(R.layout.activity_github_builder)

        layoutLogin = findViewById(R.id.layoutLogin)
        layoutMain = findViewById(R.id.layoutMain)
        etToken = findViewById(R.id.etToken)

        val prefs = getSharedPreferences("PlaPrefs", MODE_PRIVATE)
        token = com.pla.manajer.util.TokenStore.get(this)

        if (token.isNotEmpty()) {
            layoutLogin.visibility = View.GONE
            layoutMain.visibility = View.VISIBLE
            setupMenuButtons()
        }

        findViewById<Button>(R.id.btnLogin).setOnClickListener {
            val inputToken = etToken.text.toString().trim()
            if (inputToken.isNotEmpty()) verifyAndSaveToken(inputToken)
            else Toast.makeText(this, "Token tidak boleh kosong", Toast.LENGTH_SHORT).show()
        }

        findViewById<Button>(R.id.btnBuatTokenWeb).setOnClickListener {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/settings/tokens/new")))
        }

        findViewById<Button>(R.id.btnBack).setOnClickListener { finish() }
    }

    private fun verifyAndSaveToken(inputToken: String) {
        lifecycleScope.launch {
            val isValid = withContext(Dispatchers.IO) {
                try {
                    val request = Request.Builder().url("https://api.github.com/user")
                        .header("Authorization", "token $inputToken").build()
                    client.newCall(request).execute().isSuccessful
                } catch (e: Exception) { false }
            }
            if (isValid) {
                token = inputToken
                com.pla.manajer.util.TokenStore.set(this@GithubBuilderActivity, token)
                layoutLogin.visibility = View.GONE
                layoutMain.visibility = View.VISIBLE
                setupMenuButtons()
                Toast.makeText(this@GithubBuilderActivity, "Login Berhasil!", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(this@GithubBuilderActivity, "Token tidak valid atau tidak ada internet", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun setupMenuButtons() {
        findViewById<Button>(R.id.btnMenu1).setOnClickListener { fetchMyRepos() }
        findViewById<Button>(R.id.btnMenu2).setOnClickListener { showSearchDialog() }
        findViewById<Button>(R.id.btnMenu3).setOnClickListener { showReleasesDialog() }
        findViewById<Button>(R.id.btnMenu4).setOnClickListener { showCreateRepoDialog() }
        findViewById<Button>(R.id.btnMenu5).setOnClickListener { showPagesInfoDialog() }
        findViewById<Button>(R.id.btnMenu6).setOnClickListener {
            val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            clipboard.setPrimaryClip(ClipData.newPlainText("GitHub Token", token))
            Toast.makeText(this, "Token disalin ke clipboard", Toast.LENGTH_SHORT).show()
        }
        findViewById<Button>(R.id.btnMenu7).setOnClickListener {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/settings/tokens/new")))
        }
        // MENU 8: PENGATURAN BUILD (sekarang NYATA)
        findViewById<Button>(R.id.btnMenu8).setOnClickListener { showBuildSettingsDialog() }
        findViewById<Button>(R.id.btnMenu9).setOnClickListener {
            Toast.makeText(this, "Tema: Mengikuti Sistem", Toast.LENGTH_SHORT).show()
        }
        findViewById<Button>(R.id.btnMenu10).setOnClickListener {
            com.pla.manajer.util.TokenStore.set(this, "")
            token = ""
            layoutMain.visibility = View.GONE
            layoutLogin.visibility = View.VISIBLE
            etToken.setText("")
            Toast.makeText(this, "Berhasil Logout", Toast.LENGTH_SHORT).show()
        }
        findViewById<Button>(R.id.btnMenu11).setOnClickListener { showOfflineHelp() }
        findViewById<Button>(R.id.btnMenu12).setOnClickListener { showUsageAndPlan() }
        // MENU 12 (baru): Asisten AI juga di halaman utama Builder —
        // sebelumnya hanya ada di halaman detail repo (menu 38), padahal
        // membuat proyek baru dimulai dari halaman ini.
        findViewById<Button>(R.id.btnMenu13).setOnClickListener { showAiMenuGeneral() }
    }

    // ===== ASISTEN AI UMUM (halaman utama Builder, tanpa repo terpilih) =====
    private val aiChatHistory = mutableListOf<com.pla.manajer.util.AiHelper.Msg>()
    private val aiVoiceLauncher = registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()) { result ->
        val text = result.data?.getStringArrayListExtra(android.speech.RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
        if (!text.isNullOrEmpty()) runAiGeneral(text)
        else Toast.makeText(this, "Perintah suara tidak terbaca.", Toast.LENGTH_SHORT).show()
    }

    private fun aiSysGeneral() = "Kamu asisten di dalam aplikasi PLA Manajer (pembuat aplikasi berbasis GitHub). Jawab Bahasa Indonesia, singkat, jelas, ramah untuk pengguna tunanetra (tanpa tabel rumit)."

    private fun showAiMenuGeneral() {
        val options = arrayOf(
            "Pilih Model AI (saat ini: ${com.pla.manajer.util.AiHelper.selectedModel(this)})",
            "Perintah AI Langsung (ketik bahasa biasa)",
            "Perintah Suara",
            "Obrolan AI",
            "AI Pembuat Aplikasi dari Deskripsi"
        )
        AlertDialog.Builder(this).setTitle("Asisten AI").setItems(options) { _, which ->
            when (which) {
                0 -> showAiModelPickerGeneral()
                1 -> {
                    val et = EditText(this).apply { hint = "Tulis perintahmu dengan bahasa biasa"; contentDescription = "Perintah AI" }
                    AlertDialog.Builder(this).setTitle("Perintah AI Langsung").setView(et)
                        .setPositiveButton("Jalankan") { _, _ -> runAiGeneral(et.text.toString()) }
                        .setNegativeButton("Batal", null).show()
                }
                2 -> {
                    try {
                        val intent = Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                            putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL, android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                            putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE, "id-ID")
                            putExtra(android.speech.RecognizerIntent.EXTRA_PROMPT, "Ucapkan perintahmu")
                        }
                        aiVoiceLauncher.launch(intent)
                    } catch (e: Exception) { Toast.makeText(this, "Perintah suara tidak tersedia di perangkat ini.", Toast.LENGTH_LONG).show() }
                }
                3 -> showAiChatGeneral()
                4 -> aiBuildFromDescriptionGeneral()
            }
        }.show()
    }

    private fun showAiModelPickerGeneral() {
        Toast.makeText(this, "Mengambil daftar model...", Toast.LENGTH_SHORT).show()
        lifecycleScope.launch {
            val catalog = com.pla.manajer.util.AiHelper.fetchCatalog(token)
            val models = catalog.getOrElse { com.pla.manajer.util.AiHelper.FALLBACK_MODELS }
            val current = com.pla.manajer.util.AiHelper.selectedModel(this@GithubBuilderActivity)
            val labels = models.map { if (it.id == current) "✓ ${it.label}" else it.label }.toTypedArray()
            AlertDialog.Builder(this@GithubBuilderActivity)
                .setTitle(if (catalog.isSuccess) "Pilih Model AI (dari katalog GitHub Models)" else "Pilih Model AI (daftar bawaan — katalog daring gagal diambil)")
                .setItems(labels) { _, which ->
                    com.pla.manajer.util.Prefs(this@GithubBuilderActivity).aiModel = models[which].id
                    Toast.makeText(this@GithubBuilderActivity, "Model AI: ${models[which].label}", Toast.LENGTH_LONG).show()
                }
                .setNegativeButton("Batal", null).show()
        }
    }

    private fun showAiErrorGeneral(e: Throwable) {
        AlertDialog.Builder(this).setTitle("AI Belum Bisa Dipakai")
            .setMessage(com.pla.manajer.util.AiHelper.explain(e))
            .setPositiveButton("Tutup", null).show()
    }

    private fun runAiGeneral(command: String) {
        if (command.isBlank()) return
        Toast.makeText(this, "AI memproses perintah...", Toast.LENGTH_LONG).show()
        lifecycleScope.launch {
            val result = com.pla.manajer.util.AiHelper.ask(this@GithubBuilderActivity, token, aiSysGeneral(), "Perintah pengguna: $command\n\nJawab dengan penjelasan + langkah konkret memakai menu-menu PLA Manajer. Bila perintahnya membuat teks (nama, deskripsi, catatan), langsung tulis teksnya.")
            result.fold(
                onSuccess = { answer -> AlertDialog.Builder(this@GithubBuilderActivity).setTitle("Jawaban AI").setMessage(answer).setPositiveButton("Tutup", null).show() },
                onFailure = { e -> showAiErrorGeneral(e) }
            )
        }
    }

    private fun showAiChatGeneral() {
        val et = EditText(this).apply { hint = "Pesan untuk AI"; contentDescription = "Pesan obrolan AI" }
        AlertDialog.Builder(this).setTitle("Obrolan AI").setView(et)
            .setPositiveButton("Kirim") { _, _ ->
                val text = et.text.toString()
                if (text.isBlank()) return@setPositiveButton
                if (aiChatHistory.isEmpty()) aiChatHistory.add(com.pla.manajer.util.AiHelper.Msg("system", aiSysGeneral()))
                aiChatHistory.add(com.pla.manajer.util.AiHelper.Msg("user", text))
                Toast.makeText(this, "AI menjawab...", Toast.LENGTH_SHORT).show()
                lifecycleScope.launch {
                    val result = com.pla.manajer.util.AiHelper.chat(this@GithubBuilderActivity, token, aiChatHistory)
                    result.fold(
                        onSuccess = { answer ->
                            aiChatHistory.add(com.pla.manajer.util.AiHelper.Msg("assistant", answer))
                            AlertDialog.Builder(this@GithubBuilderActivity).setTitle("AI").setMessage(answer)
                                .setPositiveButton("Lanjut Mengobrol") { _, _ -> showAiChatGeneral() }
                                .setNegativeButton("Tutup", null).show()
                        },
                        onFailure = { e -> showAiErrorGeneral(e) }
                    )
                }
            }
            .setNegativeButton("Tutup", null).show()
    }

    private fun aiBuildFromDescriptionGeneral() {
        val et = EditText(this).apply { hint = "Jelaskan aplikasimu, mis. 'aplikasi catatan harian sederhana dengan pengingat'"; contentDescription = "Deskripsi aplikasi"; minLines = 3 }
        AlertDialog.Builder(this).setTitle("AI Pembuat Aplikasi dari Deskripsi").setView(et)
            .setPositiveButton("Buatkan") { _, _ ->
                val desc = et.text.toString()
                if (desc.isBlank()) return@setPositiveButton
                Toast.makeText(this, "AI menyusun rancangan...", Toast.LENGTH_LONG).show()
                lifecycleScope.launch {
                    val result = com.pla.manajer.util.AiHelper.ask(this@GithubBuilderActivity, token, aiSysGeneral(),
                        "Deskripsi aplikasi: $desc\n\nBuat jawaban dengan format PERSIS:\nNAMA: <nama aplikasi>\nREPO: <nama repositori, huruf kecil dan tanda hubung>\nREADME:\n<isi README.md lengkap dalam markdown>")
                    result.fold(
                        onSuccess = { answer ->
                            val repoSlug = Regex("REPO:\\s*([A-Za-z0-9._-]+)").find(answer)?.groupValues?.get(1)?.trim() ?: ""
                            val b = AlertDialog.Builder(this@GithubBuilderActivity)
                                .setTitle("Rancangan dari AI")
                                .setMessage(answer)
                                .setNegativeButton("Tutup", null)
                            if (repoSlug.isNotEmpty()) {
                                b.setPositiveButton("Buat Repositori '$repoSlug'") { _, _ -> createRepo(repoSlug, desc) }
                            }
                            b.show()
                        },
                        onFailure = { e -> showAiErrorGeneral(e) }
                    )
                }
            }
            .setNegativeButton("Batal", null).show()
    }

    /** MENU 8: Pengaturan Build APK global */
    private fun showBuildSettingsDialog() {
        val options = arrayOf(
            "Pasang Workflow Build di Semua Repo",
            "Info Cara Kerja Build Otomatis",
            "Buka Dokumentasi GitHub Actions"
        )
        AlertDialog.Builder(this)
            .setTitle("Pengaturan Build APK")
            .setItems(options) { _, which ->
                when (which) {
                    0 -> showInstallWorkflowToAll()
                    1 -> showBuildHowItWorks()
                    2 -> showActionsInfoDialog()
                }
            }.show()
    }

    private fun showBuildHowItWorks() {
        val msg = """
            Cara kerja Build APK otomatis di PLA Manajer:
            
            1. PLA memasang file workflow (.yml) ke repo kamu via API.
            2. Workflow menjalankan Gradle di server GitHub (gratis).
            3. Hasil APK diunggah sebagai "Artefak" & "Rilis".
            4. Kamu unduh APK langsung dari menu 7 di halaman repo.
            
            Tidak butuh laptop. Semua berjalan di cloud GitHub.
            Build biasanya selesai dalam 2-5 menit.
        """.trimIndent()
        AlertDialog.Builder(this).setTitle("Cara Kerja Build").setMessage(msg).setPositiveButton("Mengerti", null).show()
    }

    private fun showInstallWorkflowToAll() {
        Toast.makeText(this, "Mengambil daftar repo...", Toast.LENGTH_SHORT).show()
        lifecycleScope.launch {
            val repos = withContext(Dispatchers.IO) {
                try {
                    val req = Request.Builder().url("https://api.github.com/user/repos?per_page=100")
                        .header("Authorization", "token $token").build()
                    val res = client.newCall(req).execute()
                    if (res.isSuccessful) {
                        val arr = JSONArray(res.body?.string() ?: "")
                        val list = mutableListOf<String>()
                        for (i in 0 until arr.length()) list.add(arr.getJSONObject(i).getString("name"))
                        list
                    } else null
                } catch (e: Exception) { null }
            }
            if (repos.isNullOrEmpty()) {
                Toast.makeText(this@GithubBuilderActivity, "Gagal mengambil repo", Toast.LENGTH_SHORT).show()
                return@launch
            }
            AlertDialog.Builder(this@GithubBuilderActivity)
                .setTitle("Pilih Repo untuk Dipasangi Workflow")
                .setItems(repos.toTypedArray()) { _, which ->
                    val repoName = repos[which]
                    val owner = token.let { /* owner diambil dari user */ }
                    lifecycleScope.launch {
                        val userReq = Request.Builder().url("https://api.github.com/user")
                            .header("Authorization", "token $token").build()
                        val userRes = withContext(Dispatchers.IO) { client.newCall(userReq).execute() }
                        val ownerName = if (userRes.isSuccessful) {
                            JSONObject(userRes.body?.string() ?: "").optString("login", "")
                        } else ""
                        if (ownerName.isEmpty()) {
                            Toast.makeText(this@GithubBuilderActivity, "Gagal deteksi pemilik", Toast.LENGTH_SHORT).show()
                            return@launch
                        }
                        Toast.makeText(this@GithubBuilderActivity, "Memasang workflow di $repoName...", Toast.LENGTH_SHORT).show()
                        val ok = ApkBuilderHelper.setupBuildWorkflow(token, ownerName, repoName, true)
                        Toast.makeText(this@GithubBuilderActivity, if (ok) "✅ Workflow terpasang di $repoName" else "❌ Gagal memasang", Toast.LENGTH_LONG).show()
                    }
                }
                .setNegativeButton("Batal", null).show()
        }
    }

    private fun openRepoDetail(repo: RepoItem) {
        startActivity(Intent(this, GithubRepoDetailActivity::class.java).apply {
            putExtra("repo_name", repo.name)
            putExtra("repo_full_name", repo.fullName)
            putExtra("repo_private", repo.isPrivate)
            putExtra("repo_url", repo.htmlUrl)
        })
    }

    private fun fetchMyRepos() {
        Toast.makeText(this, "Mengambil data...", Toast.LENGTH_SHORT).show()
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                try {
                    val request = Request.Builder().url("https://api.github.com/user/repos?per_page=100&sort=updated")
                        .header("Authorization", "token $token").build()
                    val response = client.newCall(request).execute()
                    val body = response.body?.string() ?: ""
                    if (response.isSuccessful) {
                        val jsonArray = JSONArray(body)
                        val list = mutableListOf<RepoItem>()
                        for (i in 0 until jsonArray.length()) {
                            val repo = jsonArray.getJSONObject(i)
                            list.add(RepoItem(repo.getString("name"), repo.getString("full_name"), repo.getBoolean("private"), repo.getString("html_url")))
                        }
                        list
                    } else null
                } catch (e: Exception) { null }
            }
            if (result != null) {
                if (result.isEmpty()) {
                    Toast.makeText(this@GithubBuilderActivity, "Belum ada repositori.", Toast.LENGTH_SHORT).show()
                } else {
                    val displayList = result.map { "${it.name} [${if (it.isPrivate) "Privat" else "Publik"}]" }
                    AlertDialog.Builder(this@GithubBuilderActivity)
                        .setTitle("Repositori Saya (${result.size})")
                        .setItems(displayList.toTypedArray()) { _, which -> openRepoDetail(result[which]) }
                        .setPositiveButton("Tutup", null).show()
                }
            } else {
                Toast.makeText(this@GithubBuilderActivity, "Gagal mengambil data repo", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun showSearchDialog() {
        val input = EditText(this).apply { hint = "Kata kunci repo" }
        AlertDialog.Builder(this).setTitle("Cari Repositori GitHub").setView(input)
            .setPositiveButton("Cari") { _, _ ->
                val query = input.text.toString().trim()
                if (query.isNotEmpty()) searchRepos(query)
            }.setNegativeButton("Batal", null).show()
    }

    private fun searchRepos(query: String) {
        Toast.makeText(this, "Mencari...", Toast.LENGTH_SHORT).show()
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                try {
                    val request = Request.Builder().url("https://api.github.com/search/repositories?q=${Uri.encode(query)}&per_page=15")
                        .header("Authorization", "token $token").build()
                    val response = client.newCall(request).execute()
                    val body = response.body?.string() ?: ""
                    if (response.isSuccessful) {
                        val items = JSONObject(body).getJSONArray("items")
                        val list = mutableListOf<Pair<RepoItem, Int>>()
                        for (i in 0 until items.length()) {
                            val repo = items.getJSONObject(i)
                            list.add(Pair(RepoItem(repo.getString("name"), repo.getString("full_name"), repo.getBoolean("private"), repo.getString("html_url")), repo.getInt("stargazers_count")))
                        }
                        list
                    } else null
                } catch (e: Exception) { null }
            }
            if (result != null) {
                if (result.isEmpty()) {
                    Toast.makeText(this@GithubBuilderActivity, "Tidak ditemukan", Toast.LENGTH_SHORT).show()
                } else {
                    val displayList = result.map { "${it.first.fullName}\n⭐ ${it.second}" }
                    AlertDialog.Builder(this@GithubBuilderActivity)
                        .setTitle("Hasil Pencarian: $query")
                        .setItems(displayList.toTypedArray()) { _, which -> openRepoDetail(result[which].first) }
                        .setPositiveButton("Tutup", null).show()
                }
            } else {
                Toast.makeText(this@GithubBuilderActivity, "Pencarian gagal", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun showReleasesDialog() {
        val input = EditText(this).apply { hint = "username/nama-repo" }
        AlertDialog.Builder(this).setTitle("Lihat Rilis Repositori").setView(input)
            .setPositiveButton("Lihat") { _, _ ->
                val repo = input.text.toString().trim()
                if (repo.isNotEmpty()) fetchReleases(repo)
            }.setNegativeButton("Batal", null).show()
    }

    private fun fetchReleases(repo: String) {
        Toast.makeText(this, "Mengambil rilis...", Toast.LENGTH_SHORT).show()
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                try {
                    val request = Request.Builder().url("https://api.github.com/repos/$repo/releases")
                        .header("Authorization", "token $token").build()
                    val response = client.newCall(request).execute()
                    val body = response.body?.string() ?: ""
                    if (response.isSuccessful) {
                        val jsonArray = JSONArray(body)
                        val list = mutableListOf<Pair<String, String>>()
                        for (i in 0 until jsonArray.length()) {
                            val release = jsonArray.getJSONObject(i)
                            list.add(Pair("${release.getString("tag_name")} - ${release.optString("name", "")}", release.optString("html_url", "https://github.com/$repo/releases")))
                        }
                        list
                    } else null
                } catch (e: Exception) { null }
            }
            if (result != null) {
                if (result.isEmpty()) {
                    Toast.makeText(this@GithubBuilderActivity, "Tidak ada rilis", Toast.LENGTH_SHORT).show()
                } else {
                    AlertDialog.Builder(this@GithubBuilderActivity)
                        .setTitle("Rilis $repo")
                        .setItems(result.map { it.first }.toTypedArray()) { _, _ -> showReleaseDetailInApp(repo) }
                        .setPositiveButton("Tutup", null).show()
                }
            } else {
                Toast.makeText(this@GithubBuilderActivity, "Gagal mengambil rilis", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun showCreateRepoDialog() {
        val layout = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(50, 20, 50, 20) }
        val etName = EditText(this).apply { hint = "Nama Repositori" }
        val etDesc = EditText(this).apply { hint = "Deskripsi Singkat" }
        layout.addView(etName); layout.addView(etDesc)

        AlertDialog.Builder(this).setTitle("Buat Repositori Baru").setView(layout)
            .setPositiveButton("Buat") { _, _ ->
                val name = etName.text.toString().trim()
                val desc = etDesc.text.toString().trim()
                if (name.isNotEmpty()) createRepo(name, desc)
            }.setNegativeButton("Batal", null).show()
    }

    private fun createRepo(name: String, desc: String) {
        lifecycleScope.launch {
            val success = withContext(Dispatchers.IO) {
                try {
                    val json = JSONObject().apply { put("name", name); put("description", desc); put("private", false) }
                    val requestBody = json.toString().toRequestBody("application/json; charset=utf-8".toMediaType())
                    val request = Request.Builder().url("https://api.github.com/user/repos")
                        .header("Authorization", "token $token").post(requestBody).build()
                    client.newCall(request).execute().isSuccessful
                } catch (e: Exception) { false }
            }
            if (success) {
                Toast.makeText(this@GithubBuilderActivity, "Repositori '$name' berhasil dibuat!", Toast.LENGTH_LONG).show()
                val owner = com.pla.manajer.util.GithubApiHelper.getMyLogin(token) ?: ""
                if (owner.isNotEmpty()) {
                    AlertDialog.Builder(this@GithubBuilderActivity)
                        .setTitle("Proyek Baru dari Nol")
                        .setMessage("Pasang template pembangunan APK sekarang agar proyek '$name' langsung bisa dibangun dari aplikasi?")
                        .setPositiveButton("Template Profesional") { _, _ ->
                            lifecycleScope.launch {
                                val ok = com.pla.manajer.util.ApkBuilderHelper.installWorkflowYaml(token, owner, name, com.pla.manajer.util.ApkBuilderHelper.stagedWorkflowYaml(), "Template profesional PLA")
                                com.pla.manajer.util.GithubApiHelper.upsertFile(token, owner, name, "README.md", android.util.Base64.encodeToString("# $name\n\nProyek dibuat dengan PLA Manajer (template profesional).\n".toByteArray(), android.util.Base64.NO_WRAP), "README template profesional")
                                com.pla.manajer.util.GithubApiHelper.upsertFile(token, owner, name, ".gitignore", android.util.Base64.encodeToString("*.iml\n.gradle\n/local.properties\n/build\n/app/build\n".toByteArray(), android.util.Base64.NO_WRAP), "gitignore template profesional")
                                Toast.makeText(this@GithubBuilderActivity, if (ok) "Template profesional terpasang (workflow bertahap + README + .gitignore)." else "Gagal memasang template profesional.", Toast.LENGTH_LONG).show()
                            }
                        }
                        .setNeutralButton("Template Standar") { _, _ ->
                            lifecycleScope.launch {
                                val ok = com.pla.manajer.util.ApkBuilderHelper.setupBuildWorkflow(token, owner, name, true)
                                Toast.makeText(this@GithubBuilderActivity, if (ok) "Template standar terpasang & build pertama dipicu." else "Gagal memasang template.", Toast.LENGTH_LONG).show()
                            }
                        }
                        .setNegativeButton("Nanti Saja", null).show()
                }
            }
            else Toast.makeText(this@GithubBuilderActivity, "Gagal membuat repositori", Toast.LENGTH_SHORT).show()
        }
    }

    // ===== DALAM APLIKASI (tanpa browser; pengecualian hanya membuat token) =====
    private fun showPagesInfoDialog() {
        val input = EditText(this).apply { hint = "username/nama-repo" }
        AlertDialog.Builder(this).setTitle("Status GitHub Pages").setView(input)
            .setPositiveButton("Lihat") { _, _ ->
                val parts = input.text.toString().trim().split("/")
                if (parts.size == 2) {
                    lifecycleScope.launch {
                        val info = com.pla.manajer.util.GithubApiHelper.getPagesInfo(token, parts[0], parts[1])
                        AlertDialog.Builder(this@GithubBuilderActivity).setTitle("GitHub Pages").setMessage(info).setPositiveButton("Tutup", null).show()
                    }
                }
            }.setNegativeButton("Batal", null).show()
    }

    private fun showActionsInfoDialog() {
        val msg = """
            GitHub Actions adalah mesin build otomatis GitHub:

            • Workflow adalah berkas .yml di folder .github/workflows repo.
            • Setiap push atau pemicu manual menjalankan build di server GitHub.
            • Hasilnya berupa Artefak (berkas unduhan) dan/atau Rilis.
            • Di PLA Manajer semua itu bisa dipantau dan diunduh dari menu repo (menu 5, 6, 7, 8) tanpa membuka situs.
        """.trimIndent()
        AlertDialog.Builder(this).setTitle("Tentang GitHub Actions").setMessage(msg).setPositiveButton("Tutup", null).show()
    }

    private fun showReleaseDetailInApp(repoFull: String) {
        val parts = repoFull.split("/")
        if (parts.size != 2) return
        lifecycleScope.launch {
            val releases = com.pla.manajer.util.GithubApiHelper.getReleasesDetailed(token, parts[0], parts[1])
            if (releases.isNullOrEmpty()) {
                Toast.makeText(this@GithubBuilderActivity, "Tidak ada detail rilis.", Toast.LENGTH_SHORT).show()
                return@launch
            }
            val labels = releases.map { "${it.tag} - ${it.name}" }.toTypedArray()
            AlertDialog.Builder(this@GithubBuilderActivity)
                .setTitle("Pilih Rilis")
                .setItems(labels) { _, which ->
                    val r = releases[which]
                    val bodyText = r.body.ifEmpty { "(tanpa catatan rilis)" }
                    if (r.assets.isEmpty()) {
                        AlertDialog.Builder(this@GithubBuilderActivity).setTitle("${r.tag} - ${r.name}").setMessage(bodyText).setPositiveButton("Tutup", null).show()
                    } else {
                        val assetLabels = r.assets.map { "${it.name} (${it.sizeBytes / 1024} KB)" }.toTypedArray()
                        AlertDialog.Builder(this@GithubBuilderActivity)
                            .setTitle("${r.tag} - ${r.name}")
                            .setMessage("$bodyText\n\nKetuk aset untuk mengunduh di dalam aplikasi:")
                            .setItems(assetLabels) { _, ai ->
                                val asset = r.assets[ai]
                                Toast.makeText(this@GithubBuilderActivity, "Mengunduh ${asset.name}...", Toast.LENGTH_LONG).show()
                                lifecycleScope.launch {
                                    val f = com.pla.manajer.util.GithubApiHelper.downloadReleaseAsset(this@GithubBuilderActivity, token, asset)
                                    Toast.makeText(this@GithubBuilderActivity, if (f != null) "Terunduh: ${f.absolutePath}" else "Gagal mengunduh", Toast.LENGTH_LONG).show()
                                }
                            }
                            .setPositiveButton("Tutup", null).show()
                    }
                }
                .setNegativeButton("Batal", null).show()
        }
    }

    /** Pusat Bantuan di aplikasi — luring penuh, teks tertanam. */
    private fun showOfflineHelp() {
        val text = """
            PUSAT BANTUAN PLA MANAJER — PEMBUAT APLIKASI
            (Berfungsi tanpa internet)

            MEMULAI
            • Masukkan token GitHub (menu 3 di halaman repo / tombol token). Token tersimpan TERENKRIPSI di HP.
            • Membuat token adalah SATU-SATUNYA langkah yang membuka situs web.

            ALUR MEMBUAT APLIKASI
            1. Buat repositori baru (menu 4) — pilih Template Profesional agar workflow + README langsung terpasang.
            2. Buka repo → menu 4 memasang workflow build; pantau status + durasi di dialog menunggu.
            3. Menu 7 mengunduh APK hasil dan bisa langsung dipasang (tanpa keluar aplikasi).
            4. Menu 12/13 mengelola rilis: saluran Draf/Uji Coba/Stabil, isi rilis, unduh & ganti berkas.

            MENU PROFESIONAL (35-37)
            • Workflow bertahap/varian/cache/lingkungan/hemat (35).
            • Bandingkan dua build (36).
            • Laporan build, kesiapan rilis, versi otomatis, optimasi ukuran, arsip berlabel, draf luring, audit keamanan, cari teks, statistik, pengingat rilis, salin pengaturan, sunting kode langsung (37).

            ASISTEN AI (38)
            • Tanpa kunci API: memakai GitHub Models dengan token GitHub milikmu sendiri.
            • Ada perintah ketik, perintah suara, obrolan, pemecah error, penulis rilis, pemeriksa kode, penerjemah.

            BILA BUILD GAGAL
            • Buka menu 8: log asli + penjelasan sederhana.
            • Atau menu 38 → AI Pemecah Error Build.
            • Jalankan ulang dari detail run (menu 5/6), batalkan dari tempat yang sama.

            KEAMANAN
            • Kunci proyek dengan PIN (menu 39).
            • Rahasia build hanya berupa NAMA di aplikasi; nilainya tidak pernah terbaca.
        """.trimIndent()
        AlertDialog.Builder(this).setTitle("Pusat Bantuan (Luring)").setMessage(text).setPositiveButton("Tutup", null).show()
    }

    /** Pengaturan: pemakaian, limit & langganan (setara halaman Billing situs). */
    private fun showUsageAndPlan() {
        Toast.makeText(this, "Memeriksa pemakaian & limit...", Toast.LENGTH_SHORT).show()
        lifecycleScope.launch {
            val usage = com.pla.manajer.util.GithubApiHelper.getBillingUsage(token)
            val tv = TextView(this@GithubBuilderActivity).apply {
                text = usage
                setPadding(50, 30, 50, 10)
                contentDescription = usage.replace("\n", ". ")
            }
            AlertDialog.Builder(this@GithubBuilderActivity)
                .setTitle("Pemakaian, Limit & Langganan")
                .setView(tv)
                .setPositiveButton("Lihat Paket & Upgrade") { _, _ -> showPlansDialog() }
                .setNegativeButton("Tutup", null).show()
        }
    }

    private fun showPlansDialog() {
        val text = """
            PILIHAN PAKET GITHUB (ringkasan; harga pasti & pembayaran ada di halaman penagihan GitHub):

            • Free — $0. Untuk pribadi: repo publik tanpa batas, 2.000 menit Actions/bulan, penyimpanan artefak 500 MB.
            • Pro — sekitar $4/bulan. 3.000 menit Actions/bulan, penyimpanan 1 GB, alat repo pribadi lebih lengkap.
            • Team — sekitar $4/pengguna/bulan. Untuk tim: 3.000 menit Actions, aturan cabang & peninjau kode.
            • Enterprise — mulai sekitar $21/pengguna/bulan. Keamanan & dukungan tingkat perusahaan, 50.000 menit Actions.

            Catatan jujur: GitHub TIDAK menyediakan pembelian/upgrade langganan lewat API — tidak ada endpoint untuk membayar. Jadi tombol Upgrade di bawah membuka halaman penagihan resmi GitHub untuk langkah PEMBAYARAN saja (sama seperti membuat token: satu-satunya langkah yang memang wajib di luar aplikasi). Semua pengecekan pemakaian, limit, dan sisa kuota berjalan penuh di dalam aplikasi.
        """.trimIndent()
        AlertDialog.Builder(this)
            .setTitle("Paket Langganan GitHub")
            .setMessage(text)
            .setPositiveButton("Upgrade di Halaman Penagihan GitHub") { _, _ ->
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/settings/billing")))
            }
            .setNegativeButton("Tutup", null).show()
    }
}
