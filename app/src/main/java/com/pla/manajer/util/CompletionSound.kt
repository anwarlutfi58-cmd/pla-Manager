package com.pla.manajer.util

import android.content.Context
import android.media.MediaPlayer
import java.io.File
import java.io.FileOutputStream
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

/**
 * Suara penanda SELESAI operasi berkas (permintaan Lutfi 2026-12-05):
 * bunyi singkat sekitar 1 detik seperti bunyi selesai di komputer,
 * diputar HANYA saat operasi benar-benar BERHASIL — menempel
 * (salin/pindah), menghapus, ganti nama, dan mengirim.
 *
 * Bunyinya DISINTESIS sendiri di dalam aplikasi: dua nada sine
 * berurutan (880 Hz lalu 1175 Hz) dengan sampul memudar, ditulis
 * sebagai berkas WAV ke folder cache. Tidak ada berkas suara
 * berhak cipta dan tidak ada unduhan. Saklarnya adalah
 * Prefs.soundOpsComplete ("Suara Selesai Operasi Berkas" di
 * Pengaturan > Suara dan Equalizer), bawaan menyala.
 */
object CompletionSound {

    private const val SAMPLE_RATE = 44100
    private const val TONE1_MS = 300
    private const val TONE2_MS = 550
    private const val FREQ1 = 880.0
    private const val FREQ2 = 1174.66

    @Volatile
    private var player: MediaPlayer? = null

    /** Putar bunyi selesai bila saklarnya menyala. Tidak pernah melempar. */
    fun play(context: Context) {
        try {
            if (!Prefs(context).soundOpsComplete) return
            val wav = ensureWavFile(context) ?: return
            releasePlayer()
            val mp = MediaPlayer()
            mp.setDataSource(wav.absolutePath)
            mp.setOnCompletionListener { try { it.release() } catch (_: Exception) {} }
            mp.setOnErrorListener { p, _, _ -> try { p.release() } catch (_: Exception) {}; true }
            mp.prepare()
            player = mp
            mp.start()
        } catch (_: Exception) {
            // Suara penanda tidak boleh pernah menggagalkan operasi berkas.
        }
    }

    private fun releasePlayer() {
        try { player?.release() } catch (_: Exception) {}
        player = null
    }

    private fun ensureWavFile(context: Context): File? {
        val out = File(context.cacheDir, "pla_selesai.wav")
        if (out.exists() && out.length() > 0) return out
        return try {
            val pcm = synthesize()
            FileOutputStream(out).use { fos ->
                writeWavHeader(fos, pcm.size)
                fos.write(pcm)
            }
            out
        } catch (_: Exception) { null }
    }

    /** Dua nada sine berurutan, tiap nada menyerang cepat lalu memudar. */
    private fun synthesize(): ByteArray {
        val totalSamples = SAMPLE_RATE * (TONE1_MS + TONE2_MS) / 1000
        val bytes = ByteArray(totalSamples * 2)
        val tone1Samples = SAMPLE_RATE * TONE1_MS / 1000
        for (i in 0 until totalSamples) {
            val inTone1 = i < tone1Samples
            val idx = if (inTone1) i else i - tone1Samples
            val freq = if (inTone1) FREQ1 else FREQ2
            val toneLen = if (inTone1) tone1Samples else totalSamples - tone1Samples
            val t = idx.toDouble() / SAMPLE_RATE
            // Sampul: serangan 8 ms, lalu peluruhan eksponensial lembut.
            val attack = minOf(1.0, idx / (SAMPLE_RATE * 0.008))
            val decay = exp(-2.2 * idx / toneLen)
            val amp = 0.55 * attack * decay
            val v = (sin(2 * PI * freq * t) * amp * Short.MAX_VALUE).toInt()
                .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
            bytes[i * 2] = (v and 0xFF).toByte()
            bytes[i * 2 + 1] = ((v shr 8) and 0xFF).toByte()
        }
        return bytes
    }

    private fun writeWavHeader(out: FileOutputStream, dataSize: Int) {
        val byteRate = SAMPLE_RATE * 2
        val header = ByteArray(44)
        fun putStr(off: Int, s: String) { s.toByteArray(Charsets.US_ASCII).copyInto(header, off) }
        fun putInt(off: Int, v: Int) {
            header[off] = (v and 0xFF).toByte(); header[off + 1] = ((v shr 8) and 0xFF).toByte()
            header[off + 2] = ((v shr 16) and 0xFF).toByte(); header[off + 3] = ((v shr 24) and 0xFF).toByte()
        }
        fun putShort(off: Int, v: Int) {
            header[off] = (v and 0xFF).toByte(); header[off + 1] = ((v shr 8) and 0xFF).toByte()
        }
        putStr(0, "RIFF"); putInt(4, 36 + dataSize); putStr(8, "WAVE")
        putStr(12, "fmt "); putInt(16, 16); putShort(20, 1); putShort(22, 1)
        putInt(24, SAMPLE_RATE); putInt(28, byteRate); putShort(32, 2); putShort(34, 16)
        putStr(36, "data"); putInt(40, dataSize)
        out.write(header)
    }
}
