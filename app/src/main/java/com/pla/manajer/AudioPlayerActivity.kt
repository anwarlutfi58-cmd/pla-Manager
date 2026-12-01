package com.pla.manajer

import android.Manifest
import android.app.AlertDialog
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.media.audiofx.Equalizer
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.SeekBar
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.pla.manajer.databinding.ActivityAudioPlayerBinding
import com.pla.manajer.util.MusicPlaybackService
import com.pla.manajer.util.NotificationHelper
import com.pla.manajer.util.PlaMediaPlayer
import java.io.File
import java.io.FileOutputStream

class AudioPlayerActivity : AppCompatActivity() {
    private lateinit var b: ActivityAudioPlayerBinding
    private val handler = Handler(Looper.getMainLooper())
    private var currentIndex = 0
    private var filePaths: List<String> = emptyList()
    private var isShuffle = false
    private var repeatMode = 0
    private var equalizer: Equalizer? = null
    private val savedBandLevels = mutableMapOf<Short, Short>()
    private lateinit var notif: NotificationHelper

    /** FIX: Terima judul + durasi + posisi langsung dari Service (sumber kebenaran) */
    private val stateReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            when (intent?.action) {
                ACTION_STATE_CHANGED -> {
                    val playing = intent.getBooleanExtra(EXTRA_PLAYING, false)
                    currentIndex = intent.getIntExtra(EXTRA_INDEX, currentIndex)
                    // FIX: Ambil judul dari Service, bukan dari filePaths lokal
                    val titleFromService = intent.getStringExtra(EXTRA_TITLE)
                    val duration = intent.getIntExtra(EXTRA_DURATION, 0)
                    val position = intent.getIntExtra(EXTRA_POSITION, 0)

                    updateTombolPutar(playing)
                    // Tampilkan judul dari Service (selalu akurat)
                    if (!titleFromService.isNullOrEmpty()) {
                        b.tvTitle.text = titleFromService
                    } else if (currentIndex in filePaths.indices) {
                        b.tvTitle.text = File(filePaths[currentIndex]).name
                    }
                    b.tvCounter.text = "${currentIndex + 1} dari ${filePaths.size}"

                    // Update seekbar langsung dari data Service
                    if (duration > 0) {
                        b.seekBar.max = duration
                        b.seekBar.progress = position
                        b.tvCurrent.text = formatTime(position)
                        b.tvTotal.text = formatTime(duration)
                    }
                    attachEqualizer()
                }
                ACTION_FINISHED -> updateTombolPutar(false)
            }
        }
    }

    companion object {
        const val ACTION_STATE_CHANGED = "com.pla.manajer.PLAYER_STATE_CHANGED"
        const val ACTION_FINISHED = "com.pla.manajer.PLAYER_FINISHED"
        const val EXTRA_PLAYING = "extra_playing"
        const val EXTRA_INDEX = "extra_index"
        const val EXTRA_TITLE = "extra_title"
        const val EXTRA_DURATION = "extra_duration"
        const val EXTRA_POSITION = "extra_position"
    }

    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        b = ActivityAudioPlayerBinding.inflate(layoutInflater)
        setContentView(b.root)
        notif = NotificationHelper(this)
        PlaMediaPlayer.init(this)

        var startPath: String? = intent.getStringExtra("start_path")
        var pathsList = intent.getStringArrayListExtra("file_paths")

        if (pathsList.isNullOrEmpty() && intent?.action == Intent.ACTION_SEND) {
            val uri = if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
            else @Suppress("DEPRECATION") intent.getParcelableExtra(Intent.EXTRA_STREAM)
            if (uri != null) {
                val tempFile = File(cacheDir, "shared_music_player.mp3")
                contentResolver.openInputStream(uri)?.use { input -> FileOutputStream(tempFile).use { output -> input.copyTo(output) } }
                startPath = tempFile.absolutePath; pathsList = arrayListOf(tempFile.absolutePath)
            }
        }

        filePaths = pathsList ?: emptyList()
        if (startPath != null && filePaths.isNotEmpty()) { val i = filePaths.indexOf(startPath); if (i > 0) filePaths = filePaths.drop(i) + filePaths.take(i) }
        currentIndex = 0

        requestPermissionsOnce()
        registerStateReceiver()

        b.btnBack.setOnClickListener { finish() }
        b.btnPlayPause.setOnClickListener { togglePlayPause() }
        b.btnNext.setOnClickListener { sendCommand(NotificationHelper.ACTION_NEXT) }
        b.btnPrev.setOnClickListener { sendCommand(NotificationHelper.ACTION_PREV) }
        b.btnShuffle.setOnClickListener { isShuffle = !isShuffle; b.btnShuffle.setColorFilter(if (isShuffle) 0xFF00BFA5.toInt() else 0xFF555555.toInt()); Toast.makeText(this, if (isShuffle) "Acak Aktif" else "Acak Mati", Toast.LENGTH_SHORT).show() }
        b.btnRepeat.setOnClickListener { repeatMode = (repeatMode + 1) % 3; updateRepeatIcon(); Toast.makeText(this, when (repeatMode) { 0 -> "Ulangi: Mati"; 1 -> "Ulangi: Semua"; else -> "Ulangi: Lagu Ini" }, Toast.LENGTH_SHORT).show() }
        b.btnShare.setOnClickListener { shareCurrentSong() }
        b.btnEqualizer.setOnClickListener { showEqualizerDialog() }

        // FIX: Kalau musik SUDAH DIPUTAR (dari mini-player/file manager), JANGAN restart!
        // Hanya tampilkan UI sesuai state Service saat ini.
        if (PlaMediaPlayer.isPlaying || PlaMediaPlayer.getCurrentPosition() > 0) {
            updateTombolPutar(PlaMediaPlayer.isPlaying)
            // Tampilkan info dari PlaMediaPlayer langsung (akan di-update via broadcast juga)
            val file = PlaMediaPlayer.currentFile
            if (file != null) {
                b.tvTitle.text = file.name
                val dur = PlaMediaPlayer.getDuration()
                val pos = PlaMediaPlayer.getCurrentPosition()
                if (dur > 0) { b.seekBar.max = dur; b.seekBar.progress = pos; b.tvCurrent.text = formatTime(pos); b.tvTotal.text = formatTime(dur) }
            }
            b.tvCounter.text = "${currentIndex + 1} dari ${filePaths.size}"
            attachEqualizer()
        } else {
            // Belum ada musik → mulai baru
            startPlaybackService()
        }

        b.seekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) { if (fromUser) PlaMediaPlayer.seekTo(p) }
            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {}
        })
    }

    private fun requestPermissionsOnce() {
        val prefs = getSharedPreferences("PlaPrefs", MODE_PRIVATE)
        if (prefs.getBoolean("permissions_requested", false)) return
        prefs.edit().putBoolean("permissions_requested", true).apply()
        val needed = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) needed.add(Manifest.permission.POST_NOTIFICATIONS)
        if (Build.VERSION.SDK_INT >= 31 && ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) needed.add(Manifest.permission.BLUETOOTH_CONNECT)
        if (needed.isNotEmpty()) ActivityCompat.requestPermissions(this, needed.toTypedArray(), 100)
    }

    private fun startPlaybackService() {
        val i = Intent(this, MusicPlaybackService::class.java).apply {
            action = MusicPlaybackService.CMD_PLAY_LIST
            putStringArrayListExtra(MusicPlaybackService.EXTRA_PATHS, ArrayList(filePaths))
            putExtra(MusicPlaybackService.EXTRA_START_INDEX, currentIndex)
            putExtra(MusicPlaybackService.EXTRA_SHUFFLE, isShuffle)
            putExtra(MusicPlaybackService.EXTRA_REPEAT, repeatMode)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(i) else startService(i)
    }

    private fun sendCommand(action: String) {
        val i = Intent(this, MusicPlaybackService::class.java).apply { this.action = action }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(i) else startService(i)
    }

    /** FIX: Toggle pakai CMD_RESUME (bukan CMD_PLAY_LIST) agar tidak restart lagu */
    private fun togglePlayPause() {
        if (PlaMediaPlayer.isPlaying) sendCommand(NotificationHelper.ACTION_PLAY_PAUSE)
        else sendCommand(MusicPlaybackService.CMD_RESUME)
    }

    private fun registerStateReceiver() {
        val f = IntentFilter().apply { addAction(ACTION_STATE_CHANGED); addAction(ACTION_FINISHED) }
        ContextCompat.registerReceiver(this, stateReceiver, f, ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    private fun attachEqualizer() {
        val sid = PlaMediaPlayer.audioSessionId; if (sid <= 0) return
        equalizer?.release()
        equalizer = Equalizer(0, sid).apply { enabled = true; savedBandLevels.forEach { (band, level) -> setBandLevel(band, level) } }
    }

    private fun updateTombolPutar(isPlaying: Boolean) {
        b.btnPlayPause.setImageResource(if (isPlaying) R.drawable.ic_pause else R.drawable.ic_play)
        b.btnPlayPause.contentDescription = if (isPlaying) "Jeda" else "Putar"
    }

    private fun updateRepeatIcon() {
        when (repeatMode) {
            0 -> { b.btnRepeat.setImageResource(R.drawable.ic_repeat); b.btnRepeat.setColorFilter(0xFF555555.toInt()); b.btnRepeat.contentDescription = "Ulangi Mati" }
            1 -> { b.btnRepeat.setImageResource(R.drawable.ic_repeat); b.btnRepeat.setColorFilter(0xFF00BFA5.toInt()); b.btnRepeat.contentDescription = "Ulangi Semua" }
            2 -> { b.btnRepeat.setImageResource(R.drawable.ic_repeat_one); b.btnRepeat.setColorFilter(0xFF00BFA5.toInt()); b.btnRepeat.contentDescription = "Ulangi Lagu Ini" }
        }
    }

    private fun shareCurrentSong() {
        val file = PlaMediaPlayer.currentFile ?: return
        try { val uri = androidx.core.content.FileProvider.getUriForFile(this, "$packageName.provider", file); startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply { type = "audio/*"; putExtra(Intent.EXTRA_STREAM, uri); addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION) }, "Bagikan Lagu via")) }
        catch (e: Exception) { Toast.makeText(this, "Gagal: ${e.message}", Toast.LENGTH_SHORT).show() }
    }

    private fun showEqualizerDialog() {
        if (equalizer == null) { Toast.makeText(this, "Tidak ada audio diputar", Toast.LENGTH_SHORT).show(); return }
        val scroll = android.widget.ScrollView(this); val layout = android.widget.LinearLayout(this).apply { orientation = android.widget.LinearLayout.VERTICAL; setPadding(50, 20, 50, 20) }; scroll.addView(layout)
        val range = equalizer!!.bandLevelRange
        for (i in 0 until equalizer!!.numberOfBands) {
            val band = i.toShort(); val freq = equalizer!!.getCenterFreq(band) / 1000
            layout.addView(android.widget.TextView(this).apply { text = if (freq >= 1000) "${freq/1000} kHz" else "$freq Hz"; setTextColor(0xFFFFFFFF.toInt()); setPadding(0, 20, 0, 0) })
            layout.addView(SeekBar(this).apply { max = (range[1] - range[0]).toInt(); progress = ((savedBandLevels[band] ?: equalizer!!.getBandLevel(band)) - range[0]).toInt(); setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener { override fun onProgressChanged(sb: SeekBar?, p: Int, u: Boolean) { if (u) { val lv = (p + range[0]).toShort(); equalizer!!.setBandLevel(band, lv); savedBandLevels[band] = lv } }; override fun onStartTrackingTouch(sb: SeekBar?) {}; override fun onStopTrackingTouch(sb: SeekBar?) {} }) })
        }
        AlertDialog.Builder(this).setTitle("Efek Suara (Equalizer)").setView(scroll).setPositiveButton("Tutup", null).show()
    }

    /** FIX: Seekbar update real-time dari PlaMediaPlayer (fallback kalau broadcast terlambat) */
    private val seekRunnable = object : Runnable {
        override fun run() {
            if (PlaMediaPlayer.isPlaying) {
                val cur = PlaMediaPlayer.getCurrentPosition(); val tot = PlaMediaPlayer.getDuration()
                if (tot > 0) { b.seekBar.max = tot; b.seekBar.progress = cur; b.tvCurrent.text = formatTime(cur); b.tvTotal.text = formatTime(tot) }
            }
            handler.postDelayed(this, 1000)
        }
    }

    private fun formatTime(ms: Int): String { val s = ms / 1000; return String.format("%02d:%02d", s / 60, s % 60) }

    override fun onResume() {
        super.onResume()
        updateTombolPutar(PlaMediaPlayer.isPlaying)
        // Refresh dari PlaMediaPlayer langsung (sinkronisasi cepat)
        val file = PlaMediaPlayer.currentFile
        if (file != null) {
            b.tvTitle.text = file.name
            val dur = PlaMediaPlayer.getDuration(); val pos = PlaMediaPlayer.getCurrentPosition()
            if (dur > 0) { b.seekBar.max = dur; b.seekBar.progress = pos; b.tvCurrent.text = formatTime(pos); b.tvTotal.text = formatTime(dur) }
        }
        attachEqualizer()
        handler.removeCallbacks(seekRunnable); handler.postDelayed(seekRunnable, 500)
    }

    override fun onDestroy() {
        super.onDestroy()
        handler.removeCallbacksAndMessages(null)
        try { unregisterReceiver(stateReceiver) } catch (_: Exception) {}
        equalizer?.release()
    }
}