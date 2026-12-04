package com.arthenica.ffmpegkit

import com.arthenica.mobileffmpeg.Config
import com.arthenica.mobileffmpeg.Level
import com.arthenica.mobileffmpeg.FFmpeg as MobileFFmpeg
import com.arthenica.mobileffmpeg.FFprobe as MobileFFprobe

/**
 * Jembatan FFmpegKit → MobileFFmpeg untuk varian 32-bit. Lihat catatan
 * di Sessions.kt. Perbedaan API yang dijembatani:
 * - FFmpegKit.executeAsync(cmd, callbackSesi) → MobileFFmpeg
 *   .executeAsync(cmd, ExecuteCallback{executionId, returnCode}).
 * - FFmpegKit.execute(cmd) mengembalikan sesi berisi log; MobileFFmpeg
 *   .execute(cmd) hanya mengembalikan kode. Log ditangkap lewat
 *   Config.enableLogCallback selama eksekusi sinkron berjalan
 *   (disserialkan dengan kunci, karena eksekusi sinkron bersamaan memang
 *   tidak didukung pustaka ini).
 */
object FFmpegKit {

    private val captureLock = Any()
    @Volatile
    private var captureBuffer: StringBuilder? = null
    @Volatile
    private var logHookInstalled = false

    private fun ensureLogHook() {
        if (logHookInstalled) return
        synchronized(captureLock) {
            if (logHookInstalled) return
            try {
                Config.setLogLevel(Level.AV_LOG_INFO)
                Config.enableLogCallback { message ->
                    try {
                        captureBuffer?.append(message.text)
                    } catch (_: Throwable) {
                    }
                }
            } catch (_: Throwable) {
            }
            logHookInstalled = true
        }
    }

    @JvmStatic
    fun executeAsync(command: String, callback: ExecuteCallback): FFmpegSession {
        // Seperti FFmpegKit asli, kembalikan sesi pembawa id eksekusi
        // agar pemanggil bisa membatalkan sesi ini secara khusus.
        return try {
            ensureLogHook()
            val executionId = MobileFFmpeg.executeAsync(command) { eid, returnCode ->
                deliver(callback, FFmpegSession(ReturnCode(returnCode), sessionId = eid))
            }
            FFmpegSession(null, sessionId = executionId)
        } catch (t: Throwable) {
            val failed = FFmpegSession(ReturnCode(1))
            deliver(callback, failed)
            failed
        }
    }

    @JvmStatic
    fun executeAsync(
        command: String,
        callback: ExecuteCallback,
        @Suppress("UNUSED_PARAMETER") logCallback: LogCallback,
        @Suppress("UNUSED_PARAMETER") statisticsCallback: StatisticsCallback
    ): FFmpegSession {
        // Callback log/statistik pemanggil di aplikasi saat ini selalu
        // kosong; eksekusi intinya sama dengan bentuk dua argumen.
        return executeAsync(command, callback)
    }

    /** Batalkan satu eksekusi berjalan (padanan FFmpegKit.cancel(id)). */
    @JvmStatic
    fun cancel(sessionId: Long) {
        try {
            // MobileFFmpeg 4.4: nama metodenya FFmpeg.cancel(executionId)
            // (bukan cancelExecution — itu nama di pembungkus RN/Flutter).
            MobileFFmpeg.cancel(sessionId)
        } catch (_: Throwable) {
        }
    }

    private fun deliver(callback: ExecuteCallback, session: FFmpegSession) {
        try {
            callback.complete(session)
        } catch (_: Throwable) {
            // Callback aplikasi punya penjaganya sendiri; jangan sampai
            // pengecualian di sana membunuh benang latar pustaka.
        }
    }

    @JvmStatic
    fun execute(command: String): FFmpegSession {
        ensureLogHook()
        synchronized(captureLock) {
            val buffer = StringBuilder()
            captureBuffer = buffer
            return try {
                val rc = MobileFFmpeg.execute(command)
                FFmpegSession(ReturnCode(rc), buffer.toString())
            } catch (t: Throwable) {
                FFmpegSession(ReturnCode(1), buffer.toString())
            } finally {
                captureBuffer = null
            }
        }
    }
}

object FFprobeKit {

    @JvmStatic
    fun getMediaInformation(path: String): FFprobeSession? {
        return try {
            val info = MobileFFprobe.getMediaInformation(path)
            if (info == null) {
                FFprobeSession(null)
            } else {
                val streams = info.streams?.map { s ->
                    StreamInformation(
                        type = try { s.type } catch (_: Throwable) { null },
                        sampleRate = try { s.sampleRate } catch (_: Throwable) { null }
                    )
                }
                val duration = try { info.duration } catch (_: Throwable) { null }
                FFprobeSession(MediaInformation(streams, duration))
            }
        } catch (t: Throwable) {
            FFprobeSession(null)
        }
    }
}
