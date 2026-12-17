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
        // DynamicsProcessing di Android TIDAK menyediakan pengubah pita
        // pada efek yang sudah hidup — konfigurasinya hanya bisa diberi
        // saat konstruksi (terverifikasi dari sumber AOSP API 34: kelas
        // efek hanya mengekspos konstruktor + getConfig()). Karena itu
        // perubahan setelan diterapkan dengan membuat ulang efeknya;
        // kunci setelan terakhir dipakai agar pembuatan ulang hanya
        // terjadi bila setelan benar-benar berubah, dan dijadwalkan
        // dengan jeda singkat agar geseran penggeser tidak membuat
        // efek dibuat ulang berkali-kali.
        var dpKey: String? = null
        var dpRecreate: Runnable? = null
        fun hasAny(): Boolean = dp != null || eq != null || bass != null
        fun release() {
            dpRecreate?.let { mainHandler.removeCallbacks(it) }
            dpRecreate = null
            try { dp?.release() } catch (_: Throwable) {}
            try { eq?.release() } catch (_: Throwable) {}
            try { bass?.release() } catch (_: Throwable) {}
            dp = null; eq = null; bass = null
        }
    }

    private val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())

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

    /**
     * Kelompok Crossover 4-Way yang memuat satu frekuensi. Susunan
     * bawaan utuh (keputusan Lutfi 2026-12-17): Subwoofer 20–120,
     * Bass 80–250, Menengah 300–950, Tinggi 1000–20000 Hz. Semua
     * batas dapat digeser pengguna. Tumpukan 80–120 Hz antara
     * Subwoofer dan Bass memang disengaja, jadi satu pita ISO dapat
     * masuk dua kelompok sekaligus menurut frekuensi tengahnya.
     */
    fun xoGroupsFor(
        freqHz: Int,
        subTopHz: Int,
        trebleLowHz: Int,
        midLowHz: Int = 300,
        bassLowHz: Int = 80,
        bassTopHz: Int = 250
    ): List<Int> {
        val groups = mutableListOf<Int>()
        if (freqHz <= subTopHz.coerceIn(20, 150)) groups.add(0)
        if (freqHz in bassLowHz.coerceIn(20, 300)..bassTopHz.coerceIn(100, 1000)) groups.add(1)
        if (freqHz in midLowHz.coerceIn(150, 950)..(trebleLowHz.coerceIn(1000, 8000) - 50)) groups.add(2)
        if (freqHz >= trebleLowHz.coerceIn(1000, 8000)) groups.add(3)
        return groups
    }

    /**
     * Tulisan rentang satu kelompok yang jujur mengikuti batas
     * pilihan pengguna: Subwoofer 20–batas atas pilihan (mis.
     * 20–44 Hz), Bass batas bawah–batas atas pilihannya (bawaan
     * 80–250 Hz), Menengah awal pilihan–(batas bawah Tinggi
     * dikurangi 50 Hz, bawaan 300–950 Hz), Tinggi batas bawah
     * pilihan–20000 Hz.
     */
    fun xoGroupRangeLabel(
        group: Int,
        subTopHz: Int,
        trebleLowHz: Int,
        midLowHz: Int = 300,
        bassLowHz: Int = 80,
        bassTopHz: Int = 250
    ): String {
        val subTop = subTopHz.coerceIn(20, 150)
        val trebleLow = trebleLowHz.coerceIn(1000, 8000)
        val midLow = midLowHz.coerceIn(150, 950)
        val bassLow = bassLowHz.coerceIn(20, 300)
        val bassTop = bassTopHz.coerceIn(100, 1000)
        return when (group) {
            0 -> "20–$subTop Hz"
            1 -> "$bassLow–$bassTop Hz"
            2 -> "$midLow–${trebleLow - 50} Hz"
            else -> "$trebleLow–20000 Hz"
        }
    }

    /**
     * Bobot satu kelompok crossover pada satu frekuensi: 1 di
     * tengah wilayahnya, menipis ke 0 tepat di batas dalamnya, dan
     * 0 di luar wilayahnya. Dengan bobot ini volume Tinggi hanya
     * bekerja di wilayah Tinggi dan tidak menyeret pita Menengah
     * di bawah batasnya; daerah tumpukan Subwoofer/Bass yang
     * disengaja tetap menerima kedua kelompoknya.
     */
    fun xoGroupWeight(
        freqHz: Int,
        group: Int,
        subTopHz: Int,
        trebleLowHz: Int,
        midLowHz: Int = 300,
        bassLowHz: Int = 80,
        bassTopHz: Int = 250
    ): Double {
        val subTop = subTopHz.coerceIn(20, 150)
        val trebleLow = trebleLowHz.coerceIn(1000, 8000)
        val midLow = midLowHz.coerceIn(150, 950)
        val bassLow = bassLowHz.coerceIn(20, 300)
        val bassTop = bassTopHz.coerceIn(100, 1000)
        val (low, high) = when (group) {
            0 -> 20 to subTop
            1 -> bassLow to bassTop
            2 -> midLow to (trebleLow - 50)
            else -> trebleLow to 20000
        }
        if (freqHz < low || freqHz > high) return 0.0
        val taper = kotlin.math.ln(1.35)
        var weight = 1.0
        // Tepi luar (20 Hz dan 20000 Hz) tidak ditipiskan.
        if (group != 0 && low > 20) {
            weight = minOf(weight, kotlin.math.ln(freqHz.toDouble() / low) / taper)
        }
        if (group != 3 && high < 20000) {
            weight = minOf(weight, kotlin.math.ln(high.toDouble() / freqHz) / taper)
        }
        return weight.coerceIn(0.0, 1.0)
    }

    /**
     * Persen volume crossover DARI NOL menjadi dB kenaikan (cara
     * analog Bos 2026-12-17): crossover tidak ada minus/plus dan
     * tidak ada titik tengah seperti equalizer. 0 persen = 0 dB
     * (datar, tidak dinaikkan), 50 persen = +3 dB (dinaikkan
     * setengah jalan), 100 persen = +6 dB (dinaikkan penuh,
     * amplitudo dua kali), mentok 200 persen = +12 dB.
     */
    fun xoPercentToDb(percent: Int): Double =
        percent.coerceIn(0, 200) * 0.06

    /**
     * Gain akhir satu pita: penggeser pita + sumbangan Bass Boost +
     * volume kelompok crossover yang memuat pita itu. Pita daerah
     * tumpukan (bawaan 80–120 Hz) menerima JUMLAH volume Subwoofer
     * dan Bass yang menyala; bila satu kelompok mati, kelompok lain
     * yang menyala tetap bekerja sendiri. Bila semua kelompok yang
     * memuat pita itu mati, pita ditarik ke peredaman terdalam alat
     * (-24 dB). Hasil dijepit ke rentang alat -24..+24 dB. BATAS
     * JUJUR: peredaman -24 dB ini bukan pembuangan pita dari
     * campuran seperti crossover editor audio (terukur 41–66 dB).
     */
    private fun gainForDb(freqHz: Int): Float {
        val p = prefs ?: return 0f
        val groups = xoGroupsFor(
            freqHz,
            p.getEqXoSubTop(),
            p.getEqXoTrebleLow(),
            p.getEqXoMidLow(),
            p.getEqXoBassLow(),
            p.getEqXoBassTop()
        )
        // Kelompok mati hanya oleh saklarnya. Volume 0 persen
        // BUKAN mati: itu nol analog, pita datar apa adanya dan
        // tetap terdengar. Bila semua kelompok yang memuat pita
        // ini dimatikan saklarnya, pita diredam terdalam.
        val active = groups.filter { p.getEqXoOn(it) }
        if (groups.isNotEmpty() && active.isEmpty()) return -24f
        // Bass Boost tidak boleh membocorkan bunyi ke kelompok yang
        // dimatikan di daerah tumpukan.
        val bassExtra = if (active.size == groups.size)
            (p.bassBoost / 1000f) * 6f * bassWeight(freqHz) else 0f
        val xoVolume = active.sumOf { group ->
            xoGroupWeight(
                freqHz, group, p.getEqXoSubTop(), p.getEqXoTrebleLow(),
                p.getEqXoMidLow(), p.getEqXoBassLow(), p.getEqXoBassTop()
            ) * xoPercentToDb(p.getEqXoVolumePercent(group))
        }
        return (p.getEqLevel(freqHz) + bassExtra + xoVolume.toFloat())
            .coerceIn(-24f, 24f)
    }

    @Synchronized
    fun attach(sessionId: Int, packageName: String? = null): Boolean {
        if (sessionId < 0) return false
        // GERBANG SAKLAR: mesin ini hanya boleh menempel bila saklar
        // Equalizer Global (Prefs.eqEnabled) MENYALA. Dulu attach()
        // dipanggil PlaMediaPlayer pada SETIAP lagu tanpa memeriksa
        // saklar, jadi objek DynamicsProcessing + Limiter + BassBoost
        // selalu dibuat dan ditempelkan ke sesi pemutar walau pengguna
        // tidak pernah menyalakan equalizer — aktivasi diam-diam.
        // Sekarang saklar mati = tidak ada satu pun objek efek dari
        // mesin ini yang menempel, di sesi mana pun.
        if (prefs?.eqEnabled != true) return false
        // CEGAH PROSES DOBEL untuk bunyi aplikasi sendiri: sesi pemutar
        // internal datang lewat PlaAudioFx dengan packageName null.
        // Bila sesi campuran global (0) sudah menempel, bunyi pemutar
        // sudah diproses di sana — menempel lagi di sesinya sendiri
        // berarti satu lagu melewati dua rantai yang sama.
        if (sessionId != 0 && packageName == null && sessions.containsKey(0)) return false
        if (packageName != null) sessionPackages[sessionId] = packageName
        sessions[sessionId]?.let { applyTo(it); return true }
        val fx = SessionFx(sessionId)
        if (usesDynamicsProcessing()) {
            fx.dp = tryCreateDynamicsProcessing(sessionId)
            if (fx.dp != null) fx.dpKey = dpSettingsKey()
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
            val preEq = DynamicsProcessing.Eq(true, true, ISO_FREQS.size)
            ISO_FREQS.forEachIndexed { i, freq ->
                preEq.setBand(i, DynamicsProcessing.EqBand(true, freq.toFloat(), gainForDb(freq)))
            }
            val builder = DynamicsProcessing.Config.Builder(
                DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION,
                2,
                true, ISO_FREQS.size,
                false, 1,
                false, 1,
                true
            )
            builder.setPreEqAllChannelsTo(preEq)
            // Limiter pengaman ujung rantai: ambang -1 dB, rasio 10,
            // tanpa makeup gain — mencegah pecah tanpa memotong kasar.
            // Waktu lepas 250 ms (dulu 60 ms): lepas 60 ms terlalu cepat
            // sehingga gain menekan-lalu-lepas mengikuti hentakan bass
            // dan keras suara terdengar bergelombang/memompa; 250 ms
            // melepaskan gain dengan halus tanpa denyut.
            builder.setLimiterAllChannelsTo(
                DynamicsProcessing.Limiter(true, true, 0, 1f, 250f, 10f, -1f, 0f)
            )
            DynamicsProcessing(0, sessionId, builder.build())
        } catch (_: Throwable) {
            null
        }
    }

    /** Kunci setelan yang menentukan isi konfigurasi DP. */
    private fun dpSettingsKey(): String {
        val p = prefs ?: return ""
        return ISO_FREQS.joinToString(",") { gainForDb(it).toString() } + "|" + p.bassBoost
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
                val key = dpSettingsKey()
                if (fx.dpKey != key) {
                    // Setelan berubah: jadwalkan pembuatan ulang efek
                    // (satu-satunya cara mengubah pita DP yang hidup),
                    // digabung dalam jeda 150 ms agar geseran penggeser
                    // yang cepat tidak memicu pembuatan beruntun.
                    fx.dpRecreate?.let { mainHandler.removeCallbacks(it) }
                    val sessionId = fx.sessionId
                    val task = Runnable {
                        synchronized(GlobalFxEngine) {
                            if (sessions[sessionId] === fx) {
                                try { fx.dp?.release() } catch (_: Throwable) {}
                                fx.dp = tryCreateDynamicsProcessing(sessionId)
                                fx.dpKey = dpSettingsKey()
                                try { fx.dp?.setEnabled(prefs?.eqEnabled == true) } catch (_: Throwable) {}
                                if (fx.dp == null && fx.eq == null) {
                                    fx.eq = try { Equalizer(0, sessionId) } catch (_: Throwable) { null }
                                    applyTo(fx)
                                }
                            }
                        }
                    }
                    fx.dpRecreate = task
                    mainHandler.postDelayed(task, 150)
                }
                try { dp.setEnabled(enabled) } catch (_: Throwable) {}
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
                // Efek BassBoost perangkat bekerja di luar gain pita;
                // bila kelompok Subwoofer DAN Bass crossover sama-sama
                // mati, efek ini ikut dimatikan agar suara rendah tidak
                // bocor melewati kelompok yang dimatikan pengguna.
                bass.enabled = enabled && p.bassBoost > 0 &&
                    p.getEqXoOn(0) && p.getEqXoOn(1)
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

    /**
     * Segarkan (permintaan Lutfi 2026-12-11): pasang ulang efek
     * dengan setelan sekarang ke semua sesi yang sedang aktif —
     * sesi campuran global (0) ditempel lagi bila belum menempel,
     * dan setiap sesi aplikasi lain yang dikenal (dari siaran OPEN)
     * dilepas lalu ditempeli ulang dari nol, supaya aplikasi yang
     * baru mulai memutar atau yang efeknya belum menempel ikut
     * terproses. Catatan jujur: Android tidak mengizinkan aplikasi
     * mencacah sesi audio aplikasi lain; sesi yang bisa disegarkan
     * adalah sesi global + sesi yang pernah menyiarkan OPEN ke
     * layanan. Mengembalikan jumlah sesi yang menempel sesudahnya,
     * atau -1 bila equalizer sedang mati (tidak menyalakan diam-diam).
     */
    @Synchronized
    fun refreshAttachedSessions(): Int {
        if (prefs?.eqEnabled != true) return -1
        val known = sessionPackages.toMap()
        sessions.values.forEach { it.release() }
        sessions.clear()
        sessionPackages.clear()
        attach(0)
        for ((sessionId, pkg) in known) {
            if (sessionId != 0) attach(sessionId, pkg)
        }
        applyAll()
        return sessions.size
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
