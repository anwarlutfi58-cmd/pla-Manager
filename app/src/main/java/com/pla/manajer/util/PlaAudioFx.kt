package com.pla.manajer.util

import android.content.Context

/**
 * Equalizer GLOBAL — pintu masuk lama yang dipertahankan agar pemanggil
 * yang ada (PlaMediaPlayer, SettingsActivity, GlobalEqualizerActivity)
 * tidak berubah. Pekerjaan sesungguhnya kini dilakukan GlobalFxEngine:
 *
 * DULU kelas ini menempelkan audiofx Equalizer HANYA ke sesi pemutar
 * internal aplikasi sendiri — itulah sebabnya equalizer "global" tidak
 * pernah memengaruhi aplikasi lain. SEKARANG penempelan dikelola
 * GlobalFxEngine: mesin DynamicsProcessing 32 pita + Limiter (API 28+)
 * atau Equalizer bawaan sebagai cadangan, ditempel ke sesi campuran
 * global (0), ke sesi aplikasi lain yang mulai memutar (lewat siaran
 * ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION yang ditangkap
 * GlobalEqualizerService), dan ke sesi pemutar internal aplikasi ini.
 */
object PlaAudioFx {
    private var attachedSession = -1
    private lateinit var prefs: Prefs

    fun init(context: Context) {
        if (!::prefs.isInitialized) prefs = Prefs(context.applicationContext)
        GlobalFxEngine.init(context)
    }

    fun attach(sessionId: Int) {
        if (sessionId <= 0) return
        // SAKLAR MATI = TIDAK MENEMPEL SAMA SEKALI. Dulu attach() ini
        // dipanggil PlaMediaPlayer pada setiap lagu tanpa syarat, jadi
        // mesin global (DynamicsProcessing 32 pita + Limiter + BassBoost)
        // selalu dibuat dan ditempelkan ke sesi pemutar walau saklar
        // Equalizer Global tidak pernah dinyalakan pengguna. Sekarang:
        // saklar mati → putar bersih, dan sisa tempelan lama dilepas.
        if (!prefs.eqEnabled) {
            release()
            return
        }
        // SATU LAGU SATU RANTAI: bila sesi campuran global (0) sudah
        // menempel (layanan Equalizer Global berjalan), bunyi pemutar
        // diproses di sana — jangan ditempeli lagi di sesinya sendiri.
        if (GlobalFxEngine.globalMixAttached()) {
            release()
            return
        }
        if (attachedSession == sessionId && GlobalFxEngine.isAttached(sessionId)) {
            applyAll()
            return
        }
        if (attachedSession > 0 && attachedSession != sessionId) {
            GlobalFxEngine.releaseSession(attachedSession)
        }
        attachedSession = sessionId
        GlobalFxEngine.attach(sessionId)
    }

    fun applyAll() {
        // Saklar mati berarti tidak boleh ada tempelan mesin global di
        // mana pun — bukan hanya dinonaktifkan, tetapi dilepas.
        if (!prefs.eqEnabled) {
            GlobalFxEngine.releaseAll()
            attachedSession = -1
            return
        }
        GlobalFxEngine.applyAll()
    }

    /** Pemetaan pita perangkat ke frekuensi ISO terdekat (dipakai cadangan). */
    fun mapBandToFreq(bandIndex: Int, totalBands: Int): Int {
        val iso = GlobalFxEngine.ISO_FREQS
        val centerHz = centerFreqHz(bandIndex)
        if (centerHz > 0) return iso.minByOrNull { kotlin.math.abs(it - centerHz) } ?: iso[0]
        val idx = ((bandIndex.toFloat() / maxOf(1, totalBands - 1)) * (iso.size - 1)).toInt()
            .coerceIn(0, iso.size - 1)
        return iso[idx]
    }

    fun numberOfBands(): Int = GlobalFxEngine.bandCount()

    fun bandLevelRange(): ShortArray? = GlobalFxEngine.bandLevelRange()

    fun centerFreqHz(band: Int): Int = GlobalFxEngine.centerFreqHz(band)

    fun release() {
        if (attachedSession > 0) GlobalFxEngine.releaseSession(attachedSession)
        attachedSession = -1
    }
}
