package com.pla.manajer.util

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.session.MediaSession
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.support.v4.media.session.MediaSessionCompat
import androidx.core.app.NotificationCompat
import androidx.media.app.NotificationCompat.MediaStyle
import com.pla.manajer.AudioPlayerActivity
import com.pla.manajer.R

class NotificationHelper(private val context: Context) {

    companion object {
        const val CHANNEL_PLAYER = "pla_player_channel"
        const val CHANNEL_EDIT   = "pla_edit_channel"
        const val CHANNEL_FILE   = "pla_file_channel"
        const val CHANNEL_PAIRING = "pla_pairing_channel"
        const val ID_PLAYER = 1001
        const val ID_EDIT   = 1002
        const val ID_FILE   = 1003
        const val ACTION_PREV       = "com.pla.manajer.NOTIF_PREV"
        const val ACTION_PLAY_PAUSE = "com.pla.manajer.NOTIF_PLAY_PAUSE"
        const val ACTION_NEXT       = "com.pla.manajer.NOTIF_NEXT"
        const val ACTION_CLOSE      = "com.pla.manajer.NOTIF_CLOSE"
    }

    private val manager = context.getSystemService(NotificationManager::class.java)
    private val handler = Handler(Looper.getMainLooper())

    init { createChannels() }

    private fun createChannels() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val player = NotificationChannel(CHANNEL_PLAYER, "Pemutar Musik", NotificationManager.IMPORTANCE_LOW).apply { description = "Kontrol pemutar musik"; setShowBadge(false); lockscreenVisibility = android.app.Notification.VISIBILITY_PUBLIC }
            val edit = NotificationChannel(CHANNEL_EDIT, "Proses Edit", NotificationManager.IMPORTANCE_LOW).apply { description = "Notifikasi saat mengedit"; setShowBadge(false) }
            val file = NotificationChannel(CHANNEL_FILE, "Operasi File", NotificationManager.IMPORTANCE_DEFAULT).apply { description = "Notifikasi operasi file"; setShowBadge(false) }
            val pairing = NotificationChannel(CHANNEL_PAIRING, "Penyambungan Pemisah Suara", NotificationManager.IMPORTANCE_HIGH).apply { description = "Kolom kode dan hasil penyambungan ADB Pemisah Suara"; setShowBadge(false) }
            manager.createNotificationChannels(listOf(player, edit, file, pairing))
        }
    }

    /** Notifikasi MediaStyle dengan durasi */
    fun showPlayer(title: String, isPlaying: Boolean, mediaSession: MediaSession?, duration: Int = 0, position: Int = 0) {
        val prevPi = actionPi(ACTION_PREV, 10)
        val playPi = actionPi(ACTION_PLAY_PAUSE, 11)
        val nextPi = actionPi(ACTION_NEXT, 12)
        val closePi = actionPi(ACTION_CLOSE, 13)

        val openPi = PendingIntent.getActivity(context, 14, Intent(context, AudioPlayerActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

        val contentText = if (isPlaying && duration > 0) "${formatTime(position)} / ${formatTime(duration)}" else if (isPlaying) "Sedang diputar" else "Dijeda"

        val notifBuilder = NotificationCompat.Builder(context, CHANNEL_PLAYER)
            .setSmallIcon(R.drawable.ic_music_note)
            .setContentTitle(title)
            .setContentText(contentText)
            .setContentIntent(openPi)
            .setOngoing(isPlaying)
            .setOnlyAlertOnce(true)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_TRANSPORT)
            .addAction(android.R.drawable.ic_media_previous, "Sebelumnya", prevPi)
            .addAction(if (isPlaying) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play, if (isPlaying) "Jeda" else "Putar", playPi)
            .addAction(android.R.drawable.ic_media_next, "Berikutnya", nextPi)

        val style = MediaStyle().setShowActionsInCompactView(0, 1, 2).setCancelButtonIntent(closePi)
        if (mediaSession != null) {
            style.setMediaSession(MediaSessionCompat.Token.fromToken(mediaSession.sessionToken))
        }
        notifBuilder.setStyle(style)
        manager.notify(ID_PLAYER, notifBuilder.build())
    }

    private fun actionPi(action: String, reqCode: Int): PendingIntent {
        val i = Intent(context, MusicPlaybackService::class.java).apply { this.action = action; setPackage(context.packageName) }
        return PendingIntent.getService(context, reqCode, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    private fun formatTime(ms: Int): String { val s = ms / 1000; return String.format("%02d:%02d", s / 60, s % 60) }

    fun hidePlayer() { manager.cancel(ID_PLAYER) }
    fun scheduleHidePlayer(delayMs: Long = 5 * 60 * 1000L, hideRunnable: Runnable) { handler.removeCallbacks(hideRunnable); handler.postDelayed(hideRunnable, delayMs) }
    fun cancelScheduledHide(hideRunnable: Runnable) { handler.removeCallbacks(hideRunnable) }

    fun showEdit(title: String, message: String) {
        manager.notify(ID_EDIT, NotificationCompat.Builder(context, CHANNEL_EDIT).setSmallIcon(R.drawable.ic_music_note).setContentTitle(title).setContentText(message).setOngoing(true).setOnlyAlertOnce(true).setPriority(NotificationCompat.PRIORITY_LOW).build())
    }
    fun hideEdit() { manager.cancel(ID_EDIT) }

    fun showFile(title: String, message: String, autoHideMs: Long = 3000L) {
        manager.notify(ID_FILE, NotificationCompat.Builder(context, CHANNEL_FILE).setSmallIcon(R.drawable.ic_file).setContentTitle(title).setContentText(message).setAutoCancel(true).setOnlyAlertOnce(true).setPriority(NotificationCompat.PRIORITY_DEFAULT).build())
        if (autoHideMs > 0) handler.postDelayed({ manager.cancel(ID_FILE) }, autoHideMs)
    }
    fun hideFile() { manager.cancel(ID_FILE) }
}