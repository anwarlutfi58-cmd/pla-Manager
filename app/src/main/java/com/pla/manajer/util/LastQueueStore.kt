package com.pla.manajer.util

import android.content.Context
import java.io.File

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
 * Bila sumbernya sudah hilang (folder terhapus / lagu sekarang tidak
 * ada lagi di daftar), [restoreQueue] mengembalikan null dan pemanggil
 * jatuh jujur ke satu lagu seperti perilaku lama.
 */
object LastQueueStore {

    private const val LIST_FILE = "last_played_queue.txt"

    /**
     * Catat konteks antrean yang baru dimulai. Dipanggil
     * MusicPlaybackService tiap daftar putar baru diterima; pekerjaan
     * beratnya (mencacah folder / menulis berkas daftar) berjalan di
     * benang latar supaya tidak menahan utas utama layanan.
     */
    fun saveQueue(context: Context, playlist: List<String>, currentIndex: Int) {
        if (playlist.isEmpty()) return
        val appCtx = context.applicationContext
        val snapshot = ArrayList(playlist)
        Thread {
            try { saveQueueBlocking(appCtx, snapshot, currentIndex) } catch (_: Exception) {}
        }.start()
    }

    private fun saveQueueBlocking(context: Context, playlist: List<String>, currentIndex: Int) {
        val prefs = Prefs(context)
        prefs.lastQueueIndex = currentIndex.coerceIn(0, playlist.size - 1)
        prefs.lastQueueTotal = playlist.size
        prefs.lastQueueFirstPath = playlist.first()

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
     * null bila sumbernya sudah hilang / lagu sekarang tidak ada lagi
     * di dalamnya. Panggil dari benang latar (mencacah folder / membaca
     * berkas daftar bisa berat untuk antrean besar).
     */
    fun restoreQueue(context: Context, currentPath: String): Pair<List<String>, Int>? {
        if (currentPath.isEmpty()) return null
        val prefs = Prefs(context)
        val queue: List<String> = when (prefs.lastQueueSourceType) {
            "folder" -> {
                val folder = prefs.lastQueueFolder
                if (folder.isEmpty() || !File(folder).isDirectory) return null
                buildFolderQueue(prefs, folder, prefs.lastQueueFirstPath, prefs.lastQueueSortMode)
            }
            "list" -> {
                val f = File(context.filesDir, LIST_FILE)
                if (!f.exists()) return null
                f.readLines().map { it.trim() }.filter { it.isNotEmpty() }
            }
            else -> return null
        }
        val index = queue.indexOf(currentPath)
        if (index < 0 || queue.isEmpty()) return null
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
     */
    private fun buildFolderQueue(
        prefs: Prefs,
        folderPath: String,
        firstPath: String,
        sortMode: Int = prefs.sortMode
    ): List<String> {
        val dir = File(folderPath)
        val userHidden = prefs.hiddenPaths
        val files = (dir.listFiles() ?: emptyArray())
            .filter { f ->
                f.isFile && f.extension.lowercase() in FileMenuHelper.audioExts &&
                    (prefs.showHiddenFiles || !MediaBrowser.isHiddenPath(f.absolutePath)) &&
                    !MediaBrowser.isPathHiddenByUser(f.absolutePath, userHidden)
            }
        val sorted = when (sortMode) {
            1 -> files.sortedByDescending { it.name.lowercase() }
            2 -> files.sortedByDescending { it.lastModified() }
            3 -> files.sortedBy { it.lastModified() }
            4 -> files.sortedByDescending { it.length() }
            5 -> files.sortedBy { it.length() }
            else -> files.sortedBy { it.name.lowercase() }
        }.map { it.absolutePath }
        val idx = sorted.indexOf(firstPath)
        return if (idx > 0) sorted.drop(idx) + sorted.take(idx) else sorted
    }
}
