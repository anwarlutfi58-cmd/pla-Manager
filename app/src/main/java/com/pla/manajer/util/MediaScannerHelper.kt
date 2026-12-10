package com.pla.manajer.util

import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import java.io.File

object MediaScannerHelper {
    data class Stats(val size: Long, val count: Int)

    // Definisi dokumen DIPERSEMPIT (ronde 2): hanya jenis dokumen pengguna
    // yang wajar, sama dengan daftar ekstensi halaman Dokumen (MediaBrowser).
    // Berkas proyek/sumber (json, xml, log, md, properties, ...) dan semua
    // MIME text/* TIDAK lagi dihitung sebagai dokumen — cara lama membuat
    // kategori Dokumen membengkak ribuan file proyek yang bukan dokumen.
    private val DOC_EXTS = setOf(
        "pdf", "doc", "docx", "txt", "xls", "xlsx", "ppt", "pptx",
        "csv", "epub", "rtf", "odt", "ods", "odp"
    )

    private val DOC_MIMES = setOf(
        "application/pdf",
        "application/msword",
        "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
        "application/vnd.ms-excel",
        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
        "application/vnd.ms-powerpoint",
        "application/vnd.openxmlformats-officedocument.presentationml.presentation",
        "application/vnd.oasis.opendocument.text",
        "application/vnd.oasis.opendocument.spreadsheet",
        "application/vnd.oasis.opendocument.presentation",
        "application/epub+zip",
        "application/rtf",
        "text/plain",
        "text/csv"
    )

    fun getCategoryStats(context: Context, type: String): Stats {
        return getAllCategoryStats(context)[type] ?: Stats(0L, 0)
    }

    /**
     * Statistik kategori beranda dengan metode per koleksi MediaStore,
     * meniru cara File Manager+ (ronde 2):
     *
     * - IMAGE / AUDIO / VIDEO dihitung dari koleksi MediaStore-nya
     *   masing-masing (Images / Audio / Video, volume "external" =
     *   memori internal + kartu SD), BUKAN dari klasifikasi satu lintasan
     *   MediaStore.Files seperti ronde 1. Cara ronde 1 memberi prioritas
     *   DOWNLOAD di atas tipe media, sehingga semua audio/video/gambar
     *   yang kebetulan berada di bawah folder bernama "Download" di mana
     *   pun tertelan kategori Download (Audio kehilangan ribuan file).
     * - DOC / DOWNLOAD / OTHER dihitung dari satu lintasan MediaStore.Files:
     *   DOC dengan definisi dokumen yang dipersempit (lihat DOC_EXTS),
     *   DOWNLOAD hanya dari folder Download/Downloads di AKAR volume
     *   penyimpanan (internal maupun SD) — bukan folder "Download" di
     *   kedalaman mana pun.
     * - Kategori bersifat independen seperti di File Manager+: file audio
     *   di folder Download tetap terhitung di AUDIO (dari koleksinya) dan
     *   juga di DOWNLOAD (kategori lokasi). Di dalam satu kategori, jumlah
     *   file dan ukurannya selalu berasal dari kueri yang sama sehingga
     *   konsisten.
     * - Filter yang sama dengan halaman kategori (MediaBrowser): ukuran
     *   > 0 dan bukan di /Android/data/ atau /Android/obb/, supaya angka
     *   beranda cocok dengan jumlah isi halaman kategorinya.
     * - Saringan berkas titik DUA LAPIS (ronde saklar): klausa selection
     *   di kueri (nama tampilan + jalur relatif) lalu isHiddenRow sesudah
     *   ambil — DATA saja tidak cukup karena bisa kosong/basi. Baris
     *   yang berkasnya sudah tidak ada di jalur terdaftar (baris basi,
     *   mis. berkas diganti nama jadi bertitik) dibuang lewat pemeriksaan
     *   keberadaan berkas; biayanya satu pemeriksaan disk per baris di
     *   benang latar, sebanding dengan iterasi kursor yang sudah ada.
     */
    fun getAllCategoryStats(context: Context): Map<String, Stats> {
        val img = collectionStats(context, MediaStore.Images.Media.EXTERNAL_CONTENT_URI)
        val aud = collectionStats(context, MediaStore.Audio.Media.EXTERNAL_CONTENT_URI)
        val vid = collectionStats(context, MediaStore.Video.Media.EXTERNAL_CONTENT_URI)
        val files = filesPassStats(context)
        return mapOf(
            "IMAGE" to img,
            "AUDIO" to aud,
            "VIDEO" to vid,
            "DOC" to files.doc,
            "DOWNLOAD" to files.download,
            "OTHER" to files.other
        )
    }

