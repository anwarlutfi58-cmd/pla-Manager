package com.pla.manajer

import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.pla.manajer.databinding.ActivityGithubCodeEditBinding
import com.pla.manajer.util.GithubApiHelper
import com.pla.manajer.util.TokenStore
import kotlinx.coroutines.launch

/**
 * Sunting Kode Langsung: sunting berkas teks di repo GitHub dari dalam
 * aplikasi, dengan nomor baris, lalu simpan kembali lewat API.
 */
class GithubCodeEditActivity : AppCompatActivity() {
    private lateinit var b: ActivityGithubCodeEditBinding
    private var token = ""
    private var owner = ""
    private var repo = ""
    private var path = ""

    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        b = ActivityGithubCodeEditBinding.inflate(layoutInflater)
        setContentView(b.root)
        token = TokenStore.get(this)
        owner = intent.getStringExtra("owner") ?: ""
        repo = intent.getStringExtra("repo") ?: ""
        path = intent.getStringExtra("path") ?: ""
        b.tvCodePath.text = path
        b.btnBack.setOnClickListener { finish() }
        b.btnSaveCode.setOnClickListener { save() }
        b.etCode.setOnScrollChangeListener { _, _, scrollY, _, _ ->
            b.tvLineNumbers.translationY = -scrollY.toFloat()
        }
        load()
    }

    private fun load() {
        b.tvCodeStatus.text = "Memuat berkas..."
        lifecycleScope.launch {
            val content = GithubApiHelper.getFileContentBase64(token, owner, repo, path)
                ?.let { String(android.util.Base64.decode(it, android.util.Base64.DEFAULT), Charsets.UTF_8) }
            if (content == null) {
                b.tvCodeStatus.text = "Gagal memuat berkas."
                Toast.makeText(this@GithubCodeEditActivity, "Gagal memuat $path", Toast.LENGTH_LONG).show()
                return@launch
            }
            b.etCode.setText(content)
            updateLineNumbers(content)
            b.tvCodeStatus.text = "Siap disunting: ${content.lines().size} baris"
            b.etCode.addTextChangedListener(object : android.text.TextWatcher {
                override fun afterTextChanged(e: android.text.Editable?) { updateLineNumbers(e?.toString() ?: "") }
                override fun beforeTextChanged(s: CharSequence?, a: Int, c: Int, d: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, c: Int, d: Int) {}
            })
        }
    }

    private fun updateLineNumbers(text: String) {
        val count = text.count { it == '\n' } + 1
        b.tvLineNumbers.text = (1..count).joinToString("\n")
    }

    private fun save() {
        val text = b.etCode.text.toString()
        b.tvCodeStatus.text = "Menyimpan..."
        lifecycleScope.launch {
            val b64 = android.util.Base64.encodeToString(text.toByteArray(Charsets.UTF_8), android.util.Base64.NO_WRAP)
            val ok = GithubApiHelper.upsertFile(token, owner, repo, path, b64, "Sunting langsung dari PLA Manajer: $path")
            b.tvCodeStatus.text = if (ok) "Tersimpan." else "Gagal menyimpan."
            Toast.makeText(this@GithubCodeEditActivity, if (ok) "$path tersimpan ke GitHub." else "Gagal menyimpan $path.", Toast.LENGTH_LONG).show()
            if (ok) finish()
        }
    }
}
