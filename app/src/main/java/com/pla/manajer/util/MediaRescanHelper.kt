package com.pla.manajer.util

import android.content.ContentUris
import android.content.Context
import android.media.MediaScannerConnection
import android.os.Environment
import android.provider.MediaStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import kotlin.coroutines.resume

/**
 * Pendamaian media untuk tombol "Segarkan" (diperbaiki 2026-12-06).
 *
 * CARA LAMA — dan sebab Segarkan terasa "belum berfungsi" pada uji
 * Lutfi: helper ini hanya MENYERAHKAN berkas yang ADA di disk ke
 * pemindai sistem, dalam kelompok-kelompok yang seluruhnya dibatasi
 * 30 detik. Dua kegagalan mengikuti dari rancangan itu:
 * 1. Berkas yang sudah DIHAPUS tidak pernah dibersihkan: baris
 *    MediaStore-nya tidak disentuh apa pun (yang diserahkan ke
 *    pemindai hanya jalur yang masih ada), jadi hantunya bertahan.
 * 2. Berkas BARU (mis. hasil simpan editor audio) sering tidak
 *    sempat terindeks: pustaka Lutfi berisi belasan ribu berkas
 *    media, dan antrean pindai ribuan berkas lama yang sebenarnya
 *    sudah terindeks menghabiskan batas 30 detik sebelum folder
 *    berkas baru tercapai.
 *
 * CARA BARU — damai dua arah, terarah, dan cepat:
 * 1. Kumpulkan jalur berkas media di disk (penelusuran yang sama).
 * 2. Baca peta MediaStore (koleksi Files: _ID + DATA).
 * 3. BARIS BASI: jalur terindeks yang berkasnya sudah tidak ada di
 *    disk DAN volumenya sedang terpasang → barisnya DIHAPUS dari
 *    MediaStore (penghapusan baris Files menjalar ke koleksi
 *    Gambar/Audio/Video karena tabelnya sama), dan jalurnya ikut
 *    diserahkan ke pemindai sebagai pengaman. Penjaga volume itu
 *    penting: kartu SD yang sedang tidak terpasang membuat semua
 *    berkasnya "tidak ada", dan barisnya TIDAK boleh ikut terhapus.
 * 4. BERKAS BARU: hanya berkas di disk yang BELUM terindeks yang
 *    diserahkan ke pemindai — biasanya segelintir, jadi selesai
 *    dalam hitungan detik walau pustakanya besar.
 * Sesudah rescan() kembali, kueri biasa (daftar kategori, angka
 * Beranda, pemeriksaan segar onResume) membaca keadaan yang sudah
 * didamaikan ini.
 */
object MediaRescanHelper {

    private val SCAN_EXTS: Set<String> =
        MediaBrowser.imageExts + MediaBrowser.audioExts +
            MediaBrowser.videoExts + MediaBrowser.docExts

    // Batas aman agar penelusuran tidak berjalan tanpa akhir di
    // penyimpanan yang sangat besar.
    private const val MAX_FILES = 20000
    private const val BATCH_SIZE = 400
    // Batas waktu seluruh penyerahan ke pemindai. Daftar yang
    // diserahkan sekarang hanya berkas baru + jalur basi (biasanya
    // sedikit), jadi batas ini hanya pengaman terakhir.
    private const val SCAN_TIMEOUT_MS = 120000L

    /**
     * Jalankan pendamaian. Mengembalikan jumlah jalur yang diserahkan
     * ke pemindai sistem (berkas baru + jalur basi) — jumlah berkas
     * barunya sendiri diukur pemanggil dengan membandingkan hitungan
     * sebelum/sesudah, seperti sebelumnya.
     */
    suspend fun rescan(context: Context): Int {
        val appContext = context.applicationContext
        val toScan = withContext(Dispatchers.IO) { reconcile(appContext) }
        if (toScan.isEmpty()) return 0
        withTimeoutOrNull(SCAN_TIMEOUT_MS) {
            for (batch in toScan.chunked(BATCH_SIZE)) {
                scanBatch(appContext, batch.toTypedArray())
            }
        }
        return toScan.size
    }

    /**
     * Inti pendamaian (benang IO): kembalikan daftar jalur yang perlu
     * diserahkan ke pemindai (berkas baru + jalur basi), sambil
     * menghapus baris MediaStore yang basi dari sisi aplikasi.
     */
    private fun reconcile(context: Context): List<String> {
        val diskPaths = collectPaths(context)
        val diskSet = diskPaths.toHashSet()

        // Peta MediaStore sekarang: jalur -> _ID (koleksi Files
        // memuat semua baris media + dokumen).
        val indexed = HashMap<String, Long>()
        try {
            val filesUri = MediaStore.Files.getContentUri("external")
            context.contentResolver.query(
                filesUri,
                arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DATA),
                null, null, null
            )?.use { cursor ->
                val idIdx = cursor.getColumnIndex(MediaStore.MediaColumns._ID)
                val dataIdx = cursor.getColumnIndex(MediaStore.MediaColumns.DATA)
                while (cursor.moveToNext()) {
                    val path = if (dataIdx >= 0) cursor.getString(dataIdx) else null
                    if (!path.isNullOrEmpty() && idIdx >= 0) {
                        indexed[path] = cursor.getLong(idIdx)
                    }
                }
            }
        } catch (_: Exception) { /* peta kosong: semua berkas disk dianggap baru */ }

