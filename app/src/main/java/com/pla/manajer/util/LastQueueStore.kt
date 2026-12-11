package com.pla.manajer.util

import android.content.Context
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

/**
 * Simpanan KONTEKS ANTREAN lagu terakhir (keluhan Lutfi 2026-12-11).
 *
 * Dulu simpanan terakhir diputar hanya satu lagu (jalur + judul +
 * posisi di [Prefs]), jadi melanjutkan dari bilah mini Beranda
 * antreannya tinggal satu lagu: tidak ada lagu berikutnya dan
 * jumlahnya tidak seperti folder aslinya (folder 64 lagu terbaca 1).
 * Sekarang antrean UTUH bisa dipulihkan:
 *
 * - Bila seluruh antrean berasal dari SATU folder dan isinya persis
 *   daftar audio folder itu (urutan kanonis [Prefs.sortMode], diputar/
 *   dirotasi mulai dari lagu pertama antrean seperti cara pemutar
 *   membangunnya), yang disimpan hanya SUMBERNYA: jalur folder, mode
 *   urutan, lagu pertama antrean (jangkar rotasi), kedudukan lagu
 *   sekarang, dan jumlahnya. Memulihkan = membangun ulang daftar dari
 *   folder itu — tahan antrean besar dan selalu mengikuti isi folder.
 * - Bila sumbernya tidak bisa dibangun ulang begitu (kategori Audio
 *   keseluruhan dari banyak folder, hasil pencarian, berkas kiriman
 *   aplikasi lain, campuran), daftar eksplisitnya disimpan di berkas
 *   pribadi aplikasi (satu jalur per baris) — bukan di Prefs, supaya
 *   antrean ribuan lagu tidak membebani SharedPreferences.
 *
 * JALAN PULIH CATATAN LAMA (tindak lanjut 2026-12-11): catatan dari
 * build lama hanya berisi satu lagu TANPA konteks sama sekali, dan
 * melanjutkan catatan itu dari bilah mini dulu menulis ulang konteks
 * berisi satu lagu — jadi jumlahnya membeku di 1 selamanya walau
 * foldernya berisi 900+ lagu, dan pengguna seolah wajib memutar ulang
 * manual dari folder/kategori. Sekarang [restoreQueue] tidak pernah
 * menyerah pada catatan satu lagu: bila konteks tersimpan kosong,
 * berisi satu lagu, atau lagu sekarang tidak ada lagi di dalamnya,
 * antrean dibangun dari FOLDER lagu itu sendiri (urutan kanonis,
 * kedudukan pada lagu itu) dan konteksnya langsung tercatat penuh
 * untuk berikutnya. Bilah mini Beranda juga memanggil pemulihan ini
 * untuk menyembuhkan angka "Lagu X dari N" yang masih 1, tanpa
 * pengguna harus menekan apa pun.
 */
object LastQueueStore {

    private const val LIST_FILE = "last_played_queue.txt"

    /** Penjaga urutan penulisan konteks: penulisan latar yang lebih
     * lama tidak boleh menimpa konteks antrean yang lebih baru. */
    private val saveGeneration = AtomicInteger(0)
    private val lock = Any()

    /**
     * Catat konteks antrean yang baru dimulai. Dipanggil
     * MusicPlaybackService tiap daftar putar baru diterima — semua
     * titik masuk pemutaran (kategori, penjelajah, pencarian, pemutar
     * penuh, kiriman aplikasi lain, bilah mini) melewati layanan ini,
     * jadi pencatatannya terpicu dari mana pun memutarnya.
     *
     * Kedudukan + jumlah + lagu pertama ditulis SEKETIKA di benang
     * pemanggil (murah, hanya Prefs) supaya angka bilah mini tidak
     * pernah tertinggal dan tidak bisa ditimpa balik oleh pekerjaan
     * latar; penentuan sumbernya (mencacah folder / menulis berkas
     * daftar) berjalan di benang latar.
     */
    fun saveQueue(context: Context, playlist: List<String>, currentIndex: Int) {
        if (playlist.isEmpty()) return
        val appCtx = context.applicationContext
        val snapshot = ArrayList(playlist)
        val generation = saveGeneration.incrementAndGet()
        try {
            val prefs = Prefs(appCtx)
            prefs.lastQueueIndex = currentIndex.coerceIn(0, snapshot.size - 1)
            prefs.lastQueueTotal = snapshot.size
            prefs.lastQueueFirstPath = snapshot.first()
        } catch (_: Exception) {}
        Thread {
            try { saveSourceBlocking(appCtx, snapshot, generation) } catch (_: Exception) {}
        }.start()
    }

