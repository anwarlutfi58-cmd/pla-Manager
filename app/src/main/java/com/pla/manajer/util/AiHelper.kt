package com.pla.manajer.util

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit

/**
 * Asisten AI di dalam aplikasi TANPA kunci API terpisah.
 *
 * Cara kerja (meniru "situs AI" yang memakai kunci di sisi server):
 * aplikasi sudah memegang token GitHub milik pengguna sendiri (untuk
 * pembuat aplikasi). Layanan GitHub Models menerima token GitHub yang
 * sama sebagai kunci inferensi AI, jadi pengguna tidak pernah diminta
 * mengisi kunci API apa pun — cukup token GitHub yang sudah ia masukkan.
 *
 * Endpoint (terverifikasi 2026-12-03 dari dokumentasi GitHub Models):
 * host lama `models.inference.ai.azure.com` SUDAH TIDAK BERLAKU
 * (di HP Lutfi gagal DNS: "Unable to resolve host"). Endpoint inferensi
 * yang berlaku sekarang: https://models.github.ai/inference dan katalog
 * modelnya di https://models.github.ai/catalog/models. ID model memakai
 * format penerbit/nama, mis. "openai/gpt-4o-mini".
 *
 * Kesalahan DIBEDAKAN penyebabnya (lihat [AiError]) supaya penjelasan ke
 * pengguna jujur: gagal jaringan/host tidak sama dengan token ditolak,
 * dan tidak sama dengan batas gratis tercapai.
 */
object AiHelper {
    private val client = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .build()

    const val ENDPOINT = "https://models.github.ai/inference/chat/completions"
    const val CATALOG_URL = "https://models.github.ai/catalog/models"

    /** Jenis kegagalan AI, untuk penjelasan yang jujur ke pengguna. */
    enum class AiErrorKind { NETWORK, AUTH, RATE_LIMIT, SERVER, UNKNOWN }

    class AiError(val kind: AiErrorKind, val httpCode: Int, message: String) : Exception(message)

    data class ModelInfo(val id: String, val label: String)

    /**
     * Daftar bawaan model GitHub Models (dipakai bila katalog daring
     * tidak bisa diambil). ID persis format penerbit/nama dari katalog
     * GitHub Models. CATATAN JUJUR: katalog GitHub Models TIDAK memuat
     * model Google/Gemini — penerbitnya antara lain OpenAI, Microsoft,
     * Meta, DeepSeek, xAI, Mistral AI, Cohere, dan AI21. Bila katalog
     * daring berhasil diambil, daftar dari katalog itulah yang dipakai
     * (sama dengan yang tampil di situsnya).
     */
    val FALLBACK_MODELS: List<ModelInfo> = listOf(
        ModelInfo("openai/gpt-4o-mini", "GPT-4o Mini (OpenAI) — bawaan, cepat"),
        ModelInfo("openai/gpt-4o", "GPT-4o (OpenAI)"),
        ModelInfo("openai/gpt-4.1", "GPT-4.1 (OpenAI)"),
        ModelInfo("openai/gpt-4.1-mini", "GPT-4.1 Mini (OpenAI)"),
        ModelInfo("openai/gpt-4.1-nano", "GPT-4.1 Nano (OpenAI)"),
        ModelInfo("openai/gpt-5", "GPT-5 (OpenAI)"),
        ModelInfo("openai/gpt-5-mini", "GPT-5 Mini (OpenAI)"),
        ModelInfo("openai/o3-mini", "o3-mini (OpenAI)"),
        ModelInfo("meta/llama-3.3-70b-instruct", "Llama 3.3 70B (Meta)"),
        ModelInfo("meta/llama-4-maverick-17b-128e-instruct-fp8", "Llama 4 Maverick (Meta)"),
        ModelInfo("meta/llama-4-scout-17b-16e-instruct", "Llama 4 Scout (Meta)"),
        ModelInfo("deepseek/deepseek-r1", "DeepSeek-R1 (DeepSeek)"),
        ModelInfo("deepseek/deepseek-r1-0528", "DeepSeek-R1-0528 (DeepSeek)"),
        ModelInfo("deepseek/deepseek-v3-0324", "DeepSeek-V3-0324 (DeepSeek)"),
        ModelInfo("xai/grok-3", "Grok 3 (xAI)"),
        ModelInfo("xai/grok-3-mini", "Grok 3 Mini (xAI)"),
        ModelInfo("microsoft/phi-4", "Phi-4 (Microsoft)"),
        ModelInfo("microsoft/phi-4-mini-instruct", "Phi-4 Mini (Microsoft)"),
        ModelInfo("microsoft/phi-4-multimodal-instruct", "Phi-4 Multimodal (Microsoft)"),
        ModelInfo("mistral/mistral-large-2411", "Mistral Large (Mistral AI)"),
        ModelInfo("mistral/mistral-small-2503", "Mistral Small (Mistral AI)"),
        ModelInfo("cohere/cohere-command-r-plus-08-2024", "Command R+ (Cohere)"),
        ModelInfo("ai21/ai21-jamba-1.5-large", "Jamba 1.5 Large (AI21)")
    )

    const val DEFAULT_MODEL = "openai/gpt-4o-mini"

    fun selectedModel(context: Context): String =
        Prefs(context).aiModel.ifEmpty { DEFAULT_MODEL }

