package com.pla.manajer.util

import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.encryption.AccessPermission
import com.tom_roush.pdfbox.pdmodel.encryption.StandardProtectionPolicy
import com.tom_roush.pdfbox.pdmodel.font.PDFont
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.util.Matrix
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * PLA TXT ke PDF — mesin konversi teks → PDF SUNGGUHAN memakai
 * PdfBox-Android (murni Java, tanpa pustaka native), jadi berjalan sama
 * di varian g64 (arm64) maupun g32 (armeabi-v7a / Realme C30) dan tidak
 * melewati FFmpeg sama sekali.
 *
 * PDF yang dihasilkan adalah PDF teks asli (hurufnya bisa dipilih dan
 * dicari di pembaca PDF mana pun), bukan gambar dan bukan berkas teks
 * yang diganti akhirannya: berkas selalu diawali header "%PDF-" dan bisa
 * dibuka kembali oleh pustaka yang sama untuk dihitung halamannya dan
 * diekstrak teksnya (dasar fitur "Edit Isi").
 *
 * Batas jujur fitur sunting-setelah-PDF: yang disunting adalah ISI TEKS
 * hasil ekstraksi; PDF kemudian DIBUAT ULANG tata letaknya dari teks itu.
 * Ini bukan penyuntingan tata letak PDF sekelas editor PDF desktop.
 */
object TxtPdfHelper {

    /** Kesalahan yang pesannya sudah Bahasa Indonesia dan aman tampil. */
    class TxtPdfException(message: String) : Exception(message)

    data class Settings(
        val fontSize: Float,
        val paper: Int,          // 0 A4, 1 Letter, 2 Legal/F4
        val landscape: Boolean,
        val marginPt: Float,     // 36 / 54 / 72
        val lineSpacingPct: Int, // 100..200
        val justify: Boolean,
        val mono: Boolean,
        val showTitle: Boolean,
        val pageNumbers: Boolean,
        val showDate: Boolean,
        val author: String,
        val nameWithDate: Boolean,
        val watermark: String
    ) {
        companion object {
            fun from(prefs: Prefs): Settings = Settings(
                fontSize = prefs.pdfFontSize.toFloat(),
                paper = prefs.pdfPaperSize,
                landscape = prefs.pdfLandscape,
                marginPt = when (prefs.pdfMargin) { 0 -> 36f; 2 -> 72f; else -> 54f },
                lineSpacingPct = prefs.pdfLineSpacing,
                justify = prefs.pdfJustify,
                mono = prefs.pdfMonoFont,
                showTitle = prefs.pdfShowTitle,
                pageNumbers = prefs.pdfPageNumbers,
                showDate = prefs.pdfShowDate,
                author = prefs.pdfAuthor,
                nameWithDate = prefs.pdfNameWithDate,
                watermark = prefs.pdfWatermark
            )
        }
    }

    data class OutInfo(val file: File, val pages: Int)

    /** Satu bagian dokumen: kepala bagian (mode gabung) + isi teksnya. */
    data class Section(val heading: String?, val text: String)

    @Volatile private var inited = false

    fun init(context: Context) {
        if (!inited) {
            synchronized(this) {
                if (!inited) {
                    PDFBoxResourceLoader.init(context.applicationContext)
                    inited = true
                }
            }
        }
    }

    fun outDir(): File = File(Environment.getExternalStorageDirectory(), "PlaProjects/TXT_ke_PDF").apply { mkdirs() }
    fun editDir(): File = File(outDir(), "Sunting").apply { mkdirs() }

