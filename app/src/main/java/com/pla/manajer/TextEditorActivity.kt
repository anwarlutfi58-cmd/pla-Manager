package com.pla.manajer

import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.widget.EditText
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.pla.manajer.databinding.ActivityTextEditorBinding
import com.pla.manajer.util.Prefs
import java.io.File

/**
 * PLA Teks — editor teks bawaan pla-Manager (pola nama sama seperti
 * "PLA Gambar"/"PLA Edit Foto"). Membuka, menyunting, dan menyimpan berkas
 * teks umum tanpa aplikasi lain, dari berkas lokal maupun dari aplikasi lain
 * (intent VIEW/EDIT/SEND dengan Uri konten).
 *
 * Pilihan tampilan ala editor teks komputer: nomor baris tampil/sembunyi,
 * bungkus kata (word wrap) nyala/mati, ukuran huruf, lompat ke baris, dan
 * cari teks. Pilihan tampilan tersimpan di Prefs untuk pembukaan berikutnya.
 */
class TextEditorActivity : AppCompatActivity() {
    private lateinit var b: ActivityTextEditorBinding
    private lateinit var prefs: Prefs
    private var file: File? = null
    private var contentUri: Uri? = null
    private var displayName = "teks.txt"
    private var dirty = false
    private var loading = false
    private var lastFindIndex = 0

    companion object {
        // Jenis berkas teks yang bisa dibuka/disunting PLA Teks.
        val TEXT_EXTS = setOf(
            "txt", "text", "log", "md", "markdown", "csv", "tsv",
            "json", "xml", "html", "htm", "css", "ini", "cfg", "conf",
            "properties", "yml", "yaml", "srt", "vtt", "nfo", "readme"
        )
    }

    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        b = ActivityTextEditorBinding.inflate(layoutInflater)
        setContentView(b.root)
        prefs = Prefs(this)

        resolveSource()
        b.tvFileName.text = displayName
        loadContent()
        applyViewOptions()

        b.btnBack.setOnClickListener { confirmExit() }
        b.btnSave.setOnClickListener { save() }
        b.btnLineNumbers.setOnClickListener {
            prefs.textShowLineNumbers = !prefs.textShowLineNumbers
            applyViewOptions()
        }
        b.btnWordWrap.setOnClickListener {
            prefs.textWordWrap = !prefs.textWordWrap
            applyViewOptions()
        }
        b.btnFontMinus.setOnClickListener {
            prefs.textFontSize = (prefs.textFontSize - 2).coerceAtLeast(10)
            applyViewOptions()
        }
        b.btnFontPlus.setOnClickListener {
            prefs.textFontSize = (prefs.textFontSize + 2).coerceAtMost(32)
            applyViewOptions()
        }
        b.btnGoLine.setOnClickListener { showGoToLine() }
        b.btnFind.setOnClickListener { showFind() }

