package com.pla.manajer.util

import android.content.Intent
import android.os.Build
import android.view.View
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.pla.manajer.AudioPlayerActivity
import com.pla.manajer.R

/**
 * Helper mini-player bersama untuk FileManager & MediaManager.
 * Ketuk lagu → service play + mini-player muncul.
 * Ketuk judul mini-player → buka AudioPlayerActivity penuh.
 */
class MiniPlayerHelper(
    private val activity: AppCompatActivity,
    private val miniLayout: LinearLayout,
    private val tvTitle: TextView,
    private val btnPlay: ImageButton,
    private val btnStop: ImageButton
) {
    /** Setup listener sekali saat onCreate */
    fun setup(getAudioList: () -> List<String>) {
        // Ketuk judul → buka pemutar penuh
        tvTitle.setOnClickListener {
            val file = PlaMediaPlayer.currentFile ?: return@setOnClickListener
            val list = getAudioList()
            activity.startActivity(Intent(activity, AudioPlayerActivity::class.java).apply {
                // Pemutarnya satu: daftar halaman ini hanya dikirim bila
                // memang memuat lagu yang sedang terpasang. Bila pengguna
                // sudah berpindah folder, daftar halaman ini BUKAN antrean
                // sesi — kosongkan supaya pemutar penuh memulihkan antrean
                // utuh sesi itu dari konteks/foldernya, bukan memegang
                // antrean lain yang terpisah.
                if (file.absolutePath in list) {
                    putStringArrayListExtra("file_paths", ArrayList(list))
                }
                putExtra("start_path", file.absolutePath)
            })
        }

        // Tombol putar/jeda
        btnPlay.setOnClickListener {
            sendCmd(NotificationHelper.ACTION_PLAY_PAUSE)
            btnPlay.postDelayed({ update() }, 300)
        }

        // Tombol tutup
        btnStop.setOnClickListener {
            sendCmd(NotificationHelper.ACTION_CLOSE)
            miniLayout.visibility = View.GONE
        }

        update()
    }

    /** Update tampilan mini-player (panggil di onResume & setelah play) */
    fun update() {
        val file = PlaMediaPlayer.currentFile
        if (file != null && (PlaMediaPlayer.isPlaying || PlaMediaPlayer.getCurrentPosition() > 0)) {
            miniLayout.visibility = View.VISIBLE
            tvTitle.text = file.name
            btnPlay.setImageResource(if (PlaMediaPlayer.isPlaying) R.drawable.ic_pause else R.drawable.ic_play)
            btnPlay.contentDescription = if (PlaMediaPlayer.isPlaying) "Jeda" else "Putar"
        } else {
            miniLayout.visibility = View.GONE
        }
    }

    /** Putar audio via Service + tampilkan mini-player (TIDAK buka Activity) */
    fun playViaService(filePath: String, audioList: List<String>) {
        // Antrean putar DIMULAI dari lagu yang dipilih pengguna: daftar
        // diputar (rotasi) sehingga lagu pilihan menjadi urutan pertama,
        // dan indeks awal selalu 0. Dengan begitu penomoran di pemutar
        // ("X dari N") berbasis urutan antrean — lagu pertama yang
        // diputar selalu nomor 1, berikutnya 2, 3, ... — dari mana pun
        // memutarnya (folder file, kategori Audio, internal, atau SD).
        // Cara lama mengirim indeks lagu di daftar keseluruhan, sehingga
        // lagu pertama yang diputar bisa langsung tertulis "lagu ke-54".
        val idx = audioList.indexOf(filePath)
        val queue = if (idx > 0) audioList.drop(idx) + audioList.take(idx) else audioList
        val i = Intent(activity, MusicPlaybackService::class.java).apply {
            action = MusicPlaybackService.CMD_PLAY_LIST
            putStringArrayListExtra(MusicPlaybackService.EXTRA_PATHS, ArrayList(queue))
            putExtra(MusicPlaybackService.EXTRA_START_INDEX, 0)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) activity.startForegroundService(i) else activity.startService(i)
        miniLayout.postDelayed({ update() }, 500)
    }

    private fun sendCmd(action: String) {
        val i = Intent(activity, MusicPlaybackService::class.java).apply { this.action = action }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) activity.startForegroundService(i) else activity.startService(i)
    }
}