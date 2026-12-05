package com.pla.manajer.util

import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File

/**
 * Penjelajah media berbasis MediaStore (database resmi Android).
 * Cara kerja sama dengan File Manager+: akurat, cepat, tanpa scan folder manual.
 */
object MediaBrowser {

    val imageExts = setOf("jpg", "jpeg", "png", "webp", "gif", "bmp")
    val audioExts = setOf("mp3", "wav", "aac", "m4a", "ogg", "flac", "opus", "amr", "mid")
    val videoExts = setOf("mp4", "mkv", "avi", "mov", "webm", "3gp", "flv", "ts")
    val docExts = setOf("pdf", "doc", "docx", "txt", "xls", "xlsx", "ppt", "pptx", "csv", "epub", "rtf", "odt")

    fun extsFor(type: String): Set<String> = when (type) {
        "IMAGE" -> imageExts
        "AUDIO" -> audioExts
        "VIDEO" -> videoExts
        "DOC" -> docExts
        else -> emptySet()
    }

    /** Ambil SEMUA file media dari database Android sekaligus (cepat & akurat) */
    fun queryAllMediaFiles(context: Context, type: String): List<File> {
        val result = mutableListOf<File>()
        try {
            when (type) {
                "IMAGE" -> queryUri(context, MediaStore.Images.Media.EXTERNAL_CONTENT_URI, result, null)
                "AUDIO" -> queryUri(context, MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, result, null)
                "VIDEO" -> queryUri(context, MediaStore.Video.Media.EXTERNAL_CONTENT_URI, result, null)
                "DOC" -> queryUri(context, MediaStore.Files.getContentUri("external"), result, docExts)
            }
        } catch (_: Exception) {}
        return result.filter { it.exists() }
    }

    private fun queryUri(context: Context, uri: android.net.Uri, out: MutableList<File>, extFilter: Set<String>?) {
        val showHidden = Prefs(context).showHiddenFiles
        val userHidden = Prefs(context).hiddenPaths
        val hasRelPath = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
        val projection = mutableListOf(
            MediaStore.MediaColumns.DATA,
            MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.SIZE
        )
        if (hasRelPath) projection.add(MediaStore.MediaColumns.RELATIVE_PATH)
        context.contentResolver.query(
            uri,
            projection.toTypedArray(),
            // Saringan titik di TINGKAT KUERI: baris bertitik gugur dari
            // sumbernya, bukan hanya disembunyikan sesudah diambil.
            hiddenExclusionSelection(showHidden),
            null, null
        )?.use { cursor ->
            val dataIdx = cursor.getColumnIndex(MediaStore.MediaColumns.DATA)
            val nameIdx = cursor.getColumnIndex(MediaStore.MediaColumns.DISPLAY_NAME)
            val sizeIdx = cursor.getColumnIndex(MediaStore.MediaColumns.SIZE)
            val relIdx = if (hasRelPath) cursor.getColumnIndex(MediaStore.MediaColumns.RELATIVE_PATH) else -1
            while (cursor.moveToNext()) {
                val path = if (dataIdx >= 0) cursor.getString(dataIdx) else null
                val size = if (sizeIdx >= 0) cursor.getLong(sizeIdx) else 0L
                if (path.isNullOrEmpty() || size <= 0) continue
                val name = if (nameIdx >= 0) cursor.getString(nameIdx) ?: "" else ""
                if (extFilter != null) {
                    val ext = name.substringAfterLast('.', "").lowercase()
                    if (ext !in extFilter) continue
                }
                // Abaikan folder sistem & aplikasi
                if (path.contains("/Android/data/") || path.contains("/Android/obb/")) continue
                // Saringan sesudah-ambil (lapis kedua): berdasarkan nama
                // tampilan + jalur relatif + DATA, supaya baris yang DATA-nya
                // kosong/basi tetap tertangkap oleh dua kolom lainnya.
                val relPath = if (relIdx >= 0) cursor.getString(relIdx) else null
                if (!showHidden && isHiddenRow(name, relPath, path)) continue
                // Saringan tombol Sembunyikan: jalur yang disembunyikan
                // pengguna sendiri (atau di dalam folder tersembunyinya)
                // tidak pernah tampil, apa pun posisi saklar titik.
                if (isPathHiddenByUser(path, userHidden)) continue
                out.add(File(path))
            }
        }
    }

    /** true bila nama berkas atau salah satu folder induknya diawali titik. */
    fun isHiddenPath(path: String): Boolean =
        path.replace('\\', '/').split('/').any { it.length > 1 && it.startsWith(".") }

    /**
     * true bila jalur ini disembunyikan pengguna LEWAT TOMBOL
     * "Sembunyikan" (himpunan jalur di Prefs.hiddenPaths). Cocok bila
     * jalurnya PERSIS sama dengan entri tersembunyi, ATAU berada DI
     * DALAM folder tersembunyi (awalan jalur + pemisah) — jadi
     * menyembunyikan folder menyembunyikan seluruh isinya. Nama berkas
     * tidak pernah diubah; ini murni catatan aplikasi. Mekanisme ini
     * BERDAMPINGAN dengan saringan titik (isHiddenPath/isHiddenRow):
     * titik panggilan yang sama memeriksa keduanya.
     */
    fun isPathHiddenByUser(path: String?, hiddenPaths: Set<String>): Boolean {
        if (path.isNullOrEmpty() || hiddenPaths.isEmpty()) return false
        val p = path.replace('\\', '/')
        return hiddenPaths.any { entry ->
            val hp = entry.replace('\\', '/').trimEnd('/')
            hp.isNotEmpty() && (p == hp || p.startsWith("$hp/"))
        }
    }

