package com.pla.manajer.util

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

object GithubApiHelper {
    private val client = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    data class RepoInfo(val name: String, val fullName: String, val isPrivate: Boolean, val htmlUrl: String, val description: String)
    data class FileInfo(val name: String, val path: String, val type: String, val size: Long, val sha: String)
    data class ArtifactInfo(val id: Long, val name: String, val sizeBytes: Long, val expired: Boolean, val downloadUrl: String)
    data class ReleaseInfo(val id: Long, val tag: String, val name: String, val htmlUrl: String)
    data class CommitInfo(val sha: String, val message: String, val date: String)
    data class RunInfo(val id: Long, val name: String, val status: String, val conclusion: String, val htmlUrl: String, val createdAt: String)

    suspend fun fetchMyRepos(token: String): List<RepoInfo>? = withContext(Dispatchers.IO) {
        try {
            val request = Request.Builder().url("https://api.github.com/user/repos?per_page=100&sort=updated").header("Authorization", "token $token").build()
            val response = client.newCall(request).execute()
            if (response.isSuccessful) {
                val jsonArray = JSONArray(response.body?.string() ?: "")
                val list = mutableListOf<RepoInfo>()
                for (i in 0 until jsonArray.length()) {
                    val obj = jsonArray.getJSONObject(i)
                    list.add(RepoInfo(obj.getString("name"), obj.getString("full_name"), obj.getBoolean("private"), obj.getString("html_url"), obj.optString("description", "")))
                }
                list
            } else null
        } catch (e: Exception) { null }
    }