    /** Ambil daftar model dari katalog resmi GitHub Models (perlu token). */
    suspend fun fetchCatalog(token: String): Result<List<ModelInfo>> = withContext(Dispatchers.IO) {
        try {
            val req = Request.Builder().url(CATALOG_URL)
                .header("Authorization", "Bearer $token")
                .header("Accept", "application/json")
                .build()
            val res = client.newCall(req).execute()
            val text = res.body?.string() ?: ""
            if (!res.isSuccessful) {
                return@withContext Result.failure(classifyHttp(res.code, text))
            }
            val arr = when {
                text.trimStart().startsWith("[") -> JSONArray(text)
                else -> JSONObject(text).optJSONArray("models") ?: JSONArray()
            }
            val out = mutableListOf<ModelInfo>()
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val id = o.optString("id")
                if (id.isEmpty()) continue
                // Hanya model teks/chat yang relevan untuk asisten.
                val outMods = o.optJSONArray("supported_output_modalities")
                if (outMods != null) {
                    var hasText = false
                    for (j in 0 until outMods.length()) if (outMods.optString(j) == "text") hasText = true
                    if (!hasText) continue
                }
                val name = o.optString("name", id)
                val publisher = o.optString("publisher", "")
                out.add(ModelInfo(id, if (publisher.isNotEmpty()) "$name ($publisher)" else name))
            }
            if (out.isEmpty()) Result.failure(AiError(AiErrorKind.SERVER, 200, "Katalog model kosong."))
            else Result.success(out)
        } catch (e: Exception) {
            Result.failure(classifyException(e))
        }
    }

    data class Msg(val role: String, val content: String)

    suspend fun chat(context: Context, token: String, messages: List<Msg>): Result<String> = withContext(Dispatchers.IO) {
        try {
            val arr = JSONArray()
            for (m in messages) arr.put(JSONObject().apply { put("role", m.role); put("content", m.content) })
            val json = JSONObject().apply {
                put("model", selectedModel(context))
                put("messages", arr)
                put("temperature", 0.4)
            }
            val body = json.toString().toRequestBody("application/json; charset=utf-8".toMediaType())
            val req = Request.Builder().url(ENDPOINT)
                .header("Authorization", "Bearer $token")
                .header("Content-Type", "application/json")
                .post(body).build()
            val res = client.newCall(req).execute()
            val text = res.body?.string() ?: ""
            if (!res.isSuccessful) {
                return@withContext Result.failure(classifyHttp(res.code, text))
            }
            val content = JSONObject(text).getJSONArray("choices")
                .getJSONObject(0).getJSONObject("message").getString("content")
            Result.success(content.trim())
        } catch (e: Exception) {
            Result.failure(classifyException(e))
        }
    }

    suspend fun ask(context: Context, token: String, system: String, user: String): Result<String> =
        chat(context, token, listOf(Msg("system", system), Msg("user", user)))

    private fun classifyHttp(code: Int, body: String): AiError {
        val kind = when (code) {
            401, 403 -> AiErrorKind.AUTH
            429 -> AiErrorKind.RATE_LIMIT
            in 500..599 -> AiErrorKind.SERVER
            else -> AiErrorKind.UNKNOWN
        }
        return AiError(kind, code, "HTTP $code. ${body.take(200)}")
    }

    private fun classifyException(e: Exception): AiError = when {
        e is AiError -> e
        e is UnknownHostException || e is IOException ->
            AiError(AiErrorKind.NETWORK, 0, e.message ?: "Jaringan tidak terjangkau")
        else -> AiError(AiErrorKind.UNKNOWN, 0, e.message ?: "Kesalahan tidak dikenal")
    }

    /**
     * Penjelasan jujur Bahasa Indonesia sederhana per penyebab kegagalan.
     * Gagal jaringan TIDAK lagi dijelaskan sebagai token ditolak.
     */
    fun explain(e: Throwable): String {
        val raw = e.message ?: ""
        return when ((e as? AiError)?.kind) {
            AiErrorKind.NETWORK ->
                "Tidak bisa menghubungi layanan AI.\n\nPesan dari perangkat: $raw\n\nIni masalah JARINGAN atau alamat layanan tidak ditemukan (DNS) — BUKAN tokenmu yang ditolak. Periksa koneksi internetmu, lalu coba lagi. Semua fitur non-AI tetap berjalan."
            AiErrorKind.AUTH ->
                "Token GitHub ditolak layanan AI (kode $raw).\n\nKemungkinan token belum punya akses GitHub Models. Token klasik (ghp_) umumnya bisa; token halus (fine-grained) perlu izin 'Models: read'. Buat/atur token lewat menu token bila perlu — itu satu-satunya langkah yang membuka situs web."
            AiErrorKind.RATE_LIMIT ->
                "Batas gratis GitHub Models tercapai untuk saat ini (kode $raw).\n\nIni BUKAN kesalahan tokenmu — kuota gratisnya yang habis. Coba lagi nanti, atau pilih model lain yang lebih ringan di pemilih model."
            AiErrorKind.SERVER ->
                "Layanan AI sedang bermasalah di sisi server (kode $raw).\n\nIni bukan kesalahanmu dan bukan tokenmu. Coba lagi beberapa saat lagi."
            else ->
                "Pesan dari layanan: $raw\n\nCoba lagi nanti; semua fitur non-AI tetap berjalan."
        }
    }
}
