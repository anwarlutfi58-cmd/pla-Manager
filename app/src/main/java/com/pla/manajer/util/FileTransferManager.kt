package com.pla.manajer.util

import android.app.AlertDialog
import android.content.Context
import android.os.Environment
import android.view.View
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.lang.ref.WeakReference
import kotlin.coroutines.resume

/**
 * Mesin tempel SATU-SATUNYA (paket Salin/Tempel, permintaan Lutfi
 * 2026-12-05). Dipakai oleh:
 *  - tombol Tempel papan salinan aplikasi (FileClipboard),
 *  - dialog tujuan Salin/Pindah di penjelajah (FileManagerActivity),
 *  - dialog tujuan Salin/Pindah di halaman kategori (FileActionsHelper).
 *
 * Sifatnya mengikuti rincian Lutfi:
 *  - Berjalan di cakupan APLIKASI, bukan halaman: kotak proses boleh
 *    disembunyikan dan penyalinan tetap jalan di latar belakang.
 *  - Kotak proses berisi berkas ke-k dari N, nama berkas berjalan,
 *    dari mana → ke mana, ukuran tersalin dari total, dan persen.
 *    Pengumuman TalkBack hanya saat berganti berkas dan tiap tonggak
 *    25%, supaya tidak berisik.
 *  - Tombol SEMBUNYIKAN menutup kotak, proses lanjut di latar.
 *    Tombol TUTUP MENGHENTIKAN proses: berkas yang sedang setengah
 *    tersalin dihapus, yang sudah selesai tetap tinggal.
 *  - NAMA SAMA tidak pernah ditimpa diam-diam: mesin berhenti dan
 *    bertanya — TEMPEL GANTI NAMA (nama diakhiri angka menaik,
 *    "lagu (1).mp3", "lagu (2).mp3", …) atau LEWATI. Kotak centang
 *    "Lakukan untuk semua yang namanya sama" mulai TIDAK tercentang.
 *  - Penyalinan per potongan 64 KB dengan hitungan byte nyata.
 */
object FileTransferManager {

    enum class ConflictDecision { RENAME, SKIP }

    data class Result(
        val doneCount: Int,
        val skippedCount: Int,
        val failedCount: Int,
        val stopped: Boolean
    )

    private data class Entry(val src: File, val relPath: String)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile private var running = false
    @Volatile private var stopRequested = false
    private var job: Job? = null

    private var hostRef: WeakReference<AppCompatActivity>? = null
    private var appContext: Context? = null
    private var dialog: AlertDialog? = null
    private var tvProgress: TextView? = null
    private var progressBar: ProgressBar? = null
    @Volatile private var dialogShowing = false
    private var lastMilestone = 0

    val isRunning: Boolean get() = running

    // ================= MULAI =================

    /**
     * Mulai menyalin/memindah [sources] ke [destDir]. [onDone] dipanggil
     * di benang utama sesudah selesai/berhenti (untuk memuat ulang daftar).
     */
    fun start(
        activity: AppCompatActivity,
        sources: List<File>,
        destDir: File,
        isMove: Boolean,
        onDone: (Result) -> Unit = {}
    ) {
        if (running) {
            Toast.makeText(activity, "Masih ada proses salin/pindah yang berjalan. Tunggu sampai selesai.", Toast.LENGTH_LONG).show()
            return
        }
        val existing = sources.filter { it.exists() }
        if (existing.isEmpty()) {
            Toast.makeText(activity, "Tidak ada berkas yang bisa ditempel.", Toast.LENGTH_SHORT).show()
            onDone(Result(0, 0, 0, stopped = false))
            return
        }
        // Tujuan di dalam folder sumber akan berputar tanpa akhir.
        val destPath = destDir.absolutePath
        if (existing.any { it.isDirectory && (destPath == it.absolutePath || destPath.startsWith(it.absolutePath + "/")) }) {
            Toast.makeText(activity, "Folder tujuan berada di dalam folder yang disalin.", Toast.LENGTH_LONG).show()
            onDone(Result(0, 0, existing.size, stopped = false))
            return
        }

        hostRef = WeakReference(activity)
        appContext = activity.applicationContext
        currentIsMove = isMove
        running = true
        stopRequested = false
        lastMilestone = 0

        job = scope.launch {
            val result = try {
                runTransfer(existing, destDir, isMove)
            } catch (e: Exception) {
                Result(0, 0, existing.size, stopped = false)
            }
            withContext(Dispatchers.Main) {
                running = false
                val wasShowing = dialogShowing
                dismissDialog()
                finishUi(result, isMove, wasShowing)
                onDone(result)
            }
        }
        showProgressDialog(isMove)
    }

