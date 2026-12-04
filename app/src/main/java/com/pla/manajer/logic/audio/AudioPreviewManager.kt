package com.pla.manajer.logic.audio

import android.content.Context
import android.media.MediaPlayer
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.widget.Toast
import com.arthenica.ffmpegkit.FFmpegKit
import com.arthenica.ffmpegkit.FFmpegSession
import com.arthenica.ffmpegkit.ReturnCode
import com.pla.manajer.util.ExportErrorHelper
import com.pla.manajer.util.ExportFailure
import com.pla.manajer.util.NotificationHelper
import java.io.File

/**
 * Pengelola pratinjau editor audio.
 *
 * PERBAIKAN "PRATINJAU MENUNGGU SELAMANYA" (laporan pengguna: Putar
 * pertama bisa, tetapi setelah mengedit, Putar hanya menampilkan
 * "Menyiapkan..." — diketuk berapa kali pun diam). Akar masalahnya
 * terbukti dari kode lama:
 * 1. Pratinjau me-render SELURUH berkas tanpa batas durasi dengan
 *    rantai yang bisa sangat berat (rubberband mutu tinggi, loudnorm,
 *    konvolusi afir) — di HP render bisa berjalan ber menit-menit,
 *    sementara selama itu isPreparing=true dan SEMUA ketukan Putar
 *    diabaikan diam-diam (return tanpa penjelasan), tanpa indikator
 *    kemajuan dan tanpa batas waktu. Putar pertama "berhasil" hanya
 *    karena tanpa filter aplikasi memutar berkas asli langsung.
 * 2. Tidak ada pengelolaan sesi: sesi lama tidak pernah dibatalkan
 *    saat setelan berubah / halaman ditutup, dan callback sesi lama
 *    bisa menimpa keadaan sesi baru.
 * 3. Pembangunan grafik + executeAsync tidak dijaga Throwable —
 *    lemparan apa pun di sana membuat isPreparing tertinggal true dan
 *    tombol Putar mati untuk sisa sesi halaman.
 *
 * Kini: render pratinjau dibatasi 60 detik pertama (pratinjau adalah
 * contoh dengar; ekspor tetap seluruh berkas), tombol menampilkan
 * detik berjalan selama menyiapkan, ketukan Putar saat menyiapkan
 * MEMBATALKAN pembangunan (pengguna tidak pernah terjebak), ada
 * pengawas batas waktu yang membatalkan sesi dan memberi pesan
 * Bahasa Indonesia, sesi lama selalu dibatalkan dan callback-nya
 * diabaikan, dan seluruh pembangunan dijaga Throwable.
 */
