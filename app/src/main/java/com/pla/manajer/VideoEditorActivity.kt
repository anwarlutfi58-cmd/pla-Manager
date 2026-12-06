package com.pla.manajer

import android.app.AlertDialog
import android.content.ContentValues
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.view.View
import android.widget.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import com.arthenica.ffmpegkit.FFmpegKit
import com.arthenica.ffmpegkit.ReturnCode
import com.pla.manajer.databinding.ActivityVideoEditorBinding
import com.pla.manajer.util.*
import java.io.File
import java.io.FileOutputStream

class VideoEditorActivity : AppCompatActivity() {
    private lateinit var b: ActivityVideoEditorBinding
    private lateinit var notif: NotificationHelper
    private val imageUris = mutableListOf<Uri>()
    private var audioUri: Uri? = null
    private var videoUri: Uri? = null
    private var isLandscape = false

    private var lastExportedFile: File? = null
    private var extraVideoFilter = ""
    private var useReverse = false
    private var useMute = false
    private var useGif = false

    private val beautyFilters = arrayOf(
        "Normal",
        "Kulit Halus Pro", "Wajah Cerah Natural", "Mata Tajam & Glowing",
        "Bibir Merah Alami", "Rona Pipi Soft", "Anti-Keriput Halus",
        "Ton Warna Sinematik", "Glow Kulit Premium",
        "Vintage", "Sepia", "Black & White", "HDR", "Cyberpunk",
        "Neon", "Retro", "Cinematic", "Cold", "Warm", "Fade",
        "Dramatic", "Pastel", "Glitch", "Invert"
    )

    private val soundEffects = arrayOf("Tidak Ada", "Tepuk Tangan", "Hujan", "Angin", "Suara Hati (Detak)", "Petir", "Sorak Sorai", "Sirene", "Klik Kamera", "Bunyi Pop", "Whoosh", "Alarm")