    /** Minta proses berhenti (tombol Tutup). Berkas berjalan dibersihkan. */
    fun stop() {
        stopRequested = true
    }

    // ================= MESIN SALIN =================

    private suspend fun runTransfer(sources: List<File>, destDir: File, isMove: Boolean): Result {
        // Uraikan semua sumber menjadi daftar berkas datar dulu, supaya
        // "berkas ke-k dari N" dan total byte diketahui sejak awal.
        val entries = mutableListOf<Entry>()
        val dirsToCreate = mutableListOf<String>()
        for (src in sources) {
            if (src.isDirectory) {
                dirsToCreate.add(src.name)
                src.walkTopDown().forEach { f ->
                    val rel = f.relativeTo(src.parentFile!!).path
                    if (f.isDirectory) dirsToCreate.add(rel) else entries.add(Entry(f, rel))
                }
            } else {
                entries.add(Entry(src, src.name))
            }
        }
        val totalBytes = entries.sumOf { it.src.length() }
        val fromLabel = storageLabel(sources.first().parentFile ?: sources.first())
        val toLabel = storageLabel(destDir)
        withContext(Dispatchers.IO) { dirsToCreate.forEach { File(destDir, it).mkdirs() } }

        var done = 0
        var skipped = 0
        var failed = 0
        var bytesCopied = 0L
        applyAllDecision = null

        for ((index, entry) in entries.withIndex()) {
            if (stopRequested) break
            var dest = File(destDir, entry.relPath)
            if (dest.exists()) {
                val decision = applyAllDecision ?: askConflict(entry.src.name) ?: ConflictDecision.SKIP
                when (decision) {
                    ConflictDecision.SKIP -> { skipped++; bytesCopied += entry.src.length(); continue }
                    ConflictDecision.RENAME -> dest = uniqueName(dest)
                }
            }
            updateProgress(index + 1, entries.size, entry.src.name, fromLabel, toLabel, bytesCopied, totalBytes, announceFile = true)
            val ok = copyOne(entry.src, dest) { n ->
                bytesCopied += n
                updateProgress(index + 1, entries.size, entry.src.name, fromLabel, toLabel, bytesCopied, totalBytes, announceFile = false)
            }
            if (stopRequested) {
                // Berkas setengah tersalin tidak ditinggalkan.
                try { dest.delete() } catch (_: Exception) {}
                break
            }
            if (ok) {
                done++
                if (isMove) try { entry.src.delete() } catch (_: Exception) {}
            } else {
                failed++
                try { dest.delete() } catch (_: Exception) {}
            }
        }

        if (isMove && !stopRequested) {
            // Hapus folder sumber yang sudah kosong (dari yang terdalam).
            for (src in sources) {
                if (src.isDirectory) {
                    src.walkBottomUp().forEach { d -> if (d.isDirectory) try { d.delete() } catch (_: Exception) {} }
                    try { src.delete() } catch (_: Exception) {}
                }
            }
        }
        return Result(done, skipped, failed, stopped = stopRequested)
    }