class AudioPreviewManager(
    private val context: Context,
    private val inputFile: File,
    private val notif: NotificationHelper,
    private val onStateChange: (isPlaying: Boolean, btnText: String, btnIcon: Int) -> Unit
) {
    private var player: MediaPlayer? = null
    private var isPlaying = false
    private var isPreparing = false
    private var previewFile: File? = null

    private val mainHandler = Handler(Looper.getMainLooper())
    private var currentSession: FFmpegSession? = null
    private var buildToken = 0
    private var buildStartMs = 0L

    private val ticker = object : Runnable {
        override fun run() {
            if (!isPreparing) return
            val elapsed = ((SystemClock.elapsedRealtime() - buildStartMs) / 1000).toInt()
            onStateChange(false, "Menyiapkan... ($elapsed dtk)", 0)
            mainHandler.postDelayed(this, 1000)
        }
    }

    private val watchdog = Runnable {
        if (isPreparing) {
            val failure = ExportFailure(
                "Pratinjau audio gagal: pembuatannya terlalu lama sehingga dihentikan agar tidak menunggu selamanya. " +
                    "Coba kurangi efek yang berat (misalnya geser nada atau gema ruangan besar), lalu ketuk Putar lagi.",
                "(pengawas pratinjau: sesi FFmpeg melewati batas ${BUILD_TIMEOUT_MS / 1000} detik lalu dibatalkan)"
            )
            cancelBuild()
            Toast.makeText(context, failure.userMessage, Toast.LENGTH_LONG).show()
        }
    }

    fun playPause(hasFilter: () -> Boolean, getFilters: () -> List<String>, needMultiband: () -> Boolean, mbIntensity: () -> Int = { 50 }, xoConfig: () -> CrossoverConfig? = { null }, reverbSpec: () -> AudioFilterBuilder.ReverbSpec? = { null }, sampleRate: () -> Int = { 44100 }, vinyl: () -> Boolean = { false }) {
        if (isPlaying) {
            player?.pause(); isPlaying = false
            onStateChange(false, "Putar", android.R.drawable.ic_media_play)
            return
        }
        if (isPreparing) {
            // Ketukan saat menyiapkan = BATALKAN pembangunan. Sebelumnya
            // ketukan diabaikan diam-diam sehingga pengguna terjebak di
            // tampilan "Menyiapkan..." tanpa jalan keluar.
            cancelBuild()
            Toast.makeText(context, "Pembuatan pratinjau dibatalkan.", Toast.LENGTH_SHORT).show()
            return
        }

        if (!hasFilter()) {
            previewFile?.delete(); previewFile = null
            playRaw(inputFile)
        } else if (previewFile == null || !previewFile!!.exists()) {
            buildPreview(getFilters(), needMultiband(), mbIntensity(), xoConfig(), reverbSpec(), sampleRate(), vinyl())
        } else {
            playRaw(previewFile!!)
        }
    }

    private fun playRaw(file: File) {
        try {
            player?.release()
            player = MediaPlayer().apply {
                setDataSource(file.absolutePath); prepare()
                // Pakai this@AudioPreviewManager: di dalam apply{}, nama
                // isPlaying merujuk ke MediaPlayer.isPlaying (val) sehingga
                // assignment biasa gagal "Val cannot be reassigned".
                setOnCompletionListener { this@AudioPreviewManager.isPlaying = false; onStateChange(false, "Putar", android.R.drawable.ic_media_play) }
                start()
            }
            isPlaying = true; onStateChange(true, "Jeda", android.R.drawable.ic_media_pause)
        } catch (e: Exception) {
            isPlaying = false; onStateChange(false, "Putar", android.R.drawable.ic_media_play)
            Toast.makeText(context, ExportErrorHelper.fromThrowable(e, "Pemutaran pratinjau").userMessage, Toast.LENGTH_LONG).show()
        }
    }

    private fun buildPreview(filters: List<String>, hasMb: Boolean, mbIntensity: Int = 50, xoConfig: CrossoverConfig? = null, reverb: AudioFilterBuilder.ReverbSpec? = null, sampleRate: Int = 44100, vinylCrackle: Boolean = false) {
        val token = ++buildToken
        isPreparing = true
        buildStartMs = SystemClock.elapsedRealtime()
        onStateChange(false, "Menyiapkan...", 0)
        notif.showEdit("Menyiapkan Preview", inputFile.name)
        mainHandler.postDelayed(ticker, 1000)
        mainHandler.postDelayed(watchdog, BUILD_TIMEOUT_MS)
        try {
            val outFile = File(context.cacheDir, "preview_${System.currentTimeMillis()}.m4a")
            val cmd = StringBuilder("-y -i \"${inputFile.absolutePath}\" ")
            // Perakitan grafik IDENTIK dengan ekspor (AudioProcessHelper):
            // rantai dasar lalu tahap Gema konvolusi bila aktif, agar yang
            // didengar saat pratinjau = hasil simpan.
            val baseGraph: String?
            val inLabel: String
            when {
                xoConfig != null -> { baseGraph = AudioFilterBuilder.buildCrossoverFilterGraph(filters, xoConfig); inLabel = "xo_out" }
                hasMb -> { baseGraph = AudioFilterBuilder.buildMultibandFilterGraph(filters, mbIntensity); inLabel = "mb_out" }
                filters.isNotEmpty() -> { baseGraph = "[0:a]${filters.joinToString(",")}[chain_out]"; inLabel = "chain_out" }
                else -> { baseGraph = null; inLabel = "0:a" }
            }
            var graph = baseGraph
            var outLabel = inLabel
            if (vinylCrackle) {
                val stage = AudioFilterBuilder.buildVinylStage(outLabel, sampleRate)
                graph = if (graph != null) "$graph;$stage" else stage
                outLabel = "vc_out"
            }
            if (reverb != null) {
                val stage = AudioFilterBuilder.buildReverbStage(outLabel, reverb, sampleRate)
                graph = if (graph != null) "$graph;$stage" else stage
                outLabel = "rv_out"
            }
            if (graph != null) {
                cmd.append("-filter_complex \"$graph\" -map \"[$outLabel]\" ")
            }
            // Pratinjau dibatasi 60 detik pertama: ia contoh dengar hasil
            // olahan, bukan render penuh — render seluruh berkas dengan
            // rantai berat adalah penyebab "menunggu" ber menit-menit.
            // Ekspor/simpan tetap memproses seluruh berkas.
            cmd.append("-t $PREVIEW_MAX_SECONDS -b:a 192k \"${outFile.absolutePath}\"")

            currentSession = FFmpegKit.executeAsync(cmd.toString(), { session ->
                // Tangani di benang utama: MediaPlayer butuh Looper agar
                // callback selesai-putarnya terkirim, dan keadaan tombol
                // selalu konsisten.
                mainHandler.post { onBuildComplete(token, session, outFile) }
            }, {}, {})
        } catch (t: Throwable) {
            // Pembangunan grafik / pemanggilan FFmpeg tidak boleh
            // meninggalkan tombol dalam keadaan "Menyiapkan..." abadi.
            if (token == buildToken) {
                finishBuild()
                onStateChange(false, "Putar", android.R.drawable.ic_media_play)
                Toast.makeText(context, ExportErrorHelper.fromThrowable(t, "Pratinjau audio").userMessage, Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun onBuildComplete(token: Int, session: FFmpegSession, outFile: File) {
        if (token != buildToken || !isPreparing) return // sesi basi / sudah dibatalkan
        finishBuild()
        if (ReturnCode.isSuccess(session.returnCode)) {
            previewFile = outFile; playRaw(outFile)
        } else {
            onStateChange(false, "Putar", android.R.drawable.ic_media_play)
            if (!ReturnCode.isCancel(session.returnCode)) {
                val logs = try { session.allLogsAsString } catch (t: Throwable) { null }
                val trace = try { session.failStackTrace } catch (t: Throwable) { null }
                val failure = ExportErrorHelper.fromFfmpeg(logs, trace, "Pratinjau audio")
                Toast.makeText(context, failure.userMessage, Toast.LENGTH_LONG).show()
            }
        }
    }

    /** Akhiri keadaan "menyiapkan": hentikan penghitung & pengawas. */
    private fun finishBuild() {
        isPreparing = false
        mainHandler.removeCallbacks(ticker)
        mainHandler.removeCallbacks(watchdog)
        currentSession = null
        notif.hideEdit()
    }

    /**
     * Batalkan pembangunan pratinjau yang sedang berjalan: sesi FFmpeg
     * dibatalkan, callback-nya dibuat basi, tombol kembali ke "Putar".
     * Aman dipanggil kapan pun (tidak melakukan apa-apa bila sedang
     * tidak membangun).
     */
    private fun cancelBuild() {
        if (!isPreparing) return
        buildToken++
        val session = currentSession
        finishBuild()
        if (session != null) {
            try { FFmpegKit.cancel(session.sessionId) } catch (_: Throwable) {}
        }
        onStateChange(false, "Putar", android.R.drawable.ic_media_play)
    }

    fun currentPositionMs(): Int = try { player?.currentPosition ?: 0 } catch (e: Exception) { 0 }
    fun durationMs(): Int = try { player?.duration ?: 0 } catch (e: Exception) { 0 }

    fun release() {
        cancelBuild()
        mainHandler.removeCallbacks(ticker)
        mainHandler.removeCallbacks(watchdog)
        player?.release(); player = null
        previewFile?.delete(); previewFile = null
        isPlaying = false; isPreparing = false
    }

    fun invalidatePreview() {
        // Setelan berubah di tengah pembangunan: batalkan sesi lama
        // (hasilnya sudah tidak berlaku) dan kembalikan tombol, agar
        // ketukan Putar berikutnya membangun pratinjau yang segar.
        cancelBuild()
        previewFile?.delete(); previewFile = null
    }

    private companion object {
        /** Batas panjang render pratinjau (detik). */
        const val PREVIEW_MAX_SECONDS = 60
        /** Batas waktu mutlak satu pembangunan pratinjau (ms). */
        const val BUILD_TIMEOUT_MS = 180_000L
    }
}