    private val pickImagesLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == RESULT_OK) {
            val data = result.data
            if (data?.clipData != null) {
                val clipData = data.clipData!!
                for (i in 0 until clipData.itemCount) {
                    imageUris.add(clipData.getItemAt(i).uri)
                }
            } else if (data?.data != null) {
                imageUris.add(data.data!!)
            }
            videoUri = null
            updatePreview()
        }
    }

    private val pickVideoLauncher = registerForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri != null) {
            videoUri = uri
            imageUris.clear()
            b.ivPreview.setImageResource(android.R.drawable.ic_media_play)
            b.tvNoImage.visibility = View.GONE
            Toast.makeText(this, "Video terpilih: ${getFileName(uri)}", Toast.LENGTH_SHORT).show()
        }
    }

    private val pickAudioLauncher = registerForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri != null) {
            audioUri = uri
            b.tvAudioSelected.text = getFileName(uri)
        }
    }

    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        b = ActivityVideoEditorBinding.inflate(layoutInflater)
        setContentView(b.root)
        notif = NotificationHelper(this)

        // Editor video bergantung pada FFmpeg (pustaka native 64-bit); di
        // HP 32-bit tutup dengan penjelasan, bukan tertutup mendadak.
        if (!FfmpegSupport.guard(this)) return

        b.spinnerVideoFilters.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, beautyFilters)
        b.spinnerEffects.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, VideoProHelper.visualEffects)
        b.spinnerTextPos.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, VideoProHelper.watermarkPositions)
        b.spinnerTextColor.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, arrayOf("Putih", "Hitam", "Kuning", "Merah", "Biru", "Hijau"))
        b.spinnerSoundEffects.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, soundEffects)
        b.spinnerRatio.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, arrayOf("16:9 (Lanskap)", "9:16 (Potret/TikTok)", "1:1 (Persegi)"))

        b.btnBack.setOnClickListener { finish() }

        b.toolAddImage.setOnClickListener {
            val intent = Intent(Intent.ACTION_GET_CONTENT)
            intent.type = "image/*"
            intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
            pickImagesLauncher.launch(intent)
        }
        b.toolAddVideo.setOnClickListener { pickVideoLauncher.launch("video/*") }

        b.toolDuration.setOnClickListener { showPanel(b.panelDuration) }
        b.toolAudio.setOnClickListener { showPanel(b.panelAudio) }
        b.toolRatio.setOnClickListener { showPanel(b.panelRatio) }
        b.toolFilter.setOnClickListener { showPanel(b.panelFilter) }
        b.toolText.setOnClickListener { showPanel(b.panelText) }
        b.toolEffects.setOnClickListener { showPanel(b.panelEffects) }
        b.toolSpeed.setOnClickListener { showPanel(b.panelSpeed) }
        b.toolVolume.setOnClickListener { showPanel(b.panelVolume) }

        b.toolReverse.setOnClickListener {
            useReverse = !useReverse
            Toast.makeText(this, if (useReverse) "Reverse Aktif" else "Reverse Dimatikan", Toast.LENGTH_SHORT).show()
        }
        b.toolMute.setOnClickListener {
            useMute = !useMute
            Toast.makeText(this, if (useMute) "Mute Aktif" else "Mute Dimatikan", Toast.LENGTH_SHORT).show()
        }
        b.toolGif.setOnClickListener {
            useGif = !useGif
            Toast.makeText(this, if (useGif) "Mode GIF Aktif" else "Mode GIF Dimatikan", Toast.LENGTH_SHORT).show()
        }

        b.toolRotateScreen.setOnClickListener {
            isLandscape = !isLandscape
            requestedOrientation = if (isLandscape) {
                android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
            } else {
                android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            }
        }

        b.btnPickAudio.setOnClickListener { pickAudioLauncher.launch("audio/*") }
        b.toolExtractAudio.setOnClickListener { extractAudioOnly() }
        b.toolGrabFrame.setOnClickListener { grabFrame() }
        b.toolCompress.setOnClickListener { compressVideo() }
        b.toolRotateVideo.setOnClickListener { rotateVideo90() }

        // Susun ulang tombol agar rapi: ekspor paling bawah & menonjol
        val parent = b.btnExport.parent as? LinearLayout
        if (parent != null) {
            parent.removeAllViews()
            parent.orientation = LinearLayout.VERTICAL

            val btnPlay = Button(this).apply {
                text = "▶️ Putar Hasil Video"
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = 8 }
                setOnClickListener {
                    val file = lastExportedFile
                    if (file != null && file.exists()) {
                        VideoPlayerHelper.playVideo(this@VideoEditorActivity, file)
                    } else {
                        val dir = File(Environment.getExternalStorageDirectory(), "PlaProjects/Edit_Video")
                        val lastVideo = dir.listFiles()?.filter { it.extension == "mp4" }?.maxByOrNull { it.lastModified() }
                        if (lastVideo != null) {
                            VideoPlayerHelper.playVideo(this@VideoEditorActivity, lastVideo)
                        } else {
                            Toast.makeText(this@VideoEditorActivity, "Belum ada video yang dibuat.", Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            }

            val btnAdvanced = Button(this).apply {
                text = "🔧 Alat Video Lanjutan (Potong/Mute/GIF)"
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = 8 }
                setOnClickListener { showRealVideoTools() }
            }

            b.btnExport.apply {
                text = "📤 Ekspor Video"
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = 16 }
                setBackgroundColor(Color.parseColor("#00BFA5"))
                setTextColor(Color.WHITE)
                textSize = 18f
            }

            parent.addView(btnPlay)
            parent.addView(btnAdvanced)
            parent.addView(b.btnExport)
        }

        b.btnExport.setOnClickListener {
            if (imageUris.isEmpty() && videoUri == null) {
                Toast.makeText(this, "Pilih gambar atau video terlebih dahulu!", Toast.LENGTH_SHORT).show()
            } else {
                showExportDialog()
            }
        }
    }

    private fun showRealVideoTools() {
        if (videoUri == null) {
            Toast.makeText(this, "Pilih video dulu lewat tombol 🎬 di baris alat!", Toast.LENGTH_LONG).show()
            return
        }
        val options = arrayOf("Potong Video (Trim)", "Hapus Suara (Mute)", "Percepat Video 2x", "Jadikan GIF")
        AlertDialog.Builder(this)
            .setTitle("Alat Video Lanjutan")
            .setItems(options) { _, which ->
                when (which) {
                    0 -> showTrimDialog()
                    1 -> {
                        useMute = true
                        Toast.makeText(this, "Suara akan dihapus saat ekspor", Toast.LENGTH_SHORT).show()
                    }
                    2 -> {
                        extraVideoFilter = RealVideoHelper.getSpeedUpCommand(2.0f)
                        Toast.makeText(this, "Video akan dipercepat 2x saat ekspor", Toast.LENGTH_SHORT).show()
                    }
                    3 -> {
                        useGif = true
                        Toast.makeText(this, "Video akan diubah jadi GIF saat ekspor", Toast.LENGTH_SHORT).show()
                    }
                }
            }.show()
    }

    private fun showTrimDialog() {
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(50, 20, 50, 20)
        }
        val etStart = EditText(this).apply { hint = "Mulai (contoh: 00:00:05)" }
        val etEnd = EditText(this).apply { hint = "Selesai (contoh: 00:00:15)" }
        layout.addView(etStart)
        layout.addView(etEnd)

        AlertDialog.Builder(this)
            .setTitle("Potong Video")
            .setView(layout)
            .setPositiveButton("Simpan") { _, _ ->
                val start = etStart.text.toString()
                val end = etEnd.text.toString()
                if (start.isNotEmpty() && end.isNotEmpty()) {
                    extraVideoFilter = RealVideoHelper.getTrimCommand(start, end)
                    Toast.makeText(this, "Video akan dipotong saat ekspor", Toast.LENGTH_SHORT).show()
                }
            }.setNegativeButton("Batal", null).show()
    }

    private fun showPanel(panelToShow: View) {
        b.panelControls.visibility = View.VISIBLE
        b.panelDuration.visibility = View.GONE
        b.panelAudio.visibility = View.GONE
        b.panelRatio.visibility = View.GONE
        b.panelFilter.visibility = View.GONE
        b.panelText.visibility = View.GONE
        b.panelSpeed.visibility = View.GONE
        b.panelVolume.visibility = View.GONE
        b.panelEffects.visibility = View.GONE
        panelToShow.visibility = View.VISIBLE
    }

    private fun updatePreview() {
        if (imageUris.isNotEmpty()) {
            b.ivPreview.setImageURI(imageUris.first())
            b.tvNoImage.visibility = View.GONE
            Toast.makeText(this, "${imageUris.size} gambar dipilih", Toast.LENGTH_SHORT).show()
        }
    }

    private fun showExportDialog() {
        val dialogView = layoutInflater.inflate(R.layout.dialog_export_video, null)
        val spinnerRes = dialogView.findViewById<Spinner>(R.id.spinnerResolution)
        val spinnerFps = dialogView.findViewById<Spinner>(R.id.spinnerFps)

        spinnerRes.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, arrayOf("400p (Hemat Data)", "720p (HD)", "1080p (Full HD)"))
        spinnerFps.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, arrayOf("30 FPS", "60 FPS"))

        AlertDialog.Builder(this)
            .setView(dialogView)
            .setPositiveButton("Mulai Ekspor") { _, _ ->
                val resolution = when (spinnerRes.selectedItemPosition) {
                    0 -> "640:360"
                    1 -> "1280:720"
                    else -> "1920:1080"
                }
                val fps = if (spinnerFps.selectedItemPosition == 0) "30" else "60"
                if (videoUri != null) renderRealVideo(resolution, fps) else renderSlideshow(resolution, fps)
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    /** Filter kecantikan PRO. Semua string aman dari escape ilegal Kotlin. */
    private fun getBeautyFilterCommand(filterName: String): String {
        return when (filterName) {
            "Kulit Halus Pro" ->
                "split[a][b];[a]boxblur=4:1[c];[b][c]blend=all_mode='overlay':all_opacity=0.35[d];[d]unsharp=5:5:0.7"
            "Wajah Cerah Natural" ->
                "eq=brightness=0.08:contrast=1.05:saturation=1.1,gamma=1.08"
            "Mata Tajam & Glowing" ->
                "unsharp=7:7:1.0,hqdn3d=1.5:1.5:3:3"
            "Bibir Merah Alami" ->
                "colorchannelmixer=rr=1.12:rg=-0.04:rb=-0.04:gr=-0.04:gg=1.04:gb=-0.04:br=-0.04:bg=-0.04:bb=1.0"
            "Rona Pipi Soft" ->
                "colorbalance=rs=0.08:gs=0.02:bs=-0.02,eq=saturation=1.08"
            "Anti-Keriput Halus" ->
                "hqdn3d=2:2:7:7,unsharp=3:3:0.4"
            "Ton Warna Sinematik" ->
                "curves=preset=medium_contrast,colorbalance=rs=0.04:gs=0.02:bs=-0.04"
            "Glow Kulit Premium" ->
                "split[a][b];[a]boxblur=6:2[c];[b][c]blend=all_mode='screen':all_opacity=0.25[d];[d]eq=saturation=1.12"
            "Vintage" -> "curves=preset=vintage"
            "Sepia" -> "colorchannelmixer=.393:.769:.189:0:.349:.686:.168:0:.272:.534:.131"
            "Black & White" -> "hue=s=0"
            "HDR" -> "eq=contrast=1.4:saturation=1.3"
            "Cyberpunk" -> "colorbalance=rs=0.25:gs=-0.1:bs=0.4,eq=contrast=1.2"
            "Neon" -> "eq=contrast=1.3:brightness=0.05:saturation=1.8"
            "Retro" -> "curves=preset=color_negative"
            "Cinematic" -> "curves=preset=strong_contrast,colorbalance=bs=0.08"
            "Cold" -> "colorbalance=bs=0.3:gs=0.1"
            "Warm" -> "colorbalance=rs=0.3:gs=0.1"
            "Fade" -> "eq=brightness=0.1:contrast=0.8"
            "Dramatic" -> "eq=contrast=1.5:brightness=-0.1"
            "Pastel" -> "eq=saturation=0.6:brightness=0.1"
            "Glitch" -> "noise=alls=20:allf=t+u"
            "Invert" -> "negate"
            else -> ""
        }
    }

    private fun isComplexFilter(cmd: String): Boolean = cmd.contains("split[") || cmd.contains(";")

    private fun renderRealVideo(resolution: String, fps: String) {
        b.btnExport.isEnabled = false
        b.btnExport.text = "⏳ Memproses Video..."
        notif.showEdit("Memproses Video", "Mengedit video asli...")

        val outputDir = File(Environment.getExternalStorageDirectory(), "PlaProjects/Edit_Video")
        if (!outputDir.exists()) outputDir.mkdirs()
        val ext = if (useGif) "gif" else "mp4"
        val outputFile = File(outputDir, "EDIT_VIDEO_${System.currentTimeMillis()}.$ext")
        lastExportedFile = outputFile

        // Baca semua masukan UI di benang utama SEBELUM pekerjaan berat.
        val effectFilter = VideoProHelper.getVisualFilter(b.spinnerEffects.selectedItem?.toString() ?: "")
        val beautyCmd = getBeautyFilterCommand(b.spinnerVideoFilters.selectedItem?.toString() ?: "")
        val wmText = b.etWatermark.text.toString().replace("'", "").replace(":", " ")
        var wmCmd = ""
        if (wmText.isNotEmpty()) {
            val pos = VideoProHelper.getWatermarkPosition(b.spinnerTextPos.selectedItem?.toString() ?: "")
            val color = when (b.spinnerTextColor.selectedItemPosition) {
                1 -> "black"; 2 -> "yellow"; 3 -> "red"; 4 -> "blue"; 5 -> "green"; else -> "white"
            }
            wmCmd = ",drawtext=text='$wmText':fontcolor=$color:fontsize=36:box=1:boxcolor=black@0.5:$pos"
        }
        val srcUri = videoUri
        val extraFilter = extraVideoFilter
        val rev = useReverse
        val mute = useMute
        val gif = useGif

        // Penyalinan berkas masukan + penyusunan perintah berjalan di
        // benang LATAR. Sebelumnya penyalinan video (bisa ratusan MB)
        // berjalan di benang utama sehingga aplikasi bisa terhenti (ANR)
        // dan ditutup sistem saat ekspor dimulai.
        Thread {
            try {
                val tempVideo = File(cacheDir, "input_video.mp4")
                contentResolver.openInputStream(srcUri!!)?.use { input ->
                    FileOutputStream(tempVideo).use { output -> input.copyTo(output) }
                }

                val baseFilter = StringBuilder("scale=$resolution,setsar=1,fps=$fps")
                if (effectFilter.isNotEmpty()) baseFilter.append(",$effectFilter")

                val cmd = StringBuilder("-y ")
                if (extraFilter.contains("-ss")) cmd.append("$extraFilter ")
                cmd.append("-i \"${tempVideo.absolutePath}\" ")

                if (beautyCmd.isNotEmpty() && isComplexFilter(beautyCmd)) {
                    // Tanda air digabung ke rantai -filter_complex yang sama.
                    // Sebelumnya cabang ini menambahkan -vf TERPISAH di
                    // samping -filter_complex, yang selalu ditolak FFmpeg
                    // (dua sumber filter untuk keluaran yang sama).
                    val chain = if (wmCmd.isNotEmpty())
                        "[0:v]$baseFilter[base];[base]$beautyCmd[wm];[wm]${wmCmd.removePrefix(",")}[out]"
                    else
                        "[0:v]$baseFilter[base];[base]$beautyCmd[out]"
                    cmd.append("-filter_complex \"$chain\" -map \"[out]\" ")
                    if (!mute) cmd.append("-map 0:a? ")
                } else {
                    val vFilter = StringBuilder(baseFilter)
                    if (beautyCmd.isNotEmpty()) vFilter.append(",$beautyCmd")
                    if (rev) vFilter.append(",reverse")
                    vFilter.append(wmCmd)
                    cmd.append("-vf \"$vFilter\" ")
                }

                if (gif) {
                    cmd.append("-an ")
                } else if (mute) {
                    cmd.append("-c:v libx264 -pix_fmt yuv420p -an ")
                } else if (extraFilter.isNotEmpty() && !extraFilter.contains("-ss")) {
                    cmd.append(extraFilter).append(" ")
                } else {
                    cmd.append("-c:v libx264 -pix_fmt yuv420p -c:a aac ")
                }

                cmd.append("\"${outputFile.absolutePath}\"")

                FFmpegKit.executeAsync(cmd.toString(), { session ->
                    runOnUiThread {
                        b.btnExport.isEnabled = true
                        b.btnExport.text = "📤 Ekspor Video"
                        notif.hideEdit()
                        val ok = try { ReturnCode.isSuccess(session.returnCode) } catch (t: Throwable) { false }
                        if (ok) {
                            registerVideoToMediaStore(outputFile)
                            Toast.makeText(this, "✅ Berhasil! Tekan 'Putar Hasil Video'", Toast.LENGTH_LONG).show()
                            CompletionSound.play(this)
                            extraVideoFilter = ""
                            useReverse = false; useMute = false; useGif = false
                        } else {
                            val logs = try { session.allLogsAsString } catch (t: Throwable) { null }
                            val trace = try { session.failStackTrace } catch (t: Throwable) { null }
                            com.pla.manajer.util.ExportErrorHelper.show(this, "Ekspor Video Gagal", com.pla.manajer.util.ExportErrorHelper.fromFfmpeg(logs, trace, "Ekspor video"))
                        }
                    }
                }, { }, { })

            } catch (t: Throwable) {
                runOnUiThread {
                    b.btnExport.isEnabled = true
                    b.btnExport.text = "📤 Ekspor Video"
                    notif.hideEdit()
                    com.pla.manajer.util.ExportErrorHelper.show(this, "Ekspor Video Gagal", com.pla.manajer.util.ExportErrorHelper.fromThrowable(t, "Ekspor video"))
                }
            }
        }.start()
    }

    private fun renderSlideshow(resolution: String, fps: String) {
        b.btnExport.isEnabled = false
        b.btnExport.text = "⏳ Memproses Slideshow..."
        notif.showEdit("Membuat Video", "Mengekspor ${imageUris.size} gambar ke MP4...")

        val duration = b.etDuration.text.toString().toIntOrNull() ?: 3
        val concatFile = File(cacheDir, "concat_list.txt")
        val outputDir = File(Environment.getExternalStorageDirectory(), "PlaProjects/Edit_Video")
        if (!outputDir.exists()) outputDir.mkdirs()
        val outputFile = File(outputDir, "EDIT_${System.currentTimeMillis()}.mp4")
        lastExportedFile = outputFile

        // Baca masukan UI di benang utama, lalu kerjakan penyalinan berkas
        // dan penyusunan perintah di benang LATAR (dulu semua penyalinan
        // gambar berjalan di benang utama -> berisiko ANR saat ekspor).
        val effectFilter = VideoProHelper.getVisualFilter(b.spinnerEffects.selectedItem?.toString() ?: "")
        val beautyCmd = getBeautyFilterCommand(b.spinnerVideoFilters.selectedItem?.toString() ?: "")
        val wmText = b.etWatermark.text.toString().replace("'", "").replace(":", " ")
        var wmCmd = ""
        if (wmText.isNotEmpty()) {
            val pos = VideoProHelper.getWatermarkPosition(b.spinnerTextPos.selectedItem?.toString() ?: "")
            val color = when (b.spinnerTextColor.selectedItemPosition) {
                1 -> "black"; 2 -> "yellow"; 3 -> "red"; 4 -> "blue"; 5 -> "green"; else -> "white"
            }
            wmCmd = ",drawtext=text='$wmText':fontcolor=$color:fontsize=36:box=1:boxcolor=black@0.5:$pos"
        }
        val imgUris = imageUris.toList()
        val bgmUri = audioUri
        val mute = useMute

        Thread {
            try {
                val writer = concatFile.bufferedWriter()
                imgUris.forEachIndexed { idx, uri ->
                    val tempImg = File(cacheDir, "img_$idx.jpg")
                    contentResolver.openInputStream(uri)?.use { input ->
                        FileOutputStream(tempImg).use { output -> input.copyTo(output) }
                    }
                    writer.write("file '${tempImg.absolutePath}'\n")
                    writer.write("duration $duration\n")
                }
                val lastImg = File(cacheDir, "img_last.jpg")
                contentResolver.openInputStream(imgUris.last())?.use { input ->
                    FileOutputStream(lastImg).use { output -> input.copyTo(output) }
                }
                writer.write("file '${lastImg.absolutePath}'\n")
                writer.close()

                val baseFilter = StringBuilder("scale=$resolution,setsar=1,fps=$fps")
                if (effectFilter.isNotEmpty()) baseFilter.append(",$effectFilter")

                val cmd = StringBuilder("-y -f concat -safe 0 -i \"${concatFile.absolutePath}\" ")
                if (bgmUri != null && !mute) {
                    val tempAudio = File(cacheDir, "bgm.m4a")
                    contentResolver.openInputStream(bgmUri)?.use { input ->
                        FileOutputStream(tempAudio).use { output -> input.copyTo(output) }
                    }
                    cmd.append("-i \"${tempAudio.absolutePath}\" ")
                }

                if (beautyCmd.isNotEmpty() && isComplexFilter(beautyCmd)) {
                    // Sama seperti render video asli: tanda air digabung ke
                    // rantai -filter_complex, bukan -vf terpisah.
                    val chain = if (wmCmd.isNotEmpty())
                        "[0:v]$baseFilter[base];[base]$beautyCmd[wm];[wm]${wmCmd.removePrefix(",")}[out]"
                    else
                        "[0:v]$baseFilter[base];[base]$beautyCmd[out]"
                    cmd.append("-filter_complex \"$chain\" -map \"[out]\" ")
                    if (bgmUri != null && !mute) cmd.append("-map 1:a ")
                } else {
                    val vFilter = StringBuilder(baseFilter)
                    if (beautyCmd.isNotEmpty()) vFilter.append(",$beautyCmd")
                    vFilter.append(wmCmd)
                    cmd.append("-vf \"$vFilter\" ")
                }

                cmd.append("-c:v libx264 -pix_fmt yuv420p ")
                if (mute) cmd.append("-an ")
                else if (bgmUri != null) cmd.append("-c:a aac -shortest ")
                cmd.append("\"${outputFile.absolutePath}\"")

                FFmpegKit.executeAsync(cmd.toString(), { session ->
                    runOnUiThread {
                        b.btnExport.isEnabled = true
                        b.btnExport.text = "📤 Ekspor Video"
                        notif.hideEdit()
                        val ok = try { ReturnCode.isSuccess(session.returnCode) } catch (t: Throwable) { false }
                        if (ok) {
                            registerVideoToMediaStore(outputFile)
                            Toast.makeText(this, "✅ Berhasil! Tekan 'Putar Hasil Video'", Toast.LENGTH_LONG).show()
                            CompletionSound.play(this)
                            useMute = false; useGif = false; useReverse = false
                        } else {
                            val logs = try { session.allLogsAsString } catch (t: Throwable) { null }
                            val trace = try { session.failStackTrace } catch (t: Throwable) { null }
                            com.pla.manajer.util.ExportErrorHelper.show(this, "Buat Video Gagal", com.pla.manajer.util.ExportErrorHelper.fromFfmpeg(logs, trace, "Pembuatan video"))
                        }
                    }
                }, { }, { })
            } catch (t: Throwable) {
                runOnUiThread {
                    b.btnExport.isEnabled = true
                    b.btnExport.text = "📤 Ekspor Video"
                    notif.hideEdit()
                    com.pla.manajer.util.ExportErrorHelper.show(this, "Ekspor Video Gagal", com.pla.manajer.util.ExportErrorHelper.fromThrowable(t, "Ekspor video"))
                }
            }
        }.start()
    }

    private fun registerVideoToMediaStore(file: File) {
        try {
            val values = ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, file.name)
                put(MediaStore.Video.Media.MIME_TYPE, if (file.extension == "gif") "image/gif" else "video/mp4")
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/PlaProjects")
                } else {
                    put(MediaStore.Video.Media.DATA, file.absolutePath)
                }
            }
            contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
        } catch (e: Exception) { }
    }

    private fun getFileName(uri: Uri): String {
        var name = "File Terpilih"
        contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (cursor.moveToFirst()) name = cursor.getString(nameIndex)
        }
        return name
    }

    // ===== ALAT BARU (saran Lutfi): ekstrak audio, ambil gambar, kompres, putar video =====
    private fun ensureInputVideoFile(): File? {
        if (videoUri == null) { Toast.makeText(this, "Pilih video dulu.", Toast.LENGTH_SHORT).show(); return null }
        val tempVideo = File(cacheDir, "input_video_tools.mp4")
        return try {
            contentResolver.openInputStream(videoUri!!)?.use { input -> FileOutputStream(tempVideo).use { out -> input.copyTo(out) } }
            tempVideo
        } catch (e: Exception) { null }
    }

    private fun runVideoTool(cmd: String, doneMsg: String) {
        Toast.makeText(this, "Memproses... mohon tunggu.", Toast.LENGTH_LONG).show()
        notif.showEdit("Memproses Video", doneMsg)
        try {
            FFmpegKit.executeAsync(cmd, { session ->
                runOnUiThread {
                    notif.hideEdit()
                    val ok = try { com.arthenica.ffmpegkit.ReturnCode.isSuccess(session.returnCode) } catch (t: Throwable) { false }
                    if (ok) Toast.makeText(this, doneMsg, Toast.LENGTH_LONG).show()
                    else {
                        val logs = try { session.allLogsAsString } catch (t: Throwable) { null }
                        val trace = try { session.failStackTrace } catch (t: Throwable) { null }
                        com.pla.manajer.util.ExportErrorHelper.show(this, "Proses Video Gagal", com.pla.manajer.util.ExportErrorHelper.fromFfmpeg(logs, trace, "Proses video"))
                    }
                }
            })
        } catch (t: Throwable) {
            notif.hideEdit()
            com.pla.manajer.util.ExportErrorHelper.show(this, "Proses Video Gagal", com.pla.manajer.util.ExportErrorHelper.fromThrowable(t, "Proses video"))
        }
    }

    private fun extractAudioOnly() {
        val input = ensureInputVideoFile() ?: return
        val outDir = File(Environment.getExternalStorageDirectory(), "PlaProjects/Ambil_Suara").apply { mkdirs() }
        val out = File(outDir, "SUARA_${System.currentTimeMillis()}.mp3")
        runVideoTool("-y -i \"${input.absolutePath}\" -vn -c:a libmp3lame -b:a 192k \"${out.absolutePath}\"", "Suara saja tersimpan: PlaProjects/Ambil_Suara/${out.name}")
    }

    private fun grabFrame() {
        val input = ensureInputVideoFile() ?: return
        val et = android.widget.EditText(this).apply { hint = "Detik ke-berapa? (mis. 3)"; inputType = android.text.InputType.TYPE_CLASS_NUMBER; setText("1") }
        androidx.appcompat.app.AlertDialog.Builder(this).setTitle("Ambil Gambar dari Video").setView(et)
            .setPositiveButton("Ambil") { _, _ ->
                val sec = et.text.toString().toIntOrNull() ?: 1
                val outDir = File(Environment.getExternalStorageDirectory(), "PlaProjects/Ambil_Gambar").apply { mkdirs() }
                val out = File(outDir, "GAMBAR_${System.currentTimeMillis()}.jpg")
                runVideoTool("-y -ss $sec -i \"${input.absolutePath}\" -frames:v 1 -q:v 2 \"${out.absolutePath}\"", "Gambar tersimpan: PlaProjects/Ambil_Gambar/${out.name}")
            }.setNegativeButton("Batal", null).show()
    }

    private fun compressVideo() {
        val input = ensureInputVideoFile() ?: return
        val outDir = File(Environment.getExternalStorageDirectory(), "PlaProjects/Kompres_Video").apply { mkdirs() }
        val out = File(outDir, "KOMPRES_${System.currentTimeMillis()}.mp4")
        runVideoTool("-y -i \"${input.absolutePath}\" -vf scale=-2:480 -c:v libx264 -crf 28 -preset medium -c:a aac -b:a 96k \"${out.absolutePath}\"", "Video terkompres tersimpan: PlaProjects/Kompres_Video/${out.name}")
    }

    private fun rotateVideo90() {
        val input = ensureInputVideoFile() ?: return
        val outDir = File(Environment.getExternalStorageDirectory(), "PlaProjects/Putar_Video").apply { mkdirs() }
        val out = File(outDir, "PUTAR_${System.currentTimeMillis()}.mp4")
        runVideoTool("-y -i \"${input.absolutePath}\" -vf transpose=1 -c:v libx264 -pix_fmt yuv420p -c:a copy \"${out.absolutePath}\"", "Video terputar 90 derajat: PlaProjects/Putar_Video/${out.name}")
    }

    override fun onDestroy() {
        super.onDestroy()
        notif.hideEdit()
    }
}