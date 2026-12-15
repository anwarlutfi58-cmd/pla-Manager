package com.pla.manajer.logic.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.widget.Toast
import com.arthenica.ffmpegkit.FFmpegKit
import com.arthenica.ffmpegkit.FFmpegKitConfig
import com.arthenica.ffmpegkit.FFmpegSession
import com.arthenica.ffmpegkit.ReturnCode
import com.pla.manajer.util.ExportErrorHelper
import com.pla.manajer.util.ExportFailure
import com.pla.manajer.util.NotificationHelper
import java.io.File
import java.io.FileInputStream
import java.util.Locale

/**
 * Pengelola pratinjau editor audio — PEMUTARAN LANGSUNG REAL TIME
 * (perintah Lutfi 2026-12-16: "ternyata bisa diputar secara langsung,
 * hasil crossover-nya sesuai; editor audio juga sama, tanpa menunggu,
 * secara real time bisa").
 *
 * Cara lama: SELURUH berkas dirender dulu ke berkas m4a sementara,
 * baru diputar; setiap kontrol digeser, render dibuang dan ketukan
 * Putar berikutnya me-render ulang dari nol — di situlah menunggunya
 * (berkas panjang + graf berat bisa ber menit-menit).
 *
 * Cara sekarang: graf yang SAMA PERSIS dengan ekspor
 * (AudioFilterBuilder.assembleGraph — prinsip "bunyi pratinjau =
 * bunyi simpan" tidak berubah) dialirkan langsung: FFmpeg menulis
 * PCM mentah ke pipa bernama, benang pembaca meneruskannya ke
 * AudioTrack. Bunyi pertama terdengar begitu PCM pertama tiba
 * (terukur di komputer: ±150 ms graf ringan, ±270 ms graf berat
 * rubberband+loudnorm), bukan sesudah seluruh berkas selesai.
 * Menggeser kontrol saat berbunyi memulai ulang aliran dari posisi
 * yang sama dengan setelan baru (dijeda 400 ms agar geseran beruntun
 * tidak memulai ulang berkali-kali), jadi perubahan terdengar saat
 * itu juga tanpa menunggu render. Jeda menahan aliran (FFmpeg
 * terblokir di pipa penuh) sehingga lanjut lagi seketika.
 *
 * Batas 60 detik tetap hanya bila pengguna mencentang kotaknya
 * (Prefs.previewLimit60); bawaan pratinjau penuh. Pengawas batas
 * waktu kini hanya menjaga PCM PERTAMA (25 detik): graf yang macet
 * total tetap dihentikan dengan pesan Bahasa Indonesia, ketukan
 * Putar saat menyiapkan tetap membatalkan.
 */
