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
 * Kini: tombol menampilkan detik berjalan selama menyiapkan, ketukan
 * Putar saat menyiapkan MEMBATALKAN pembangunan (pengguna tidak
 * pernah terjebak), ada pengawas batas waktu yang membatalkan sesi
 * dan memberi pesan Bahasa Indonesia, sesi lama selalu dibatalkan dan
 * callback-nya diabaikan, dan seluruh pembangunan dijaga Throwable.
 *
 * DURASI PRATINJAU (perubahan atas permintaan pengguna): ronde
 * sebelumnya membatasi render pratinjau ke 60 detik pertama sebagai
 * obat menggantung — tetapi batas itu berlaku DIAM-DIAM, sehingga
 * pengguna mendengar pratinjau yang lebih pendek daripada hasil
 * simpan tanpa tahu sebabnya. Kini pratinjau me-render SELURUH berkas
 * secara bawaan (durasi penuh, potongan trim yang sama, grafik yang
 * sama — persis yang akan disimpan). Batas 60 detik hanya berlaku
 * bila pengguna SENDIRI mencentang kotak "Pratinjau 60 detik pertama
 * saja" yang terlihat di editor (tersimpan di Prefs.previewLimit60).
 * Obat menggantungnya tetap: pengawas batas waktu kini BERSKALA
 * mengikuti durasi berkas (berkas panjang diberi waktu wajar, bukan
 * dinding mati 180 detik untuk semua), dan pembatalan lewat ketukan
 * tetap ada.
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

    /** Batas waktu pembangunan yang sedang berjalan (ms), dihitung dari durasi berkas. */
    private var currentTimeoutMs = MIN_TIMEOUT_MS

    private val watchdog = Runnable {
        if (isPreparing) {
            val failure = ExportFailure(
                "Pratinjau audio gagal: pembuatannya terlalu lama sehingga dihentikan agar tidak menunggu selamanya. " +
                    "Coba kurangi efek yang berat (misalnya geser nada atau gema ruangan besar), lalu ketuk Putar lagi.",
                "(pengawas pratinjau: sesi FFmpeg melewati batas ${currentTimeoutMs / 1000} detik lalu dibatalkan)"
            )
            cancelBuild()
            Toast.makeText(context, failure.userMessage, Toast.LENGTH_LONG).show()
        }
    }

    fun playPause(hasFilter: () -> Boolean, getFilters: () -> List<String>, needMultiband: () -> Boolean, mbIntensity: () -> Int = { 50 }, xoConfig: () -> CrossoverConfig? = { null }, reverbSpec: () -> AudioFilterBuilder.ReverbSpec? = { null }, sampleRate: () -> Int = { 44100 }, vinyl: () -> Boolean = { false }, limit60: () -> Boolean = { false }, isTrim: () -> Boolean = { false }, trimStart: () -> String = { "00:00:00" }, trimEnd: () -> String = { "00:00:00" }, durationSec: () -> Double = { 0.0 }) {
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

        // Potong (trim) aktif berarti berkas asli utuh TIDAK mewakili
        // hasil simpan: pratinjau wajib dirender dengan potongan yang
        // sama seperti ekspor, walau tidak ada efek lain yang menyala.
        val trimActive = isTrim() && trimEnd() != "00:00:00"
        if (!hasFilter() && !trimActive) {
            previewFile?.delete(); previewFile = null
            playRaw(inputFile)
        } else if (previewFile == null || !previewFile!!.exists()) {
            buildPreview(getFilters(), needMultiband(), mbIntensity(), xoConfig(), reverbSpec(), sampleRate(), vinyl(), limit60(), trimActive, trimStart(), trimEnd(), durationSec())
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

    private fun buildPreview(filters: List<String>, hasMb: Boolean, mbIntensity: Int = 50, xoConfig: CrossoverConfig? = null, reverb: AudioFilterBuilder.ReverbSpec? = null, sampleRate: Int = 44100, vinylCrackle: Boolean = false, limit60: Boolean = false, trimActive: Boolean = false, trimStart: String = "00:00:00", trimEnd: String = "00:00:00", durationSec: Double = 0.0) {
        val token = ++buildToken
        isPreparing = true
        buildStartMs = SystemClock.elapsedRealtime()
        onStateChange(false, "Menyiapkan...", 0)
        notif.showEdit("Menyiapkan Preview", inputFile.name)
        mainHandler.postDelayed(ticker, 1000)
        // Pengawas BERSKALA durasi: minimal MIN_TIMEOUT_MS, lalu
        // ditambah ±3 detik waktu olah per detik audio, maksimal
        // MAX_TIMEOUT_MS. Berkas panjang tidak lagi dibunuh dinding
        // mati yang sama dengan berkas pendek; render yang sungguhan
        // macet tetap dihentikan dan dilaporkan.
        currentTimeoutMs = (MIN_TIMEOUT_MS + (durationSec * 3000).toLong()).coerceAtMost(MAX_TIMEOUT_MS)
        mainHandler.postDelayed(watchdog, currentTimeoutMs)
        try {
            val outFile = File(context.cacheDir, "preview_${System.currentTimeMillis()}.m4a")
            val cmd = StringBuilder("-y ")
            // Potongan trim sama persis dengan ekspor (renderAudio):
            // -ss/-to sebagai pilihan masukan, syarat aktif yang sama.
            if (trimActive) cmd.append("-ss $trimStart -to $trimEnd ")
            cmd.append("-i \"${inputFile.absolutePath}\" ")
            // Perakitan grafik memakai fungsi BERSAMA
            // AudioFilterBuilder.assembleGraph — fungsi yang sama yang
            // dipakai ekspor (AudioProcessHelper.renderAudio) — agar
            // yang didengar saat pratinjau = hasil simpan, dijamin oleh
            // konstruksi, bukan oleh salinan logika yang bisa menyimpang.
            val assembled = AudioFilterBuilder.assembleGraph(filters, hasMb, mbIntensity, xoConfig, reverb, sampleRate, vinylCrackle)
            if (assembled.graph != null) {
                cmd.append("-filter_complex \"${assembled.graph}\" -map \"[${assembled.outLabel}]\" ")
            }
            cmd.append("-b:a 192k ")
            // Batas 60 detik HANYA bila pengguna mencentang kotaknya di
            // editor; bawaan = render SELURUH berkas (durasi penuh),
            // sama seperti yang akan disimpan.
            if (limit60) cmd.append("-t $PREVIEW_LIMIT_SECONDS ")
            cmd.append("\"${outFile.absolutePath}\"")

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
                // Pemetaan KHUSUS pratinjau: kata-katanya soal putar
                // contoh, BUKAN ekspor (dulu memakai pemetaan ekspor
                // sehingga pengguna yang menekan tombol Putar disuruh
                // "ekspor lagi" — salah tempat). Ditampilkan lewat
                // dialog ExportErrorHelper.show agar detail teknisnya
                // tetap tersedia lewat tombol "Salin Detail Teknis"
                // (bila konteks bukan Activity, show jatuh ke Toast).
                val failure = ExportErrorHelper.fromFfmpegPreview(logs, trace)
                ExportErrorHelper.show(context, "Putar Contoh Gagal", failure)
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
        /** Batas panjang render pratinjau (detik) — hanya bila kotak 60 detik dicentang pengguna. */
        const val PREVIEW_LIMIT_SECONDS = 60
        /** Batas waktu minimum satu pembangunan pratinjau (ms); ditambah skala durasi berkas. */
        const val MIN_TIMEOUT_MS = 180_000L
        /** Batas waktu maksimum satu pembangunan pratinjau (ms) berapa pun panjang berkasnya. */
        const val MAX_TIMEOUT_MS = 1_200_000L
    }
}
