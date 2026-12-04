package com.pla.manajer

import android.app.AlertDialog
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Matrix
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.text.InputType
import android.widget.EditText
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import androidx.lifecycle.lifecycleScope
import com.pla.manajer.databinding.ActivityPdfReaderBinding
import com.pla.manajer.util.ShareHelper
import com.pla.manajer.util.TxtPdfHelper
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import com.tom_roush.pdfbox.rendering.ImageType
import com.tom_roush.pdfbox.rendering.PDFRenderer
import com.tom_roush.pdfbox.text.PDFTextStripper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

/**
 * PLA PDF — pembaca PDF bawaan pla-Manager, memakai PdfBox-Android yang
 * sama dengan fitur PLA TXT ke PDF (murni Java, tanpa pustaka native),
 * jadi berjalan sama di varian g64 maupun g32 (Realme C30) dan tidak
 * melewati FFmpeg sama sekali.
 *
 * Halaman digambar ke bitmap di benang latar (PDFRenderer), diskalakan
 * ke lebar layar kali tingkat perbesaran, dengan penjagaan Throwable dan
 * OutOfMemoryError — halaman sangat besar diturunkan ketajamannya,
 * tidak sampai membuat aplikasi berhenti.
 *
 * Untuk pengguna tunanetra: setiap perpindahan halaman diumumkan
 * ("Halaman X dari Y"), dan isi dokumen bisa didengarkan lewat tombol
 * Baca Teks yang mengekstrak teks ke PLA Teks (TalkBack/TTS membacanya
 * dari sana). PDF hasil pindaian gambar yang tidak punya teks diberi
 * penjelasan Bahasa Indonesia, bukan diam saja.
 */
class PdfReaderActivity : AppCompatActivity() {
    private lateinit var b: ActivityPdfReaderBinding

    private var doc: PDDocument? = null
    private var renderer: PDFRenderer? = null
    private var pageCount = 0
    private var currentPage = 0
    private var zoom = 1.0f
    private var rotation = 0
    private var sourceFile: File? = null
    private var sourceName = "dokumen.pdf"
    private var password = ""
    private var passwordAsked = false

    private val renderLock = Any()
    @Volatile private var renderToken = 0
    private var renderJob: Job? = null
    private var shownBitmap: Bitmap? = null

    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        b = ActivityPdfReaderBinding.inflate(layoutInflater)
        setContentView(b.root)
        TxtPdfHelper.init(this)

        b.btnPrev.setOnClickListener { goToPage(currentPage - 1) }
        b.btnNext.setOnClickListener { goToPage(currentPage + 1) }
        b.btnZoomIn.setOnClickListener {
            zoom = (zoom * 1.5f).coerceAtMost(3.5f)
            announce("Perbesaran ${formatZoom()} kali")
            renderCurrent()
        }
        b.btnZoomOut.setOnClickListener {
            zoom = (zoom / 1.5f).coerceAtLeast(0.7f)
            announce("Perbesaran ${formatZoom()} kali")
            renderCurrent()
        }
        b.btnRotate.setOnClickListener {
            rotation = (rotation + 90) % 360
            announce("Halaman diputar, arah sekarang $rotation derajat")
            renderCurrent()
        }
        b.btnJump.setOnClickListener { showJumpDialog() }
        b.btnReadPage.setOnClickListener { readText(onlyCurrentPage = true) }
        b.btnReadAll.setOnClickListener { readText(onlyCurrentPage = false) }
        b.btnShare.setOnClickListener { sourceFile?.let { ShareHelper.shareFile(this, it) } }
        b.btnOpenOther.setOnClickListener { sourceFile?.let { openWithOtherApp(it) } }
        b.btnBack.setOnClickListener { finish() }