class AudioPreviewManager(
    private val context: Context,
    private val inputFile: File,
    private val notif: NotificationHelper,
    private val onStateChange: (isPlaying: Boolean, btnText: String, btnIcon: Int) -> Unit
) {
    /** Parameter pratinjau terakhir dari layar editor (lambda segar tiap dipanggil). */
    private class Params(
        val getFilters: () -> List<String>,
        val needMultiband: () -> Boolean,
        val mbIntensity: () -> Int,
        val xoConfig: () -> CrossoverConfig?,
        val reverbSpec: () -> AudioFilterBuilder.ReverbSpec?,
        val sampleRate: () -> Int,
        val vinyl: () -> Boolean,
        val limit60: () -> Boolean,
        val isTrim: () -> Boolean,
        val trimStart: () -> String,
        val trimEnd: () -> String,
        val durationSec: () -> Double
    )

    private enum class State { IDLE, STARTING, PLAYING, PAUSED, PAUSED_SAVED }

    private val mainHandler = Handler(Looper.getMainLooper())
    private var state = State.IDLE
    private var params: Params? = null

    private var track: AudioTrack? = null
    private var session: FFmpegSession? = null
    private var pipePath: String? = null
    private var writerThread: Thread? = null
    @Volatile private var streamToken = 0
    @Volatile private var firstPcmAtMs = 0L
    @Volatile private var framesWritten = 0L
    private var startPosMs = 0L
    private var savedPosMs = 0L
    private var totalDurationMs = 0L
    private var buildStartMs = 0L

    private val ticker = object : Runnable {
        override fun run() {
            if (state != State.STARTING) return
            val elapsed = ((SystemClock.elapsedRealtime() - buildStartMs) / 1000).toInt()
            onStateChange(false, "Menyiapkan... ($elapsed dtk)", 0)
            mainHandler.postDelayed(this, 1000)
        }
    }

    private val firstPcmWatchdog = Runnable {
        if (state == State.STARTING) {
            val failure = ExportFailure(
                "Pratinjau audio gagal: bunyi pertamanya tidak kunjung datang sehingga dihentikan agar tidak menunggu selamanya. " +
                    "Coba kurangi efek yang berat (misalnya geser nada atau gema ruangan besar), lalu ketuk Putar lagi.",
                "(pengawas pratinjau aliran: PCM pertama melewati batas ${FIRST_PCM_TIMEOUT_MS / 1000} detik lalu dibatalkan)"
            )
            stopStream()
            state = State.IDLE
            savedPosMs = 0
            onStateChange(false, "Putar", android.R.drawable.ic_media_play)
            Toast.makeText(context, failure.userMessage, Toast.LENGTH_LONG).show()
        }
    }

    private val restartAfterChange = Runnable {
        // Setelan berubah saat berbunyi: mulai ulang aliran dari
        // posisi yang sama dengan setelan baru.
        if (state == State.PLAYING || state == State.STARTING) {
            val pos = currentPositionMs().toLong()
            stopStream()
            startStream(pos)
        }
    }

    fun playPause(hasFilter: () -> Boolean, getFilters: () -> List<String>, needMultiband: () -> Boolean, mbIntensity: () -> Int = { 50 }, xoConfig: () -> CrossoverConfig? = { null }, reverbSpec: () -> AudioFilterBuilder.ReverbSpec? = { null }, sampleRate: () -> Int = { 44100 }, vinyl: () -> Boolean = { false }, limit60: () -> Boolean = { false }, isTrim: () -> Boolean = { false }, trimStart: () -> String = { "00:00:00" }, trimEnd: () -> String = { "00:00:00" }, durationSec: () -> Double = { 0.0 }) {
        params = Params(getFilters, needMultiband, mbIntensity, xoConfig, reverbSpec, sampleRate, vinyl, limit60, isTrim, trimStart, trimEnd, durationSec)
        when (state) {
            State.PLAYING -> {
                try { track?.pause() } catch (_: Throwable) {}
                state = State.PAUSED
                onStateChange(false, "Putar", android.R.drawable.ic_media_play)
            }
            State.PAUSED -> {
                try { track?.play() } catch (_: Throwable) {}
                state = State.PLAYING
                onStateChange(true, "Jeda", android.R.drawable.ic_media_pause)
            }
            State.STARTING -> {
                // Ketukan saat menyiapkan = BATALKAN (perilaku lama
                // yang diminta pengguna: tidak pernah terjebak).
                mainHandler.removeCallbacks(restartAfterChange)
                stopStream()
                state = State.IDLE
                savedPosMs = 0
                onStateChange(false, "Putar", android.R.drawable.ic_media_play)
                Toast.makeText(context, "Pembuatan pratinjau dibatalkan.", Toast.LENGTH_SHORT).show()
            }
            State.PAUSED_SAVED -> startStream(savedPosMs)
            State.IDLE -> startStream(0)
        }
    }

    private fun startStream(fromPosMs: Long) {
        val p = params ?: return
        val token = ++streamToken
        state = State.STARTING
        startPosMs = fromPosMs
        framesWritten = 0
        firstPcmAtMs = 0
        buildStartMs = SystemClock.elapsedRealtime()
        onStateChange(false, "Menyiapkan...", 0)
        notif.showEdit("Menyiapkan Preview", inputFile.name)
        mainHandler.postDelayed(ticker, 1000)
        mainHandler.postDelayed(firstPcmWatchdog, FIRST_PCM_TIMEOUT_MS)
        try {
            val trimActive = p.isTrim() && p.trimEnd() != "00:00:00"
            val trimStartSec = if (trimActive) parseTimeSec(p.trimStart()) else 0.0
            val trimEndSec = if (trimActive) parseTimeSec(p.trimEnd()) else 0.0
            val posSec = fromPosMs / 1000.0
            val fullSec = when {
                trimActive && trimEndSec > trimStartSec -> trimEndSec - trimStartSec
                p.durationSec() > 0 -> p.durationSec()
                else -> 0.0
            }
            totalDurationMs = when {
                p.limit60() && fullSec > PREVIEW_LIMIT_SECONDS -> PREVIEW_LIMIT_SECONDS * 1000L
                fullSec > 0 -> (fullSec * 1000).toLong()
                else -> 0L
            }

            val pipe = FFmpegKitConfig.registerNewFFmpegPipe(context)
            pipePath = pipe
            val cmd = StringBuilder("-y ")
            // Lompat ke posisi mulai (trim + posisi pratinjau) sebagai
            // pilihan masukan, sama seperti ekspor memakai -ss/-to.
            val seekSec = trimStartSec + posSec
            if (seekSec > 0.01) cmd.append("-ss ${fmtSec(seekSec)} ")
            if (trimActive) cmd.append("-to ${p.trimEnd()} ")
            cmd.append("-i \"${inputFile.absolutePath}\" ")
            // Graf BERSAMA dengan ekspor — yang didengar = yang disimpan.
            val assembled = AudioFilterBuilder.assembleGraph(
                p.getFilters(), p.needMultiband(), p.mbIntensity(),
                p.xoConfig(), p.reverbSpec(), p.sampleRate(), p.vinyl()
            )
            if (assembled.graph != null) {
                cmd.append("-filter_complex \"${assembled.graph}\" -map \"[${assembled.outLabel}]\" ")
            }
            if (p.limit60()) {
                val remain = PREVIEW_LIMIT_SECONDS - posSec
                if (remain > 0.1) cmd.append("-t ${fmtSec(remain)} ")
            }
            // Keluaran PCM mentah ke pipa: tidak ada berkas render,
            // bunyi mengalir begitu potongan pertama selesai diolah.
            cmd.append("-f s16le -ac 2 -ar $STREAM_SAMPLE_RATE \"$pipe\"")

            val audioTrack = buildTrack()
            track = audioTrack
            audioTrack.play()

            session = FFmpegKit.executeAsync(cmd.toString(), { sess ->
                mainHandler.post { onSessionComplete(token, sess) }
            }, {}, {})

            writerThread = Thread({ pumpPipe(token, pipe, audioTrack) }, "pla-pratinjau-aliran").apply {
                isDaemon = true
                start()
            }
        } catch (t: Throwable) {
            if (token == streamToken) {
                stopStream()
                state = State.IDLE
                savedPosMs = 0
                onStateChange(false, "Putar", android.R.drawable.ic_media_play)
                Toast.makeText(context, ExportErrorHelper.fromThrowable(t, "Pratinjau audio").userMessage, Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun buildTrack(): AudioTrack {
        val minBuffer = AudioTrack.getMinBufferSize(
            STREAM_SAMPLE_RATE, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT
        )
        val bufferBytes = maxOf(minBuffer, STREAM_SAMPLE_RATE * 4 / 2) // ±0,5 detik
        return AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(STREAM_SAMPLE_RATE)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                    .build()
            )
            .setBufferSizeInBytes(bufferBytes)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
    }

    /** Benang pembaca pipa → AudioTrack. Berjalan sampai EOF / dibatalkan. */
    private fun pumpPipe(token: Int, pipe: String, audioTrack: AudioTrack) {
        var input: FileInputStream? = null
        try {
            // Membuka pipa untuk dibaca menunggu FFmpeg membukanya
            // untuk ditulis — karena itu di benang latar.
            input = FileInputStream(pipe)
            val buffer = ByteArray(16384)
            while (token == streamToken) {
                val read = input.read(buffer)
                if (read < 0) break // EOF: FFmpeg selesai
                if (read == 0) continue
                if (firstPcmAtMs == 0L) {
                    firstPcmAtMs = SystemClock.elapsedRealtime()
                    mainHandler.post {
                        if (token == streamToken && state == State.STARTING) {
                            state = State.PLAYING
                            mainHandler.removeCallbacks(ticker)
                            mainHandler.removeCallbacks(firstPcmWatchdog)
                            notif.hideEdit()
                            onStateChange(true, "Jeda", android.R.drawable.ic_media_pause)
                        }
                    }
                }
                var offset = 0
                while (offset < read && token == streamToken) {
                    val written = audioTrack.write(buffer, offset, read - offset)
                    if (written < 0) return
                    offset += written
                }
                framesWritten += read / 4
            }
            if (token != streamToken) return
            // EOF wajar: tunggu sisa di penyangga AudioTrack habis
            // diputar, baru nyatakan selesai.
            val totalFrames = framesWritten
            while (token == streamToken) {
                if (state == State.PAUSED) { Thread.sleep(100); continue }
                val played = try { audioTrack.playbackHeadPosition.toLong() } catch (_: Throwable) { totalFrames }
                if (played >= totalFrames) break
                Thread.sleep(50)
            }
            if (token == streamToken) {
                mainHandler.post {
                    if (token == streamToken) {
                        stopStream()
                        state = State.IDLE
                        savedPosMs = 0
                        onStateChange(false, "Putar", android.R.drawable.ic_media_play)
                    }
                }
            }
        } catch (_: Throwable) {
            // Pipa ditutup saat pembatalan — keadaan ditangani pemanggil.
        } finally {
            try { input?.close() } catch (_: Throwable) {}
        }
    }

    private fun onSessionComplete(token: Int, sess: FFmpegSession) {
        if (token != streamToken) return
        // Sesi selesai sebelum PCM pertama tiba = gagal sungguhan
        // (berkas rusak, graf ditolak). Sesudah PCM mengalir, akhir
        // sesi adalah akhir wajar aliran / pipa putus karena batal —
        // ditangani benang pembaca.
        if (firstPcmAtMs == 0L && state == State.STARTING &&
            !ReturnCode.isSuccess(sess.returnCode) && !ReturnCode.isCancel(sess.returnCode)
        ) {
            stopStream()
            state = State.IDLE
            savedPosMs = 0
            onStateChange(false, "Putar", android.R.drawable.ic_media_play)
            val logs = try { sess.allLogsAsString } catch (_: Throwable) { null }
            val trace = try { sess.failStackTrace } catch (_: Throwable) { null }
            val failure = ExportErrorHelper.fromFfmpegPreview(logs, trace)
            ExportErrorHelper.show(context, "Putar Contoh Gagal", failure)
        }
    }

    /** Hentikan aliran yang berjalan (sesi, pipa, AudioTrack, pengawas). */
    private fun stopStream() {
        streamToken++
        mainHandler.removeCallbacks(ticker)
        mainHandler.removeCallbacks(firstPcmWatchdog)
        val sess = session; session = null
        if (sess != null) {
            try { FFmpegKit.cancel(sess.sessionId) } catch (_: Throwable) {}
        }
        val pipe = pipePath; pipePath = null
        if (pipe != null) {
            try { FFmpegKitConfig.closeFFmpegPipe(pipe) } catch (_: Throwable) {}
        }
        val t = track; track = null
        if (t != null) {
            try { t.pause() } catch (_: Throwable) {}
            try { t.flush() } catch (_: Throwable) {}
            try { t.stop() } catch (_: Throwable) {}
            try { t.release() } catch (_: Throwable) {}
        }
        writerThread = null
        notif.hideEdit()
    }

    fun currentPositionMs(): Int {
        val t = track
        return when {
            (state == State.PLAYING || state == State.PAUSED || state == State.STARTING) && t != null -> {
                val played = try { t.playbackHeadPosition.toLong() } catch (_: Throwable) { 0L }
                (startPosMs + played * 1000 / STREAM_SAMPLE_RATE).toInt()
            }
            state == State.PAUSED_SAVED -> savedPosMs.toInt()
            else -> 0
        }
    }

    fun durationMs(): Int = totalDurationMs.toInt()

    fun release() {
        mainHandler.removeCallbacks(restartAfterChange)
        stopStream()
        state = State.IDLE
        savedPosMs = 0
    }

    fun invalidatePreview() {
        // Setelan berubah. Bila sedang berbunyi, aliran dimulai ulang
        // dari posisi yang sama dengan setelan baru (dijeda sebentar
        // agar geseran beruntun menyatu jadi satu mulai ulang) —
        // perubahan terdengar saat itu juga, tanpa menunggu render.
        // Bila sedang jeda, aliran lama dihentikan dan posisi
        // disimpan; ketukan Putar berikutnya langsung mengalir
        // dengan setelan baru dari posisi itu.
        when (state) {
            State.PLAYING, State.STARTING -> {
                mainHandler.removeCallbacks(restartAfterChange)
                mainHandler.postDelayed(restartAfterChange, RESTART_DEBOUNCE_MS)
            }
            State.PAUSED -> {
                savedPosMs = currentPositionMs().toLong()
                stopStream()
                state = State.PAUSED_SAVED
            }
            else -> {}
        }
    }

    private fun parseTimeSec(text: String): Double {
        val parts = text.trim().split(":")
        return try {
            when (parts.size) {
                3 -> parts[0].toDouble() * 3600 + parts[1].toDouble() * 60 + parts[2].toDouble()
                2 -> parts[0].toDouble() * 60 + parts[1].toDouble()
                else -> parts[0].toDouble()
            }
        } catch (_: Throwable) {
            0.0
        }
    }

    private fun fmtSec(sec: Double): String = String.format(Locale.US, "%.3f", sec)

    private companion object {
        /** Laju sampel aliran PCM pratinjau (stereo 16-bit). */
        const val STREAM_SAMPLE_RATE = 44100
        /** Batas panjang pratinjau (detik) — hanya bila kotak 60 detik dicentang pengguna. */
        const val PREVIEW_LIMIT_SECONDS = 60
        /** Batas menunggu PCM pertama sebelum dinyatakan macet (ms). */
        const val FIRST_PCM_TIMEOUT_MS = 25_000L
        /** Jeda menyatukan geseran kontrol beruntun sebelum aliran dimulai ulang (ms). */
        const val RESTART_DEBOUNCE_MS = 400L
    }
}
