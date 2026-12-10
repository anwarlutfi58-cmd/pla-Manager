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
 *
 * PUTARAN 2026-12-10 — Segarkan dilaporkan MASIH tidak memperbarui
 * daftar (uji Lutfi: edit satu lagu di editor, jumlah lagu tetap 7).
 * Penyelidikan + simulasi logika ini di komputer membuktikan dua
 * putus lagi pada cara di atas:
 * 1. Perjalanan disk TIDAK sejajar alam berkas pemindai sistem:
 *    folder titik dan folder .nomedia tetap dimasuki, jadi ribuan
 *    berkas yang TIDAK AKAN PERNAH terindeks (mis. isi
 *    DCIM/.thumbnails) memenuhi batas 20.000 berkas dan menyumbat
 *    daftar serahan pada SETIAP Segarkan; folder hasil editor
 *    (PlaProjects — folder root penyimpanan, BUKAN Android/data)
 *    bisa tidak tercapai sama sekali sebelum batas habis, karena
 *    urutan listFiles memang arbitrer antar HP. Pada simulasi
 *    (24.392 berkas tiruan), berkas hasil editor hanya sampai ke
 *    pemindai pada 6 dari 8 jalan, dan selalu bercampur 3.500–3.800
 *    serahan sampah folder titik. Perjalanan sekarang melewati
 *    folder yang sama seperti pemindai (titik + .nomedia),
 *    mendahulukan PlaProjects, dan batas berkasnya dinaikkan jauh.
 * 2. Satu batas waktu global 120 detik membungkus SEMUA kelompok
 *    serahan: kelompok yang memuat berkas hasil editor bisa tidak
 *    pernah mendapat giliran, lalu rescan() pulang seolah selesai.
 *    Sekarang tiap kelompok punya batas waktunya sendiri.
 * Ditambah sabuk pengaman di sisi editor: berkas hasil simpan kini
 * dipindai sendiri oleh editor segera sesudah disimpan
 * (AudioSystemHelper.registerToMediaStore memakai scanFile).
 */
object MediaRescanHelper {

    private val SCAN_EXTS: Set<String> =
        MediaBrowser.imageExts + MediaBrowser.audioExts +
            MediaBrowser.videoExts + MediaBrowser.docExts

    // Batas aman agar penelusuran tidak berjalan tanpa akhir di
    // penyimpanan yang sangat besar. Dulu 20.000 — terlalu rendah:
    // pustaka Lutfi saja berisi belasan ribu berkas media, jadi
    // perjalanan bisa berhenti sebelum folder penting tercapai.
    private const val MAX_FILES = 200000
    private const val BATCH_SIZE = 400
    // Batas waktu PER KELOMPOK penyerahan ke pemindai (bukan lagi
    // satu batas global — lihat catatan 2026-12-10 di kepala berkas).
    private const val BATCH_TIMEOUT_MS = 30000L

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
        // Tiap kelompok punya batas waktunya sendiri; satu kelompok
        // yang buntu tidak menghentikan kelompok berikutnya (dulu
        // satu batas global 120 detik membungkus semuanya, jadi
        // kelompok di belakang bisa tidak pernah diserahkan dan
        // rescan() pulang seolah selesai).
        for (batch in toScan.chunked(BATCH_SIZE)) {
            withTimeoutOrNull(BATCH_TIMEOUT_MS) {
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
     * Kumpulkan jalur berkas media di disk.
     *
     * Urutan disengaja: (1) folder hasil aplikasi sendiri —
     * PlaProjects di akar tiap volume, tempat editor audio/video/
     * foto dan TXT ke PDF menyimpan hasil — didahulukan, karena
     * berkas-berkas itulah yang paling sering dicari tombol
     * Segarkan dan tidak boleh kalah antre dari folder lain;
     * (2) baru seluruh volume ditelusuri. Jalur dikumpulkan tanpa
     * duplikat (himpunan [seen] di walkInto).
     */
    private fun collectPaths(context: Context): List<String> {
        val out = mutableListOf<String>()
        val seen = HashSet<String>()
        val roots = volumeRoots(context)
        for (root in roots) {
            val own = File(root, "PlaProjects")
            if (own.isDirectory) walkInto(own, out, seen)
        }
        for (root in roots) {
            walkInto(root, out, seen)
        }
        return out
    }

    /** Satu perjalanan DFS bertumpuk dari [start], mengisi [out]. */
    private fun walkInto(start: File, out: MutableList<String>, seen: HashSet<String>) {
        val stack = ArrayDeque<File>()
        stack.addLast(start)
        while (stack.isNotEmpty() && out.size < MAX_FILES) {
            val dir = stack.removeLast()
            val children = try { dir.listFiles() } catch (_: Exception) { null } ?: continue
            for (child in children) {
                if (out.size >= MAX_FILES) break
                if (child.isDirectory) {
                    if (isSkippedDir(child)) continue
                    stack.addLast(child)
                } else if (child.isFile) {
                    val ext = child.extension.lowercase()
                    if (ext in SCAN_EXTS && seen.add(child.absolutePath)) out.add(child.absolutePath)
                }
            }
        }
    }

    /**
     * Folder yang dilewati perjalanan — diselaraskan dengan alam
     * berkas pemindai sistem (perbaikan 2026-12-10):
     * - Android/data dan Android/obb (seperti sebelumnya: isinya
     *   tidak pernah ditampilkan aplikasi — lihat MediaBrowser/
     *   MediaScannerHelper);
     * - folder berawalan titik: pemindai sistem tidak mengindeks
     *   isinya (mis. DCIM/.thumbnails berisi ribuan gambar kecil),
     *   jadi memasukkannya hanya menghabiskan batas berkas dan
     *   menyumbat daftar serahan dengan berkas yang tidak akan
     *   pernah terindeks — diserahkan ulang pada SETIAP Segarkan;
     * - folder berisi .nomedia: alasan yang sama.
     * Baris MediaStore untuk berkas di folder-folder itu tetap
     * aman: arah basi di reconcile() hanya menghapus baris yang
     * berkasnya benar-benar sudah tidak ada di disk.
     */
    private fun isSkippedDir(dir: File): Boolean {
        val p = dir.absolutePath
        if (p.endsWith("/Android/data") || p.endsWith("/Android/obb")) return true
        val name = dir.name
        if (name.length > 1 && name.startsWith(".")) return true
        return try { File(dir, ".nomedia").exists() } catch (_: Exception) { false }
    }
}
