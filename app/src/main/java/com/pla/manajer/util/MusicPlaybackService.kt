package com.pla.manajer.util

import android.app.Service
import android.content.Intent
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.media.app.NotificationCompat.MediaStyle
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
    // Benang khusus pembaru berkala (notifikasi + posisi tiap detik).
    // Dulu pembaru ini berjalan di penangan UTAS UTAMA: setiap detik
    // ia membangun ulang notifikasi penuh, menulis simpanan, dan
    // menyiarkan keadaan — di HP kelas bawah itu berebut utas utama
    // dengan perpindahan layar, dan terasa sebagai jeda saat keluar
    // dari pemutar / kembali ke halaman lain selagi musik diputar.
    // Semua pekerjaan pembaru aman dari benang latar (notify,
    // sendBroadcast, MediaSession, Prefs.apply), jadi sekarang ia
    // berjalan di benangnya sendiri; penangan utama hanya dipakai
    // untuk panggilan balik selesai-putar dan sembunyi-otomatis.
    private var updaterThread: android.os.HandlerThread? = null
    private var updaterHandler: android.os.Handler? = null

    companion object {
        const val EXTRA_PATHS = "extra_paths"
        const val EXTRA_START_INDEX = "extra_start_index"
        const val EXTRA_SHUFFLE = "extra_shuffle"
        const val EXTRA_REPEAT = "extra_repeat"
        // Posisi awal (ms) untuk lagu pertama daftar — dipakai bilah
        // mini Beranda saat melanjutkan lagu terakhir dari simpanan.
        const val EXTRA_START_POSITION = "extra_start_position"
        const val CMD_PLAY_LIST = "cmd_play_list"
        const val CMD_RESUME = "cmd_resume"
        // Ganti antrean sesi yang SEDANG berjalan tanpa menginterupsi
        // lagu sekarang (prinsip Lutfi 2026-12-11: pemutarnya SATU —
        // bilah mini "terakhir diputar" bukan pemutar kedua dengan
        // antrean sendiri). Dipakai saat antrean sesi ternyata masih
        // satu lagu warisan catatan lama sedangkan antrean utuhnya
        // baru dipulihkan dari foldernya: sesi yang sama dinaikkan
        // menjadi antrean utuh di tempat, lagu yang berbunyi tidak
        // dimulai ulang.
        const val CMD_UPDATE_QUEUE = "cmd_update_queue"
    }

    /** Judul + durasi terakhir yang sudah dipasang sebagai metadata
     * sesi — penjaga supaya setMetadata tidak dipanggil berulang tiap
     * detik padahal isinya sama. */
    private var lastMetadataTitle: String? = null
    private var lastMetadataDuration = -1

    /** Posisi awal tertunda untuk lagu pertama (dari EXTRA_START_POSITION). */
    private var pendingStartPosition = 0
    /** Posisi terakhir yang sudah ditulis ke simpanan lagu terakhir. */
    private var lastSavedPosition = -1

    /** FIX: Timer update notifikasi + broadcast posisi SETIAP DETIK saat musik main */
    private val notifUpdater = object : Runnable {
        override fun run() {
            if (PlaMediaPlayer.isPlaying) {
                val title = PlaMediaPlayer.currentFile?.name ?: "Musik"
                val dur = PlaMediaPlayer.getDuration()
                val pos = PlaMediaPlayer.getCurrentPosition()
                // Simpanan lagu terakhir: posisi diperbarui paling
                // sering tiap ±5 detik, supaya melanjutkan putar dari
                // Beranda tetap dekat dengan titik terakhir walau
                // aplikasi ditutup paksa di tengah lagu.
                if (kotlin.math.abs(pos - lastSavedPosition) >= 5000) {
                    lastSavedPosition = pos
                    try { Prefs(this@MusicPlaybackService).lastPlayedPosition = pos } catch (_: Exception) {}
                }
                updateSessionState(true)
                updateSessionMetadata()
                // Update notifikasi dengan posisi terbaru (durasi bergerak!)
                // Beban dikurangi: dulu SETIAP DETIK notifikasi dibangun
                // dua kali penuh (buildMediaStyleNotification +
                // startForeground, lalu showPlayer membangun lagi untuk
                // ID yang sama). Sekarang cukup satu jalur — showPlayer —
                // yang isinya sama persis (judul, posisi/durasi, tombol);
                // layanan tetap latar depan dari startForeground awal
                // saat lagu mulai diputar.
                notif.showPlayer(title, true, mediaSession, dur, pos)
                // Broadcast posisi ke Activity juga
                notifyStateChanged(true)
                updaterHandler?.postDelayed(this, 1000)
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        notif = NotificationHelper(this)
        PlaMediaPlayer.init(this)
        updaterThread = android.os.HandlerThread("PlaNotifUpdater").apply { start() }
        updaterHandler = android.os.Handler(updaterThread!!.looper)
        setupMediaSession()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            CMD_PLAY_LIST -> {
                playlist = intent.getStringArrayListExtra(EXTRA_PATHS) ?: emptyList()
                currentIndex = intent.getIntExtra(EXTRA_START_INDEX, 0)
                // Mode ulangi/acak: Prefs adalah sumber kebenaran
                // tunggal (dibaca layar pemutar dan layanan). Extra
                // hanya dipakai bila pengirim benar-benar menyertakannya
                // (layar pemutar, yang kini mengawali nilainya dari
                // Prefs juga); pemulihan dari bilah mini Beranda tidak
                // menyertakannya, jadi mode pilihan pengguna tetap
                // berlaku — dulu di titik ini mode selalu jatuh ke 0.
                val p = Prefs(this)
                isShuffle = if (intent.hasExtra(EXTRA_SHUFFLE)) intent.getBooleanExtra(EXTRA_SHUFFLE, false) else p.playerShuffle
                repeatMode = if (intent.hasExtra(EXTRA_REPEAT)) intent.getIntExtra(EXTRA_REPEAT, 0) else p.playerRepeatMode
                p.playerShuffle = isShuffle
                p.playerRepeatMode = repeatMode
                pendingStartPosition = intent.getIntExtra(EXTRA_START_POSITION, 0)
                // Konteks antrean ikut disimpan supaya bilah mini
                // Beranda bisa memulihkan antrean UTUH (bukan satu
                // lagu) sesudah aplikasi ditutup.
                LastQueueStore.saveQueue(this, playlist, currentIndex)
                playCurrent()
            }
            CMD_UPDATE_QUEUE -> {
                val newPlaylist = intent.getStringArrayListExtra(EXTRA_PATHS) ?: emptyList()
                val newIndex = intent.getIntExtra(EXTRA_START_INDEX, 0)
                // Hanya terima bila lagu yang sedang terpasang memang
                // kedudukan yang dimaksud di antrean baru — sesi tidak
                // boleh diam-diam berpindah lagu.
                val currentPath = PlaMediaPlayer.currentFile?.absolutePath
                if (newPlaylist.isNotEmpty() && newIndex in newPlaylist.indices &&
                    (currentPath == null || newPlaylist[newIndex] == currentPath)
                ) {
                    playlist = newPlaylist
                    currentIndex = newIndex
                    LastQueueStore.saveQueue(this, playlist, currentIndex)
                    LastQueueStore.saveIndex(this, currentIndex, playlist.size)
                    notifyStateChanged(PlaMediaPlayer.isPlaying)
                }
            }
            CMD_RESUME,
            NotificationHelper.ACTION_PLAY_PAUSE,
            NotificationHelper.ACTION_NEXT,
            NotificationHelper.ACTION_PREV -> dispatchTransport(intent?.action)
            NotificationHelper.ACTION_CLOSE -> stopAndRelease()
        }
        return START_NOT_STICKY
    }

    /**
     * Perintah transport (Putar/Jeda, Sebelumnya, Berikutnya, Lanjut)
     * dengan PENYEMBUHAN ANTREAN (keluhan Lutfi 2026-12-17: lagu
     * sudah sampai nomor 25, pencet Sebelumnya tidak bisa).
     *
     * Antrean layanan hanya hidup di memori instansi ini. Layanan
     * berhenti sendiri 8 detik sesudah jeda (autoHide) dan proses
     * bisa dibunuh sistem kapan pun — perintah berikutnya melahirkan
     * instansi BARU dengan playlist kosong, dan prev()/next() lama
     * langsung menyerah tanpa memindahkan lagu. Sekarang antrean
     * kosong dipulihkan dulu dari konteks LastQueueStore (antrean
     * utuh + kedudukan lagu sekarang) di benang latar, baru
     * perintahnya dijalankan — dari bilah mini Beranda, notifikasi,
     * maupun pemutar penuh, sesudah jeda berapa lama pun.
     */
    private fun dispatchTransport(action: String?) {
        if (playlist.isNotEmpty()) { handleTransport(action); return }
        Thread {
            val restored = try {
                val path = PlaMediaPlayer.currentFile?.absolutePath
                    ?: Prefs(this).lastPlayedPath
                if (path.isEmpty()) null else LastQueueStore.restoreQueue(this, path)
            } catch (_: Exception) { null }
            handler.post {
                // Antrean bisa saja sudah terisi perintah lain selagi
                // pemulihan berjalan — yang lebih baru menang.
                if (playlist.isEmpty() && restored != null) {
                    playlist = restored.first
                    currentIndex = restored.second
                }
                handleTransport(action)
            }
        }.start()
    }

    private fun handleTransport(action: String?) {
        when (action) {
            CMD_RESUME -> resumeFromPause()
            NotificationHelper.ACTION_PLAY_PAUSE -> togglePlayPause()
            NotificationHelper.ACTION_NEXT -> next()
            NotificationHelper.ACTION_PREV -> prev()
        }
    }

    private fun setupMediaSession() {
        mediaSession = MediaSession(this, "PlaMusicService").apply {
            setCallback(object : MediaSession.Callback() {
                override fun onPlay() { dispatchTransport(CMD_RESUME) }
                override fun onPause() { pauseWithAutoHide() }
                override fun onSkipToNext() { dispatchTransport(NotificationHelper.ACTION_NEXT) }
                override fun onSkipToPrevious() { dispatchTransport(NotificationHelper.ACTION_PREV) }
                override fun onSeekTo(pos: Long) {
                    // Geseran dari bilah kemajuan di kontrol media sistem.
                    PlaMediaPlayer.seekTo(pos.toInt())
                    updateSessionState(PlaMediaPlayer.isPlaying)
                    showMediaNotification(PlaMediaPlayer.isPlaying)
                }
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
                // Mode dibaca SEGAR dari Prefs pada saat lagu selesai:
                // mengaktifkan "Ulangi Lagu Ini" di layar pemutar
                // selagi lagu berjalan kini benar-benar berlaku pada
                // akhir lagu ini. Dulu layanan hanya tahu mode dari
                // extra saat daftar dimulai, jadi pilihan di tengah
                // lagu tidak pernah sampai dan lagu tetap lanjut ke
                // berikutnya (keluhan Lutfi 2026-12-11).
                repeatMode = try { Prefs(this).playerRepeatMode } catch (_: Exception) { repeatMode }
                when (repeatMode) {
                    2 -> playCurrent()
                    1 -> next()
                    0 -> if (currentIndex < playlist.size - 1) next() else pauseWithAutoHide()
                }
            }
        }
        // Catat lagu ini sebagai yang TERAKHIR DIPUTAR (untuk bilah
        // mini pengingat putar di Beranda); posisi mulai dari nol,
        // kecuali ada posisi awal tertunda (melanjutkan dari Beranda).
        lastSavedPosition = 0
        try {
            val p = Prefs(this)
            p.lastPlayedPath = file.absolutePath
            p.lastPlayedTitle = file.name
            p.lastPlayedPosition = 0
        } catch (_: Exception) {}
        // Kedudukan antrean ikut dicatat tiap lagu berganti, supaya
        // bilah mini Beranda menampilkan "Lagu X dari N" yang sebenarnya
        // dan pemulihannya mendarat di lagu yang sama.
        LastQueueStore.saveIndex(this, currentIndex, playlist.size)
        if (pendingStartPosition > 0) {
            PlaMediaPlayer.seekTo(pendingStartPosition)
            lastSavedPosition = pendingStartPosition
            try { Prefs(this).lastPlayedPosition = pendingStartPosition } catch (_: Exception) {}
            pendingStartPosition = 0
        }
        updateSessionState(true)
        updateSessionMetadata()
        showMediaNotification(true)
        notifyStateChanged(true)
        startNotifUpdater()
    }

    private fun resumeFromPause() {
        if (PlaMediaPlayer.isPlaying) return
        handler.removeCallbacks(autoHideRunnable)
        if (!PlaMediaPlayer.isLoaded && playlist.isNotEmpty()) {
            // Pemutar sudah dilepas (ditutup pengguna / proses lahir
            // ulang) tetapi antreannya ada (baru dipulihkan): muat
            // lagu kedudukan sekarang dari antrean itu dan lanjutkan
            // dari posisi tersimpan — nomornya tetap, antreannya
            // utuh. Cara lama memutar satu berkas tanpa antrean dan
            // tanpa penangan selesai-lagu, jadi lagu berikutnya tidak
            // pernah ada.
            pendingStartPosition = try { Prefs(this).lastPlayedPosition } catch (_: Exception) { 0 }
            playCurrent()
            return
        }
        PlaMediaPlayer.resume()
        updateSessionState(true)
        showMediaNotification(true)
        notifyStateChanged(true)
        startNotifUpdater()
    }

    private fun togglePlayPause() {
        if (PlaMediaPlayer.isPlaying) pauseWithAutoHide()
        else resumeFromPause()
    }

    private fun pauseWithAutoHide() {
        stopNotifUpdater()
        // Simpan titik jeda terakhir untuk simpanan lagu terakhir.
        try {
            val pos = PlaMediaPlayer.getCurrentPosition()
            lastSavedPosition = pos
            Prefs(this).lastPlayedPosition = pos
        } catch (_: Exception) {}
        PlaMediaPlayer.pause()
        updateSessionState(false)
        showMediaNotification(false)
        notifyStateChanged(false)
        try { stopForeground(STOP_FOREGROUND_DETACH) } catch (_: Exception) {}
        handler.removeCallbacks(autoHideRunnable)
        handler.postDelayed(autoHideRunnable, 8_000L)
    }

    /** Mulai timer update notifikasi tiap detik (di benang pembaru) */
    private fun startNotifUpdater() {
        val h = updaterHandler ?: return
        h.removeCallbacks(notifUpdater)
        h.postDelayed(notifUpdater, 1000)
    }

    /** Hentikan timer (saat jeda/stop) */
    private fun stopNotifUpdater() {
        updaterHandler?.removeCallbacks(notifUpdater)
    }

    private fun showMediaNotification(isPlaying: Boolean) {
        val title = PlaMediaPlayer.currentFile?.name ?: "Musik"
        val duration = PlaMediaPlayer.getDuration()
        val position = PlaMediaPlayer.getCurrentPosition()
        updateSessionState(isPlaying)
        notif.showPlayer(title, isPlaying, mediaSession, duration, position)
        if (isPlaying) {
            try { startForeground(NotificationHelper.ID_PLAYER, buildMediaStyleNotification(title, true, duration, position)) } catch (_: Exception) {}
        }
    }

    private fun buildMediaStyleNotification(title: String, isPlaying: Boolean, duration: Int, position: Int): android.app.Notification {
        val prevPi = actionPi(NotificationHelper.ACTION_PREV, 10)
        val playPi = actionPi(NotificationHelper.ACTION_PLAY_PAUSE, 11)
        val nextPi = actionPi(NotificationHelper.ACTION_NEXT, 12)
        val closePi = actionPi(NotificationHelper.ACTION_CLOSE, 13)
        val openPi = android.app.PendingIntent.getActivity(this, 14, Intent(this, AudioPlayerActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT)

        val builder = NotificationCompat.Builder(this, NotificationHelper.CHANNEL_PLAYER)
            .setSmallIcon(R.drawable.ic_music_note)
            .setContentTitle(title)
            .setContentText(if (isPlaying && duration > 0) "${formatTime(position)} / ${formatTime(duration)}" else if (isPlaying) "Sedang diputar" else "Dijeda")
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
        if (mediaSession != null) style.setMediaSession(android.support.v4.media.session.MediaSessionCompat.Token.fromToken(mediaSession!!.sessionToken))
        builder.setStyle(style)
        return builder.build()
    }

    private fun actionPi(action: String, reqCode: Int): android.app.PendingIntent {
        val i = Intent(this, MusicPlaybackService::class.java).apply { this.action = action; setPackage(packageName) }
        return android.app.PendingIntent.getService(this, reqCode, i, android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT)
    }

    private fun formatTime(ms: Int): String { val s = ms / 1000; return String.format("%02d:%02d", s / 60, s % 60) }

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
            putExtra(AudioPlayerActivity.EXTRA_TITLE, PlaMediaPlayer.currentFile?.name ?: "")
            putExtra(AudioPlayerActivity.EXTRA_DURATION, PlaMediaPlayer.getDuration())
            putExtra(AudioPlayerActivity.EXTRA_POSITION, PlaMediaPlayer.getCurrentPosition())
        })
    }

    private fun next() {
        if (playlist.isEmpty()) return
        // Acak juga dibaca segar dari Prefs (sumber kebenaran tunggal),
        // sama seperti mode ulangi pada selesai-lagu.
        isShuffle = try { Prefs(this).playerShuffle } catch (_: Exception) { isShuffle }
        currentIndex = if (isShuffle) playlist.indices.random() else if (currentIndex < playlist.size - 1) currentIndex + 1 else 0
        playCurrent()
    }

    private fun prev() {
        if (playlist.isEmpty()) return
        isShuffle = try { Prefs(this).playerShuffle } catch (_: Exception) { isShuffle }
        currentIndex = if (isShuffle) playlist.indices.random() else if (currentIndex > 0) currentIndex - 1 else playlist.size - 1
        playCurrent()
    }

    private fun updateSessionState(isPlaying: Boolean) {
        val state = if (isPlaying) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED
        mediaSession?.setPlaybackState(
            PlaybackState.Builder()
                .setActions(PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_SKIP_TO_NEXT or PlaybackState.ACTION_SKIP_TO_PREVIOUS or PlaybackState.ACTION_STOP or PlaybackState.ACTION_SEEK_TO)
                // setState mencatat cap waktu pembaruan (elapsedRealtime)
                // secara otomatis; bersama kecepatan 1.0f dan posisi ini,
                // UI media sistem bisa MENGEKSTRAPOLASI posisi berjalan
                // sendiri di antara pembaruan — bilah kemajuan bergerak
                // tanpa notifikasi harus diposkan ulang tiap detik.
                .setState(state, PlaMediaPlayer.getCurrentPosition().toLong(), 1.0f)
                .build()
        )
    }

    /**
     * Pasang metadata sesi (judul + DURASI lagu).
     *
     * Inilah mata rantai yang dulu hilang: PlaybackState sudah membawa
     * posisi + kecepatan, tetapi tanpa METADATA_KEY_DURATION sistem
     * tidak tahu panjang lagunya, jadi bilah kemajuan dan angka waktu
     * di kontrol media sistem (yang Lutfi lihat di sebelah tombol
     * Sebelumnya) membeku di awal — tidak seperti YouTube/Spotify yang
     * memasang metadata ini. Sekarang dipasang tiap ganti lagu, dan
     * penjaga judul/durasi membuatnya hanya benar-benar terkirim saat
     * isinya berubah.
     */
    private fun updateSessionMetadata() {
        val session = mediaSession ?: return
        val title = PlaMediaPlayer.currentFile?.name ?: "Musik"
        val duration = PlaMediaPlayer.getDuration()
        if (title == lastMetadataTitle && duration == lastMetadataDuration) return
        lastMetadataTitle = title
        lastMetadataDuration = duration
        session.setMetadata(
            MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, title)
                .putString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE, title)
                .putLong(MediaMetadata.METADATA_KEY_DURATION, duration.toLong())
                .build()
        )
    }

    private fun stopAndRelease() {
        stopNotifUpdater()
        handler.removeCallbacks(autoHideRunnable)
        // Lagu terakhir tetap tercatat sebagai pengingat di Beranda,
        // tetapi posisinya kembali ke awal — pengguna menutup putar
        // dengan sengaja, jadi kelanjutannya mulai dari depan lagu.
        try { Prefs(this).lastPlayedPosition = 0 } catch (_: Exception) {}
        lastSavedPosition = 0
        PlaMediaPlayer.stop()
        notif.hidePlayer()
        // Metadata sesi akan dipasang ulang dari awal pada putar berikutnya.
        lastMetadataTitle = null
        lastMetadataDuration = -1
        mediaSession?.isActive = false
        notifyStateChanged(false)
        try { stopForeground(STOP_FOREGROUND_REMOVE) } catch (_: Exception) {}
        stopSelf()
    }

    override fun onDestroy() {
        super.onDestroy()
        stopNotifUpdater()
        handler.removeCallbacksAndMessages(null)
        try { updaterThread?.quitSafely() } catch (_: Exception) {}
        updaterThread = null
        updaterHandler = null
        mediaSession?.release()
        mediaSession = null
    }

    override fun onBind(intent: Intent?): IBinder? = null
}