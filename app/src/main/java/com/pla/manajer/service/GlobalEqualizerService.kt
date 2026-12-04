package com.pla.manajer.service

import android.app.*
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.audiofx.AudioEffect
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.pla.manajer.R
import com.pla.manajer.ui.GlobalEqualizerActivity
import com.pla.manajer.util.GlobalFxEngine
import com.pla.manajer.util.Prefs

/**
 * Layanan latar depan Equalizer Global.
 *
 * DULU layanan ini hanya menampilkan notifikasi — tidak menempelkan
 * efek ke mana pun, sehingga aplikasi lain tidak terpengaruh. SEKARANG
 * layanan inilah yang menjalankan cara menempel yang benar:
 * 1. Menempelkan mesin GlobalFxEngine ke sesi campuran global (0).
 * 2. Mendaftarkan penerima siaran ACTION_OPEN_AUDIO_EFFECT_CONTROL_
 *    SESSION: setiap aplikasi yang mulai memutar (YouTube, Spotify,
 *    dll.) ditempeli efek dengan setelan yang sama; saat sesinya
 *    ditutup (aksi CLOSE), efek di sesi itu dilepas.
 * 3. Notifikasi mempunyai tombol "Matikan Equalizer" untuk berhenti
 *    dari mana pun.
 */
class GlobalEqualizerService : Service() {
    private val CHANNEL_ID = "global_eq_channel"
    private val NOTIF_ID = 4444

    companion object {
        const val ACTION_STOP = "com.pla.manajer.action.STOP_GLOBAL_EQ"
    }

    private var receiverRegistered = false

    private val sessionReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent == null) return
            val sessionId = intent.getIntExtra(AudioEffect.EXTRA_AUDIO_SESSION, -1)
            if (sessionId <= 0) return
            when (intent.action) {
                AudioEffect.ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION -> {
                    val pkg = intent.getStringExtra(AudioEffect.EXTRA_PACKAGE_NAME)
                    // Sesi pemutar internal ditangani PlaMediaPlayer lewat
                    // PlaAudioFx; di sini khusus aplikasi lain.
                    if (pkg != packageName) {
                        GlobalFxEngine.attach(sessionId, pkg)
                        refreshNotification()
                    }
                }
                AudioEffect.ACTION_CLOSE_AUDIO_EFFECT_CONTROL_SESSION -> {
                    GlobalFxEngine.releaseSession(sessionId)
                    refreshNotification()
                }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        GlobalFxEngine.init(this)
        startForeground(NOTIF_ID, buildNotification())
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            try { Prefs(this).eqEnabled = false } catch (_: Throwable) {}
            GlobalFxEngine.releaseAll()
            stopSelf()
            return START_NOT_STICKY
        }
        // Tempel ke sesi campuran global (0) — menjangkau pemutaran yang
        // tidak menyiarkan sesi efeknya sendiri.
        GlobalFxEngine.attach(0)
        // SATU LAGU SATU RANTAI: bunyi pemutar internal aplikasi ini
        // mulai sekarang diproses di sesi campuran global (0) ini saja.
        // Lepas tempelan di sesi pemutarnya sendiri bila masih ada,
        // supaya tidak melewati dua rantai yang sama.
        try { com.pla.manajer.util.PlaAudioFx.release() } catch (_: Throwable) {}
        registerSessionReceiver()
        refreshNotification()
        return START_STICKY
    }

    private fun registerSessionReceiver() {
        if (receiverRegistered) return
        val filter = IntentFilter().apply {
            addAction(AudioEffect.ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION)
            addAction(AudioEffect.ACTION_CLOSE_AUDIO_EFFECT_CONTROL_SESSION)
        }
        try {
            ContextCompat.registerReceiver(
                this,
                sessionReceiver,
                filter,
                ContextCompat.RECEIVER_EXPORTED
            )
            receiverRegistered = true
        } catch (_: Throwable) {
            try {
                @Suppress("UnspecifiedRegisterReceiverFlag")
                registerReceiver(sessionReceiver, filter)
                receiverRegistered = true
            } catch (_: Throwable) {
            }
        }
    }

    private fun buildNotification(): Notification {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(CHANNEL_ID, "Equalizer Global", NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }

        val openIntent = Intent(this, GlobalEqualizerActivity::class.java)
        val openPi = PendingIntent.getActivity(this, 0, openIntent, PendingIntent.FLAG_IMMUTABLE)

        val stopIntent = Intent(this, GlobalEqualizerService::class.java).setAction(ACTION_STOP)
        val stopPi = PendingIntent.getService(this, 1, stopIntent, PendingIntent.FLAG_IMMUTABLE)

        val external = GlobalFxEngine.externalSessionCount()
        val text = "Mesin ${GlobalFxEngine.engineLabel()}. " +
            "Sesi global ${if (GlobalFxEngine.globalMixAttached()) "menempel" else "belum menempel"}; " +
            "$external sesi aplikasi lain sedang ditempeli."

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Equalizer Global Aktif")
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setSmallIcon(R.drawable.ic_music_note)
            .setContentIntent(openPi)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Matikan Equalizer", stopPi)
            .setOngoing(true)
            .build()
    }

    private fun refreshNotification() {
        try {
            getSystemService(NotificationManager::class.java).notify(NOTIF_ID, buildNotification())
        } catch (_: Throwable) {
        }
    }

    override fun onDestroy() {
        if (receiverRegistered) {
            try { unregisterReceiver(sessionReceiver) } catch (_: Throwable) {}
            receiverRegistered = false
        }
        GlobalFxEngine.releaseAll()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