        b.etEditor.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, c: Int, d: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, c: Int, d: Int) {}
            override fun afterTextChanged(e: Editable?) {
                if (!loading) dirty = true
                updateLineNumbers()
            }
        })
        // Gutter nomor baris mengikuti guliran area sunting.
        b.etEditor.setOnScrollChangeListener { _, _, scrollY, _, _ ->
            b.tvLineNumbers.translationY = -scrollY.toFloat()
        }
    }

    private fun resolveSource() {
        val path = intent.getStringExtra("path") ?: intent.getStringExtra("file_path")
        if (path != null) {
            file = File(path)
            displayName = file!!.name
            return
        }
        @Suppress("DEPRECATION")
        val uri: Uri? = intent.data ?: (intent.getParcelableExtra(Intent.EXTRA_STREAM) as? Uri)
        if (uri != null) {
            contentUri = uri
            displayName = queryName(uri) ?: "teks.txt"
            return
        }
        Toast.makeText(this, "Tidak ada berkas teks", Toast.LENGTH_SHORT).show()
        finish()
    }

    private fun queryName(uri: Uri): String? = try {
        contentResolver.query(uri, null, null, null, null)?.use { c ->
            val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (idx >= 0 && c.moveToFirst()) c.getString(idx) else null
        }
    } catch (_: Exception) { null }

    private fun loadContent() {
        loading = true
        try {
            val text = when {
                file != null && file!!.exists() -> file!!.readText()
                contentUri != null -> contentResolver.openInputStream(contentUri!!)?.bufferedReader()?.readText() ?: ""
                else -> ""
            }
            b.etEditor.setText(text)
        } catch (e: Exception) {
            Toast.makeText(this, "Gagal membuka: ${e.message}", Toast.LENGTH_LONG).show()
        }
        loading = false
        dirty = false
        updateLineNumbers()
    }

    private fun applyViewOptions() {
        b.tvLineNumbers.visibility = if (prefs.textShowLineNumbers) View.VISIBLE else View.GONE
        b.etEditor.textSize = prefs.textFontSize.toFloat()
        b.tvLineNumbers.textSize = prefs.textFontSize.toFloat()
        // Bungkus kata mati = baris panjang memanjang & bisa digeser menyamping.
        b.etEditor.setHorizontallyScrolling(!prefs.textWordWrap)
        b.btnLineNumbers.contentDescription =
            "Nomor baris, saat ini ${if (prefs.textShowLineNumbers) "tampil" else "tersembunyi"}. Ketuk untuk mengubah."
        b.btnWordWrap.contentDescription =
            "Bungkus kata, saat ini ${if (prefs.textWordWrap) "nyala" else "mati"}. Ketuk untuk mengubah."
        updateLineNumbers()
    }

    private fun updateLineNumbers() {
        if (!prefs.textShowLineNumbers) return
        val count = (b.etEditor.lineCount).coerceAtLeast(1)
        b.tvLineNumbers.text = (1..count).joinToString("\n")
    }

    private fun save() {
        val text = b.etEditor.text?.toString() ?: ""
        try {
            when {
                file != null -> file!!.writeText(text)
                contentUri != null -> contentResolver.openOutputStream(contentUri!!, "wt")?.use { it.write(text.toByteArray()) }
                    ?: throw IllegalStateException("Tidak bisa menulis ke tujuan")
                else -> throw IllegalStateException("Tidak ada tujuan simpan")
            }
            dirty = false
            Toast.makeText(this, "Tersimpan", Toast.LENGTH_SHORT).show()
        } catch (e: Exception) {
            Toast.makeText(this, "Gagal menyimpan: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    private fun confirmExit() {
        if (!dirty) { finish(); return }
        AlertDialog.Builder(this)
            .setTitle("Perubahan belum disimpan")
            .setMessage("Berkas $displayName sudah diubah tapi belum disimpan. Simpan dulu?")
            .setPositiveButton("Simpan") { _, _ -> save(); finish() }
            .setNegativeButton("Keluar tanpa menyimpan") { _, _ -> finish() }
            .setNeutralButton("Batal", null)
            .show()
    }

    override fun onBackPressed() = confirmExit()

    private fun showGoToLine() {
        val input = EditText(this).apply {
            hint = "Nomor baris"
            contentDescription = "Nomor baris tujuan"
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
        }
        AlertDialog.Builder(this).setTitle("Lompat ke Baris").setView(input)
            .setPositiveButton("Pergi") { _, _ ->
                val line = input.text.toString().toIntOrNull()
                if (line != null) goToLine(line)
            }
            .setNegativeButton("Batal", null).show()
    }

    private fun goToLine(line: Int) {
        val layout = b.etEditor.layout ?: return
        val target = line.coerceIn(1, b.etEditor.lineCount)
        val offset = layout.getLineStart(target - 1)
        b.etEditor.requestFocus()
        b.etEditor.setSelection(offset)
    }

    private fun showFind() {
        val input = EditText(this).apply {
            hint = "Teks yang dicari"
            contentDescription = "Teks yang dicari"
            setSingleLine()
        }
        AlertDialog.Builder(this).setTitle("Cari Teks").setView(input)
            .setPositiveButton("Cari berikutnya") { _, _ ->
                val q = input.text.toString()
                if (q.isNotEmpty()) findNext(q)
            }
            .setNegativeButton("Batal", null).show()
    }

    private fun findNext(q: String) {
        val text = b.etEditor.text?.toString() ?: ""
        var idx = text.indexOf(q, lastFindIndex, ignoreCase = true)
        if (idx < 0) idx = text.indexOf(q, 0, ignoreCase = true) // ulangi dari awal
        if (idx < 0) {
            Toast.makeText(this, "Tidak ditemukan: $q", Toast.LENGTH_SHORT).show()
            return
        }
        lastFindIndex = idx + q.length
        b.etEditor.requestFocus()
        b.etEditor.setSelection(idx, idx + q.length)
    }
}