    /** Salin satu berkas per potongan 64 KB; false bila gagal/berhenti. */
    private fun copyOne(src: File, dest: File, onChunk: (Int) -> Unit): Boolean {
        return try {
            dest.parentFile?.mkdirs()
            FileInputStream(src).use { input ->
                FileOutputStream(dest).use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        if (stopRequested) return false
                        val n = input.read(buffer)
                        if (n <= 0) break
                        output.write(buffer, 0, n)
                        onChunk(n)
                    }
                    output.flush()
                }
            }
            try { dest.setLastModified(src.lastModified()) } catch (_: Exception) {}
            dest.length() == src.length()
        } catch (_: Exception) {
            false
        }
    }

    /** "lagu.mp3" → "lagu (1).mp3" → "lagu (2).mp3", angka menaik. */
    private fun uniqueName(dest: File): File {
        val parent = dest.parentFile ?: return dest
        val base = dest.nameWithoutExtension
        val ext = dest.extension
        var n = 1
        while (true) {
            val candidate = if (ext.isEmpty()) File(parent, "$base ($n)") else File(parent, "$base ($n).$ext")
            if (!candidate.exists()) return candidate
            n++
        }
    }

    // ================= DIALOG NAMA SAMA =================

    private suspend fun askConflict(fileName: String): ConflictDecision? {
        val host = hostRef?.get() ?: return null
        if (host.isFinishing || host.isDestroyed) return null
        return withContext(Dispatchers.Main) {
            // Kotak proses mungkin sedang disembunyikan: tampilkan lagi
            // supaya pertanyaannya terlihat.
            if (!dialogShowing) showProgressDialog(currentIsMove)
            suspendCancellableCoroutine<ConflictDecision?> { cont ->
                val box = CheckBox(host).apply {
                    text = "Lakukan untuk semua yang namanya sama"
                    isChecked = false
                    setPadding(50, 24, 50, 8)
                    contentDescription = "Lakukan untuk semua yang namanya sama"
                }
                val layout = LinearLayout(host).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(50, 16, 50, 0)
                    addView(TextView(host).apply {
                        text = "Di folder tujuan sudah ada berkas bernama sama persis. Berkas lama TIDAK akan ditimpa. Pilih Tempel Ganti Nama untuk tetap menempel dengan nama diakhiri angka, atau Lewati untuk tidak menempelkan berkas ini."
                        textSize = 14f
                    })
                    addView(box)
                }
                val d = AlertDialog.Builder(host)
                    .setTitle("Nama sama: $fileName")
                    .setView(layout)
                    .setPositiveButton("Tempel Ganti Nama") { _, _ ->
                        if (box.isChecked) applyAllDecision = ConflictDecision.RENAME
                        if (cont.isActive) cont.resume(ConflictDecision.RENAME)
                    }
                    .setNegativeButton("Lewati") { _, _ ->
                        if (box.isChecked) applyAllDecision = ConflictDecision.SKIP
                        if (cont.isActive) cont.resume(ConflictDecision.SKIP)
                    }
                    .setCancelable(false)
                    .create()
                cont.invokeOnCancellation { try { d.dismiss() } catch (_: Exception) {} }
                d.show()
            }
        }
    }

    @Volatile private var applyAllDecision: ConflictDecision? = null
    @Volatile private var currentIsMove: Boolean = false

    // ================= KOTAK PROSES =================

    private fun showProgressDialog(isMove: Boolean) {
        currentIsMove = isMove
        val host = hostRef?.get() ?: return
        if (host.isFinishing || host.isDestroyed) return
        host.runOnUiThread {
            try {
                dismissDialog()
                val container = LinearLayout(host).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(56, 32, 56, 8)
                }
                val tv = TextView(host).apply {
                    text = "Menyiapkan…"
                    textSize = 15f
                    contentDescription = "Kemajuan proses"
                }
                val bar = ProgressBar(host, null, android.R.attr.progressBarStyleHorizontal).apply {
                    max = 100
                    progress = 0
                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                        .apply { topMargin = 24 }
                    contentDescription = "Bilah kemajuan"
                }
                container.addView(tv)
                container.addView(bar)
                tvProgress = tv
                progressBar = bar
                val d = AlertDialog.Builder(host)
                    .setTitle(if (isMove) "Memindahkan berkas" else "Menyalin berkas")
                    .setView(container)
                    .setPositiveButton("Sembunyikan") { _, _ ->
                        // Kotak ditutup, proses TETAP jalan di latar.
                        dialogShowing = false
                    }
                    .setNegativeButton("Tutup") { _, _ ->
                        // Tutup = menghentikan proses.
                        stop()
                    }
                    .setCancelable(false)
                    .create()
                d.setOnDismissListener { dialogShowing = false }
                dialog = d
                d.show()
                dialogShowing = true
            } catch (_: Exception) {}
        }
    }

    private fun dismissDialog() {
        try { dialog?.dismiss() } catch (_: Exception) {}
        dialog = null
        dialogShowing = false
        tvProgress = null
        progressBar = null
    }

    private fun updateProgress(
        index: Int, count: Int, name: String,
        fromLabel: String, toLabel: String,
        bytesCopied: Long, totalBytes: Long,
        announceFile: Boolean
    ) {
        val percent = if (totalBytes > 0) ((bytesCopied * 100) / totalBytes).toInt().coerceIn(0, 100) else 100
        val host = hostRef?.get() ?: return
        host.runOnUiThread {
            val text = "Berkas $index dari $count: $name\n" +
                "Dari: $fromLabel\nKe: $toLabel\n" +
                "${FileUtils.humanSize(bytesCopied)} dari ${FileUtils.humanSize(totalBytes)} ($percent%)"
            tvProgress?.text = text
            progressBar?.progress = percent
            val view: View? = tvProgress
            if (view != null) {
                if (announceFile) view.announceForAccessibility("Berkas $index dari $count: $name")
                val milestone = percent / 25
                if (milestone > lastMilestone) {
                    lastMilestone = milestone
                    if (percent in 25..99) view.announceForAccessibility("Kemajuan $percent persen")
                }
            }
        }
    }

    private fun finishUi(result: Result, isMove: Boolean, dialogWasShowing: Boolean) {
        val ctx = appContext ?: return
        val verb = if (isMove) "dipindah" else "disalin"
        val title: String
        val message: String
        when {
            result.stopped -> {
                title = "Proses dihentikan"
                message = "${result.doneCount} berkas sudah $verb sebelum dihentikan."
            }
            result.failedCount > 0 -> {
                title = "Selesai dengan catatan"
                message = "${result.doneCount} berkas $verb, ${result.skippedCount} dilewati, ${result.failedCount} gagal."
            }
            else -> {
                title = "Selesai"
                message = if (result.skippedCount > 0)
                    "${result.doneCount} berkas berhasil $verb, ${result.skippedCount} dilewati."
                else "${result.doneCount} berkas berhasil $verb."
            }
        }
        val host = hostRef?.get()
        if (host != null && !host.isFinishing) {
            Toast.makeText(host, "$title. $message", Toast.LENGTH_LONG).show()
        }
        if (!dialogWasShowing) {
            // Pengguna menyembunyikan kotak: beri tahu lewat notifikasi.
            try { NotificationHelper(ctx).showFile(title, message, 5000L) } catch (_: Exception) {}
        }
        if (!result.stopped && result.failedCount == 0 && result.doneCount > 0) {
            CompletionSound.play(ctx)
        }
        // Aturan tempel papan salinan: sesudah PINDAH selesai penuh,
        // papan salinan dikosongkan oleh pemanggil lewat onDone.
        applyAllDecision = null
    }

    // ================= LABEL PENYIMPANAN =================

    /** Label sederhana: "Memori Internal/…" / "Kartu SD/…" / jalur apa adanya. */
    fun storageLabel(file: File): String {
        val path = file.absolutePath
        val internal = Environment.getExternalStorageDirectory().absolutePath
        if (path == internal) return "Memori Internal"
        if (path.startsWith("$internal/")) return "Memori Internal" + path.removePrefix(internal)
        val sd = sdRootPath()
        if (sd != null) {
            if (path == sd) return "Kartu SD"
            if (path.startsWith("$sd/")) return "Kartu SD" + path.removePrefix(sd)
        }
        return path
    }

    private fun sdRootPath(): String? {
        val ctx = appContext ?: return null
        return try {
            val dirs = ctx.getExternalFilesDirs(null)
            if (dirs.size > 1 && dirs[1] != null) {
                var sd = dirs[1]!!.absolutePath
                val idx = sd.indexOf("/Android")
                if (idx != -1) sd = sd.substring(0, idx)
                sd
            } else null
        } catch (_: Exception) { null }
    }
}