    /** Jumlah + total ukuran satu koleksi MediaStore (Images/Audio/Video). */
    private fun collectionStats(context: Context, uri: Uri): Stats {
        var size = 0L
        var count = 0
        try {
            val showHidden = Prefs(context).showHiddenFiles
            val userHidden = Prefs(context).hiddenPaths
            val hasRelPath = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
            val projection = mutableListOf(
                MediaStore.MediaColumns.DATA,
                MediaStore.MediaColumns.SIZE,
                MediaStore.MediaColumns.DISPLAY_NAME
            )
            if (hasRelPath) projection.add(MediaStore.MediaColumns.RELATIVE_PATH)
            // Saringan titik lapis pertama langsung di kueri (lihat
            // MediaBrowser.hiddenExclusionSelection).
            val exclusion = MediaBrowser.hiddenExclusionSelection(showHidden)
            val selection = if (exclusion != null)
                "${MediaStore.MediaColumns.SIZE} > 0 AND ($exclusion)"
            else "${MediaStore.MediaColumns.SIZE} > 0"
            context.contentResolver.query(
                uri, projection.toTypedArray(), selection, null, null
            )?.use { cursor ->
                val dataIdx = cursor.getColumnIndex(MediaStore.MediaColumns.DATA)
                val sizeIdx = cursor.getColumnIndex(MediaStore.MediaColumns.SIZE)
                val nameIdx = cursor.getColumnIndex(MediaStore.MediaColumns.DISPLAY_NAME)
                val relIdx = if (hasRelPath) cursor.getColumnIndex(MediaStore.MediaColumns.RELATIVE_PATH) else -1
                while (cursor.moveToNext()) {
                    val path = if (dataIdx >= 0) cursor.getString(dataIdx) ?: "" else ""
                    if (isExcludedAppPath(path)) continue
                    // Baris basi: berkas di jalur terdaftar sudah tidak ada
                    // (mis. diganti nama jadi bertitik tetapi indeks belum
                    // berubah) — jangan dihitung. Dulu jalur ini menghitung
                    // baris hanya dari DATA tanpa pernah memeriksa disk,
                    // jadi baris hantu ikut terhitung selamanya.
                    if (path.isEmpty() || !File(path).exists()) continue
                    // Saringan titik lapis kedua: nama tampilan + jalur
                    // relatif + DATA (DATA bisa kosong/basi).
                    val name = if (nameIdx >= 0) cursor.getString(nameIdx) else null
                    val relPath = if (relIdx >= 0) cursor.getString(relIdx) else null
                    if (!showHidden && MediaBrowser.isHiddenRow(name, relPath, path)) continue
                    // Saringan tombol Sembunyikan: tidak ikut terhitung
                    // di angka Beranda, sama seperti di daftar kategori.
                    if (MediaBrowser.isPathHiddenByUser(path, userHidden)) continue
                    size += if (sizeIdx >= 0) cursor.getLong(sizeIdx) else 0L
                    count++
                }
            }
        } catch (e: Exception) { /* kembalikan statistik kosong/parsial */ }
        return Stats(size, count)
    }

    private data class FilesPass(val doc: Stats, val download: Stats, val other: Stats)

