package com.pla.manajer.util

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import java.io.File

object PlaMediaPlayer {
    private var mediaPlayer: MediaPlayer? = null
    private var appContext: Context? = null

    private var _currentFile: File? = null
    val currentFile: File? get() = _currentFile

    private var _isPlaying: Boolean = false
    val isPlaying: Boolean get() = _isPlaying

    val audioSessionId: Int get() = mediaPlayer?.audioSessionId ?: 0

    /** Pemutar masih terpasang (belum dilepas stop()) — jeda masih
     * bisa dilanjutkan dari titik yang sama. Bila false tetapi
     * [currentFile] ada, lagu harus dimuat ulang dari antrean. */
    val isLoaded: Boolean get() = mediaPlayer != null

    var onSongChanged: (() -> Unit)? = null

    fun init(context: Context) {
        appContext = context.applicationContext
        PlaAudioFx.init(context)
        // Pemisah Suara: bila perangkat tersambung/terlepas saat lagu
        // berjalan (mis. Bluetooth baru menyambung), terapkan ulang
        // pilihan keluaran tersimpan ke pemutar yang sedang hidup.
        AudioOutputRouter.watchDeviceChanges(context.applicationContext) {
            appContext?.let { AudioOutputRouter.applyToPlayer(it, mediaPlayer) }
        }
    }

    /** Terapkan ulang pilihan keluaran Pemisah Suara ke pemutar aktif. */
    fun reapplyOutputRoute() {
        val ctx = appContext ?: return
        AudioOutputRouter.applyToPlayer(ctx, mediaPlayer)
    }

    fun play(file: File, onCompletion: () -> Unit = {}) {
        stop()
        _currentFile = file
        mediaPlayer = MediaPlayer().apply {
            setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
            )
            setDataSource(file.absolutePath)
            // Pemisah Suara: arahkan keluaran pemutar ini sesuai pilihan
            // tersimpan (Ikuti Sistem / Speaker HP / Bluetooth) sebelum
            // lagu mulai, supaya sejak nada pertama sudah di jalur yang
            // dipilih. Hanya pemutar aplikasi ini yang diatur.
            appContext?.let { AudioOutputRouter.applyToPlayer(it, this) }
            prepare()
            start()
            setOnCompletionListener {
                _isPlaying = false
                onCompletion()
            }
        }
        _isPlaying = true
        // Pasang equalizer global ke sesi audio lagu ini
        PlaAudioFx.attach(audioSessionId)
        onSongChanged?.invoke()
    }

    fun pause() {
        if (_isPlaying) {
            mediaPlayer?.pause()
            _isPlaying = false
        }
    }

    fun resume() {
        if (!_isPlaying && mediaPlayer != null) {
            mediaPlayer?.start()
            _isPlaying = true
        } else if (mediaPlayer == null && _currentFile != null) {
            play(_currentFile!!)
        }
    }

    fun stop() {
        mediaPlayer?.release()
        mediaPlayer = null
        _isPlaying = false
    }

    fun getDuration(): Int = mediaPlayer?.duration ?: 0
    fun getCurrentPosition(): Int = mediaPlayer?.currentPosition ?: 0
    fun seekTo(ms: Int) { mediaPlayer?.seekTo(ms) }
}