    // ===== Nama hasil: pola nama asli (+ tanggal bila dipilih); bentrok
    // nama TIDAK menimpa diam-diam — ditambah penanda waktu. =====
    fun outputFileFor(baseName: String, s: Settings): File {
        val clean = baseName.replace(Regex("[\\\\/:*?\"<>|]"), "_").trim().ifEmpty { "Dokumen" }
        val dated = if (s.nameWithDate) " " + SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date()) else ""
        val wanted = File(outDir(), "$clean$dated.pdf")
        if (!wanted.exists()) return wanted
        return File(outDir(), "$clean$dated ${System.currentTimeMillis()}.pdf")
    }

    // ===== Baca teks sumber dengan pesan sebab Bahasa Indonesia =====
    fun readText(file: File): String {
        if (!file.exists()) throw TxtPdfException("Berkas tidak ditemukan — mungkin sudah dipindah atau dihapus.")
        val bytes = try { file.readBytes() } catch (e: IOException) {
            throw TxtPdfException("Berkas tidak bisa dibaca — periksa izin penyimpanan atau kondisi berkasnya.")
        }
        if (bytes.isEmpty()) throw TxtPdfException("Berkas kosong — tidak ada teks untuk diubah menjadi PDF.")
        var text = String(bytes, Charsets.UTF_8)
        // Berkas teks lama sering Latin-1; bila UTF-8 menghasilkan banyak
        // karakter rusak, baca ulang sebagai ISO-8859-1.
        if (text.count { it == '�' } > 0) text = String(bytes, Charsets.ISO_8859_1)
        if (text.isBlank()) throw TxtPdfException("Berkas kosong — tidak ada teks untuk diubah menjadi PDF.")
        return text
    }

    // ===== Sanitasi ke aksara yang bisa digambar font Type1 (WinAnsi).
    // Tanda baca umum dipetakan; sisanya (emoji dsb.) dibuang agar
    // pembuatan PDF tidak berhenti di tengah. =====
    private fun sanitize(s: String): String {
        val sb = StringBuilder(s.length)
        for (ch in s) {
            when {
                ch == '\t' -> sb.append("    ")
                ch == '\r' -> Unit
                ch == '\n' -> sb.append('\n')
                ch.code in 0x20..0x7E -> sb.append(ch)
                ch.code in 0xA0..0xFF -> sb.append(ch)
                ch == '€' -> sb.append(ch)
                ch == '–' || ch == '—' -> sb.append('-')
                ch == '‘' || ch == '’' -> sb.append('\'')
                ch == '“' || ch == '”' -> sb.append('"')
                ch == '•' -> sb.append('-')
                ch == '…' -> sb.append("...")
                else -> Unit
            }
        }
        return sb.toString()
    }

    private data class Line(val words: List<String>, val paraEnd: Boolean) {
        val text: String get() = words.joinToString(" ")
    }

    private fun textWidth(font: PDFont, size: Float, text: String): Float =
        try { font.getStringWidth(text) / 1000f * size } catch (_: Exception) { text.length * size * 0.5f }

    /** Bungkus teks menjadi baris-baris sesuai lebar pakai. */
    private fun wrap(text: String, font: PDFont, size: Float, maxWidth: Float): List<Line> {
        val lines = mutableListOf<Line>()
        val spaceW = textWidth(font, size, " ").coerceAtLeast(1f)
        for (rawPara in text.split("\n")) {
            val para = rawPara.trim()
            if (para.isEmpty()) { lines.add(Line(emptyList(), true)); continue }
            val words = para.split(Regex("\\s+")).filter { it.isNotEmpty() }
            var cur = mutableListOf<String>()
            var curW = 0f
            fun flush(paraEnd: Boolean) {
                if (cur.isNotEmpty()) { lines.add(Line(cur, paraEnd)); cur = mutableListOf(); curW = 0f }
            }
            for (word in words) {
                var w = word
                // Kata yang lebih lebar dari satu baris: potong per aksara.
                while (textWidth(font, size, w) > maxWidth && w.length > 1) {
                    var cut = w.length - 1
                    while (cut > 1 && textWidth(font, size, w.substring(0, cut)) > maxWidth) cut--
                    flush(false)
                    lines.add(Line(listOf(w.substring(0, cut)), false))
                    w = w.substring(cut)
                }
                val ww = textWidth(font, size, w)
                val add = if (cur.isEmpty()) ww else curW + spaceW + ww
                if (add > maxWidth && cur.isNotEmpty()) { flush(false); cur.add(w); curW = ww }
                else { cur.add(w); curW = add }
            }
            flush(true)
        }
        return lines
    }

    private fun paperRect(s: Settings): PDRectangle {
        val base = when (s.paper) {
            1 -> PDRectangle(612f, 792f)        // Letter
            2 -> PDRectangle(612f, 936f)        // Legal / F4 (folio)
            else -> PDRectangle.A4              // A4 595.28 x 841.89
        }
        return if (s.landscape) PDRectangle(base.height, base.width) else base
    }

    private fun drawText(cs: PDPageContentStream, font: PDFont, size: Float, x: Float, y: Float, text: String) {
        if (text.isEmpty()) return
        try {
            cs.beginText(); cs.setFont(font, size); cs.newLineAtOffset(x, y); cs.showText(text); cs.endText()
        } catch (e: IllegalArgumentException) {
            // Cadangan: gambar ulang hanya aksara ASCII dasar.
            val ascii = text.filter { it.code in 0x20..0x7E }
            if (ascii.isNotEmpty()) {
                cs.beginText(); cs.setFont(font, size); cs.newLineAtOffset(x, y); cs.showText(ascii); cs.endText()
            }
        }
    }

    /**
     * Buat PDF dari satu/lebih bagian. [docTitle] tampil sebagai kepala
     * halaman pertama (bila diaktifkan) dan menjadi metadata judul.
     * Kata sandi kosong = tanpa enkripsi; terisi = AES-128 standar PDF.
     */
    fun convert(
        context: Context,
        docTitle: String,
        sections: List<Section>,
        s: Settings,
        password: String
    ): OutInfo {
        init(context)
        if (sections.isEmpty()) throw TxtPdfException("Tidak ada isi untuk diubah menjadi PDF.")
        val rect = paperRect(s)
        val pageW = rect.width; val pageH = rect.height
        val margin = s.marginPt
        val maxWidth = pageW - 2 * margin
        val bodyFont: PDFont = if (s.mono) PDType1Font.COURIER else PDType1Font.HELVETICA
        val boldFont: PDFont = if (s.mono) PDType1Font.COURIER_BOLD else PDType1Font.HELVETICA_BOLD
        val fontSize = s.fontSize
        val leading = fontSize * (s.lineSpacingPct / 100f)
        val titleSize = fontSize + 6f
        val headSize = fontSize + 3f

        val outFile = outputFileFor(docTitle, s)
        val doc = PDDocument()
        try {
            var page: PDPage? = null
            var cs: PDPageContentStream? = null
            var y = 0f
            fun newPage(first: Boolean) {
                cs?.close()
                page = PDPage(rect); doc.addPage(page)
                cs = PDPageContentStream(doc, page)
                y = pageH - margin
                if (first && s.showTitle) {
                    y -= titleSize
                    drawText(cs!!, boldFont, titleSize, margin, y, sanitize(docTitle))
                    y -= 6f
                    cs!!.setLineWidth(0.8f)
                    cs!!.moveTo(margin, y); cs!!.lineTo(pageW - margin, y); cs!!.stroke()
                    y -= 4f
                }
            }
            fun ensureSpace(need: Float) {
                if (page == null) newPage(true)
                else if (y - need < margin) newPage(false)
            }
            newPage(true)
            sections.forEachIndexed { si, section ->
                // Tiap bagian (berkas) pada mode gabung mulai di halaman baru.
                if (si > 0) newPage(false)
                if (section.heading != null) {
                    ensureSpace(headSize + leading)
                    y -= headSize
                    drawText(cs!!, boldFont, headSize, margin, y, sanitize(section.heading))
                    y -= leading * 0.6f
                }
                val lines = wrap(sanitize(section.text), bodyFont, fontSize, maxWidth)
                for (line in lines) {
                    ensureSpace(leading)
                    y -= leading
                    if (line.words.isNotEmpty()) {
                        if (s.justify && !line.paraEnd && line.words.size > 1) {
                            // Rata kanan-kiri: sebar kata memenuhi lebar baris.
                            val lineW = textWidth(bodyFont, fontSize, line.text)
                            val gap = (maxWidth - lineW) / (line.words.size - 1)
                            var x = margin
                            for (w in line.words) {
                                drawText(cs!!, bodyFont, fontSize, x, y, w)
                                x += textWidth(bodyFont, fontSize, w) +
                                    textWidth(bodyFont, fontSize, " ") + gap
                            }
                        } else {
                            drawText(cs!!, bodyFont, fontSize, margin, y, line.text)
                        }
                    }
                }
            }
            cs?.close(); cs = null

            // ===== Lolos kedua: kaki halaman (nomor butuh jumlah total)
            // dan tanda air, dicap ke tiap halaman yang sudah jadi. =====
            val total = doc.numberOfPages
            val dateStr = SimpleDateFormat("d MMMM yyyy", Locale("id", "ID")).format(Date())
            val wm = sanitize(s.watermark).trim()
            for (i in 0 until total) {
                val p = doc.getPage(i)
                val foot = PDPageContentStream(doc, p, PDPageContentStream.AppendMode.APPEND, true)
                try {
                    if (s.pageNumbers) {
                        val label = "Halaman ${i + 1} dari $total"
                        val w = textWidth(PDType1Font.HELVETICA, 9f, label)
                        drawText(foot, PDType1Font.HELVETICA, 9f, (pageW - w) / 2f, margin * 0.55f, label)
                    }
                    if (s.showDate) drawText(foot, PDType1Font.HELVETICA, 9f, margin, margin * 0.55f, dateStr)
                    if (wm.isNotEmpty()) {
                        foot.saveGraphicsState()
                        val cx = pageW / 2f; val cy = pageH / 2f
                        foot.transform(Matrix.getRotateInstance(Math.toRadians(45.0), cx, cy))
                        foot.setNonStrokingColor(0.85f, 0.85f, 0.85f)
                        val wSize = 46f
                        val w = textWidth(boldFont, wSize, wm)
                        drawText(foot, boldFont, wSize, cx - w / 2f, cy, wm)
                        foot.restoreGraphicsState()
                    }
                } finally { foot.close() }
            }

            // Judul yang tampil di pembaca PDF = judul berkas asal PERSIS
            // (docTitle dari pemanggil adalah nama berkas asal tanpa
            // akhiran, atau nama dokumen gabungan yang ditulis pengguna).
            // Nama fitur TIDAK ditulis ke metadata yang terlihat pengguna:
            // penulis persis isian pengguna (kosong tetap kosong), dan
            // pembuat/penghasil hanya nama aplikasi.
            doc.documentInformation.title = docTitle
            doc.documentInformation.author = s.author
            doc.documentInformation.creator = "pla-Manager"
            doc.documentInformation.producer = "pla-Manager"

            if (password.isNotEmpty()) {
                val policy = StandardProtectionPolicy(password, password, AccessPermission())
                policy.encryptionKeyLength = 128
                // Dipanggil sebagai metode Java: akses properti Kotlin
                // "preferAES" ditolak kompiler (invisible di supertype).
                policy.setPreferAES(true)
                doc.protect(policy)
            }
            try {
                doc.save(outFile)
            } catch (e: IOException) {
                outFile.delete()
                throw TxtPdfException("Gagal menulis berkas PDF — penyimpanan mungkin penuh atau tidak bisa ditulis.")
            }
        } catch (e: TxtPdfException) {
            throw e
        } catch (e: IOException) {
            throw TxtPdfException("Gagal membuat PDF — berkas sumber atau penyimpanan tidak bisa diakses.")
        } catch (t: Throwable) {
            throw TxtPdfException("Gagal membuat PDF — terjadi kesalahan tak terduga saat menyusun halaman.")
        } finally {
            try { doc.close() } catch (_: Exception) {}
        }
        val pages = verifyPages(outFile, password)
        return OutInfo(outFile, pages)
    }

    /** Bukti PDF sungguhan: header "%PDF-" + bisa dibuka kembali dan
     * dihitung halamannya oleh pustaka. Mengembalikan jumlah halaman. */
    fun verifyPages(file: File, password: String = ""): Int {
        val head = ByteArray(5)
        try {
            file.inputStream().use { if (it.read(head) < 5) throw TxtPdfException("Berkas hasil tidak terbaca.") }
        } catch (e: TxtPdfException) { throw e }
        catch (_: Exception) { throw TxtPdfException("Berkas hasil tidak terbaca.") }
        if (String(head, Charsets.US_ASCII) != "%PDF-") throw TxtPdfException("Berkas hasil bukan PDF yang sah.")
        return try {
            val d = if (password.isEmpty()) PDDocument.load(file) else PDDocument.load(file, password)
            val n = d.numberOfPages; d.close(); n
        } catch (t: Throwable) {
            throw TxtPdfException("PDF terbuat tetapi tidak bisa dibuka kembali untuk diperiksa.")
        }
    }

    /** Ekstrak isi teks sebuah PDF (dasar "Edit Isi"). */
    fun extractText(context: Context, file: File): String {
        init(context)
        if (!file.exists()) throw TxtPdfException("Berkas PDF tidak ditemukan.")
        return try {
            val d = PDDocument.load(file)
            try {
                val text = PDFTextStripper().getText(d)
                if (text.isBlank()) throw TxtPdfException(
                    "PDF ini tidak berisi teks yang bisa disunting — kemungkinan isinya gambar/pindaian, bukan teks."
                )
                text
            } finally { d.close() }
        } catch (e: TxtPdfException) { throw e }
        catch (t: Throwable) {
            throw TxtPdfException("PDF tidak bisa dibaca — berkasnya mungkin rusak atau berkunci kata sandi.")
        }
    }

    /** Daftarkan PDF hasil ke MediaStore agar terlihat di aplikasi lain. */
    fun registerToMediaStore(context: Context, file: File) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Files.FileColumns.DISPLAY_NAME, file.name)
                    put(MediaStore.Files.FileColumns.MIME_TYPE, "application/pdf")
                    put(MediaStore.Files.FileColumns.RELATIVE_PATH, "PlaProjects/TXT_ke_PDF")
                }
                context.contentResolver.insert(MediaStore.Files.getContentUri("external"), values)
            }
            MediaScannerConnection.scanFile(context, arrayOf(file.absolutePath), arrayOf("application/pdf"), null)
        } catch (_: Exception) {}
    }
}