        resolveSource()
    }

    override fun onDestroy() {
        renderJob?.cancel()
        try { doc?.close() } catch (_: Exception) {}
        doc = null; renderer = null
        shownBitmap?.recycle(); shownBitmap = null
        super.onDestroy()
    }

    // ===== Sumber berkas: extra "path" (pengelola berkas / hasil TXT ke
    // PDF) atau intent.data (VIEW application/pdf dari aplikasi lain). =====
    private fun resolveSource() {
        val path = intent.getStringExtra("path") ?: intent.getStringExtra("file_path")
        if (!path.isNullOrBlank()) {
            val f = File(path)
            sourceFile = f
            sourceName = f.name
            b.tvTitle.text = sourceName
            load("")
            return
        }
        val uri: Uri? = intent.data ?: (intent.getParcelableExtra(Intent.EXTRA_STREAM) as? Uri)
        if (uri != null) {
            lifecycleScope.launch {
                status("Menyiapkan berkas PDF...")
                val copied = withContext(Dispatchers.IO) { copyUriToCache(uri) }
                if (copied == null) {
                    failAndClose("Berkas PDF tidak bisa dibaca dari aplikasi pengirim.")
                    return@launch
                }
                sourceFile = copied
                sourceName = copied.name.removePrefix("pla_pdf_")
                b.tvTitle.text = sourceName
                load("")
            }
            return
        }
        failAndClose("Tidak ada berkas PDF yang diberikan untuk dibuka.")
    }

    private fun copyUriToCache(uri: Uri): File? {
        return try {
            val rawName = queryName(uri) ?: "dokumen.pdf"
            val safe = rawName.replace(Regex("[\\\\/:*?\"<>|]"), "_")
            val temp = File(cacheDir, "pla_pdf_$safe")
            val stream = contentResolver.openInputStream(uri) ?: return null
            stream.use { input -> FileOutputStream(temp).use { output -> input.copyTo(output) } }
            temp
        } catch (_: Exception) { null }
    }

    private fun queryName(uri: Uri): String? = try {
        contentResolver.query(uri, null, null, null, null)?.use { c ->
            val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (idx >= 0 && c.moveToFirst()) c.getString(idx) else null
        }
    } catch (_: Exception) { null }

    // ===== Buka dokumen (dengan jalur kata sandi) =====
    private fun load(pw: String) {
        val f = sourceFile ?: return
        password = pw
        lifecycleScope.launch {
            status("Membuka $sourceName...")
            val loaded = try {
                withContext(Dispatchers.IO) {
                    if (pw.isEmpty()) PDDocument.load(f) else PDDocument.load(f, pw)
                }
            } catch (e: InvalidPasswordException) {
                status("")
                promptPassword(if (passwordAsked) "Kata sandi salah — PDF ini belum bisa dibuka. Coba lagi, atau batalkan." else null)
                return@launch
            } catch (t: Throwable) {
                failAndClose("PDF tidak bisa dibuka — berkasnya mungkin rusak atau bukan PDF yang sah.")
                return@launch
            }
            doc = loaded
            renderer = PDFRenderer(loaded)
            pageCount = loaded.numberOfPages
            currentPage = 0
            if (pageCount <= 0) {
                failAndClose("PDF ini tidak mempunyai halaman.")
                return@launch
            }
            status("")
            announce("Terbuka $sourceName, $pageCount halaman. Halaman 1 dari $pageCount.")
            renderCurrent()
        }
    }

    private fun promptPassword(errorText: String?) {
        passwordAsked = true
        val input = EditText(this).apply {
            hint = "Kata sandi PDF"
            contentDescription = "Kata sandi untuk membuka PDF ini"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setSingleLine()
        }
        val builder = AlertDialog.Builder(this)
            .setTitle("PDF Terkunci Kata Sandi")
            .setView(input)
            .setPositiveButton("Buka") { _, _ -> load(input.text?.toString() ?: "") }
            .setNegativeButton("Batal") { _, _ -> if (doc == null) finish() }
        if (errorText != null) builder.setMessage(errorText)
        builder.show()
    }

    // ===== Navigasi & gambar halaman =====
    private fun goToPage(index: Int) {
        if (doc == null || pageCount <= 0) return
        val target = index.coerceIn(0, pageCount - 1)
        if (target == currentPage) { updatePageLabel(announce = true); return }
        currentPage = target
        renderCurrent()
    }

    private fun showJumpDialog() {
        if (pageCount <= 0) return
        val input = EditText(this).apply {
            hint = "Nomor halaman, 1 sampai $pageCount"
            contentDescription = "Nomor halaman tujuan, 1 sampai $pageCount"
            inputType = InputType.TYPE_CLASS_NUMBER
            setSingleLine()
        }
        AlertDialog.Builder(this).setTitle("Lompat ke Halaman")
            .setMessage("Dokumen ini mempunyai $pageCount halaman. Sekarang halaman ${currentPage + 1}.")
            .setView(input)
            .setPositiveButton("Pergi") { _, _ ->
                val n = input.text?.toString()?.trim()?.toIntOrNull()
                if (n == null) toast("Nomor halamannya tidak terbaca.")
                else goToPage(n - 1)
            }
            .setNegativeButton("Batal", null).show()
    }

    private fun updatePageLabel(announce: Boolean) {
        val label = if (pageCount > 0) "Halaman ${currentPage + 1} dari $pageCount" else ""
        b.tvPageInfo.text = label
        b.ivPage.contentDescription = label
        b.btnPrev.isEnabled = currentPage > 0
        b.btnNext.isEnabled = currentPage < pageCount - 1
        if (announce && label.isNotEmpty()) announce(label)
    }

    private fun renderCurrent() {
        val d = doc ?: return
        val r = renderer ?: return
        val token = ++renderToken
        val pageIndex = currentPage
        val z = zoom
        val rot = rotation
        updatePageLabel(announce = true)
        status("Memuat halaman ${pageIndex + 1}...")
        renderJob?.cancel()
        renderJob = lifecycleScope.launch {
            val bmp = withContext(Dispatchers.IO) {
                synchronized(renderLock) {
                    if (token != renderToken) return@synchronized null
                    renderPageSafely(d, r, pageIndex, z, rot)
                }
            }
            if (token != renderToken) { bmp?.recycle(); return@launch }
            status("")
            if (bmp == null) {
                toast("Halaman ini tidak bisa digambar — coba perkecil perbesaran.")
                return@launch
            }
            val old = shownBitmap
            shownBitmap = bmp
            b.ivPage.setImageBitmap(bmp)
            if (old != null && old !== bmp) old.recycle()
        }
    }

    /** Gambar satu halaman ke bitmap selebar layar kali perbesaran.
     * Kegagalan (termasuk OutOfMemoryError) diturunkan ketajamannya
     * sekali, lalu menyerah dengan null — tidak pernah melempar. */
    private fun renderPageSafely(d: PDDocument, r: PDFRenderer, pageIndex: Int, z: Float, rot: Int): Bitmap? {
        return try {
            val box = d.getPage(pageIndex).mediaBox
            val screenW = resources.displayMetrics.widthPixels.coerceAtLeast(320)
            var dpi = (screenW * z) / (box.width / 72f)
            // Batasi ukuran bitmap agar halaman raksasa tidak kehabisan memori.
            val heightPx = box.height / 72f * dpi
            if (heightPx > 4200f) dpi *= 4200f / heightPx
            dpi = dpi.coerceIn(36f, 300f)
            var bmp: Bitmap? = null
            try {
                bmp = r.renderImageWithDPI(pageIndex, dpi, ImageType.RGB)
            } catch (oom: OutOfMemoryError) {
                bmp = r.renderImageWithDPI(pageIndex, dpi * 0.55f, ImageType.RGB)
            }
            if (bmp != null && rot != 0) {
                val m = Matrix().apply { postRotate(rot.toFloat()) }
                val rotated = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
                if (rotated !== bmp) bmp.recycle()
                bmp = rotated
            }
            bmp
        } catch (t: Throwable) {
            null
        }
    }

    // ===== Baca teks (untuk didengarkan lewat TalkBack/TTS di PLA Teks) =====
    private fun readText(onlyCurrentPage: Boolean) {
        val d = doc ?: return
        val pageIndex = currentPage
        lifecycleScope.launch {
            status(if (onlyCurrentPage) "Mengambil teks halaman ${pageIndex + 1}..." else "Mengambil teks seluruh dokumen...")
            val text = try {
                withContext(Dispatchers.IO) {
                    synchronized(renderLock) {
                        val stripper = PDFTextStripper()
                        if (onlyCurrentPage) {
                            stripper.startPage = pageIndex + 1
                            stripper.endPage = pageIndex + 1
                        }
                        stripper.getText(d)
                    }
                }
            } catch (t: Throwable) {
                status("")
                toast("Teks PDF ini tidak bisa diambil.")
                return@launch
            }
            status("")
            if (text.isBlank()) {
                AlertDialog.Builder(this@PdfReaderActivity)
                    .setTitle("Tidak Ada Teks")
                    .setMessage(
                        if (onlyCurrentPage)
                            "Halaman ini tidak mempunyai teks yang bisa dibaca — kemungkinan isinya gambar atau hasil pindaian (scan). Halaman tetap bisa dilihat tampilannya di layar pembaca ini."
                        else
                            "Dokumen ini tidak mempunyai teks yang bisa dibaca — kemungkinan seluruh isinya gambar atau hasil pindaian (scan), bukan teks. Halaman-halamannya tetap bisa dilihat tampilannya di layar pembaca ini."
                    )
                    .setPositiveButton("Tutup", null).show()
                return@launch
            }
            try {
                val base = sourceName.removeSuffix(".pdf").removeSuffix(".PDF").ifBlank { "dokumen" }
                val suffix = if (onlyCurrentPage) "_halaman_${pageIndex + 1}" else "_teks"
                val workFile = File(cacheDir, "pla_pdf_${base}$suffix.txt")
                withContext(Dispatchers.IO) { workFile.writeText(text) }
                announce("Teks dibuka di PLA Teks.")
                startActivity(Intent(this@PdfReaderActivity, TextEditorActivity::class.java)
                    .putExtra("path", workFile.absolutePath))
            } catch (t: Throwable) {
                toast("Teks tidak bisa dibuka di PLA Teks.")
            }
        }
    }

    private fun openWithOtherApp(f: File) {
        try {
            val uri = FileProvider.getUriForFile(this, "$packageName.provider", f)
            startActivity(Intent.createChooser(Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/pdf")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }, "Buka PDF dengan"))
        } catch (_: Exception) {
            toast("Tidak ada aplikasi lain untuk membuka PDF ini.")
        }
    }

    // ===== Utilitas =====
    private fun formatZoom(): String = String.format(java.util.Locale("id", "ID"), "%.1f", zoom)

    private fun status(msg: String) {
        b.tvStatus.text = msg
        if (msg.isNotEmpty()) announce(msg)
    }

    private fun announce(msg: String) {
        try { b.tvPageInfo.announceForAccessibility(msg) } catch (_: Exception) {}
    }

    private fun failAndClose(msg: String) {
        status("")
        AlertDialog.Builder(this).setTitle("Belum Bisa Dibuka")
            .setMessage(msg)
            .setPositiveButton("Tutup") { _, _ -> finish() }
            .setOnCancelListener { finish() }
            .show()
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()
}
