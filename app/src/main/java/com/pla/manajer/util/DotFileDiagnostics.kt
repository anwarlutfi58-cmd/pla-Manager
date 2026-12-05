package com.pla.manajer.util

import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import java.text.SimpleDateFormat
import java.util.ArrayDeque
import java.util.Date
import java.util.Locale

/**
 * Diagnostik "Periksa Berkas Titik" — HANYA MEMBACA, tidak mengubah
 * perilaku saringan, hitungan, atau saklar apa pun.
 *
 * Latar belakang: saklar "Sembunyikan berkas dan folder berawalan
 * titik" secara kode tersambung benar (Prefs.hideDotFiles adalah
 * kebalikan terhitung dari showHiddenFiles, dan semua saringan
 * membaca showHiddenFiles), tetapi di HP pengguna berkas titik tetap
 * tampil/terhitung. Pemeriksaan ini mengumpulkan BUKTI dari HP itu
 * sendiri: nilai saklar, lalu rantai angka per tahap untuk kategori
 * Audio (contoh utama) plus ringkasan Gambar/Video — jumlah baris
 * MediaStore mentah, jumlah baris titik per kolom (nama tampilan /
 * jalur relatif / DATA), jumlah sesudah selection kueri, jumlah
 * sesudah saringan sesudah-ambil, dan angka akhir yang dipakai
 * Beranda — ditambah contoh baris titik yang nyata dan pemindaian
 * disk langsung di folder Musik sebagai pembanding.
 *
 * Harus dipanggil dari benang latar (melakukan kueri penuh + uji
 * keberadaan berkas per baris, sama seperti statistik Beranda).
 */
object DotFileDiagnostics {

    private data class Example(
        val name: String?,
        val relPath: String?,
        val data: String?,
        val exists: Boolean
    )

    private data class Chain(
        val raw: Int,
        val nameDot: Int,
        val relDot: Int?,
        val dataDot: Int,
        val afterSelection: Int,
        val dropAppPath: Int,
        val dropMissing: Int,
        val dropHidden: Int,
        val afterAll: Int,
        val examples: List<Example>
    )

    private data class DiskScan(
        val label: String,
        val rootPath: String,
        val found: Boolean,
        val dotFolders: Int,
        val dotFiles: Int,
        val filesInDotFolders: Int,
        val visited: Int,
        val error: String?
    )

