package com.pla.manajer.util

import android.content.Context
import android.media.MediaScannerConnection
import android.os.Environment
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import kotlin.coroutines.resume

/**
 * Pindai ulang media untuk tombol "Segarkan".
 *
 * Selama ini aplikasi TIDAK pernah meminta pemindaian ulang: semua
 * daftar dan angka Beranda hanya membaca MediaStore apa adanya, dan
 * MediaScannerConnection.scanFile hanya dipanggil untuk berkas tunggal
 * yang dibuat/diubah aplikasi sendiri (ekspor audio, hasil TXT ke PDF,
 * ganti nama). Berkas yang baru disalin aplikasi lain atau lewat kabel
 * data baru muncul setelah pemindai sistem Android kebetulan lewat —
 * bisa lama — sehingga terasa "harus hapus data / instal ulang".
 *
 * Helper ini menelusuri pohon berkas di memori internal + kartu SD
 * (melewati Android/data dan Android/obb, yang memang tidak pernah
 * ditampilkan aplikasi), mengumpulkan berkas media/dokumen, lalu
 * menyerahkannya ke MediaScannerConnection dalam kelompok-kelompok
 * sampai pemindai selesai (atau batas waktu tercapai). Sesudah itu
 * kueri MediaStore biasa akan menemukan berkas barunya.
 */
object MediaRescanHelper {

    private val SCAN_EXTS: Set<String> =
        MediaBrowser.imageExts + MediaBrowser.audioExts +
            MediaBrowser.videoExts + MediaBrowser.docExts

    // Batas aman agar penelusuran tidak berjalan tanpa akhir di
    // penyimpanan yang sangat besar.
    private const val MAX_FILES = 20000
    private const val BATCH_SIZE = 400
    private const val SCAN_TIMEOUT_MS = 30000L

    /**
     * Jalankan pemindaian ulang. Mengembalikan jumlah berkas yang
     * diserahkan ke pemindai sistem (bukan jumlah berkas baru — itu
     * diukur pemanggil dengan membandingkan hitungan sebelum/sesudah).
     */
    suspend fun rescan(context: Context): Int {
        val appContext = context.applicationContext
        val paths = withContext(Dispatchers.IO) { collectPaths(appContext) }
        if (paths.isEmpty()) return 0
        withTimeoutOrNull(SCAN_TIMEOUT_MS) {
            for (batch in paths.chunked(BATCH_SIZE)) {
                scanBatch(appContext, batch.toTypedArray())
            }
        }
        return paths.size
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