    suspend fun getRepoContents(token: String, owner: String, repo: String, path: String = ""): List<FileInfo>? = withContext(Dispatchers.IO) {
        try {
            val url = "https://api.github.com/repos/$owner/$repo/contents/$path"
            val request = Request.Builder().url(url).header("Authorization", "token $token").build()
            val response = client.newCall(request).execute()
            if (response.isSuccessful) {
                val arr = JSONArray(response.body?.string() ?: "")
                val list = mutableListOf<FileInfo>()
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    list.add(FileInfo(
                        name = obj.getString("name"),
                        path = obj.getString("path"),
                        type = obj.getString("type"),
                        size = obj.optLong("size", 0),
                        sha = obj.getString("sha")
                    ))
                }
                list
            } else null
        } catch (e: Exception) { null }
    }

    suspend fun deleteFile(token: String, owner: String, repo: String, path: String, sha: String): Boolean = withContext(Dispatchers.IO) {
        try {
            val json = JSONObject().apply {
                put("message", "Hapus file via PLA Manajer")
                put("sha", sha)
            }
            val body = json.toString().toRequestBody("application/json; charset=utf-8".toMediaType())
            val request = Request.Builder()
                .url("https://api.github.com/repos/$owner/$repo/contents/$path")
                .header("Authorization", "token $token")
                .delete(body)
                .build()
            client.newCall(request).execute().isSuccessful
        } catch (e: Exception) { false }
    }

    suspend fun renameFile(token: String, owner: String, repo: String, oldPath: String, oldSha: String, newPath: String, contentBase64: String): Boolean = withContext(Dispatchers.IO) {
        try {
            val createJson = JSONObject().apply {
                put("message", "Rename file via PLA Manajer")
                put("content", contentBase64)
            }
            val createBody = createJson.toString().toRequestBody("application/json; charset=utf-8".toMediaType())
            val createReq = Request.Builder()
                .url("https://api.github.com/repos/$owner/$repo/contents/$newPath")
                .header("Authorization", "token $token")
                .put(createBody)
                .build()
            if (!client.newCall(createReq).execute().isSuccessful) return@withContext false

            val deleteJson = JSONObject().apply {
                put("message", "Hapus file lama setelah rename")
                put("sha", oldSha)
            }
            val deleteBody = deleteJson.toString().toRequestBody("application/json; charset=utf-8".toMediaType())
            val deleteReq = Request.Builder()
                .url("https://api.github.com/repos/$owner/$repo/contents/$oldPath")
                .header("Authorization", "token $token")
                .delete(deleteBody)
                .build()
            client.newCall(deleteReq).execute().isSuccessful
        } catch (e: Exception) { false }
    }

    suspend fun getFileCommits(token: String, owner: String, repo: String, filePath: String): List<Pair<String, String>>? = withContext(Dispatchers.IO) {
        try {
            val url = "https://api.github.com/repos/$owner/$repo/commits?path=$filePath"
            val request = Request.Builder().url(url).header("Authorization", "token $token").build()
            val response = client.newCall(request).execute()
            if (response.isSuccessful) {
                val arr = JSONArray(response.body?.string() ?: "")
                val list = mutableListOf<Pair<String, String>>()
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    val date = obj.getJSONObject("commit").getJSONObject("author").getString("date")
                    list.add(obj.getString("sha") to date)
                }
                list
            } else null
        } catch (e: Exception) { null }
    }

    suspend fun getFileContentBase64(token: String, owner: String, repo: String, path: String): String? = withContext(Dispatchers.IO) {
        try {
            val url = "https://api.github.com/repos/$owner/$repo/contents/$path"
            val request = Request.Builder().url(url).header("Authorization", "token $token").build()
            val response = client.newCall(request).execute()
            if (response.isSuccessful) {
                val obj = JSONObject(response.body?.string() ?: "")
                obj.optString("content", null)?.replace("\n", "")
            } else null
        } catch (e: Exception) { null }
    }

    /** BARU: Ambil isi file pada versi commit tertentu (untuk revert) */
    suspend fun getFileContentAtRef(token: String, owner: String, repo: String, path: String, ref: String): String? = withContext(Dispatchers.IO) {
        try {
            val url = "https://api.github.com/repos/$owner/$repo/contents/$path?ref=$ref"
            val request = Request.Builder().url(url).header("Authorization", "token $token").build()
            val response = client.newCall(request).execute()
            if (response.isSuccessful) {
                val obj = JSONObject(response.body?.string() ?: "")
                obj.optString("content", null)?.replace("\n", "")
            } else null
        } catch (e: Exception) { null }
    }

    /** BARU: Timpa file dengan konten base64 (untuk revert & edit) */
    suspend fun updateFileContent(token: String, owner: String, repo: String, path: String, sha: String, contentBase64: String, message: String): Boolean = withContext(Dispatchers.IO) {
        try {
            val json = JSONObject().apply {
                put("message", message)
                put("content", contentBase64)
                put("sha", sha)
            }
            val body = json.toString().toRequestBody("application/json; charset=utf-8".toMediaType())
            val req = Request.Builder()
                .url("https://api.github.com/repos/$owner/$repo/contents/$path")
                .header("Authorization", "token $token")
                .put(body)
                .build()
            client.newCall(req).execute().isSuccessful
        } catch (e: Exception) { false }
    }

    /** BARU: Daftar artefak (hasil build APK) */
    suspend fun getArtifacts(token: String, owner: String, repo: String): List<ArtifactInfo>? = withContext(Dispatchers.IO) {
        try {
            val req = Request.Builder().url("https://api.github.com/repos/$owner/$repo/actions/artifacts?per_page=30").header("Authorization", "token $token").build()
            val res = client.newCall(req).execute()
            if (res.isSuccessful) {
                val arr = JSONObject(res.body?.string() ?: "").getJSONArray("artifacts")
                val list = mutableListOf<ArtifactInfo>()
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    list.add(ArtifactInfo(
                        id = o.getLong("id"),
                        name = o.getString("name"),
                        sizeBytes = o.optLong("size_in_bytes", 0),
                        expired = o.optBoolean("expired", false),
                        downloadUrl = o.optString("archive_download_url", "")
                    ))
                }
                list
            } else null
        } catch (e: Exception) { null }
    }

    /** BARU: Hapus artefak */
    suspend fun deleteArtifact(token: String, owner: String, repo: String, artifactId: Long): Boolean = withContext(Dispatchers.IO) {
        try {
            val req = Request.Builder()
                .url("https://api.github.com/repos/$owner/$repo/actions/artifacts/$artifactId")
                .header("Authorization", "token $token")
                .delete()
                .build()
            client.newCall(req).execute().isSuccessful
        } catch (e: Exception) { false }
    }

    /** BARU: Daftar workflow runs (riwayat build) */
    suspend fun getWorkflowRuns(token: String, owner: String, repo: String): List<RunInfo>? = withContext(Dispatchers.IO) {
        try {
            val req = Request.Builder().url("https://api.github.com/repos/$owner/$repo/actions/runs?per_page=20").header("Authorization", "token $token").build()
            val res = client.newCall(req).execute()
            if (res.isSuccessful) {
                val arr = JSONObject(res.body?.string() ?: "").getJSONArray("workflow_runs")
                val list = mutableListOf<RunInfo>()
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    list.add(RunInfo(
                        id = o.getLong("id"),
                        name = o.optString("name", "Build"),
                        status = o.optString("status", ""),
                        conclusion = o.optString("conclusion", "berjalan"),
                        htmlUrl = o.optString("html_url", ""),
                        createdAt = o.optString("created_at", "")
                    ))
                }
                list
            } else null
        } catch (e: Exception) { null }
    }

    /** BARU: Daftar rilis lengkap dengan ID (untuk hapus) */
    suspend fun getReleasesFull(token: String, owner: String, repo: String): List<ReleaseInfo>? = withContext(Dispatchers.IO) {
        try {
            val req = Request.Builder().url("https://api.github.com/repos/$owner/$repo/releases").header("Authorization", "token $token").build()
            val res = client.newCall(req).execute()
            if (res.isSuccessful) {
                val arr = JSONArray(res.body?.string() ?: "")
                val list = mutableListOf<ReleaseInfo>()
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    list.add(ReleaseInfo(
                        id = o.getLong("id"),
                        tag = o.getString("tag_name"),
                        name = o.optString("name", ""),
                        htmlUrl = o.optString("html_url", "")
                    ))
                }
                list
            } else null
        } catch (e: Exception) { null }
    }

    /** BARU: Hapus rilis */
    suspend fun deleteRelease(token: String, owner: String, repo: String, releaseId: Long): Boolean = withContext(Dispatchers.IO) {
        try {
            val req = Request.Builder()
                .url("https://api.github.com/repos/$owner/$repo/releases/$releaseId")
                .header("Authorization", "token $token")
                .delete()
                .build()
            client.newCall(req).execute().isSuccessful
        } catch (e: Exception) { false }
    }

    /** BARU: Buat rilis baru */
    suspend fun createRelease(token: String, owner: String, repo: String, tag: String, name: String, body: String): Long? = withContext(Dispatchers.IO) {
        try {
            val json = JSONObject().apply {
                put("tag_name", tag)
                put("name", name)
                put("body", body)
                put("draft", false)
                put("prerelease", false)
            }
            val reqBody = json.toString().toRequestBody("application/json; charset=utf-8".toMediaType())
            val req = Request.Builder()
                .url("https://api.github.com/repos/$owner/$repo/releases")
                .header("Authorization", "token $token")
                .post(reqBody)
                .build()
            val res = client.newCall(req).execute()
            if (res.isSuccessful) JSONObject(res.body?.string() ?: "").getLong("id") else null
        } catch (e: Exception) { null }
    }

    /** BARU: Unggah aset (APK) ke rilis */
    suspend fun uploadReleaseAsset(token: String, owner: String, repo: String, releaseId: Long, fileName: String, fileBytes: ByteArray): Boolean = withContext(Dispatchers.IO) {
        try {
            val body = fileBytes.toRequestBody("application/vnd.android.package-archive".toMediaType())
            val req = Request.Builder()
                .url("https://uploads.github.com/repos/$owner/$repo/releases/$releaseId/assets?name=$fileName")
                .header("Authorization", "token $token")
                .post(body)
                .build()
            client.newCall(req).execute().isSuccessful
        } catch (e: Exception) { false }
    }

    /** BARU: Daftar commit repo lengkap */
    suspend fun getRepoCommitsFull(token: String, owner: String, repo: String): List<CommitInfo>? = withContext(Dispatchers.IO) {
        try {
            val req = Request.Builder().url("https://api.github.com/repos/$owner/$repo/commits?per_page=30").header("Authorization", "token $token").build()
            val res = client.newCall(req).execute()
            if (res.isSuccessful) {
                val arr = JSONArray(res.body?.string() ?: "")
                val list = mutableListOf<CommitInfo>()
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    list.add(CommitInfo(
                        sha = o.getString("sha"),
                        message = o.getJSONObject("commit").getString("message").replace("\n", " "),
                        date = o.getJSONObject("commit").getJSONObject("author").getString("date")
                    ))
                }
                list
            } else null
        } catch (e: Exception) { null }
    }

    /** BARU: Info repo lengkap (deskripsi, bintang, ukuran, branch) */
    suspend fun getRepoDetailInfo(token: String, owner: String, repo: String): String = withContext(Dispatchers.IO) {
        try {
            val req = Request.Builder().url("https://api.github.com/repos/$owner/$repo").header("Authorization", "token $token").build()
            val res = client.newCall(req).execute()
            if (res.isSuccessful) {
                val o = JSONObject(res.body?.string() ?: "")
                buildString {
                    append("Nama: ${o.getString("full_name")}\n")
                    append("Deskripsi: ${o.optString("description", "-")}\n")
                    append("Status: ${if (o.getBoolean("private")) "Privat" else "Publik"}\n")
                    append("Branch utama: ${o.optString("default_branch", "main")}\n")
                    append("Bintang: ${o.optInt("stargazers_count", 0)}\n")
                    append("Fork: ${o.optInt("forks_count", 0)}\n")
                    append("Ukuran: ${o.optLong("size", 0)} KB\n")
                    append("Dibuat: ${o.optString("created_at", "-")}\n")
                    append("Update terakhir: ${o.optString("pushed_at", "-")}")
                }
            } else "Gagal mengambil info repo."
        } catch (e: Exception) { "Error: ${e.message}" }
    }

    suspend fun deleteRepo(token: String, owner: String, repoName: String): Boolean = withContext(Dispatchers.IO) {
        try {
            val request = Request.Builder().url("https://api.github.com/repos/$owner/$repoName").header("Authorization", "token $token").delete().build()
            client.newCall(request).execute().isSuccessful
        } catch (e: Exception) { false }
    }

    suspend fun changePrivacy(token: String, owner: String, repoName: String, isPrivate: Boolean): Boolean = withContext(Dispatchers.IO) {
        try {
            val json = JSONObject().apply { put("private", isPrivate) }
            val body = json.toString().toRequestBody("application/json; charset=utf-8".toMediaType())
            val request = Request.Builder().url("https://api.github.com/repos/$owner/$repoName").header("Authorization", "token $token").patch(body).build()
            client.newCall(request).execute().isSuccessful
        } catch (e: Exception) { false }
    }

    suspend fun renameRepo(token: String, owner: String, repoName: String, newName: String): Boolean = withContext(Dispatchers.IO) {
        try {
            val json = JSONObject().apply { put("name", newName) }
            val body = json.toString().toRequestBody("application/json; charset=utf-8".toMediaType())
            val request = Request.Builder().url("https://api.github.com/repos/$owner/$repoName").header("Authorization", "token $token").patch(body).build()
            client.newCall(request).execute().isSuccessful
        } catch (e: Exception) { false }
    }

    // ===== TAMBAHAN: semua berjalan DI DALAM aplikasi lewat API (tanpa browser) =====

    data class AssetInfo(val id: Long, val name: String, val sizeBytes: Long, val downloadCount: Int, val apiUrl: String)
    data class ReleaseFull(val id: Long, val tag: String, val name: String, val body: String, val htmlUrl: String, val assets: List<AssetInfo>, val uploadUrl: String = "")
    data class RunState(val id: Long, val status: String, val conclusion: String?, val createdAt: String, val updatedAt: String, val branch: String)

    /** Rilis lengkap: keterangan/isi rilis + daftar aset yang bisa diunduh di aplikasi. */
    suspend fun getReleasesDetailed(token: String, owner: String, repo: String): List<ReleaseFull>? = withContext(Dispatchers.IO) {
        try {
            val req = Request.Builder().url("https://api.github.com/repos/$owner/$repo/releases").header("Authorization", "token $token").build()
            val res = client.newCall(req).execute()
            if (!res.isSuccessful) return@withContext null
            val arr = JSONArray(res.body?.string() ?: "")
            val list = mutableListOf<ReleaseFull>()
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val assets = mutableListOf<AssetInfo>()
                val aArr = o.optJSONArray("assets")
                if (aArr != null) for (j in 0 until aArr.length()) {
                    val a = aArr.getJSONObject(j)
                    assets.add(AssetInfo(a.getLong("id"), a.optString("name", ""), a.optLong("size", 0), a.optInt("download_count", 0), a.optString("url", "")))
                }
                list.add(ReleaseFull(o.getLong("id"), o.optString("tag_name", ""), o.optString("name", ""), o.optString("body", ""), o.optString("html_url", ""), assets, o.optString("upload_url", "").substringBefore("{")))
            }
            list
        } catch (e: Exception) { null }
    }

    /** Unduh aset rilis lewat API (Accept octet-stream) ke folder Download/PLA_Rilis. */
    suspend fun downloadReleaseAsset(context: android.content.Context, token: String, asset: AssetInfo): java.io.File? = withContext(Dispatchers.IO) {
        try {
            val req = Request.Builder().url(asset.apiUrl)
                .header("Authorization", "token $token")
                .header("Accept", "application/octet-stream").build()
            val res = client.newCall(req).execute()
            if (!res.isSuccessful) return@withContext null
            val bytes = res.body?.bytes() ?: return@withContext null
            val dir = java.io.File(android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS), "PLA_Rilis").apply { mkdirs() }
            val out = java.io.File(dir, asset.name)
            out.writeBytes(bytes)
            out
        } catch (e: Exception) { null }
    }

    /** Unduh ZIP repositori lewat API (zipball) ke folder Download/PLA_Rilis. */
    suspend fun downloadRepoZip(context: android.content.Context, token: String, owner: String, repo: String): java.io.File? = withContext(Dispatchers.IO) {
        try {
            val req = Request.Builder().url("https://api.github.com/repos/$owner/$repo/zipball").header("Authorization", "token $token").build()
            val res = client.newCall(req).execute()
            if (!res.isSuccessful) return@withContext null
            val bytes = res.body?.bytes() ?: return@withContext null
            val dir = java.io.File(android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS), "PLA_Rilis").apply { mkdirs() }
            val out = java.io.File(dir, "$repo.zip")
            out.writeBytes(bytes)
            out
        } catch (e: Exception) { null }
    }

    /** Nama-nama Secrets (nilainya memang tidak pernah bisa dibaca, juga di situs)
     *  + Variables (nama & nilai) — ditampilkan di dalam aplikasi. */
    suspend fun getSecretsAndVariables(token: String, owner: String, repo: String): String = withContext(Dispatchers.IO) {
        val sb = StringBuilder()
        try {
            val sReq = Request.Builder().url("https://api.github.com/repos/$owner/$repo/actions/secrets?per_page=100").header("Authorization", "token $token").build()
            val sRes = client.newCall(sReq).execute()
            sb.append("SECRETS (hanya nama; nilai rahasia tidak bisa dibaca di mana pun):\n")
            if (sRes.isSuccessful) {
                val arr = JSONObject(sRes.body?.string() ?: "{}").optJSONArray("secrets")
                if (arr == null || arr.length() == 0) sb.append("• (belum ada)\n")
                else for (i in 0 until arr.length()) sb.append("• ${arr.getJSONObject(i).optString("name")}\n")
            } else sb.append("• Gagal memuat (kode ${sRes.code})\n")
        } catch (e: Exception) { sb.append("• Error: ${e.message}\n") }
        try {
            val vReq = Request.Builder().url("https://api.github.com/repos/$owner/$repo/actions/variables?per_page=100").header("Authorization", "token $token").build()
            val vRes = client.newCall(vReq).execute()
            sb.append("\nVARIABLES:\n")
            if (vRes.isSuccessful) {
                val arr = JSONObject(vRes.body?.string() ?: "{}").optJSONArray("variables")
                if (arr == null || arr.length() == 0) sb.append("• (belum ada)\n")
                else for (i in 0 until arr.length()) { val o = arr.getJSONObject(i); sb.append("• ${o.optString("name")} = ${o.optString("value")}\n") }
            } else sb.append("• Gagal memuat (kode ${vRes.code})\n")
        } catch (e: Exception) { sb.append("• Error: ${e.message}\n") }
        sb.toString()
    }

    /** Status GitHub Pages dari API, ditampilkan di dalam aplikasi. */
    suspend fun getPagesInfo(token: String, owner: String, repo: String): String = withContext(Dispatchers.IO) {
        try {
            val req = Request.Builder().url("https://api.github.com/repos/$owner/$repo/pages").header("Authorization", "token $token").build()
            val res = client.newCall(req).execute()
            if (res.code == 404) return@withContext "GitHub Pages BELUM aktif untuk repo ini.\n\nAktifkan lewat pembuatan token? Bukan — Pages diaktifkan dari pengaturan repo; alamat situsnya nanti: https://$owner.github.io/$repo/"
            if (!res.isSuccessful) return@withContext "Gagal memuat status Pages (kode ${res.code})."
            val o = JSONObject(res.body?.string() ?: "{}")
            "GitHub Pages AKTIF\n\nAlamat situs: ${o.optString("html_url")}\nStatus: ${o.optString("status", "-")}\nSumber: ${o.optJSONObject("source")?.optString("branch", "-")} / ${o.optJSONObject("source")?.optString("path", "/")}\nHTTPS: ${o.optBoolean("https_enforced")}"
        } catch (e: Exception) { "Error: ${e.message}" }
    }

    /** Detail satu commit dari API, ditampilkan di dalam aplikasi. */
    suspend fun getCommitDetail(token: String, owner: String, repo: String, sha: String): String = withContext(Dispatchers.IO) {
        try {
            val req = Request.Builder().url("https://api.github.com/repos/$owner/$repo/commits/$sha").header("Authorization", "token $token").build()
            val res = client.newCall(req).execute()
            if (!res.isSuccessful) return@withContext "Gagal memuat commit (kode ${res.code})."
            val o = JSONObject(res.body?.string() ?: "{}")
            val c = o.optJSONObject("commit")
            val stats = o.optJSONObject("stats")
            val files = o.optJSONArray("files")
            val sb = StringBuilder()
            sb.append("Commit: ${o.optString("sha").take(7)}\n")
            sb.append("Pesan: ${c?.optString("message", "")}\n")
            sb.append("Penulis: ${c?.optJSONObject("author")?.optString("name", "")} (${c?.optJSONObject("author")?.optString("date", "")})\n")
            if (stats != null) sb.append("Perubahan: +${stats.optInt("additions")} / -${stats.optInt("deletions")} (total ${stats.optInt("total")})\n")
            if (files != null) {
                sb.append("\nBerkas berubah (${files.length()}):\n")
                for (i in 0 until files.length()) sb.append("• ${files.getJSONObject(i).optString("filename")} (${files.getJSONObject(i).optString("status")})\n")
            }
            sb.toString()
        } catch (e: Exception) { "Error: ${e.message}" }
    }

    /** Keadaan run build terbaru (untuk status menunggu + durasi di aplikasi). */
    suspend fun getLatestRunState(token: String, owner: String, repo: String): RunState? = withContext(Dispatchers.IO) {
        try {
            val req = Request.Builder().url("https://api.github.com/repos/$owner/$repo/actions/runs?per_page=1").header("Authorization", "token $token").build()
            val res = client.newCall(req).execute()
            if (!res.isSuccessful) return@withContext null
            val arr = JSONObject(res.body?.string() ?: "{}").optJSONArray("workflow_runs") ?: return@withContext null
            if (arr.length() == 0) return@withContext null
            val o = arr.getJSONObject(0)
            RunState(
                id = o.getLong("id"),
                status = o.optString("status", ""),
                conclusion = if (o.isNull("conclusion")) null else o.optString("conclusion"),
                createdAt = o.optString("created_at", ""),
                updatedAt = o.optString("updated_at", ""),
                branch = o.optString("head_branch", "")
            )
        } catch (e: Exception) { null }
    }

    // ===== TAMBAHAN SARAN: fork, cabang, rerun/cancel, aset rilis, upsert, dispatch =====

    /** Buat/ubah berkas: sha dicari otomatis; berkas baru dibuat tanpa sha. */
    suspend fun upsertFile(token: String, owner: String, repo: String, path: String, contentBase64: String, message: String): Boolean = withContext(Dispatchers.IO) {
        try {
            var sha: String? = null
            val getReq = Request.Builder().url("https://api.github.com/repos/$owner/$repo/contents/$path").header("Authorization", "token $token").build()
            val getRes = client.newCall(getReq).execute()
            if (getRes.isSuccessful) sha = JSONObject(getRes.body?.string() ?: "{}").optString("sha", null)
            val json = JSONObject().apply {
                put("message", message)
                put("content", contentBase64)
                if (sha != null) put("sha", sha)
            }
            val body = json.toString().toRequestBody("application/json; charset=utf-8".toMediaType())
            val req = Request.Builder().url("https://api.github.com/repos/$owner/$repo/contents/$path").header("Authorization", "token $token").put(body).build()
            client.newCall(req).execute().isSuccessful
        } catch (e: Exception) { false }
    }

    /** Login pengguna dari token (untuk pemilik repo baru). */
    suspend fun getMyLogin(token: String): String? = withContext(Dispatchers.IO) {
        try {
            val req = Request.Builder().url("https://api.github.com/user").header("Authorization", "token $token").build()
            val res = client.newCall(req).execute()
            if (res.isSuccessful) JSONObject(res.body?.string() ?: "{}").optString("login", null) else null
        } catch (e: Exception) { null }
    }

    /** Buat rilis dengan saluran: draf / prarilis (uji coba) / stabil. */
    suspend fun createReleaseEx(token: String, owner: String, repo: String, tag: String, name: String, body: String, draft: Boolean, prerelease: Boolean): Long? = withContext(Dispatchers.IO) {
        try {
            val json = JSONObject().apply {
                put("tag_name", tag); put("name", name); put("body", body)
                put("draft", draft); put("prerelease", prerelease)
            }
            val reqBody = json.toString().toRequestBody("application/json; charset=utf-8".toMediaType())
            val req = Request.Builder().url("https://api.github.com/repos/$owner/$repo/releases").header("Authorization", "token $token").post(reqBody).build()
            val res = client.newCall(req).execute()
            if (res.isSuccessful) JSONObject(res.body?.string() ?: "{}").optLong("id", -1).takeIf { it > 0 } else null
        } catch (e: Exception) { null }
    }

    /** Keadaan satu run menurut ID (untuk membandingkan dua build). */
    suspend fun getRunById(token: String, owner: String, repo: String, runId: Long): RunState? = withContext(Dispatchers.IO) {
        try {
            val req = Request.Builder().url("https://api.github.com/repos/$owner/$repo/actions/runs/$runId").header("Authorization", "token $token").build()
            val res = client.newCall(req).execute()
            if (!res.isSuccessful) return@withContext null
            val o = JSONObject(res.body?.string() ?: "{}")
            RunState(o.getLong("id"), o.optString("status", ""), if (o.isNull("conclusion")) null else o.optString("conclusion"), o.optString("created_at", ""), o.optString("updated_at", ""), o.optString("head_branch", ""))
        } catch (e: Exception) { null }
    }

    /** Cari teks di seluruh proyek (GitHub Code Search API). */
    suspend fun searchCode(token: String, owner: String, repo: String, query: String): List<String>? = withContext(Dispatchers.IO) {
        try {
            val q = java.net.URLEncoder.encode("$query repo:$owner/$repo", "UTF-8")
            val req = Request.Builder().url("https://api.github.com/search/code?q=$q&per_page=30").header("Authorization", "token $token").header("Accept", "application/vnd.github+json").build()
            val res = client.newCall(req).execute()
            if (!res.isSuccessful) return@withContext null
            val arr = JSONObject(res.body?.string() ?: "{}").optJSONArray("items") ?: return@withContext emptyList()
            val list = mutableListOf<String>()
            for (i in 0 until arr.length()) list.add(arr.getJSONObject(i).optString("path"))
            list
        } catch (e: Exception) { null }
    }

    /** Statistik proyek: bahasa, jumlah berkas, commit, rilis. */
    suspend fun getRepoStats(token: String, owner: String, repo: String): String = withContext(Dispatchers.IO) {
        val sb = StringBuilder()
        try {
            val langReq = Request.Builder().url("https://api.github.com/repos/$owner/$repo/languages").header("Authorization", "token $token").build()
            val langRes = client.newCall(langReq).execute()
            if (langRes.isSuccessful) {
                val o = JSONObject(langRes.body?.string() ?: "{}")
                val total = (0 until o.length()).sumOf { o.optLong(o.names()?.getString(it) ?: "", 0) }.coerceAtLeast(1)
                sb.append("Bahasa:\n")
                val names = o.names()
                if (names != null) for (i in 0 until names.length()) {
                    val k = names.getString(i)
                    sb.append("• $k: ${o.optLong(k) * 100 / total}%\n")
                }
            }
            val treeReq = Request.Builder().url("https://api.github.com/repos/$owner/$repo/git/trees/HEAD?recursive=1").header("Authorization", "token $token").build()
            val treeRes = client.newCall(treeReq).execute()
            if (treeRes.isSuccessful) {
                val arr = JSONObject(treeRes.body?.string() ?: "{}").optJSONArray("tree")
                var files = 0; var dirs = 0
                if (arr != null) for (i in 0 until arr.length()) {
                    if (arr.getJSONObject(i).optString("type") == "blob") files++ else dirs++
                }
                sb.append("\nBerkas: $files, Folder: $dirs\n")
            }
            val commits = getRepoCommitsFull(token, owner, repo)
            sb.append("Commit (maks 100 terakhir): ${commits?.size ?: 0}\n")
            val releases = getReleasesFull(token, owner, repo)
            sb.append("Rilis: ${releases?.size ?: 0}\n")
            val artifacts = getArtifacts(token, owner, repo)
            sb.append("Artefak build tersimpan: ${artifacts?.size ?: 0}\n")
        } catch (e: Exception) { sb.append("Error: ${e.message}") }
        sb.toString()
    }

    /**
     * Pemakaian & limit akun (setara halaman Billing situs):
     * menit Actions terpakai/termasuk/sisa + penyimpanan bersama,
     * dibaca dari API penagihan resmi GitHub (hanya-baca).
     */
    suspend fun getBillingUsage(token: String): String = withContext(Dispatchers.IO) {
        val login = getMyLogin(token) ?: return@withContext "Tidak bisa membaca akun dari token."
        val sb = StringBuilder()
        try {
            val userReq = Request.Builder().url("https://api.github.com/user").header("Authorization", "token $token").build()
            val userRes = client.newCall(userReq).execute()
            if (userRes.isSuccessful) {
                val plan = JSONObject(userRes.body?.string() ?: "{}").optJSONObject("plan")
                sb.append("Paket langganan saat ini: ${plan?.optString("name", "free") ?: "free"}\n\n")
            }
            val actReq = Request.Builder().url("https://api.github.com/users/$login/settings/billing/actions").header("Authorization", "token $token").build()
            val actRes = client.newCall(actReq).execute()
            if (actRes.isSuccessful) {
                val o = JSONObject(actRes.body?.string() ?: "{}")
                val used = o.optDouble("total_minutes_used", 0.0)
                val included = o.optDouble("included_minutes", 0.0)
                val paid = o.optDouble("total_paid_minutes_used", 0.0)
                val remain = (included - used).coerceAtLeast(0.0)
                val pct = if (included > 0) (used * 100 / included).toInt() else 0
                sb.append("PEMAKAIAN GITHUB ACTIONS (build):\n")
                sb.append("• Terpakai: ${used.toInt()} menit dari jatah ${included.toInt()} menit ($pct%)\n")
                sb.append("• Sisa kuota: ${remain.toInt()} menit\n")
                sb.append("• Menit berbayar (di luar jatah): ${paid.toInt()} menit\n")
                sb.append(when {
                    included <= 0.0 -> "• Status limit: paket ini tidak memberi jatah menit gratis.\n"
                    used >= included -> "• Status limit: SUDAH MELEWATI batas jatah — build berikutnya bisa ditagih/dibatasi.\n"
                    pct >= 80 -> "• Status limit: MENDEKATI batas (sudah $pct%).\n"
                    else -> "• Status limit: aman, masih jauh dari batas.\n"
                })
            } else {
                sb.append("Pemakaian Actions tidak terbaca (HTTP ${actRes.code}). Pada sebagian akun pribadi, GitHub hanya menampilkan angka ini di halaman Billing situs.\n")
            }
            val stReq = Request.Builder().url("https://api.github.com/users/$login/settings/billing/shared-storage").header("Authorization", "token $token").build()
            val stRes = client.newCall(stReq).execute()
            if (stRes.isSuccessful) {
                val o = JSONObject(stRes.body?.string() ?: "{}")
                val usedGb = o.optDouble("total_gigabytes_bandwidth_used", 0.0)
                val inclGb = o.optDouble("included_gigabytes_bandwidth", 0.0)
                val remainGb = (inclGb - usedGb).coerceAtLeast(0.0)
                sb.append("\nPENYIMPANAN BERSAMA (artefak & rilis):\n")
                sb.append("• Terpakai: ${String.format("%.2f", usedGb)} GB dari ${String.format("%.0f", inclGb)} GB\n")
                sb.append("• Sisa: ${String.format("%.2f", remainGb)} GB\n")
            }
        } catch (e: Exception) { sb.append("Error: ${e.message}") }
        sb.toString()
    }

    /** Duplikat repositori (fork) ke akun sendiri. */
    suspend fun forkRepo(token: String, owner: String, repo: String): Boolean = withContext(Dispatchers.IO) {
        try {
            val body = "{}".toRequestBody("application/json; charset=utf-8".toMediaType())
            val req = Request.Builder().url("https://api.github.com/repos/$owner/$repo/forks").header("Authorization", "token $token").post(body).build()
            val code = client.newCall(req).execute().code
            code == 202 || code == 200
        } catch (e: Exception) { false }
    }

    /** Daftar cabang (branch). */
    suspend fun getBranches(token: String, owner: String, repo: String): List<String>? = withContext(Dispatchers.IO) {
        try {
            val req = Request.Builder().url("https://api.github.com/repos/$owner/$repo/branches?per_page=100").header("Authorization", "token $token").build()
            val res = client.newCall(req).execute()
            if (!res.isSuccessful) return@withContext null
            val arr = JSONArray(res.body?.string() ?: "[]")
            val list = mutableListOf<String>()
            for (i in 0 until arr.length()) list.add(arr.getJSONObject(i).optString("name"))
            list
        } catch (e: Exception) { null }
    }

    /** Jalankan ulang sebuah run build. */
    suspend fun rerunRun(token: String, owner: String, repo: String, runId: Long): Boolean = withContext(Dispatchers.IO) {
        try {
            val body = "{}".toRequestBody("application/json; charset=utf-8".toMediaType())
            val req = Request.Builder().url("https://api.github.com/repos/$owner/$repo/actions/runs/$runId/rerun").header("Authorization", "token $token").post(body).build()
            client.newCall(req).execute().code == 201
        } catch (e: Exception) { false }
    }

    /** Batalkan sebuah run build yang sedang berjalan. */
    suspend fun cancelRun(token: String, owner: String, repo: String, runId: Long): Boolean = withContext(Dispatchers.IO) {
        try {
            val body = "{}".toRequestBody("application/json; charset=utf-8".toMediaType())
            val req = Request.Builder().url("https://api.github.com/repos/$owner/$repo/actions/runs/$runId/cancel").header("Authorization", "token $token").post(body).build()
            client.newCall(req).execute().code == 202
        } catch (e: Exception) { false }
    }

    /** Hapus satu aset rilis (untuk mengganti berkas rilis). */
    suspend fun deleteReleaseAsset(token: String, owner: String, repo: String, assetId: Long): Boolean = withContext(Dispatchers.IO) {
        try {
            val req = Request.Builder().url("https://api.github.com/repos/$owner/$repo/releases/assets/$assetId").header("Authorization", "token $token").delete().build()
            client.newCall(req).execute().isSuccessful
        } catch (e: Exception) { false }
    }

    /** Unggah berkas ke sebuah rilis lewat upload_url-nya. */
    suspend fun uploadAssetToRelease(token: String, uploadUrl: String, fileName: String, bytes: ByteArray): Boolean = withContext(Dispatchers.IO) {
        try {
            val url = "$uploadUrl?name=${java.net.URLEncoder.encode(fileName, "UTF-8")}"
            val body = bytes.toRequestBody("application/octet-stream".toMediaType())
            val req = Request.Builder().url(url).header("Authorization", "token $token").post(body).build()
            client.newCall(req).execute().isSuccessful
        } catch (e: Exception) { false }
    }

    /** Picu workflow pertama repo (untuk pembuatan terjadwal). */
    suspend fun dispatchFirstWorkflow(token: String, owner: String, repo: String): Boolean = withContext(Dispatchers.IO) {
        try {
            val listReq = Request.Builder().url("https://api.github.com/repos/$owner/$repo/actions/workflows?per_page=5").header("Authorization", "token $token").build()
            val listRes = client.newCall(listReq).execute()
            if (!listRes.isSuccessful) return@withContext false
            val arr = JSONObject(listRes.body?.string() ?: "{}").optJSONArray("workflows") ?: return@withContext false
            if (arr.length() == 0) return@withContext false
            val wfId = arr.getJSONObject(0).getLong("id")
            val json = JSONObject().apply { put("ref", "main") }
            val body = json.toString().toRequestBody("application/json; charset=utf-8".toMediaType())
            val req = Request.Builder().url("https://api.github.com/repos/$owner/$repo/actions/workflows/$wfId/dispatches").header("Authorization", "token $token").post(body).build()
            client.newCall(req).execute().code == 204
        } catch (e: Exception) { false }
    }
}
