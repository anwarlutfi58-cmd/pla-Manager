package com.pla.manajer.util

import android.app.Service
import android.content.Intent
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.pla.manajer.AudioPlayerActivity
import com.pla.manajer.R
import java.io.File

class MusicPlaybackService : Service() {

    private lateinit var notif: NotificationHelper
    private var mediaSession: MediaSession? = null
    private var playlist: List<String> = emptyList()
    private var currentIndex = 0
    private var isShuffle = false
    private var repeatMode = 0
    private val handler = android.os.Handler(android.os.Looper.getMainLooper())

    companion object {
        const val EXTRA_PATHS = "extra_paths"
        const val EXTRA_START_INDEX = "extra_start_index"
        const val EXTRA_SHUFFLE = "extra_shuffle"
        const val EXTRA_REPEAT = "extra_repeat"
        const val CMD_PLAY_LIST = "cmd_play_list"
        const val CMD_RESUME = "cmd_resume"
    }

    override fun onCreate() {
        super.onCreate()
        notif = NotificationHelper(this)
        PlaMediaPlayer.init(this)
        setupMediaSession()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            CMD_PLAY_LIST -> {
                playlist = intent.getStringArrayListExtra(EXTRA_PATHS) ?: emptyList()
                currentIndex = intent.getIntExtra(EXTRA_START_INDEX, 0)
                isShuffle = intent.getBooleanExtra(EXTRA_SHUFFLE, false)
                repeatMode = intent.getIntExtra(EXTRA_REPEAT, 0)
                playCurrent()
            }
            CMD_RESUME -> resumeFromPause()
            NotificationHelper.ACTION_PLAY_PAUSE -> togglePlayPause()
            NotificationHelper.ACTION_NEXT -> next()
            NotificationHelper.ACTION_PREV -> prev()
            NotificationHelper.ACTION_CLOSE -> stopAndRelease()
        }
        return START_NOT_STICKY
    }

    private fun setupMediaSession() {
        mediaSession = MediaSession(this, "PlaMusicService").apply {
            setCallback(object : MediaSession.Callback() {
                override fun onPlay() { resumeFromPause() }
                override fun onPause() { pauseWithAutoHide() }
                override fun onSkipToNext() { next() }
                override fun onSkipToPrevious() { prev() }
                override fun onStop() { stopAndRelease() }
            })
            isActive = true
        }
    }

    private fun playCurrent() {
        if (playlist.isEmpty() || currentIndex !in playlist.indices) { stopAndRelease(); return }
        val file = File(playlist[currentIndex])
        if (!file.exists()) { next(); return }

        PlaMediaPlayer.play(file) {
            handler.post {
                updateSessionState(false)
                notifyStateChanged(false)
                when (repeatMode) {
                    2 -> playCurrent()
                    1 -> next()
                    0 -> if (currentIndex < playlist.size - 1) next() else pauseWithAutoHide()
                }
            }
        }
        updateSessionState(true)
        showMediaNotification(true)
        notifyStateChanged(true)
    }

    private fun resumeFromPause() {
        if (PlaMediaPlayer.isPlaying) return
        handler.removeCallbacks(autoHideRunnable)
        PlaMediaPlayer.resume()
        updateSessionState(true)
        showMediaNotification(true)
        notifyStateChanged(true)
    }

    private fun togglePlayPause() {
        if (PlaMediaPlayer.isPlaying) pauseWithAutoHide()
        else resumeFromPause()
    }

    private fun pauseWithAutoHide() {
        PlaMediaPlayer.pause()
        updateSessionState(false)
        showMediaNotification(false)
        notifyStateChanged(false)
        try { stopForeground(STOP_FOREGROUND_DETACH) } catch (_: Exception) {}
        handler.removeCallbacks(autoHideRunnable)
        handler.postDelayed(autoHideRunnable, 8_000L)
    }

    /** FIX UTAMA: SELALU pakai MediaStyle via NotificationHelper.
     *  startForeground juga pakai notifikasi MediaStyle yang SAMA, bukan notif polos. */
    private fun showMediaNotification(isPlaying: Boolean) {
        val title = PlaMediaPlayer.currentFile?.name ?: "Musik"
        // Tampilkan notifikasi MediaStyle lengkap (dengan tombol prev/play/next)
        notif.showPlayer(title, isPlaying, mediaSession)
        // Untuk foreground service, buat notifikasi dengan style yang SAMA
        if (isPlaying) {
            try {
                val n = NotificationCompat.Builder(this, NotificationHelper.CHANNEL_PLAYER)
                    .setSmallIcon(R.drawable.ic_music_note)
                    .setContentTitle(title)
                    .setContentText("Sedang diputar")
                    .setOngoing(true)
                    .setOnlyAlertOnce(true)
                    .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                    .setPriority(NotificationCompat.PRIORITY_LOW)
                    .setCategory(NotificationCompat.CATEGORY_TRANSPORT)
                    .addAction(android.R.drawable.ic_media_previous, "Sebelumnya",
                        actionPi(NotificationHelper.ACTION_PREV, 10))
                    .addAction(android.R.drawable.ic_media_pause, "Jeda",
                        actionPi(NotificationHelper.ACTION_PLAY_PAUSE, 11))
                    .addAction(android.R.drawable.ic_media_next, "Berikutnya",
                        actionPi(NotificationHelper.ACTION_NEXT, 12))
                    .setStyle(androidx.media.app.NotificationCompat.MediaStyle()
                        .setShowActionsInCompactView(0, 1, 2)
                        .setMediaSession(
                            android.support.v4.media.session.MediaSessionCompat.Token.fromToken(mediaSession!!.sessionToken)
                        ))
                    .build()
                startForeground(NotificationHelper.ID_PLAYER, n)
            } catch (_: Exception) {}
        }
    }

    private fun actionPi(action: String, reqCode: Int): android.app.PendingIntent {
        val i = Intent(this, MusicPlaybackService::class.java).apply {
            this.action = action
            setPackage(packageName)
        }
        return android.app.PendingIntent.getService(this, reqCode, i,
            android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT)
    }

    private val autoHideRunnable = Runnable {
        if (!PlaMediaPlayer.isPlaying) {
            notif.hidePlayer()
            sendBroadcast(Intent(AudioPlayerActivity.ACTION_FINISHED).apply { setPackage(packageName) })
            stopSelf()
        }
    }

    private fun notifyStateChanged(isPlaying: Boolean) {
        sendBroadcast(Intent(AudioPlayerActivity.ACTION_STATE_CHANGED).apply {
            setPackage(packageName)
            putExtra(AudioPlayerActivity.EXTRA_PLAYING, isPlaying)
            putExtra(AudioPlayerActivity.EXTRA_INDEX, currentIndex)
        })
    }

    private fun next() {
        if (playlist.isEmpty()) return
        currentIndex = if (isShuffle) playlist.indices.random()
        else if (currentIndex < playlist.size - 1) currentIndex + 1 else 0
        playCurrent()
    }

    private fun prev() {
        if (playlist.isEmpty()) return
        currentIndex = if (isShuffle) playlist.indices.random()
        else if (currentIndex > 0) currentIndex - 1 else playlist.size - 1
        playCurrent()
    }

    private fun updateSessionState(isPlaying: Boolean) {
        val state = if (isPlaying) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED
        mediaSession?.setPlaybackState(
            PlaybackState.Builder()
                .setActions(
                    PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or
                    PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_SKIP_TO_NEXT or
                    PlaybackState.ACTION_SKIP_TO_PREVIOUS or PlaybackState.ACTION_STOP
                )
                .setState(state, PlaMediaPlayer.getCurrentPosition().toLong(), 1.0f)
                .build()
        )
    }

    private fun stopAndRelease() {
        handler.removeCallbacks(autoHideRunnable)
        PlaMediaPlayer.stop()
        notif.hidePlayer()
        mediaSession?.isActive = false
        notifyStateChanged(false)
        try { stopForeground(STOP_FOREGROUND_REMOVE) } catch (_: Exception) {}
        stopSelf()
    }

    override fun onDestroy() {
        super.onDestroy()
        handler.removeCallbacksAndMessages(null)
        mediaSession?.release()
        mediaSession = null
    }

    override fun onBind(intent: Intent?): IBinder? = null
}