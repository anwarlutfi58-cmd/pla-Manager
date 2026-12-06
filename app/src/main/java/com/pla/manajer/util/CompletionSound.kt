package com.pla.manajer.util

import android.content.Context
import android.media.MediaPlayer
import java.io.File
import java.io.FileOutputStream
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

/**
 * Suara penanda SELESAI operasi (permintaan Lutfi 2026-12-05,
 * bunyinya diganti 2026-12-06): satu bunyi yang sama untuk SEMUA
 * operasi yang berhasil — berkas, aplikasi, arsip, editor, unduhan,
 * penyambungan ADB, dan lainnya.
 *
 * Bunyi BARU meniru gaya suara penyelesaian komputer klasik:
 * arpeggio C mayor naik empat nada (C5 523,25 Hz → E5 659,25 Hz →
 * G5 783,99 Hz → C6 1046,50 Hz) yang diakhiri akord penutup lembut
 * (C4 + G4 + E5) di bawah nada terakhir, total ±1,05 detik. Setiap
 * nada punya harmonik lembut (nada dasar + oktaf + kuint di atasnya)
 * dengan serangan halus dan ekor memudar, jadi terdengar seperti
 * bunyi sistem desktop — bukan lagi dua nada polos seperti dulu.
 *
 * Bunyinya tetap DISINTESIS sendiri di dalam aplikasi dan ditulis
 * sebagai berkas WAV ke folder cache. Tidak ada berkas suara
 * berhak cipta dan tidak ada unduhan. Saklarnya adalah
 * Prefs.soundOpsComplete ("Suara Selesai Operasi Berkas" di
 * Pengaturan > Suara dan Equalizer), bawaan menyala.
 */
object CompletionSound {

    private const val SAMPLE_RATE = 44100
    private const val TOTAL_MS = 1050

    /** Satu bunyi dalam rangkaian nada selesai. */
    private data class ToneEvent(
        val startMs: Int,
        val freq: Double,
        val gain: Double,
        val tauMs: Double,
        val soft: Boolean
    )

    // Rangkaian nada selesai: empat nada arpeggio naik, lalu akord
    // penutup lembut (soft) yang mulai bersama nada terakhir.
    private val EVENTS = listOf(
        ToneEvent(0, 523.25, 0.50, 200.0, false),
        ToneEvent(130, 659.25, 0.50, 200.0, false),
        ToneEvent(260, 783.99, 0.50, 220.0, false),
        ToneEvent(390, 1046.50, 0.55, 300.0, false),
        ToneEvent(390, 261.63, 0.16, 320.0, true),
        ToneEvent(390, 392.00, 0.13, 320.0, true),
        ToneEvent(390, 659.25, 0.11, 320.0, true)
    )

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
        // Nama berkas diberi versi (v2) supaya cache bunyi LAMA di HP
        // yang sudah terpasang tidak terus dipakai sesudah bunyinya
        // diganti — berkas baru terbentuk pada putaran pertama.
        val out = File(context.cacheDir, "pla_selesai_v2.wav")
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

    /**
     * Sintesis rangkaian nada selesai: semua [EVENTS] dijumlahkan
     * dalam satu buffer. Tiap nada = nada dasar + dua harmonik
     * (oktaf 0,32 dan nada ketiga 0,10; untuk nada akord lembut
     * harmoniknya separuhnya), sampul serangan 10 ms lalu peluruhan
     * eksponensial mengikuti tau nada itu. Sesudah semua nada
     * dijumlah, ujung 60 ms terakhir diheningkan bertahap dan puncak
     * keseluruhan dinormalkan ke 0,72 amplitudo penuh supaya tidak
     * ada potongan kasar (clipping).
     */
    private fun synthesize(): ByteArray {
        val totalSamples = SAMPLE_RATE * TOTAL_MS / 1000
        val acc = DoubleArray(totalSamples)
        val attackSamples = SAMPLE_RATE * 10 / 1000
        for (ev in EVENTS) {
            val start = SAMPLE_RATE * ev.startMs / 1000
            val h2 = if (ev.soft) 0.16 else 0.32
            val h3 = if (ev.soft) 0.05 else 0.10
            var i = start
            while (i < totalSamples) {
                val n = i - start
                val t = n.toDouble() / SAMPLE_RATE
                val attack = minOf(1.0, n.toDouble() / attackSamples)
                val env = ev.gain * attack * exp(-1000.0 * t / ev.tauMs)
                acc[i] += env * (sin(2 * PI * ev.freq * t) +
                    h2 * sin(2 * PI * 2 * ev.freq * t) +
                    h3 * sin(2 * PI * 3 * ev.freq * t))
                i++
            }
        }
        // Ujung diheningkan bertahap 60 ms terakhir.
        val fadeSamples = SAMPLE_RATE * 60 / 1000
        for (i in (totalSamples - fadeSamples) until totalSamples) {
            acc[i] *= (totalSamples - i).toDouble() / fadeSamples
        }
        // Normalkan puncak ke 0,72.
        var peak = 0.0
        for (v in acc) { val a = kotlin.math.abs(v); if (a > peak) peak = a }
        val scale = if (peak > 0.0) 0.72 / peak else 0.0
        val bytes = ByteArray(totalSamples * 2)
        for (i in 0 until totalSamples) {
            val v = (acc[i] * scale * Short.MAX_VALUE).toInt()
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
