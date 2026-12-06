package com.pla.manajer

import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.SeekBar
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.lifecycleScope
import com.pla.manajer.databinding.ActivityTxtPdfBinding
import com.pla.manajer.util.CompletionSound
import com.pla.manajer.util.Prefs
import com.pla.manajer.util.ShareHelper
import com.pla.manajer.util.TxtPdfHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * PLA TXT ke PDF — ubah berkas teks menjadi PDF sungguhan (PdfBox-Android,
 * murni Java; jalan di g64 maupun g32/C30, tanpa FFmpeg).
 *
 * Mode: satu berkas→satu PDF, banyak→banyak PDF, atau banyak→DIGABUNG
 * jadi satu PDF (urutan bisa diatur, tiap berkas mulai di halaman baru
 * dengan judul berkas sebagai kepala bagiannya). Sunting dua tahap:
 * sebelum diubah (lewat PLA Teks) dan sesudah jadi PDF (ekstrak teksnya,
 * sunting di PLA Teks, buat ulang PDF-nya).
 */
class TxtPdfActivity : AppCompatActivity() {
    private lateinit var b: ActivityTxtPdfBinding
    private lateinit var prefs: Prefs

    private data class Item(val file: File, val name: String)
    private data class ResultEntry(val outFile: File, val source: File?, val pages: Int)

    private val items = mutableListOf<Item>()
    private val results = mutableListOf<ResultEntry>()
    private var converting = false

