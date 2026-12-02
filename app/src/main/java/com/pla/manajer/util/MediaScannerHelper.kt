package com.pla.manajer.util

import android.content.Context
import android.provider.MediaStore

object MediaScannerHelper {
    data class Stats(val size: Long, val count: Int)

    private val DOC_EXTS = setOf(
        "pdf", "doc", "docx", "txt", "xls", "xlsx", "ppt", "pptx",
        "csv", "epub", "rtf", "odt", "ods", "odp", "md", "log", "json", "xml"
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
        "application/rtf"
    )

    fun getCategoryStats(context: Context, type: String): Stats {
        return getAllCategoryStats(context)[type] ?: Stats(0L, 0)
    }

    /**
     * Statistik SEMUA kategori dalam SATU lintasan kueri MediaStore.Files
     * (volume "external" mencakup penyimpanan internal DAN kartu SD,
     * sama seperti yang dipakai File Manager+).
     *
     * Cara lama tidak akurat dan dobel hitung: IMAGE/AUDIO/VIDEO diambil
     * dari koleksi MediaStore masing-masing (5 kueri terpisah), DOC dari
     * kueri Files tersendiri yang ikut menghitung dokumen di folder
     * Download, dan DOWNLOAD memindai folder Download di disk dan
     * menghitung SEMUA file di dalamnya — jadi satu file gambar di
     * Download terhitung di IMAGE dan DOWNLOAD sekaligus, dan jumlah
     * semua kategori bisa melebihi isi penyimpanan sebenarnya.
     *
     * Sekarang setiap file diklasifikasikan TEPAT SATU kali dengan
     * prioritas:
     *  1. File di bawah folder Download (internal maupun SD) -> DOWNLOAD
     *  2. MEDIA_TYPE_IMAGE -> IMAGE, MEDIA_TYPE_AUDIO -> AUDIO,
     *     MEDIA_TYPE_VIDEO -> VIDEO (kolom MEDIA_TYPE MediaStore sama
     *     dengan pengelompokan koleksi Images/Audio/Video)
     *  3. MIME/ekstensi dokumen -> DOC
     *  4. Sisanya -> OTHER
     * Jumlah file (count) dan ukuran (size) tiap kategori berasal dari
     * lintasan yang sama, jadi selalu konsisten satu sama lain.
     */
    fun getAllCategoryStats(context: Context): Map<String, Stats> {
        val sizes = mutableMapOf<String, Long>()
        val counts = mutableMapOf<String, Int>()
        fun add(type: String, size: Long) {
            sizes[type] = (sizes[type] ?: 0L) + size
            counts[type] = (counts[type] ?: 0) + 1
        }
        try {
            val uri = MediaStore.Files.getContentUri("external")
            val projection = arrayOf(
                MediaStore.MediaColumns.SIZE,
                MediaStore.MediaColumns.DATA,
                MediaStore.MediaColumns.DISPLAY_NAME,
                MediaStore.MediaColumns.MIME_TYPE,
                MediaStore.Files.FileColumns.MEDIA_TYPE
            )
            // SIZE > 0 membuang entri hantu/kosong dari MediaStore.
            context.contentResolver.query(
                uri, projection,
                "${MediaStore.MediaColumns.SIZE} > 0", null, null
            )?.use { cursor ->
                val sizeIdx = cursor.getColumnIndex(MediaStore.MediaColumns.SIZE)
                val dataIdx = cursor.getColumnIndex(MediaStore.MediaColumns.DATA)
                val nameIdx = cursor.getColumnIndex(MediaStore.MediaColumns.DISPLAY_NAME)
                val mimeIdx = cursor.getColumnIndex(MediaStore.MediaColumns.MIME_TYPE)
                val mediaTypeIdx = cursor.getColumnIndex(MediaStore.Files.FileColumns.MEDIA_TYPE)
                while (cursor.moveToNext()) {
                    val size = if (sizeIdx >= 0) cursor.getLong(sizeIdx) else 0L
                    val path = if (dataIdx >= 0) cursor.getString(dataIdx) ?: "" else ""
                    val name = if (nameIdx >= 0) cursor.getString(nameIdx) ?: "" else ""
                    val mime = if (mimeIdx >= 0) cursor.getString(mimeIdx) ?: "" else ""
                    val mediaType = if (mediaTypeIdx >= 0) cursor.getInt(mediaTypeIdx) else 0
                    add(classify(path, name, mime, mediaType), size)
                }
            }
        } catch (e: Exception) { /* kembalikan statistik kosong/parsial */ }
        val keys = listOf("IMAGE", "AUDIO", "VIDEO", "DOC", "DOWNLOAD", "OTHER")
        return keys.associateWith { Stats(sizes[it] ?: 0L, counts[it] ?: 0) }
    }

    private fun classify(path: String, name: String, mime: String, mediaType: Int): String {
        if (isInDownloadFolder(path)) return "DOWNLOAD"
        return when (mediaType) {
            MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE -> "IMAGE"
            MediaStore.Files.FileColumns.MEDIA_TYPE_AUDIO -> "AUDIO"
            MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO -> "VIDEO"
            else -> {
                val ext = name.substringAfterLast('.', "").lowercase()
                if (mime.startsWith("text/") || mime in DOC_MIMES || ext in DOC_EXTS) "DOC" else "OTHER"
            }
        }
    }

    /** true bila path berada di bawah folder bernama "Download" mana pun. */
    private fun isInDownloadFolder(path: String): Boolean {
        if (path.isEmpty()) return false
        val normalized = path.replace('\\', '/')
        return normalized.contains("/Download/") || normalized.contains("/Downloads/")
    }
}