    fun run(context: Context): String {
        val prefs = Prefs(context)
        val showHidden = prefs.showHiddenFiles
        val hideDot = prefs.hideDotFiles
        val hasRelPath = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q

        val sb = StringBuilder()
        sb.appendLine("HASIL PEMERIKSAAN BERKAS TITIK")
        val waktu = SimpleDateFormat("dd-MM-yyyy HH:mm:ss", Locale.US).format(Date())
        sb.appendLine("Waktu pemeriksaan: $waktu")
        sb.appendLine()

        // ===== Nilai saklar sebagaimana dibaca saringan =====
        sb.appendLine("=== NILAI SAKLAR ===")
        sb.appendLine("Nilai mentah showHiddenFiles (yang dibaca saringan): $showHidden")
        sb.appendLine(
            if (showHidden) "Arti nilai mentah: saringan titik TIDAK bekerja — semua berkas ditampilkan."
            else "Arti nilai mentah: saringan titik BEKERJA — berkas titik disembunyikan."
        )
        sb.appendLine("Nilai hideDotFiles (yang ditampilkan saklar Sembunyikan): $hideDot")
        sb.appendLine(
            if (hideDot) "Arti nilai saklar: saklar Sembunyikan NYALA."
            else "Arti nilai saklar: saklar Sembunyikan MATI."
        )
        sb.appendLine("Kedua nilai searah: ${if (hideDot == !showHidden) "Ya" else "TIDAK — INI MASALAHNYA"} (hideDotFiles harus selalu kebalikan showHiddenFiles).")
        if (showHidden) {
            sb.appendLine("Catatan: saklar sedang di posisi TAMPILKAN SEMUA, jadi pada pemeriksaan ini saringan titik memang tidak membuang baris apa pun. Untuk menguji penyembunyian, nyalakan saklar Sembunyikan dulu lalu periksa lagi.")
        }
        sb.appendLine()

        // Angka akhir resmi yang dipakai Beranda (satu panggilan untuk
        // semua kategori, persis fungsi yang dipakai Beranda).
        val beranda = MediaScannerHelper.getAllCategoryStats(context)

        // ===== Audio: rantai lengkap + contoh =====
        val audio = chain(context, MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, showHidden, hasRelPath, collectExamples = true)
        appendChain(sb, "AUDIO", audio, beranda["AUDIO"]?.count, hasRelPath, withExamples = true)

        // ===== Gambar & Video: ringkasan rantai yang sama =====
        val image = chain(context, MediaStore.Images.Media.EXTERNAL_CONTENT_URI, showHidden, hasRelPath, collectExamples = false)
        appendChain(sb, "GAMBAR", image, beranda["IMAGE"]?.count, hasRelPath, withExamples = false)

        val video = chain(context, MediaStore.Video.Media.EXTERNAL_CONTENT_URI, showHidden, hasRelPath, collectExamples = false)
        appendChain(sb, "VIDEO", video, beranda["VIDEO"]?.count, hasRelPath, withExamples = false)

        // ===== Pemindaian disk langsung: folder Musik =====
        sb.appendLine("=== PEMINDAIAN DISK LANGSUNG — FOLDER MUSIK ===")
        val musicInternal = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC)
        appendDisk(sb, scanMusic(musicInternal, "Memori telepon"))
        val sdRoot = try { MediaBrowser.getSdCard(context) } catch (_: Exception) { null }
        if (sdRoot == null) {
            sb.appendLine("Kartu SD: tidak ada kartu SD yang terbaca.")
        } else {
            appendDisk(sb, scanMusic(File(sdRoot, "Music"), "Kartu SD"))
        }
        sb.appendLine()
        sb.appendLine("Selesai. Salin seluruh teks ini dan kirimkan ke Mawar untuk dibaca hasilnya.")
        return sb.toString()
    }

    private fun appendChain(
        sb: StringBuilder, label: String, c: Chain, berandaCount: Int?,
        hasRelPath: Boolean, withExamples: Boolean
    ) {
        sb.appendLine("=== KATEGORI $label (daftar sistem MediaStore) ===")
        sb.appendLine("Jumlah baris TANPA saringan apa pun: ${c.raw}")
        sb.appendLine("Baris yang nama tampilannya diawali titik: ${c.nameDot}")
        if (hasRelPath) {
            sb.appendLine("Baris yang jalur foldernya (jalur relatif) memuat folder titik: ${c.relDot}")
        } else {
            sb.appendLine("Baris yang jalur foldernya (jalur relatif) memuat folder titik: tidak tersedia di versi Android ini")
        }
        sb.appendLine("Baris yang alamat lengkapnya (DATA) memuat folder titik: ${c.dataDot}")
        sb.appendLine("Jumlah sesudah saringan di tingkat kueri: ${c.afterSelection}")
        sb.appendLine("Terbuang sesudah ambil karena folder aplikasi (Android/data atau Android/obb): ${c.dropAppPath}")
        sb.appendLine("Terbuang sesudah ambil karena berkasnya sudah tidak ada di alamat DATA: ${c.dropMissing}")
        sb.appendLine("Terbuang sesudah ambil karena baris titik: ${c.dropHidden}")
        sb.appendLine("Jumlah akhir sesudah semua saringan kode: ${c.afterAll}")
        sb.appendLine("Angka yang dipakai Beranda untuk $label: ${berandaCount ?: "tidak terbaca"}")
        sb.appendLine()
        if (withExamples) {
            sb.appendLine("=== CONTOH BARIS TITIK DI $label (paling banyak 5) ===")
            if (c.examples.isEmpty()) {
                sb.appendLine("Tidak ada baris titik yang ditemukan di kategori $label.")
            } else {
                c.examples.forEachIndexed { i, ex ->
                    sb.appendLine("Contoh ${i + 1}")
                    sb.appendLine("Nama tampilan: ${ex.name ?: "(kosong)"}")
                    sb.appendLine("Jalur relatif: ${ex.relPath ?: "(tidak tersedia)"}")
                    sb.appendLine("Alamat DATA: ${ex.data ?: "(kosong)"}")
                    sb.appendLine("Berkas masih ada di alamat DATA: ${if (ex.exists) "Ya" else "Tidak"}")
                }
            }
            sb.appendLine()
        }
    }

    /**
     * Meniru rantai collectionStats tahap demi tahap pada satu koleksi,
     * TANPA mengubahnya: kueri mentah → selection yang sama persis →
     * saringan sesudah-ambil yang sama (folder aplikasi → berkas tidak
     * ada → baris titik), sambil menghitung tiap tahap.
     */
    private fun chain(
        context: Context, uri: Uri, showHidden: Boolean,
        hasRelPath: Boolean, collectExamples: Boolean
    ): Chain {
        val projection = mutableListOf(
            MediaStore.MediaColumns.DATA,
            MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.SIZE
        )
        if (hasRelPath) projection.add(MediaStore.MediaColumns.RELATIVE_PATH)
        val proj = projection.toTypedArray()

        var raw = 0
        var nameDot = 0
        var relDot = 0
        var dataDot = 0
        val examples = mutableListOf<Example>()

        // Tahap mentah: tanpa selection apa pun.
        try {
            context.contentResolver.query(uri, proj, null, null, null)?.use { cursor ->
                val dataIdx = cursor.getColumnIndex(MediaStore.MediaColumns.DATA)
                val nameIdx = cursor.getColumnIndex(MediaStore.MediaColumns.DISPLAY_NAME)
                val relIdx = if (hasRelPath) cursor.getColumnIndex(MediaStore.MediaColumns.RELATIVE_PATH) else -1
                while (cursor.moveToNext()) {
                    raw++
                    val name = if (nameIdx >= 0) cursor.getString(nameIdx) else null
                    val rel = if (relIdx >= 0) cursor.getString(relIdx) else null
                    val data = if (dataIdx >= 0) cursor.getString(dataIdx) else null
                    if (!name.isNullOrEmpty() && name.startsWith(".")) nameDot++
                    if (!rel.isNullOrEmpty() && MediaBrowser.isHiddenPath(rel)) relDot++
                    if (!data.isNullOrEmpty() && MediaBrowser.isHiddenPath(data)) dataDot++
                    if (collectExamples && examples.size < 5 &&
                        MediaBrowser.isHiddenRow(name, rel, data)
                    ) {
                        examples.add(
                            Example(
                                name, rel, data,
                                !data.isNullOrEmpty() && File(data).exists()
                            )
                        )
                    }
                }
            }
        } catch (_: Exception) { /* angka tetap dilaporkan apa adanya */ }

        // Tahap kueri: selection yang sama persis dengan collectionStats.
        val exclusion = MediaBrowser.hiddenExclusionSelection(showHidden)
        val selection = if (exclusion != null)
            "${MediaStore.MediaColumns.SIZE} > 0 AND ($exclusion)"
        else "${MediaStore.MediaColumns.SIZE} > 0"

        var afterSelection = 0
        var dropAppPath = 0
        var dropMissing = 0
        var dropHidden = 0
        var afterAll = 0
        try {
            context.contentResolver.query(uri, proj, selection, null, null)?.use { cursor ->
                val dataIdx = cursor.getColumnIndex(MediaStore.MediaColumns.DATA)
                val nameIdx = cursor.getColumnIndex(MediaStore.MediaColumns.DISPLAY_NAME)
                val relIdx = if (hasRelPath) cursor.getColumnIndex(MediaStore.MediaColumns.RELATIVE_PATH) else -1
                while (cursor.moveToNext()) {
                    afterSelection++
                    val data = if (dataIdx >= 0) cursor.getString(dataIdx) ?: "" else ""
                    // Urutan saringan sesudah-ambil sama dengan
                    // collectionStats: folder aplikasi → berkas tidak
                    // ada → baris titik.
                    if (data.contains("/Android/data/") || data.contains("/Android/obb/")) {
                        dropAppPath++; continue
                    }
                    if (data.isEmpty() || !File(data).exists()) {
                        dropMissing++; continue
                    }
                    val name = if (nameIdx >= 0) cursor.getString(nameIdx) else null
                    val rel = if (relIdx >= 0) cursor.getString(relIdx) else null
                    if (!showHidden && MediaBrowser.isHiddenRow(name, rel, data)) {
                        dropHidden++; continue
                    }
                    afterAll++
                }
            }
        } catch (_: Exception) { /* angka tetap dilaporkan apa adanya */ }

        return Chain(
            raw, nameDot, if (hasRelPath) relDot else null, dataDot,
            afterSelection, dropAppPath, dropMissing, dropHidden, afterAll,
            examples
        )
    }

    /**
     * Pemindaian disk langsung di folder Musik (rekursif dangkal,
     * dibatasi jumlah entri dan kedalaman agar cepat): menghitung
     * folder titik, berkas titik, dan berkas biasa yang tinggal di
     * dalam folder titik — bukti apakah berkas titiknya benar-benar
     * ada di disk.
     */
    private fun scanMusic(root: File, label: String): DiskScan {
        if (!root.exists() || !root.isDirectory) {
            return DiskScan(label, root.absolutePath, false, 0, 0, 0, 0, null)
        }
        var dotFolders = 0
        var dotFiles = 0
        var filesInDot = 0
        var visited = 0
        try {
            // Antrian berisi (berkas/folder, kedalaman, di-dalam-folder-titik)
            val queue = ArrayDeque<Triple<File, Int, Boolean>>()
            queue.add(Triple(root, 0, false))
            while (queue.isNotEmpty() && visited < 4000) {
                val (item, depth, insideDot) = queue.removeFirst()
                val children = item.listFiles() ?: continue
                for (child in children) {
                    if (visited >= 4000) break
                    visited++
                    val isDotName = child.name.length > 1 && child.name.startsWith(".")
                    if (child.isDirectory) {
                        if (isDotName) dotFolders++
                        if (depth < 3) queue.add(Triple(child, depth + 1, insideDot || isDotName))
                    } else {
                        if (isDotName) dotFiles++
                        else if (insideDot) filesInDot++
                    }
                }
            }
        } catch (e: Exception) {
            return DiskScan(label, root.absolutePath, true, dotFolders, dotFiles, filesInDot, visited, e.message)
        }
        return DiskScan(label, root.absolutePath, true, dotFolders, dotFiles, filesInDot, visited, null)
    }

    private fun appendDisk(sb: StringBuilder, d: DiskScan) {
        sb.appendLine("${d.label} (${d.rootPath}):")
        if (!d.found) {
            sb.appendLine("Folder Musik tidak ditemukan di tempat ini.")
            return
        }
        sb.appendLine("Folder berawalan titik: ${d.dotFolders}")
        sb.appendLine("Berkas berawalan titik: ${d.dotFiles}")
        sb.appendLine("Berkas biasa di dalam folder titik: ${d.filesInDotFolders}")
        sb.appendLine("Jumlah entri yang diperiksa: ${d.visited}")
        if (d.error != null) sb.appendLine("Catatan: pemindaian berhenti karena ${d.error}")
    }
}
