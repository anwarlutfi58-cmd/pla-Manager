package com.pla.manajer

import android.Manifest
import android.app.AlertDialog
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.media.audiofx.BassBoost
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
import com.pla.manajer.ui.GlobalEqualizerActivity
import com.pla.manajer.util.GlobalFxEngine
import com.pla.manajer.util.LastQueueStore
import com.pla.manajer.util.MusicPlaybackService
import com.pla.manajer.util.NotificationHelper
import com.pla.manajer.util.PlaAudioFx
import com.pla.manajer.util.PlaMediaPlayer
import com.pla.manajer.util.Prefs
import java.io.File
import java.io.FileOutputStream
import kotlin.math.roundToInt

class AudioPlayerActivity : AppCompatActivity() {
    private lateinit var b: ActivityAudioPlayerBinding
    private val handler = Handler(Looper.getMainLooper())
    private var currentIndex = 0
    private var filePaths: List<String> = emptyList()
    private var isShuffle = false
    private var repeatMode = 0
    // Efek suara PEMUTAR (sesi pemutar aplikasi ini saja). Instansi
    // dibuat SEKALI per sesi audio; nilai parameternya (level pita,
    // kekuatan bass) diubah REAL-TIME pada instansi yang hidup lewat
    // setBandLevel/setStrength — tidak pernah dibuat ulang hanya
    // karena ada siaran keadaan atau penggeser digeser.
    private var equalizer: Equalizer? = null
    private var equalizerSession = -1
    private var playerBass: BassBoost? = null
    private var playerBassSession = -1
    private val fxPrefs by lazy { Prefs(this) }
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
                    // Siaran keadaan hanya memperbarui tampilan.
                    // ensurePlayerFx() tidak membuat ulang efek pada
                    // sesi yang sama — dulu attachEqualizer() di sini
                    // me-release + membuat Equalizer baru TIAP 1 DETIK,
                    // dan itulah bunyi megap-megap seperti listrik
                    // padam-nyala yang dilaporkan pengguna.
                    ensurePlayerFx()
                }
                ACTION_FINISHED -> updateTombolPutar(false)
            }
        }
    }

    companion object {
        const val ACTION_STATE_CHANGED = "com.pla.manajer.PLAYER_STATE_CHANGED"
        const val ACTION_FINISHED = "com.pla.manajer.PLAYER_FINISHED"
        // Posisi awal (ms) saat pemutar dibuka dari bilah mini Beranda
        // untuk melanjutkan lagu terakhir dari titik tersimpan.
        const val EXTRA_START_POSITION_MS = "start_position_ms"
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

        if (pathsList.isNullOrEmpty()) {
            // Jalur dari APLIKASI LAIN: "Buka dengan" (ACTION_VIEW —
            // berkasnya ada di intent.data) atau "Bagikan" (ACTION_SEND /
            // ACTION_SEND_MULTIPLE — berkasnya di EXTRA_STREAM). Dulu
            // hanya ACTION_SEND yang dibaca, itu pun selalu disalin
            // dengan nama karangan "shared_music_player.mp3";
            // ACTION_VIEW tidak dibaca sama sekali, jadi memilih
            // pemutar ini dari WhatsApp/Telegram membuka layar kosong
            // dan berkasnya tidak pernah terputar.
            val external = resolveExternalPaths(intent)
            if (!external.isNullOrEmpty()) {
                pathsList = external
                startPath = external.first()
            }
        }

        filePaths = pathsList ?: emptyList()
        // "start_index" (pemulihan antrean dari bilah mini Beranda):
        // kedudukan lagu dipertahankan persis, TANPA rotasi — antrean
        // dan nomor "X dari N" sama seperti sebelum aplikasi ditutup.
        // Tanpa extra itu perilaku lama berlaku: daftar dirotasi
        // sehingga lagu pilihan menjadi nomor 1.
        val startIndex = intent.getIntExtra("start_index", -1)
        if (startIndex in filePaths.indices) {
            currentIndex = startIndex
        } else if (startPath != null &&
            PlaMediaPlayer.currentFile?.absolutePath == startPath &&
            startPath in filePaths
        ) {
            // Lagu yang dibuka adalah lagu sesi yang sedang terpasang
            // (membuka pemutar penuh dari bilah mini): kedudukannya
            // dipertahankan, TANPA rotasi. Rotasi di jalur ini yang
            // membuat nomor kembali ke satu padahal lagu sudah sampai
            // nomor 25 (keluhan Lutfi 2026-12-17), dan antrean rotasi
            // itu menimpa konteks tersimpan menjadi indeks 0.
            currentIndex = filePaths.indexOf(startPath)
        } else {
            if (startPath != null && filePaths.isNotEmpty()) { val i = filePaths.indexOf(startPath); if (i > 0) filePaths = filePaths.drop(i) + filePaths.take(i) }
            currentIndex = 0
        }
        // Mode ulangi/acak diawali dari Prefs (sumber kebenaran tunggal
        // bersama layanan) — dulu selalu mulai dari 0/mati setiap layar
        // dibuka, dan pilihan di tengah lagu tidak pernah sampai ke
        // layanan (keluhan Lutfi 2026-12-11).
        repeatMode = fxPrefs.playerRepeatMode
        isShuffle = fxPrefs.playerShuffle

        requestPermissionsOnce()
        registerStateReceiver()

        b.btnBack.setOnClickListener { finish() }
        b.btnPlayPause.setOnClickListener { togglePlayPause() }
        b.btnNext.setOnClickListener { sendCommand(NotificationHelper.ACTION_NEXT) }
        b.btnPrev.setOnClickListener { sendCommand(NotificationHelper.ACTION_PREV) }
        // Tombol mode menulis ke Prefs — layanan membacanya segar pada
        // selesai-lagu dan Berikutnya/Sebelumnya, jadi pilihan di
        // tengah lagu langsung berlaku.
        b.btnShuffle.setOnClickListener { isShuffle = !isShuffle; fxPrefs.playerShuffle = isShuffle; b.btnShuffle.setColorFilter(if (isShuffle) 0xFF00BFA5.toInt() else 0xFF555555.toInt()); Toast.makeText(this, if (isShuffle) "Acak Aktif" else "Acak Mati", Toast.LENGTH_SHORT).show() }
        b.btnRepeat.setOnClickListener { repeatMode = (repeatMode + 1) % 3; fxPrefs.playerRepeatMode = repeatMode; updateRepeatIcon(); Toast.makeText(this, when (repeatMode) { 0 -> "Ulangi: Mati"; 1 -> "Ulangi: Semua"; else -> "Ulangi: Lagu Ini" }, Toast.LENGTH_SHORT).show() }
        b.btnShuffle.setColorFilter(if (isShuffle) 0xFF00BFA5.toInt() else 0xFF555555.toInt())
        updateRepeatIcon()
        b.btnShare.setOnClickListener { shareCurrentSong() }
        b.btnEqualizer.setOnClickListener { showPlayerEffectsDialog() }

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
            // Nomor awal dari kedudukan sesi sebenarnya: bila layar
            // dibuka tanpa daftar (ketuk notifikasi), angka konteks
            // tersimpan yang dipakai — bukan "1 dari 0" sesaat yang
            // terbaca TalkBack sebagai kembali ke nomor satu.
            b.tvCounter.text = if (filePaths.size > 1) "${currentIndex + 1} dari ${filePaths.size}"
                else if (fxPrefs.lastQueueTotal > 0) "${fxPrefs.lastQueueIndex + 1} dari ${fxPrefs.lastQueueTotal}"
                else "${currentIndex + 1} dari ${filePaths.size}"
            ensurePlayerFx()
            // Pemutarnya SATU (prinsip Lutfi 2026-12-11): bilah mini
            // yang diluaskan, pemutar penuh, dan notifikasi adalah
            // sesi yang sama dengan SELURUH antreannya. Bila layar ini
            // dibuka tanpa daftar (ketuk notifikasi) atau antrean
            // sesinya masih satu lagu warisan catatan lama, antrean
            // utuhnya dipulihkan dari konteks/folder lagu sekarang
            // dan sesi yang berjalan dinaikkan di tempat — jumlahnya
            // persis seperti membuka dari folder/kartu SD/Beranda
            // Audio, tanpa menginterupsi lagu yang berbunyi.
            val currentPath = PlaMediaPlayer.currentFile?.absolutePath
            if (currentPath != null && filePaths.size <= 1) {
                Thread {
                    val restored = try { LastQueueStore.restoreQueue(this, currentPath) } catch (_: Exception) { null }
                    if (restored != null && restored.first.size > 1) {
                        runOnUiThread {
                            filePaths = restored.first
                            currentIndex = restored.second
                            b.tvCounter.text = "${currentIndex + 1} dari ${filePaths.size}"
                        }
                        val i = Intent(this, MusicPlaybackService::class.java).apply {
                            action = MusicPlaybackService.CMD_UPDATE_QUEUE
                            putStringArrayListExtra(MusicPlaybackService.EXTRA_PATHS, ArrayList(restored.first))
                            putExtra(MusicPlaybackService.EXTRA_START_INDEX, restored.second)
                        }
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(i) else startService(i)
                    }
                }.start()
            } else if (currentPath != null && filePaths.size > 1) {
                // Daftar utuh dibawa pembuka (bilah mini/folder/kategori)
                // tetapi sesi layanan masih memegang antrean lebih kecil:
                // samakan sesinya dengan daftar ini di tempat.
                val idx = filePaths.indexOf(currentPath)
                if (idx >= 0 && fxPrefs.lastQueueTotal < filePaths.size) {
                    currentIndex = idx
                    b.tvCounter.text = "${currentIndex + 1} dari ${filePaths.size}"
                    val i = Intent(this, MusicPlaybackService::class.java).apply {
                        action = MusicPlaybackService.CMD_UPDATE_QUEUE
                        putStringArrayListExtra(MusicPlaybackService.EXTRA_PATHS, ArrayList(filePaths))
                        putExtra(MusicPlaybackService.EXTRA_START_INDEX, idx)
                    }
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(i) else startService(i)
                }
            }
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
            // Posisi lanjut dari Beranda (0 = dari awal, perilaku biasa).
            putExtra(MusicPlaybackService.EXTRA_START_POSITION, intent.getIntExtra(EXTRA_START_POSITION_MS, 0))
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(i) else startService(i)
    }

    /**
     * singleTop: pemutar sudah terbuka, lalu pengguna membuka atau
     * membagikan audio LAIN dari aplikasi lain — putar berkas barunya
     * (dulu intent baru ini hilang begitu saja dan tidak terjadi
     * apa-apa). Intent internal (start_path dari bilah mini) juga
     * ditangani: lagu lain dari yang sedang terpasang diputar ulang
     * sebagai daftar baru.
     */
    override fun onNewIntent(newIntent: Intent) {
        super.onNewIntent(newIntent)
        setIntent(newIntent)
        val external = resolveExternalPaths(newIntent)
        if (!external.isNullOrEmpty()) {
            filePaths = external
            currentIndex = 0
            b.tvTitle.text = File(external.first()).name
            b.tvCounter.text = "1 dari ${external.size}"
            startPlaybackService()
            return
        }
        val sp = newIntent.getStringExtra("start_path")
        val pl = newIntent.getStringArrayListExtra("file_paths")
        if (sp != null && !pl.isNullOrEmpty() && sp != PlaMediaPlayer.currentFile?.absolutePath) {
            val startIndex = newIntent.getIntExtra("start_index", -1)
            if (startIndex in pl.indices) {
                filePaths = pl
                currentIndex = startIndex
            } else {
                var list: List<String> = pl
                val idx = list.indexOf(sp)
                if (idx > 0) list = list.drop(idx) + list.take(idx)
                filePaths = list
                currentIndex = 0
            }
            startPlaybackService()
        }
    }

    /**
     * Salin Uri dari aplikasi lain ke cache supaya bisa diputar
     * MusicPlaybackService (yang bekerja dengan jalur berkas). Nama
     * salinan = nama tampil asli dari aplikasi pengirim, supaya judul
     * yang dibacakan TalkBack adalah judul lagunya sendiri. Uri
     * file:// yang berkasnya benar-benar ada dipakai langsung tanpa
     * menyalin.
     */
    private fun importSharedUri(uri: Uri): File? {
        if (uri.scheme == "file") {
            val f = uri.path?.let { File(it) }
            if (f != null && f.exists()) return f
        }
        return try {
            var name: String? = null
            contentResolver.query(uri, null, null, null, null)?.use { c ->
                val idx = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                if (idx >= 0 && c.moveToFirst()) name = c.getString(idx)
            }
            if (name.isNullOrBlank()) name = uri.lastPathSegment?.substringAfterLast('/')
            if (name.isNullOrBlank()) name = "Audio dibagikan.mp3"
            val safeName = name!!.replace(Regex("[\\\\/:*?\"<>|]"), "_")
            val dir = File(cacheDir, "pemutar_bagikan").apply { mkdirs() }
            val out = File(dir, safeName)
            val input = contentResolver.openInputStream(uri) ?: return null
            input.use { i -> FileOutputStream(out).use { o -> i.copyTo(o) } }
            if (out.length() > 0) out else null
        } catch (_: Exception) { null }
    }

    /**
     * Ambil daftar berkas dari intent aplikasi lain: ACTION_VIEW
     * (intent.data), ACTION_SEND (EXTRA_STREAM tunggal), atau
     * ACTION_SEND_MULTIPLE (EXTRA_STREAM daftar). Null = intent ini
     * bukan dari aplikasi lain.
     */
    private fun resolveExternalPaths(source: Intent?): ArrayList<String>? {
        if (source == null) return null
        val uris = mutableListOf<Uri>()
        when (source.action) {
            Intent.ACTION_VIEW -> source.data?.let { uris.add(it) }
            Intent.ACTION_SEND -> {
                val u = if (Build.VERSION.SDK_INT >= 33) source.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                    else @Suppress("DEPRECATION") source.getParcelableExtra(Intent.EXTRA_STREAM)
                u?.let { uris.add(it) }
            }
            Intent.ACTION_SEND_MULTIPLE -> {
                val list = if (Build.VERSION.SDK_INT >= 33) source.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java)
                    else @Suppress("DEPRECATION") source.getParcelableArrayListExtra(Intent.EXTRA_STREAM)
                list?.let { uris.addAll(it) }
            }
            else -> return null
        }
        if (uris.isEmpty()) return null
        val paths = uris.mapNotNull { importSharedUri(it)?.absolutePath }
        return if (paths.isEmpty()) null else ArrayList(paths)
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

    /**
     * Pastikan efek pemutar sesuai saklarnya masing-masing.
     * Aturan centang: saklar MATI = efek TIDAK ditempelkan sama sekali
     * (instansi dilepas). Saklar MENYALA = instansi dibuat SEKALI per
     * sesi audio; lagu baru (sesi baru) membuat instansi baru satu
     * kali, dan sesudah itu semua perubahan penggeser diterapkan
     * REAL-TIME ke instansi yang hidup.
     */
    private fun ensurePlayerFx() {
        ensurePlayerEq()
        ensurePlayerBass()
    }

    private fun ensurePlayerEq() {
        // ATURAN OTOMATIS EQUALIZER GLOBAL (Lutfi, 2026-12-06): bila
        // Equalizer Global MENYALA, sesi pemutar diproses mesin global
        // (satu rantai lewat PlaAudioFx/GlobalFxEngine) — EQ milik
        // pemutar TIDAK boleh ikut menempel di atasnya, karena itu
        // proses dobel. Instansi yang sedang hidup dilepas di sini.
        // Nilai saklar Equalizer Pemutar sendiri TIDAK diubah, jadi
        // begitu Equalizer Global dimatikan, EQ pemutar berlaku lagi
        // persis seperti sebelumnya. Pemeriksaan ini berjalan pada
        // tiap siaran keadaan putar dan onResume, jadi perubahan
        // saklar Global di Pengaturan langsung berlaku di pemutar.
        if (fxPrefs.eqEnabled) { releasePlayerEq(); return }
        if (!fxPrefs.playerEqEnabled) { releasePlayerEq(); return }
        val sid = PlaMediaPlayer.audioSessionId; if (sid <= 0) return
        if (equalizer != null && equalizerSession == sid) {
            // Sesi sama: instansi yang hidup dipakai terus, tidak
            // dibuat ulang. Nilai pitanya diubah lewat setBandLevel.
            try { equalizer?.enabled = true } catch (_: Throwable) {}
            return
        }
        equalizer?.release()
        equalizerSession = sid
        equalizer = try {
            Equalizer(0, sid).apply {
                enabled = true
                // Terapkan level tersimpan (per frekuensi) satu kali
                // saat instansi sesi ini dibuat.
                for (i in 0 until numberOfBands) {
                    val band = i.toShort()
                    val freq = try { getCenterFreq(band) / 1000 } catch (_: Throwable) { 0 }
                    val saved = if (freq > 0) fxPrefs.getPlayerEqLevel(freq) else null
                    if (saved != null) {
                        try { setBandLevel(band, saved.toShort()) } catch (_: Throwable) {}
                    }
                }
            }
        } catch (_: Throwable) { null }
    }

    private fun releasePlayerEq() {
        try { equalizer?.release() } catch (_: Throwable) {}
        equalizer = null
        equalizerSession = -1
    }

    private fun ensurePlayerBass() {
        // Aturan otomatis yang sama seperti ensurePlayerEq(): Equalizer
        // Global MENYALA = Bass Pemutar dilepas, tidak menempel di atas
        // rantai global (Bass Boost global sudah termasuk di sana).
        if (fxPrefs.eqEnabled) { releasePlayerBass(); return }
        if (!fxPrefs.playerBassEnabled) { releasePlayerBass(); return }
        val sid = PlaMediaPlayer.audioSessionId; if (sid <= 0) return
        if (playerBass != null && playerBassSession == sid) {
            try { playerBass?.enabled = true } catch (_: Throwable) {}
            applyPlayerBassStrength()
            return
        }
        playerBass?.release()
        playerBassSession = sid
        playerBass = try {
            BassBoost(0, sid).apply { enabled = true }
        } catch (_: Throwable) { null }
        applyPlayerBassStrength()
    }

    /** Kekuatan bass diterapkan ke instansi yang HIDUP — real-time. */
    private fun applyPlayerBassStrength() {
        val bass = playerBass ?: return
        if (bass.strengthSupported) {
            try { bass.setStrength(fxPrefs.playerBassStrength.toShort()) } catch (_: Throwable) {}
        }
    }

    private fun releasePlayerBass() {
        try { playerBass?.release() } catch (_: Throwable) {}
        playerBass = null
        playerBassSession = -1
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

    /**
     * Menu EFEK SUARA PEMUTAR — isinya MENYESUAIKAN Equalizer Global
     * secara otomatis (aturan Lutfi, 2026-12-06):
     * - Equalizer Global MENYALA (Prefs.eqEnabled): menu menampilkan
     *   PENGGESER Equalizer Global itu sendiri (32 pita + Bass Boost
     *   global, terikat simpanan yang sama dan diterapkan lewat
     *   PlaAudioFx.applyAll seperti di layar Equalizer Global) karena
     *   suara pemutar memang diproses mesin global; tidak ada saklar
     *   cermin manual, dan Equalizer/Bass milik pemutar TIDAK ikut
     *   bekerja (dicegah di ensurePlayerEq/ensurePlayerBass) agar
     *   tidak dobel proses. (Sebelum perbaikan 2026-12-06 bagian ini
     *   hanya baris teks baca-saja yang tidak bisa digeser.)
     * - Equalizer Global MATI: menu berisi hanya 1) Equalizer Pemutar
     *   (audiofx sesi pemutar, milik aplikasi ini) dan 2) Penguat Bass
     *   Pemutar — equalizer bawaan Android milik pemutar itu sendiri.
     *   Bagian cermin Equalizer Global TIDAK ada sama sekali.
     * Dialog ini dibangun ulang setiap kali dibuka, jadi keadaan
     * saklar Global terbaru selalu tercermin; penempelan efeknya
     * sendiri dijaga ensurePlayerFx() pada tiap siaran keadaan dan
     * onResume.
     * Semua penggeser di menu ini REAL-TIME: nilainya ditulis langsung
     * ke instansi efek yang sedang hidup (setBandLevel / setStrength)
     * selagi lagu diputar — bukan render, bukan buat ulang efek, bukan
     * menunggu lagu berikutnya.
     */
    private fun showPlayerEffectsDialog() {
        // PlaAudioFx menyimpan Prefs-nya sendiri (lateinit): pastikan
        // sudah diinisialisasi sebelum penggeser global di bawah
        // memanggil applyAll() — init() idempoten.
        PlaAudioFx.init(this)
        val scroll = android.widget.ScrollView(this)
        val layout = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setPadding(50, 20, 50, 20)
        }
        scroll.addView(layout)

        fun header(text: String) = android.widget.TextView(this).apply {
            this.text = text
            textSize = 16f
            setTextColor(0xFF00BFA5.toInt())
            setPadding(0, 28, 0, 4)
            contentDescription = text
        }
        fun note(text: String) = android.widget.TextView(this).apply {
            this.text = text
            textSize = 12f
            setTextColor(0xFFB0B0B0.toInt())
            setPadding(0, 0, 0, 8)
        }

        layout.addView(note("Menu ini menyesuaikan Equalizer Global secara otomatis: bila Equalizer Global menyala, pemutar mengikuti setelan Equalizer Global; bila mati, pemutar memakai equalizer bawaan Android miliknya sendiri."))

        if (fxPrefs.eqEnabled) {
        // ===== GLOBAL MENYALA: PENGGESER EQUALIZER GLOBAL =====
        // Tidak ada saklar cermin manual di sini — tampilannya
        // mengikuti saklar Equalizer Global di Pengaturan dengan
        // sendirinya. PENGGESER DI SINI SUNGGUHAN (perbaikan
        // 2026-12-06: sebelumnya hanya baris TEKS baca-saja, jadi
        // Lutfi mencoba menggesernya dan tidak bisa): nilainya
        // terikat pada simpanan Equalizer Global yang sama
        // (Prefs.getEqLevel per frekuensi + bassBoost) dan setiap
        // perubahan diterapkan saat itu juga lewat jalan yang sama
        // persis dengan layar Equalizer Global (PlaAudioFx.applyAll)
        // — mengubah dari pemutar = mengubah setelan global itu
        // sendiri, bukan salinannya.
        layout.addView(header("Mengikuti Equalizer Global"))
        layout.addView(note("Equalizer Global sedang MENYALA. Suara pemutar ini diproses oleh Equalizer Global, dan penggeser di bawah ini adalah setelan Equalizer Global itu sendiri — menggesernya mengubah setelan global saat itu juga. Equalizer Pemutar dan Penguat Bass Pemutar TIDAK ikut bekerja dalam keadaan ini, agar satu lagu tidak diproses dua kali."))
        layout.addView(android.widget.TextView(this).apply {
            text = "Status: Equalizer Global MENYALA — pemutar mengikuti Equalizer Global"
            contentDescription = "Status: Equalizer Global MENYALA — pemutar mengikuti Equalizer Global"
            setTextColor(0xFF80CBC4.toInt())
            setPadding(0, 4, 0, 4)
        })
        val bassLabel = android.widget.TextView(this).apply {
            text = "Bass Boost Global: ${fxPrefs.bassBoost / 10}%"
            setTextColor(0xFFFFFFFF.toInt())
            setPadding(0, 16, 0, 0)
        }
        layout.addView(bassLabel)
        layout.addView(SeekBar(this).apply {
            max = 1000
            progress = fxPrefs.bassBoost
            contentDescription = "Penggeser Bass Boost Global, ${fxPrefs.bassBoost / 10} persen"
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    if (fromUser) {
                        fxPrefs.bassBoost = p
                        bassLabel.text = "Bass Boost Global: ${p / 10}%"
                        contentDescription = "Penggeser Bass Boost Global, ${p / 10} persen"
                        PlaAudioFx.applyAll()
                    }
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        })
        for (freq in GlobalFxEngine.ISO_FREQS) {
            val freqText = if (freq >= 1000) "${freq / 1000} kHz" else "$freq Hz"
            val savedDb = fxPrefs.getEqLevel(freq)
            val bandLabel = android.widget.TextView(this).apply {
                text = "$freqText : $savedDb dB"
                setTextColor(0xFFFFFFFF.toInt())
                setPadding(0, 16, 0, 0)
            }
            layout.addView(bandLabel)
            layout.addView(SeekBar(this).apply {
                max = 30
                progress = savedDb + 15
                contentDescription = "Pita Equalizer Global $freqText, $savedDb desibel"
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                        if (fromUser) {
                            val db = p - 15
                            fxPrefs.setEqLevel(freq, db)
                            bandLabel.text = "$freqText : $db dB"
                            contentDescription = "Pita Equalizer Global $freqText, $db desibel"
                            PlaAudioFx.applyAll()
                        }
                    }
                    override fun onStartTrackingTouch(sb: SeekBar?) {}
                    override fun onStopTrackingTouch(sb: SeekBar?) {}
                })
            })
        }
        layout.addView(android.widget.Button(this).apply {
            text = "Buka Layar Equalizer Global"
            contentDescription = "Buka Layar Equalizer Global"
            setOnClickListener {
                startActivity(Intent(this@AudioPlayerActivity, GlobalEqualizerActivity::class.java))
            }
        })
        } else {
        // ===== BAGIAN 1: EQUALIZER PEMUTAR =====
        layout.addView(header("Equalizer Pemutar"))
        layout.addView(note("Hanya untuk musik yang diputar di aplikasi ini. Menggeser pita langsung mengubah bunyi saat itu juga, selagi lagu diputar."))
        val eqBandContainer = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
        }
        val eqSwitch = android.widget.Switch(this).apply {
            text = "Aktifkan Equalizer Pemutar"
            contentDescription = "Saklar Equalizer Pemutar"
            setTextColor(0xFFFFFFFF.toInt())
            isChecked = fxPrefs.playerEqEnabled
        }
        layout.addView(eqSwitch)
        layout.addView(eqBandContainer)

        fun populateEqBands() {
            eqBandContainer.removeAllViews()
            val eq = equalizer
            if (eq == null) {
                eqBandContainer.addView(note("Equalizer pemutar belum menempel — saklarnya harus menyala dan ada lagu yang sedang diputar."))
                return
            }
            val range = eq.bandLevelRange
            for (i in 0 until eq.numberOfBands) {
                val band = i.toShort()
                val freq = try { eq.getCenterFreq(band) / 1000 } catch (_: Throwable) { 0 }
                val freqText = if (freq >= 1000) "${freq / 1000} kHz" else "$freq Hz"
                val level = try { eq.getBandLevel(band).toInt() } catch (_: Throwable) { 0 }
                val label = android.widget.TextView(this).apply {
                    text = "$freqText : ${(level / 100.0).roundToInt()} dB"
                    setTextColor(0xFFFFFFFF.toInt())
                    setPadding(0, 16, 0, 0)
                }
                eqBandContainer.addView(label)
                eqBandContainer.addView(SeekBar(this).apply {
                    max = (range[1] - range[0]).toInt()
                    progress = level - range[0]
                    isEnabled = fxPrefs.playerEqEnabled
                    contentDescription = "Pita Equalizer Pemutar $freqText, ${(level / 100.0).roundToInt()} desibel"
                    setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                        override fun onProgressChanged(sb: SeekBar?, p: Int, u: Boolean) {
                            if (u) {
                                val lv = (p + range[0]).toShort()
                                // REAL-TIME: tulis langsung ke instansi
                                // Equalizer yang sedang hidup.
                                try { equalizer?.setBandLevel(band, lv) } catch (_: Throwable) {}
                                if (freq > 0) fxPrefs.setPlayerEqLevel(freq, lv.toInt())
                                label.text = "$freqText : ${(lv / 100.0).roundToInt()} dB"
                                contentDescription = "Pita Equalizer Pemutar $freqText, ${(lv / 100.0).roundToInt()} desibel"
                            }
                        }
                        override fun onStartTrackingTouch(sb: SeekBar?) {}
                        override fun onStopTrackingTouch(sb: SeekBar?) {}
                    })
                })
            }
        }
        populateEqBands()
        eqSwitch.setOnCheckedChangeListener { _, checked ->
            fxPrefs.playerEqEnabled = checked
            if (checked) {
                ensurePlayerEq()
                if (equalizer == null) Toast.makeText(this, "Putar lagu dulu agar Equalizer Pemutar bisa menempel.", Toast.LENGTH_SHORT).show()
            } else {
                // Saklar mati = efek dilepas dari sesi, bukan hanya diam.
                releasePlayerEq()
            }
            populateEqBands()
        }

        // ===== BAGIAN 2: PENGUAT BASS PEMUTAR =====
        layout.addView(header("Penguat Bass Pemutar"))
        layout.addView(note("Hanya untuk musik yang diputar di aplikasi ini. Menggeser kekuatan langsung mengubah bunyi saat itu juga."))
        val bassSwitch = android.widget.Switch(this).apply {
            text = "Aktifkan Penguat Bass Pemutar"
            contentDescription = "Saklar Penguat Bass Pemutar"
            setTextColor(0xFFFFFFFF.toInt())
            isChecked = fxPrefs.playerBassEnabled
        }
        layout.addView(bassSwitch)
        val bassLabel = android.widget.TextView(this).apply {
            text = "Bass Pemutar: ${fxPrefs.playerBassStrength / 10}%"
            setTextColor(0xFFFFFFFF.toInt())
            setPadding(0, 12, 0, 0)
        }
        layout.addView(bassLabel)
        val bassSeek = SeekBar(this).apply {
            max = 100
            progress = fxPrefs.playerBassStrength / 10
            isEnabled = fxPrefs.playerBassEnabled
            contentDescription = "Penggeser Bass Pemutar, ${fxPrefs.playerBassStrength / 10} persen"
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, u: Boolean) {
                    if (u) {
                        fxPrefs.playerBassStrength = p * 10
                        // REAL-TIME: kekuatan baru ditulis langsung ke
                        // instansi BassBoost yang sedang hidup.
                        applyPlayerBassStrength()
                        bassLabel.text = "Bass Pemutar: $p%"
                        contentDescription = "Penggeser Bass Pemutar, $p persen"
                    }
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        }
        layout.addView(bassSeek)
        bassSwitch.setOnCheckedChangeListener { _, checked ->
            fxPrefs.playerBassEnabled = checked
            if (checked) {
                ensurePlayerBass()
                if (playerBass == null) Toast.makeText(this, "Putar lagu dulu agar Penguat Bass Pemutar bisa menempel.", Toast.LENGTH_SHORT).show()
            } else {
                releasePlayerBass()
            }
            bassSeek.isEnabled = checked
        }

        }

        AlertDialog.Builder(this).setTitle("Efek Suara Pemutar").setView(scroll).setPositiveButton("Tutup", null).show()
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
        ensurePlayerFx()
        handler.removeCallbacks(seekRunnable); handler.postDelayed(seekRunnable, 500)
    }

    override fun onDestroy() {
        super.onDestroy()
        handler.removeCallbacksAndMessages(null)
        try { unregisterReceiver(stateReceiver) } catch (_: Exception) {}
        releasePlayerEq()
        releasePlayerBass()
    }
}