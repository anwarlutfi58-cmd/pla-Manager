package com.pla.manajer.util

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Penyimpanan token GitHub TERENKRIPSI (AES-GCM, kunci di Android Keystore).
 * Sebelumnya token disimpan apa adanya (teks biasa) di SharedPreferences.
 * Migrasi otomatis: nilai lama berbentuk teks biasa tetap terbaca sekali,
 * lalu ditulis ulang dalam bentuk terenkripsi.
 */
object TokenStore {
    private const val PREFS = "PlaPrefs"
    private const val KEY_ENC = "github_token_enc"
    private const val KEY_PLAIN = "github_token"
    private const val ALIAS = "pla_github_token_key"

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getEntry(ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build()
        )
        return gen.generateKey()
    }

    fun set(context: Context, token: String) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        try {
            if (token.isEmpty()) {
                prefs.edit().remove(KEY_ENC).remove(KEY_PLAIN).apply()
                return
            }
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key())
            val packed = cipher.iv + cipher.doFinal(token.toByteArray(Charsets.UTF_8))
            prefs.edit()
                .putString(KEY_ENC, Base64.encodeToString(packed, Base64.NO_WRAP))
                .remove(KEY_PLAIN)
                .apply()
        } catch (e: Exception) {
            // Cadangan terakhir: simpan biasa agar fitur tetap jalan.
            prefs.edit().putString(KEY_PLAIN, token).apply()
        }
    }

    fun get(context: Context): String {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val enc = prefs.getString(KEY_ENC, null)
        if (!enc.isNullOrEmpty()) {
            try {
                val packed = Base64.decode(enc, Base64.DEFAULT)
                val iv = packed.copyOfRange(0, 12)
                val data = packed.copyOfRange(12, packed.size)
                val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, iv))
                return String(cipher.doFinal(data), Charsets.UTF_8)
            } catch (e: Exception) { /* jatuh ke nilai lama */ }
        }
        val plain = prefs.getString(KEY_PLAIN, "") ?: ""
        if (plain.isNotEmpty()) set(context, plain) // migrasi ke terenkripsi
        return plain
    }
}
