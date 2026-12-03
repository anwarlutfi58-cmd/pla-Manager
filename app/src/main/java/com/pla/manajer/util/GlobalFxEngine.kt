package com.pla.manajer.util

import android.content.Context
import android.media.audiofx.BassBoost
import android.media.audiofx.DynamicsProcessing
import android.media.audiofx.Equalizer
import android.os.Build

/**
 * Mesin equalizer GLOBAL yang sesungguhnya.
 *
 * Keadaan sebelumnya (terbukti dari kode lama): PlaAudioFx hanya menempel
 * ke sesi pemutar internal aplikasi sendiri (PlaMediaPlayer), dan layanan
 * latar depannya hanya menampilkan notifikasi tanpa menempelkan efek ke
 * mana pun — karena itu YouTube/Spotify/dll. tidak pernah terpengaruh.
 *
 * Cara menempel yang benar, diterapkan di sini:
 * 1. Sesi campuran global (audio session 0) ditempeli saat layanan jalan.
 * 2. Setiap aplikasi yang mulai memutar akan menyiarkan
 *    ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION; layanan (GlobalEqualizer-
 *    Service) menangkapnya dan menempelkan efek dengan setelan yang sama
 *    ke sesi itu, lalu melepasnya saat sesi ditutup (aksi CLOSE).
 * 3. Mesin utama: DynamicsProcessing (API 28+) — EQ 32 pita persis
 *    frekuensi ISO yang diatur pengguna di layar Equalizer Global,
 *    ditambah Limiter pengaman di ujung rantai. Bass Boost diterapkan
 *    sebagai kurva rak rendah yang menipis bertahap (bukan tambahan
 *    datar) agar bass tetap halus.
 * 4. Cadangan untuk API < 28: audiofx Equalizer bawaan perangkat
 *    (jumlah pitanya tergantung perangkat, biasanya 5) + BassBoost,
 *    dengan pemetaan frekuensi terdekat seperti cara lama.
 *
 * Setelan selalu dibaca dari Prefs yang sama (eqEnabled, 32 pita,
 * bassBoost), jadi semua sesi berbagi setelan yang sama dan tersimpan.
 *
 * BATAS JUJUR: sebagian ROM/HP membatasi efek sesi 0 dan efek antar-
 * aplikasi untuk aplikasi pihak ketiga; keberhasilan pada perangkat
 * tertentu hanya terbukti saat diuji di perangkat itu.
 */
object GlobalFxEngine {

    val ISO_FREQS = intArrayOf(
        20, 25, 31, 39, 49, 61, 76, 95, 119, 149, 186, 232, 290, 362, 453, 566,
        707, 883, 1100, 1380, 1720, 2150, 2690, 3360, 4200, 5250, 6560, 8200,
        10250, 12810, 16010, 20000
    )

    private class SessionFx(val sessionId: Int) {
        var dp: DynamicsProcessing? = null
        var eq: Equalizer? = null
        var bass: BassBoost? = null
        fun hasAny(): Boolean = dp != null || eq != null || bass != null
        fun release() {
            try { dp?.release() } catch (_: Throwable) {}
            try { eq?.release() } catch (_: Throwable) {}
            try { bass?.release() } catch (_: Throwable) {}
            dp = null; eq = null; bass = null
        }
    }

    private val sessions = LinkedHashMap<Int, SessionFx>()
    private val sessionPackages = HashMap<Int, String>()
    @Volatile
    private var prefs: Prefs? = null

    fun init(context: Context) {
        if (prefs == null) prefs = Prefs(context.applicationContext)
    }