    private fun saveSourceBlocking(context: Context, playlist: List<String>, generation: Int) {
        synchronized(lock) {
            // Antrean yang lebih baru sudah dicatat: konteks lama ini
            // tidak boleh menimpanya.
            if (generation != saveGeneration.get()) return
            val prefs = Prefs(context)
            val folder = singleParentFolder(playlist)
            if (folder != null) {
                val rebuilt = buildFolderQueue(prefs, folder, playlist.first())
                if (rebuilt == playlist) {
                    prefs.lastQueueSourceType = "folder"
                    prefs.lastQueueFolder = folder
                    prefs.lastQueueSortMode = prefs.sortMode
                    return
                }
            }
            // Sumber tidak bisa dibangun ulang dari satu folder: simpan
            // daftar eksplisitnya di berkas pribadi.
            File(context.filesDir, LIST_FILE).writeText(playlist.joinToString("\n"))
            prefs.lastQueueSourceType = "list"
            prefs.lastQueueFolder = ""
        }
    }

    /** Perbarui kedudukan lagu sekarang (tiap lagu mulai diputar). */
    fun saveIndex(context: Context, index: Int, total: Int) {
        try {
            val prefs = Prefs(context)
            prefs.lastQueueIndex = index
            if (total > 0) prefs.lastQueueTotal = total
        } catch (_: Exception) {}
    }

    /**
     * Bangun ulang antrean terakhir untuk lagu [currentPath].
     * Mengembalikan (daftar antrean utuh, indeks lagu sekarang) atau
     * null bila berkasnya sendiri sudah hilang. Panggil dari benang
     * latar (mencacah folder / membaca berkas daftar bisa berat untuk
     * antrean besar).
     *
     * Urutan usaha: konteks tersimpan (folder/daftar eksplisit) bila
     * isinya lebih dari satu lagu dan memuat lagu sekarang; selain itu
     * JALAN PULIH dari folder lagu itu sendiri — inilah yang
     * menyembuhkan catatan lama satu lagu tanpa pengguna memutar
     * ulang manual. Pemulihan dari folder sekaligus mencatat konteks
     * penuhnya, jadi berikutnya antrean dipulihkan dari konteks itu.
     */
    fun restoreQueue(context: Context, currentPath: String): Pair<List<String>, Int>? {
        if (currentPath.isEmpty() || !File(currentPath).exists()) return null
        val prefs = Prefs(context)
        val stored: List<String>? = try {
            when (prefs.lastQueueSourceType) {
                "folder" -> {
                    val folder = prefs.lastQueueFolder
                    if (folder.isEmpty() || !File(folder).isDirectory) null
                    else buildFolderQueue(prefs, folder, prefs.lastQueueFirstPath, prefs.lastQueueSortMode)
                }
                "list" -> {
                    val f = File(context.filesDir, LIST_FILE)
                    if (!f.exists()) null
                    else f.readLines().map { it.trim() }.filter { it.isNotEmpty() }
                }
                else -> null
            }
        } catch (_: Exception) { null }
        if (stored != null && stored.size > 1) {
            val index = stored.indexOf(currentPath)
            if (index >= 0) return stored to index
        }
        // Jalan pulih: bangun antrean dari folder lagu itu sendiri,
        // urutan kanonis TANPA rotasi — kedudukannya adalah kedudukan
        // lagu itu di foldernya ("Lagu X dari 900+").
        val recovered = recoverFromFolder(context, prefs, currentPath)
        if (recovered != null) return recovered
        // Foldernya memang hanya berisi lagu itu (atau tidak terbaca):
        // satu lagu adalah jawaban jujurnya.
        if (stored != null && stored.isNotEmpty()) {
            val index = stored.indexOf(currentPath)
            if (index >= 0) return stored to index
        }
        return listOf(currentPath) to 0
    }

