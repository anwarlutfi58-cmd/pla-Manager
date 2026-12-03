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

/**
 * Asisten AI di dalam aplikasi TANPA kunci API terpisah.
 *
 * Cara kerja (meniru "situs AI" yang memakai kunci di sisi server):
 * aplikasi sudah memegang token GitHub milik pengguna sendiri (untuk
 * pembuat aplikasi). Layanan GitHub Models menerima token GitHub yang
 * sama sebagai kunci inferensi AI, jadi pengguna tidak pernah diminta
 * mengisi kunci API apa pun — cukup token GitHub yang sudah ia masukkan.
 *
 * Bila token tidak punya akses Models, fungsi mengembalikan pesan error
 * yang jelas (bukan diam), termasuk kode HTTP-nya.
 */
object AiHelper {
    private val client = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .build()

    private const val ENDPOINT = "https://models.inference.ai.azure.com/chat/completions"
    private const val MODEL = "gpt-4o-mini"

    data class Msg(val role: String, val content: String)

    suspend fun chat(token: String, messages: List<Msg>): Result<String> = withContext(Dispatchers.IO) {
        try {
            val arr = JSONArray()
            for (m in messages) arr.put(JSONObject().apply { put("role", m.role); put("content", m.content) })
            val json = JSONObject().apply {
                put("model", MODEL)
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
                return@withContext Result.failure(Exception("GitHub Models menolak (HTTP ${res.code}). ${text.take(200)}"))
            }
            val content = JSONObject(text).getJSONArray("choices")
                .getJSONObject(0).getJSONObject("message").getString("content")
            Result.success(content.trim())
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun ask(token: String, system: String, user: String): Result<String> =
        chat(token, listOf(Msg("system", system), Msg("user", user)))
}