    /** Satu lintasan MediaStore.Files untuk DOC, DOWNLOAD, dan OTHER. */
    private fun filesPassStats(context: Context): FilesPass {
        var docSize = 0L; var docCount = 0
        var dlSize = 0L; var dlCount = 0
        var otherSize = 0L; var otherCount = 0
        try {
            val uri = MediaStore.Files.getContentUri("external")
            val showHidden = Prefs(context).showHiddenFiles
            val userHidden = Prefs(context).hiddenPaths
            val hasRelPath = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
            val projection = mutableListOf(
                MediaStore.MediaColumns.SIZE,
                MediaStore.MediaColumns.DATA,
                MediaStore.MediaColumns.DISPLAY_NAME,
                MediaStore.MediaColumns.MIME_TYPE,
                MediaStore.Files.FileColumns.MEDIA_TYPE
            )
            if (hasRelPath) projection.add(MediaStore.MediaColumns.RELATIVE_PATH)
            // SIZE > 0 membuang entri hantu/kosong dari MediaStore;
            // saringan titik lapis pertama langsung di kueri.
            val exclusion = MediaBrowser.hiddenExclusionSelection(showHidden)
            val selection = if (exclusion != null)
                "${MediaStore.MediaColumns.SIZE} > 0 AND ($exclusion)"
            else "${MediaStore.MediaColumns.SIZE} > 0"
            context.contentResolver.query(
                uri, projection.toTypedArray(), selection, null, null
            )?.use { cursor ->
                val sizeIdx = cursor.getColumnIndex(MediaStore.MediaColumns.SIZE)
                val dataIdx = cursor.getColumnIndex(MediaStore.MediaColumns.DATA)
                val nameIdx = cursor.getColumnIndex(MediaStore.MediaColumns.DISPLAY_NAME)
                val mimeIdx = cursor.getColumnIndex(MediaStore.MediaColumns.MIME_TYPE)
                val mediaTypeIdx = cursor.getColumnIndex(MediaStore.Files.FileColumns.MEDIA_TYPE)
                val relIdx = if (hasRelPath) cursor.getColumnIndex(MediaStore.MediaColumns.RELATIVE_PATH) else -1
                while (cursor.moveToNext()) {
                    val size = if (sizeIdx >= 0) cursor.getLong(sizeIdx) else 0L
                    val path = if (dataIdx >= 0) cursor.getString(dataIdx) ?: "" else ""
                    if (isExcludedAppPath(path)) continue
                    // Baris basi (berkas di jalur terdaftar sudah tidak
                    // ada) dibuang — sama seperti collectionStats.
                    if (path.isEmpty() || !File(path).exists()) continue
                    // Saringan titik lapis kedua dari tiga kolom.
                    val relPath = if (relIdx >= 0) cursor.getString(relIdx) else null
                    val rowName = if (nameIdx >= 0) cursor.getString(nameIdx) else null
                    if (!showHidden && MediaBrowser.isHiddenRow(rowName, relPath, path)) continue
                    // Saringan tombol Sembunyikan (Dokumen/Unduhan/Lainnya).
                    if (MediaBrowser.isPathHiddenByUser(path, userHidden)) continue
                    val name = if (nameIdx >= 0) cursor.getString(nameIdx) ?: "" else ""
                    val mime = if (mimeIdx >= 0) cursor.getString(mimeIdx) ?: "" else ""
                    val mediaType = if (mediaTypeIdx >= 0) cursor.getInt(mediaTypeIdx) else 0
                    val isDoc = isDocument(name, mime)
                    val isDownload = isInRootDownloadFolder(path)
                    if (isDoc) { docSize += size; docCount++ }
                    if (isDownload) { dlSize += size; dlCount++ }
                    val isMedia = mediaType == MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE ||
                        mediaType == MediaStore.Files.FileColumns.MEDIA_TYPE_AUDIO ||
                        mediaType == MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO
                    if (!isDoc && !isDownload && !isMedia) { otherSize += size; otherCount++ }
                }
            }
        } catch (e: Exception) { /* kembalikan statistik kosong/parsial */ }
        return FilesPass(Stats(docSize, docCount), Stats(dlSize, dlCount), Stats(otherSize, otherCount))
    }

    private fun isDocument(name: String, mime: String): Boolean {
        val ext = name.substringAfterLast('.', "").lowercase()
        return mime in DOC_MIMES || ext in DOC_EXTS
    }

    /** Path di /Android/data/ atau /Android/obb/ tidak dihitung (sama seperti MediaBrowser). */
    private fun isExcludedAppPath(path: String): Boolean =
        path.contains("/Android/data/") || path.contains("/Android/obb/")

    /**
     * true bila file berada di bawah folder Download/Downloads yang terletak
     * di AKAR volume penyimpanan, misalnya:
     *   /storage/emulated/0/Download/...        (internal)
     *   /storage/<id-sd>/Download/...           (kartu SD)
     * Folder bernama "Download" yang bersarang lebih dalam (mis. di dalam
     * folder aplikasi/musik) TIDAK dihitung — cara lama ronde 1 menghitung
     * semua folder "Download" di kedalaman mana pun sehingga kategori
     * Download menelan ribuan file media milik kategori lain.
     */
    private fun isInRootDownloadFolder(path: String): Boolean {
        if (path.isEmpty()) return false
        // Saringan cepat (hasil AKHIR sama persis): fungsi ini dipanggil
        // untuk SETIAP baris lintasan MediaStore.Files — belasan ribu
        // baris pada pustaka Lutfi — dan cara lama selalu membayar
        // replace+split+filter (satu daftar segmen baru per baris).
        // Pemeriksaan segmen di bawah hanya bisa benar bila ada segmen
        // yang sama dengan "Download"/"Downloads" (tanpa peduli huruf
        // besar/kecil), dan segmen seperti itu selalu berarti jalurnya
        // memuat "/download" — jadi baris tanpa potongan itu boleh
        // langsung dijawab false tanpa memecah jalur sama sekali.
        // Hanya sebagian kecil baris (yang memang di dalam/sekitar
        // folder unduhan) yang kini membayar pemecahan penuh.
        if (!path.contains("/download", ignoreCase = true)) return false
        val segments = path.replace('\\', '/').split('/').filter { it.isNotEmpty() }
        if (segments.firstOrNull() != "storage") return false
        val idx = segments.indexOfFirst {
            it.equals("Download", ignoreCase = true) || it.equals("Downloads", ignoreCase = true)
        }
        // "storage" + 1 segmen volume (SD) -> indeks 2;
        // "storage" + "emulated" + "0" (internal) -> indeks 3.
        return idx in 2..3
    }
}