    /**
     * Sembuhkan konteks dari folder lagu sekarang dan catat penuh.
     * Mengembalikan antrean folder + kedudukan lagu itu, atau null
     * bila foldernya tidak berisi lebih dari satu lagu / tidak terbaca.
     */
    private fun recoverFromFolder(
        context: Context,
        prefs: Prefs,
        currentPath: String
    ): Pair<List<String>, Int>? {
        val folder = File(currentPath).parent ?: return null
        if (!File(folder).isDirectory) return null
        val queue = buildFolderQueue(
            prefs, folder, firstPath = "", sortMode = prefs.sortMode,
            includePath = currentPath
        )
        if (queue.size <= 1) return null
        val index = queue.indexOf(currentPath)
        if (index < 0) return null
        // Catat konteks penuhnya sekarang juga: sumber folder dengan
        // jangkar lagu pertama urutan kanonis, kedudukan, dan jumlah —
        // pemulihan berikutnya (dan angka bilah mini) memakai ini.
        synchronized(lock) {
            saveGeneration.incrementAndGet()
            prefs.lastQueueSourceType = "folder"
            prefs.lastQueueFolder = folder
            prefs.lastQueueSortMode = prefs.sortMode
            prefs.lastQueueFirstPath = queue.first()
            prefs.lastQueueIndex = index
            prefs.lastQueueTotal = queue.size
        }
        return queue to index
    }

    /** Folder induk bersama bila SELURUH antrean dari satu folder. */
    private fun singleParentFolder(playlist: List<String>): String? {
        val parent = File(playlist.first()).parent ?: return null
        return if (playlist.all { File(it).parent == parent }) parent else null
    }

    /**
     * Daftar audio satu folder dengan urutan kanonis yang sama seperti
     * halaman berkas/kategori membangunnya (saringan berkas tersembunyi
     * yang sama + arti [Prefs.sortMode] yang sama), lalu dirotasi
     * sehingga [firstPath] menjadi lagu pertama antrean — persis cara
     * MiniPlayerHelper/AudioPlayerActivity menyusun antrean.
     * [firstPath] kosong = tanpa rotasi (urutan kanonis murni, untuk
     * jalan pulih catatan lama). [includePath] selalu ikut walau
     * tersaring berkas tersembunyi — lagu yang sedang tercatat sebagai
     * terakhir diputar tidak boleh hilang dari antreannya sendiri.
     */
    private fun buildFolderQueue(
        prefs: Prefs,
        folderPath: String,
        firstPath: String,
        sortMode: Int = prefs.sortMode,
        includePath: String = ""
    ): List<String> {
        val dir = File(folderPath)
        val userHidden = prefs.hiddenPaths
        val files = (dir.listFiles() ?: emptyArray())
            .filter { f ->
                f.isFile && f.extension.lowercase() in FileMenuHelper.audioExts &&
                    (f.absolutePath == includePath ||
                        ((prefs.showHiddenFiles || !MediaBrowser.isHiddenPath(f.absolutePath)) &&
                            !MediaBrowser.isPathHiddenByUser(f.absolutePath, userHidden)))
            }
        val sorted = when (sortMode) {
            1 -> files.sortedByDescending { it.name.lowercase() }
            2 -> files.sortedByDescending { it.lastModified() }
            3 -> files.sortedBy { it.lastModified() }
            4 -> files.sortedByDescending { it.length() }
            5 -> files.sortedBy { it.length() }
            else -> files.sortedBy { it.name.lowercase() }
        }.map { it.absolutePath }
        val idx = if (firstPath.isEmpty()) -1 else sorted.indexOf(firstPath)
        return if (idx > 0) sorted.drop(idx) + sorted.take(idx) else sorted
    }
}