    fun usesDynamicsProcessing(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P

    fun engineLabel(): String =
        if (usesDynamicsProcessing()) "DynamicsProcessing 32 pita + Limiter"
        else "Equalizer bawaan perangkat (cadangan, pita terbatas)"

    /** Bobot rak rendah Bass Boost per frekuensi: menipis bertahap. */
    private fun bassWeight(freqHz: Int): Float = when {
        freqHz <= 31 -> 1.0f
        freqHz <= 44 -> 0.9f
        freqHz <= 61 -> 0.8f
        freqHz <= 80 -> 0.65f
        freqHz <= 119 -> 0.45f
        freqHz <= 149 -> 0.3f
        freqHz <= 186 -> 0.15f
        else -> 0f
    }

    /** Gain akhir satu pita: setelan pengguna + sumbangan Bass Boost. */
    private fun gainForDb(freqHz: Int): Float {
        val p = prefs ?: return 0f
        val bassExtra = (p.bassBoost / 1000f) * 6f * bassWeight(freqHz)
        return (p.getEqLevel(freqHz) + bassExtra).coerceIn(-24f, 24f)
    }

    @Synchronized
    fun attach(sessionId: Int, packageName: String? = null): Boolean {
        if (sessionId < 0) return false
        if (packageName != null) sessionPackages[sessionId] = packageName
        sessions[sessionId]?.let { applyTo(it); return true }
        val fx = SessionFx(sessionId)
        if (usesDynamicsProcessing()) {
            fx.dp = tryCreateDynamicsProcessing(sessionId)
        }
        if (fx.dp == null) {
            fx.eq = try {
                Equalizer(0, sessionId)
            } catch (_: Throwable) {
                null
            }
        }
        fx.bass = try {
            BassBoost(0, sessionId)
        } catch (_: Throwable) {
            null
        }
        if (!fx.hasAny()) return false
        sessions[sessionId] = fx
        applyTo(fx)
        return true
    }

    private fun tryCreateDynamicsProcessing(sessionId: Int): DynamicsProcessing? {
        return try {
            val preEq = DynamicsProcessing.Eq(true, true, 0f)
            ISO_FREQS.forEachIndexed { i, freq ->
                preEq.setBand(i, DynamicsProcessing.EqBand(true, freq.toFloat(), gainForDb(freq)))
            }
            val builder = DynamicsProcessing.Config.Builder(
                DynamicsProcessing.VARIANT_FAVORABLE_FREQUENCY_RESOLUTION,
                2,
                true, ISO_FREQS.size,
                false, 1,
                false, 1,
                true
            )
            builder.setPreEqAllChannelsTo(preEq)
            // Limiter pengaman ujung rantai: ambang -1 dB, rasio 10,
            // tanpa makeup gain — mencegah pecah tanpa memotong kasar.
            builder.setLimiterAllChannelsTo(
                DynamicsProcessing.Limiter(true, true, 0, 1f, 60f, 10f, -1f, 0f)
            )
            DynamicsProcessing(0, sessionId, builder.build())
        } catch (_: Throwable) {
            null
        }
    }

    @Synchronized
    fun applyAll() {
        sessions.values.forEach { applyTo(it) }
    }

    private fun applyTo(fx: SessionFx) {
        val p = prefs ?: return
        val enabled = p.eqEnabled
        try {
            fx.dp?.let { dp ->
                dp.setEnabled(enabled)
                if (enabled) {
                    ISO_FREQS.forEachIndexed { i, freq ->
                        try {
                            dp.setPreEqBandAllChannelsTo(
                                i,
                                DynamicsProcessing.EqBand(true, freq.toFloat(), gainForDb(freq))
                            )
                        } catch (_: Throwable) {
                        }
                    }
                }
            }
        } catch (_: Throwable) {
        }
        try {
            fx.eq?.let { eq ->
                eq.enabled = enabled
                if (enabled) {
                    val n = eq.numberOfBands.toInt()
                    val range = eq.bandLevelRange
                    for (i in 0 until n) {
                        val centerHz = try { eq.getCenterFreq(i.toShort()) / 1000 } catch (_: Throwable) { 0 }
                        val nearest = ISO_FREQS.minByOrNull { kotlin.math.abs(it - centerHz) } ?: ISO_FREQS[0]
                        val levelMb = (gainForDb(nearest) * 100).toInt()
                            .coerceIn(range[0].toInt(), range[1].toInt()).toShort()
                        try { eq.setBandLevel(i.toShort(), levelMb) } catch (_: Throwable) {}
                    }
                }
            }
        } catch (_: Throwable) {
        }
        try {
            fx.bass?.let { bass ->
                bass.enabled = enabled && p.bassBoost > 0
                if (bass.strengthSupported) {
                    try { bass.setStrength(p.bassBoost.toShort()) } catch (_: Throwable) {}
                }
            }
        } catch (_: Throwable) {
        }
    }

    @Synchronized
    fun releaseSession(sessionId: Int) {
        sessions.remove(sessionId)?.release()
        sessionPackages.remove(sessionId)
    }

    @Synchronized
    fun releaseAll() {
        sessions.values.forEach { it.release() }
        sessions.clear()
        sessionPackages.clear()
    }

    @Synchronized
    fun isAttached(sessionId: Int): Boolean = sessions.containsKey(sessionId)

    /** Jumlah sesi aplikasi LAIN yang sedang ditempeli (di luar sesi 0). */
    @Synchronized
    fun externalSessionCount(): Int = sessions.keys.count { it != 0 }

    @Synchronized
    fun attachedPackages(): List<String> =
        sessionPackages.entries.filter { it.key != 0 }.map { it.value }.distinct()

    @Synchronized
    fun globalMixAttached(): Boolean = sessions.containsKey(0)

    fun bandCount(): Int = if (usesDynamicsProcessing()) ISO_FREQS.size else probeBands()?.first ?: 5

    fun bandLevelRange(): ShortArray = probeBands()?.second ?: shortArrayOf(-1500, 1500)

    fun centerFreqHz(band: Int): Int =
        if (usesDynamicsProcessing()) ISO_FREQS.getOrElse(band) { 0 }
        else probeCenterFreq(band)

    private var probeCache: Pair<Int, ShortArray>? = null

    private fun probeBands(): Pair<Int, ShortArray>? {
        if (usesDynamicsProcessing()) return ISO_FREQS.size to shortArrayOf(-1500, 1500)
        probeCache?.let { return it }
        val result = try {
            val probe = Equalizer(0, 0)
            val pair = probe.numberOfBands.toInt() to probe.bandLevelRange
            try { probe.release() } catch (_: Throwable) {}
            pair
        } catch (_: Throwable) {
            null
        }
        if (result != null) probeCache = result
        return result
    }

    private fun probeCenterFreq(band: Int): Int {
        return try {
            val probe = Equalizer(0, 0)
            val hz = probe.getCenterFreq(band.toShort()) / 1000
            try { probe.release() } catch (_: Throwable) {}
            hz
        } catch (_: Throwable) {
            ISO_FREQS.getOrElse(band) { 0 }
        }
    }
}