    /** Bentuk praktis: membaca himpunan jalur tersembunyi dari Prefs. */
    fun isPathHiddenByUser(context: Context, path: String?): Boolean =
        isPathHiddenByUser(path, Prefs(context).hiddenPaths)

    /**
     * Saringan titik untuk satu baris MediaStore, memakai TIGA kolom:
     * nama tampilan, jalur relatif, dan jalur DATA. DATA bisa kosong
     * (Android 10+) atau basi (berkas sudah diganti nama) — dua kolom
     * lainnya menjadi dasar saringan supaya baris titik tidak lolos
     * hanya karena DATA-nya tidak bisa dipercaya.
     */
    fun isHiddenRow(displayName: String?, relativePath: String?, dataPath: String?): Boolean {
        if (!displayName.isNullOrEmpty() && displayName.startsWith(".")) return true
        if (!relativePath.isNullOrEmpty() && isHiddenPath(relativePath)) return true
        if (!dataPath.isNullOrEmpty() && isHiddenPath(dataPath)) return true
        return false
    }

    /**
     * Klausa selection SQL untuk membuang baris titik langsung di kueri
     * MediaStore (null bila saklar menyala = tampilkan semua). Nama
     * tampilan berawalan titik selalu dibuang; folder titik dibuang
     * lewat RELATIVE_PATH (API 29+) atau, di Android lama, lewat pola
     * segmen titik pada DATA. Kolom yang NULL dibiarkan lolos klausa
     * ini — saringan sesudah-ambil (isHiddenRow) yang menentukannya.
     */
    fun hiddenExclusionSelection(showHidden: Boolean): String? {
        if (showHidden) return null
        val name = MediaStore.MediaColumns.DISPLAY_NAME
        val sb = StringBuilder("($name IS NULL OR $name NOT LIKE '.%')")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val rel = MediaStore.MediaColumns.RELATIVE_PATH
            sb.append(" AND ($rel IS NULL OR $rel NOT LIKE '.%')")
            sb.append(" AND ($rel IS NULL OR $rel NOT LIKE '%/.%')")
        } else {
            val data = MediaStore.MediaColumns.DATA
            sb.append(" AND ($data IS NULL OR $data NOT LIKE '%/.%')")
        }
        return sb.toString()
    }

    /** Folder tingkat atas yang berisi media — dikelompokkan dari database, bukan scan manual */
    fun findMediaFolders(context: Context, type: String): List<File> {
        val files = queryAllMediaFiles(context, type)
        val folderMap = LinkedHashMap<String, File>()
        for (f in files) {
            val parent = f.parentFile ?: continue
            // queryAllMediaFiles sudah menyaring jalur tersembunyi sesuai
            // saklar; pemeriksaan ini hanya pengaman dengan aturan yang sama.
            if (!Prefs(context).showHiddenFiles && isHiddenPath(parent.absolutePath)) continue
            if (isPathHiddenByUser(context, parent.absolutePath)) continue
            val key = parent.absolutePath
            if (!folderMap.containsKey(key)) folderMap[key] = parent
        }
        return folderMap.values.sortedBy { it.name.lowercase() }
    }

    /** Jumlah file media LANGSUNG di folder ini (dari database, akurat) */
    fun countMediaInDir(allFiles: List<File>, dir: File): Int {
        return allFiles.count { it.parentFile?.absolutePath == dir.absolutePath }
    }

    /** File contoh untuk thumbnail */
    fun firstMediaInDir(allFiles: List<File>, dir: File): File? {
        return allFiles.firstOrNull { it.parentFile?.absolutePath == dir.absolutePath }
    }

    /**
     * Isi folder: HANYA subfolder yang punya media LANGSUNG + file media langsung.
     * Tidak ada lagi folder asing yang ikut tampil.
     */
    fun listDirContents(allFiles: List<File>, dir: File): Pair<List<File>, List<File>> {
        val directFiles = allFiles.filter { it.parentFile?.absolutePath == dir.absolutePath }
            .sortedBy { it.name.lowercase() }
        val subDirsWithMedia = directFiles.mapNotNull { null } // placeholder, dihitung di bawah
        val subDirs = dir.listFiles()?.filter { sub ->
            // Subfolder tampil hanya bila ada berkas media langsung di
            // dalamnya yang lolos saringan saklar tersembunyi (allFiles
            // sudah disaring queryUri) — aturan yang sama, tanpa saringan
            // nama tambahan yang dulu menyembunyikan folder titik bahkan
            // saat saklar menyala.
            sub.isDirectory &&
            allFiles.any { it.parentFile?.absolutePath == sub.absolutePath }
        }?.sortedBy { it.name.lowercase() } ?: emptyList()
        return Pair(subDirs, directFiles)
    }

    fun getSdCard(context: Context): File? {
        val dirs = context.getExternalFilesDirs(null)
        if (dirs.size > 1 && dirs[1] != null) {
            var sd = dirs[1]!!.absolutePath
            val idx = sd.indexOf("/Android")
            if (idx != -1) sd = sd.substring(0, idx)
            return File(sd)
        }
        return null
    }
}