        val toScan = ArrayList<String>()

        // --- arah 1: baris basi (berkas sudah tidak ada) ---
        if (indexed.isNotEmpty()) {
            val filesUri = MediaStore.Files.getContentUri("external")
            for ((path, id) in indexed) {
                if (path in diskSet) continue
                val f = File(path)
                if (f.exists()) continue
                // Berkas di bawah Android/data|obb tidak pernah
                // ditampilkan aplikasi dan tidak dikumpulkan dalam
                // penelusuran disk; jangan sentuh barisnya.
                if (path.contains("/Android/data/") || path.contains("/Android/obb/")) continue
                // Hanya bersihkan bila volume tempat berkas itu
                // berada sedang terpasang — kartu SD yang tercabut
                // tidak boleh membuat baris-barisnya terhapus.
                if (!isVolumeMounted(path)) continue
                try {
                    context.contentResolver.delete(
                        ContentUris.withAppendedId(filesUri, id), null, null
                    )
                } catch (_: Exception) { /* pemindai di bawah jadi pengaman */ }
                // Serahkan juga jalurnya ke pemindai: memindai jalur
                // yang sudah tidak ada membuat pemindai sistem
                // membersihkan baris sisanya sendiri.
                toScan.add(path)
            }
        }

        // --- arah 2: berkas baru (di disk, belum terindeks) ---
        for (path in diskPaths) {
            if (path !in indexed) toScan.add(path)
        }
        return toScan
    }

    /**
     * Volume tempat sebuah jalur berada sedang terpasang?
     * Akar volumenya: "/storage/emulated/0" untuk memori internal,
     * "/storage/<id>" untuk kartu SD. Jalur di luar /storage tidak
     * didamaikan (dikembalikan false agar barisnya tidak disentuh).
     */
    private fun isVolumeMounted(path: String): Boolean {
        if (!path.startsWith("/storage/")) return false
        val rest = path.removePrefix("/storage/")
        val first = rest.substringBefore('/')
        val root = if (first == "emulated") {
            val second = rest.removePrefix("emulated/").substringBefore('/')
            "/storage/emulated/$second"
        } else {
            "/storage/$first"
        }
        return try { File(root).isDirectory } catch (_: Exception) { false }
    }

    /** Satu kelompok scanFile; selesai bila semua callback kelompok ini kembali. */
    private suspend fun scanBatch(context: Context, batch: Array<String>) {
        suspendCancellableCoroutine<Unit> { cont ->
            val remaining = java.util.concurrent.atomic.AtomicInteger(batch.size)
            try {
                MediaScannerConnection.scanFile(context, batch, null) { _, _ ->
                    if (remaining.decrementAndGet() <= 0 && cont.isActive) cont.resume(Unit)
                }
            } catch (_: Exception) {
                if (cont.isActive) cont.resume(Unit)
            }
        }
    }

    /** Akar volume: memori internal + kartu SD (bila ada). */
    private fun volumeRoots(context: Context): List<File> {
        val roots = mutableListOf<File>()
        try { roots.add(Environment.getExternalStorageDirectory()) } catch (_: Exception) {}
        try { MediaBrowser.getSdCard(context)?.let { roots.add(it) } } catch (_: Exception) {}
        return roots.distinctBy { it.absolutePath }
    }

    /**
     * Telusuri rekursif dari tiap akar volume. Melewati subtree
     * Android/data dan Android/obb (isinya tidak pernah ditampilkan
     * aplikasi — lihat MediaBrowser/MediaScannerHelper). Folder titik
     * TIDAK dilewati: pemindai sistem yang memutuskan pengindeksannya,
     * saringan titik aplikasi bekerja sesudah itu di tingkat kueri.
     */
    private fun collectPaths(context: Context): List<String> {
        val out = mutableListOf<String>()
        val stack = ArrayDeque<File>()
        volumeRoots(context).forEach { stack.addLast(it) }
        while (stack.isNotEmpty() && out.size < MAX_FILES) {
            val dir = stack.removeLast()
            val children = try { dir.listFiles() } catch (_: Exception) { null } ?: continue
            for (child in children) {
                if (out.size >= MAX_FILES) break
                if (child.isDirectory) {
                    val p = child.absolutePath
                    if (p.endsWith("/Android/data") || p.endsWith("/Android/obb")) continue
                    stack.addLast(child)
                } else if (child.isFile) {
                    val ext = child.extension.lowercase()
                    if (ext in SCAN_EXTS) out.add(child.absolutePath)
                }
            }
        }
        return out
    }
}