    private val pickFiles = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isEmpty()) return@registerForActivityResult
        lifecycleScope.launch {
            var added = 0
            for (uri in uris) {
                val copied = withContext(Dispatchers.IO) { copyUriToCache(uri) }
                if (copied != null) { items.add(copied); added++ }
            }
            renderItems()
            announce("Ditambahkan $added berkas. Total ${items.size} berkas siap diubah.")
        }
    }

    private val pickPdf = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@registerForActivityResult
        lifecycleScope.launch {
            val copied = withContext(Dispatchers.IO) { copyUriToCache(uri) }
            if (copied == null) { toast("Berkas PDF tidak bisa dibaca."); return@launch }
            editPdfContent(copied.file)
        }
    }

    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        b = ActivityTxtPdfBinding.inflate(layoutInflater)
        setContentView(b.root)
        prefs = Prefs(this)
        TxtPdfHelper.init(this)

        // Berkas yang dikirim dari halaman berkas (mode Tandai / menu konteks).
        intent.getStringArrayListExtra("paths")?.forEach { p ->
            val f = File(p)
            if (f.isFile) items.add(Item(f, f.name))
        }

        b.btnBack.setOnClickListener { finish() }
        b.btnPick.setOnClickListener {
            pickFiles.launch(arrayOf("text/*", "application/json", "application/xml"))
        }
        b.btnPickPdf.setOnClickListener { pickPdf.launch(arrayOf("application/pdf")) }
        b.btnConvert.setOnClickListener { startConvert() }

        setupSettingControls()
        renderItems()
        renderResults()
        renderHistory()
        if (items.isNotEmpty()) announce("${items.size} berkas siap diubah menjadi PDF.")
    }

    // ===== Pengaturan halaman & teks (semua tersimpan di Prefs) =====
    private fun setupSettingControls() {
        fun refreshLabels() {
            b.btnPaper.text = "Ukuran Kertas: ${paperNames[prefs.pdfPaperSize]}"
            b.btnPaper.contentDescription = b.btnPaper.text
            b.btnOrient.text = "Orientasi: ${if (prefs.pdfLandscape) "Rebah" else "Tegak"}"
            b.btnOrient.contentDescription = b.btnOrient.text
            b.btnMargin.text = "Margin: ${marginNames[prefs.pdfMargin]}"
            b.btnMargin.contentDescription = b.btnMargin.text
            b.btnAlign.text = "Perataan Teks: ${if (prefs.pdfJustify) "Rata Kanan-Kiri" else "Kiri"}"
            b.btnAlign.contentDescription = b.btnAlign.text
            b.btnFontKind.text = "Jenis Huruf: ${if (prefs.pdfMonoFont) "Monospace (untuk kode)" else "Biasa"}"
            b.btnFontKind.contentDescription = b.btnFontKind.text
            b.btnMode.text = "Mode Konversi: ${modeNames[prefs.pdfMode]}"
            b.btnMode.contentDescription = b.btnMode.text
            b.tvFontSizeVal.text = "Ukuran Huruf: ${prefs.pdfFontSize} poin"
            b.seekFont.contentDescription = "Ukuran huruf PDF, ${prefs.pdfFontSize} poin"
            val sp = prefs.pdfLineSpacing / 100f
            b.tvSpacingVal.text = "Spasi Baris: ${"%.1f".format(Locale("id", "ID"), sp)} kali"
            b.seekSpacing.contentDescription = "Spasi baris PDF, ${"%.1f".format(Locale("id", "ID"), sp)} kali"
        }
        b.btnPaper.setOnClickListener { choiceDialog("Ukuran Kertas", paperNames, prefs.pdfPaperSize) { prefs.pdfPaperSize = it; refreshLabels() } }
        b.btnOrient.setOnClickListener { choiceDialog("Orientasi", arrayOf("Tegak", "Rebah"), if (prefs.pdfLandscape) 1 else 0) { prefs.pdfLandscape = it == 1; refreshLabels() } }
        b.btnMargin.setOnClickListener { choiceDialog("Margin", marginNames, prefs.pdfMargin) { prefs.pdfMargin = it; refreshLabels() } }
        b.btnAlign.setOnClickListener { choiceDialog("Perataan Teks", arrayOf("Kiri", "Rata Kanan-Kiri"), if (prefs.pdfJustify) 1 else 0) { prefs.pdfJustify = it == 1; refreshLabels() } }
        b.btnFontKind.setOnClickListener { choiceDialog("Jenis Huruf", arrayOf("Biasa", "Monospace (untuk kode)"), if (prefs.pdfMonoFont) 1 else 0) { prefs.pdfMonoFont = it == 1; refreshLabels() } }
        b.btnMode.setOnClickListener { choiceDialog("Mode Konversi", modeNames, prefs.pdfMode) { prefs.pdfMode = it; refreshLabels() } }

        b.seekFont.progress = prefs.pdfFontSize - 9
        b.seekFont.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) { prefs.pdfFontSize = p + 9; refreshLabels() }
            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {}
        })
        b.seekSpacing.progress = (prefs.pdfLineSpacing - 100) / 10
        b.seekSpacing.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) { prefs.pdfLineSpacing = 100 + p * 10; refreshLabels() }
            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {}
        })

        b.swTitle.isChecked = prefs.pdfShowTitle
        b.swPages.isChecked = prefs.pdfPageNumbers
        b.swDate.isChecked = prefs.pdfShowDate
        b.swNamePattern.isChecked = prefs.pdfNameWithDate
        b.swTitle.setOnCheckedChangeListener { _, v -> prefs.pdfShowTitle = v }
        b.swPages.setOnCheckedChangeListener { _, v -> prefs.pdfPageNumbers = v }
        b.swDate.setOnCheckedChangeListener { _, v -> prefs.pdfShowDate = v }
        b.swNamePattern.setOnCheckedChangeListener { _, v -> prefs.pdfNameWithDate = v }

        b.etAuthor.setText(prefs.pdfAuthor)
        b.etAuthor.doAfterTextChanged { prefs.pdfAuthor = it?.toString()?.trim() ?: "" }
        b.etWatermark.setText(prefs.pdfWatermark)
        b.etWatermark.doAfterTextChanged { prefs.pdfWatermark = it?.toString()?.trim() ?: "" }

        refreshLabels()
    }

    private fun choiceDialog(title: String, options: Array<String>, current: Int, onPick: (Int) -> Unit) {
        AlertDialog.Builder(this).setTitle(title)
            .setSingleChoiceItems(options, current) { d, which -> onPick(which); d.dismiss() }
            .setNegativeButton("Batal", null).show()
    }

    // ===== Daftar berkas =====
    private fun renderItems() {
        b.llFiles.removeAllViews()
        b.tvEmptyFiles.visibility = if (items.isEmpty()) View.VISIBLE else View.GONE
        items.forEachIndexed { idx, item ->
            val btn = Button(this).apply {
                text = "${idx + 1}. ${item.name}"
                contentDescription = "${item.name}. Ketuk untuk pilihan: sunting di PLA Teks, ubah berkas ini saja, geser urutan, atau keluarkan dari daftar."
                setOnClickListener { showItemDialog(idx) }
            }
            b.llFiles.addView(btn)
        }
    }

    private fun showItemDialog(idx: Int) {
        val item = items.getOrNull(idx) ?: return
        val options = mutableListOf("Sunting di PLA Teks", "Ubah Berkas Ini Saja ke PDF")
        if (idx > 0) options.add("Geser ke Atas")
        if (idx < items.size - 1) options.add("Geser ke Bawah")
        options.add("Keluarkan dari Daftar")
        AlertDialog.Builder(this).setTitle(item.name).setItems(options.toTypedArray()) { _, which ->
            when (options[which]) {
                "Sunting di PLA Teks" -> startActivity(
                    Intent(this, TextEditorActivity::class.java).putExtra("path", item.file.absolutePath)
                )
                "Ubah Berkas Ini Saja ke PDF" -> runConvert(listOf(item), null)
                "Geser ke Atas" -> { items.removeAt(idx); items.add(idx - 1, item); renderItems() }
                "Geser ke Bawah" -> { items.removeAt(idx); items.add(idx + 1, item); renderItems() }
                "Keluarkan dari Daftar" -> { items.removeAt(idx); renderItems() }
            }
        }.setNegativeButton("Tutup", null).show()
    }

    // ===== Konversi =====
    private fun startConvert() {
        if (converting) return
        if (items.isEmpty()) { toast("Pilih dulu berkas teksnya."); return }
        if (prefs.pdfMode == 2) {
            // Mode gabung: minta nama dokumen gabungannya dulu.
            val input = EditText(this).apply {
                setText(baseTitle(items.first().name) + " Gabungan")
                contentDescription = "Nama dokumen gabungan"
                setSingleLine()
            }
            AlertDialog.Builder(this).setTitle("Nama Dokumen Gabungan")
                .setMessage("Semua berkas akan digabung menjadi satu PDF dengan nama ini. Tiap berkas mulai di halaman baru dengan judul berkas sebagai kepala bagiannya.")
                .setView(input)
                .setPositiveButton("Gabung dan Ubah") { _, _ ->
                    val name = input.text.toString().trim().ifEmpty { "Dokumen Gabungan" }
                    runConvert(items.toList(), name)
                }
                .setNegativeButton("Batal", null).show()
        } else {
            runConvert(items.toList(), null)
        }
    }

    private fun runConvert(targets: List<Item>, mergedName: String?) {
        if (converting || targets.isEmpty()) return
        converting = true
        b.btnConvert.isEnabled = false
        val settings = TxtPdfHelper.Settings.from(prefs)
        val password = b.etPassword.text?.toString() ?: ""
        lifecycleScope.launch {
            val report = mutableListOf<String>()
            var okCount = 0
            try {
                if (mergedName != null) {
                    announce("Menggabungkan ${targets.size} berkas menjadi satu PDF.")
                    val sections = mutableListOf<TxtPdfHelper.Section>()
                    for ((i, item) in targets.withIndex()) {
                        progress("Menyiapkan berkas ${i + 1} dari ${targets.size}: ${item.name}")
                        try {
                            val text = withContext(Dispatchers.IO) { TxtPdfHelper.readText(item.file) }
                            sections.add(TxtPdfHelper.Section(baseTitle(item.name), text))
                        } catch (e: TxtPdfHelper.TxtPdfException) {
                            report.add("Dilewati: ${item.name} — ${e.message}")
                        } catch (t: Throwable) {
                            report.add("Dilewati: ${item.name} — berkas tidak bisa dibaca.")
                        }
                    }
                    if (sections.isEmpty()) {
                        report.add("Tidak ada berkas yang bisa digabung.")
                    } else {
                        val out = withContext(Dispatchers.IO) {
                            TxtPdfHelper.convert(this@TxtPdfActivity, mergedName, sections, settings, password)
                        }
                        TxtPdfHelper.registerToMediaStore(this@TxtPdfActivity, out.file)
                        results.add(0, ResultEntry(out.file, null, out.pages))
                        addHistory(out.file, null, out.pages)
                        okCount = sections.size
                        report.add("Berhasil: ${out.file.name} — gabungan ${sections.size} berkas, ${out.pages} halaman.")
                    }
                } else {
                    for ((i, item) in targets.withIndex()) {
                        progress("Mengubah berkas ${i + 1} dari ${targets.size}: ${item.name}")
                        try {
                            val out = withContext(Dispatchers.IO) {
                                val text = TxtPdfHelper.readText(item.file)
                                TxtPdfHelper.convert(
                                    this@TxtPdfActivity, baseTitle(item.name),
                                    listOf(TxtPdfHelper.Section(null, text)), settings, password
                                )
                            }
                            TxtPdfHelper.registerToMediaStore(this@TxtPdfActivity, out.file)
                            results.add(0, ResultEntry(out.file, item.file, out.pages))
                            addHistory(out.file, item.file, out.pages)
                            okCount++
                            report.add("Berhasil: ${item.name} menjadi ${out.file.name} (${out.pages} halaman).")
                        } catch (e: TxtPdfHelper.TxtPdfException) {
                            report.add("Tidak diubah: ${item.name} — ${e.message}")
                        } catch (t: Throwable) {
                            report.add("Tidak diubah: ${item.name} — terjadi kesalahan tak terduga saat mengubah berkas ini.")
                        }
                    }
                }
            } finally {
                converting = false
                b.btnConvert.isEnabled = true
                b.etPassword.text?.clear()
            }
            renderResults(); renderHistory()
            val summary = if (mergedName != null) {
                if (okCount > 0) "Selesai: dokumen gabungan terbuat dari $okCount berkas." else "Selesai: tidak ada berkas yang bisa digabung."
            } else {
                "Selesai: $okCount dari ${targets.size} berkas menjadi PDF."
            }
            progress(summary)
            announce(summary)
            if (okCount > 0) CompletionSound.play(this@TxtPdfActivity)
            AlertDialog.Builder(this@TxtPdfActivity).setTitle("Laporan Hasil")
                .setMessage(report.joinToString("\n"))
                .setPositiveButton("Tutup", null).show()
        }
    }

    // ===== Hasil & riwayat: tindakan per PDF =====
    private fun renderResults() {
        b.llResults.removeAllViews()
        for (r in results) {
            val btn = Button(this).apply {
                text = "${r.outFile.name} (${r.pages} halaman)"
                contentDescription = "${r.outFile.name}, ${r.pages} halaman. Ketuk untuk pilihan: buka, bagikan, edit isi, atau ubah lagi."
                setOnClickListener { showPdfActions(r.outFile, r.source) }
            }
            b.llResults.addView(btn)
        }
    }

    private data class HistoryEntry(val name: String, val path: String, val source: String?, val pages: Int, val time: Long)

    private fun loadHistory(): List<HistoryEntry> = try {
        val arr = JSONArray(prefs.pdfHistoryJson)
        (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            HistoryEntry(
                o.optString("name"), o.optString("path"),
                o.optString("source").ifEmpty { null },
                o.optInt("pages"), o.optLong("time")
            )
        }
    } catch (_: Exception) { emptyList() }

    private fun addHistory(outFile: File, source: File?, pages: Int) {
        try {
            val entries = loadHistory().toMutableList()
            entries.add(0, HistoryEntry(outFile.name, outFile.absolutePath, source?.absolutePath, pages, System.currentTimeMillis()))
            val arr = JSONArray()
            entries.take(50).forEach { e ->
                arr.put(JSONObject().apply {
                    put("name", e.name); put("path", e.path); put("source", e.source ?: "")
                    put("pages", e.pages); put("time", e.time)
                })
            }
            prefs.pdfHistoryJson = arr.toString()
        } catch (_: Exception) {}
    }

    private fun renderHistory() {
        val entries = loadHistory()
        b.llHistory.removeAllViews()
        b.tvEmptyHistory.visibility = if (entries.isEmpty()) View.VISIBLE else View.GONE
        val fmt = SimpleDateFormat("d MMM yyyy, HH.mm", Locale("id", "ID"))
        for (e in entries) {
            val btn = Button(this).apply {
                text = "${e.name} — ${fmt.format(Date(e.time))}"
                contentDescription = "${e.name}, dibuat ${fmt.format(Date(e.time))}, ${e.pages} halaman. Ketuk untuk pilihan: buka, bagikan, atau edit isi."
                setOnClickListener { showPdfActions(File(e.path), e.source?.let { File(it) }) }
            }
            b.llHistory.addView(btn)
        }
    }

    private fun showPdfActions(outFile: File, source: File?) {
        if (!outFile.exists()) { toast("Berkas PDF-nya sudah tidak ada (mungkin dipindah atau dihapus)."); return }
        val options = mutableListOf("Buka di PLA PDF", "Buka dengan Aplikasi Lain", "Bagikan", "Edit Isi (Sunting Teksnya)")
        if (source != null && source.exists()) options.add("Ubah Lagi dari Berkas Sumber")
        AlertDialog.Builder(this).setTitle(outFile.name).setItems(options.toTypedArray()) { _, which ->
            when (options[which]) {
                "Buka di PLA PDF" -> openPdf(outFile)
                "Buka dengan Aplikasi Lain" -> openPdfExternal(outFile)
                "Bagikan" -> ShareHelper.shareFile(this, outFile)
                "Edit Isi (Sunting Teksnya)" -> editPdfContent(outFile)
                "Ubah Lagi dari Berkas Sumber" -> source?.let { runConvert(listOf(Item(it, it.name)), null) }
            }
        }.setNegativeButton("Tutup", null).show()
    }

    /** Buka hasil di pembaca PDF bawaan (PLA PDF), bukan aplikasi luar. */
    private fun openPdf(f: File) {
        startActivity(Intent(this, PdfReaderActivity::class.java).putExtra("path", f.absolutePath))
    }

    private fun openPdfExternal(f: File) {
        try {
            val uri = FileProvider.getUriForFile(this, "$packageName.provider", f)
            startActivity(Intent.createChooser(Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/pdf")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }, "Buka PDF dengan"))
        } catch (_: Exception) {
            toast("Tidak ada aplikasi pembaca PDF lain di HP ini.")
        }
    }

    /** Judul asal sebuah berkas: nama tampilannya TANPA akhiran.
     * Dipakai untuk judul PDF, nama berkas hasil, dan kepala bagian
     * mode gabung — SELALU dari nama asli yang dilihat pengguna
     * (item.name), BUKAN dari berkas salinan cache (yang berawalan
     * "txtpdf_"), supaya judul hasil persis judul sumbernya. */
    private fun baseTitle(displayName: String): String =
        displayName.substringBeforeLast('.', displayName).trim().ifEmpty { displayName }

    // ===== Sunting isi PDF: ekstrak teks → PLA Teks → buat ulang =====
    private fun editPdfContent(pdfFile: File) {
        lifecycleScope.launch {
            progress("Membaca isi teks ${pdfFile.name}...")
            try {
                val text = withContext(Dispatchers.IO) { TxtPdfHelper.extractText(this@TxtPdfActivity, pdfFile) }
                val workFile = File(TxtPdfHelper.editDir(), pdfFile.nameWithoutExtension + ".txt")
                withContext(Dispatchers.IO) { workFile.writeText(text) }
                if (items.none { it.file.absolutePath == workFile.absolutePath }) {
                    items.add(Item(workFile, workFile.name)); renderItems()
                }
                progress("")
                toast("Teks dari ${pdfFile.name} dibuka di PLA Teks. Setelah disimpan, kembali ke layar ini lalu ketuk Ubah ke PDF Sekarang untuk membuat ulang PDF-nya — berkas suntingannya sudah masuk daftar berkas.")
                startActivity(Intent(this@TxtPdfActivity, TextEditorActivity::class.java).putExtra("path", workFile.absolutePath))
            } catch (e: TxtPdfHelper.TxtPdfException) {
                progress("")
                AlertDialog.Builder(this@TxtPdfActivity).setTitle("Belum Bisa Disunting")
                    .setMessage(e.message).setPositiveButton("Tutup", null).show()
            } catch (t: Throwable) {
                progress("")
                toast("Terjadi kesalahan saat membaca PDF ini.")
            }
        }
    }

    // ===== Utilitas =====
    private fun copyUriToCache(uri: Uri): Item? {
        return try {
            val name = queryName(uri) ?: "teks_${System.currentTimeMillis()}.txt"
            val safe = name.replace(Regex("[\\\\/:*?\"<>|]"), "_")
            val temp = File(cacheDir, "txtpdf_$safe")
            val stream = contentResolver.openInputStream(uri) ?: return null
            stream.use { input ->
                FileOutputStream(temp).use { output -> input.copyTo(output) }
            }
            Item(temp, name)
        } catch (_: Exception) { null }
    }

    private fun queryName(uri: Uri): String? = try {
        contentResolver.query(uri, null, null, null, null)?.use { c ->
            val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (idx >= 0 && c.moveToFirst()) c.getString(idx) else null
        }
    } catch (_: Exception) { null }

    private fun progress(msg: String) {
        b.tvProgress.text = msg
        if (msg.isNotEmpty()) announce(msg)
    }

    private fun announce(msg: String) {
        try { b.tvProgress.announceForAccessibility(msg) } catch (_: Exception) {}
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()

    companion object {
        private val paperNames = arrayOf("A4", "Letter", "Legal/F4")
        private val marginNames = arrayOf("Sempit", "Sedang", "Lebar")
        private val modeNames = arrayOf(
            "Satu Berkas, Satu PDF",
            "Banyak Berkas, Banyak PDF",
            "Banyak Berkas Digabung Jadi Satu PDF"
        )
    }
}
