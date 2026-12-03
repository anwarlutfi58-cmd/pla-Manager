package com.pla.manajer.util

import android.content.Context
import android.media.MediaPlayer
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import com.arthenica.ffmpegkit.FFmpegKit
import com.arthenica.ffmpegkit.ReturnCode
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

object AudioProcessHelper {

    private val mainHandler = Handler(Looper.getMainLooper())

    /**
     * Sampaikan hasil ekspor ke benang utama, tepat satu kali, dan jangan
     * pernah biarkan pengecualian apa pun (termasuk Error) dari rantai
     * callback membunuh proses: kegagalan selalu berakhir sebagai pesan
     * error lewat onError. Callback FFmpegKit berjalan di benang latar
     * milik FFmpegKit yang tidak punya Looper, jadi Toast/UI tidak boleh
     * disentuh langsung dari sana.
     */
    private fun deliver(delivered: AtomicBoolean, block: () -> Unit, fallback: () -> Unit) {
        mainHandler.post {
            if (!delivered.compareAndSet(false, true)) return@post
            try { block() } catch (t: Throwable) {
                try { fallback() } catch (_: Throwable) {}
            }
        }
    }

    fun renderAudio(
        context: Context,
        inputFile: File,
        outputFile: File,
        simpleFilters: List<String>,
        hasMb: Boolean,
        mbIntensity: Int,
        xoConfig: com.pla.manajer.logic.audio.CrossoverConfig? = null,
        isTrim: Boolean,
        startTime: String,
        endTime: String,
        format: String,
        bitDepth: String,
        bitrate: String,
        sampleRate: String,
        qualityPercent: Int = 100,
        removeMeta: Boolean,
        onSuccess: (File) -> Unit,
        onError: (String) -> Unit
    ) {
        val cmd = StringBuilder("-y ")
        if (isTrim && endTime != "00:00:00") cmd.append("-ss $startTime -to $endTime ")
        cmd.append("-i \"${inputFile.absolutePath}\" ")
        
        // Grafik multiband/crossover memakai implementasi yang SAMA
        // dengan pratinjau (AudioFilterBuilder) agar hasil simpan =
        // yang didengar. Crossover aktif menggantikan grafik multiband.
        if (xoConfig != null) cmd.append("-filter_complex \"${com.pla.manajer.logic.audio.AudioFilterBuilder.buildCrossoverFilterGraph(simpleFilters, xoConfig)}\" -map \"[xo_out]\" ")
        else if (hasMb) cmd.append("-filter_complex \"${com.pla.manajer.logic.audio.AudioFilterBuilder.buildMultibandFilterGraph(simpleFilters, mbIntensity)}\" -map \"[mb_out]\" ")
        else if (simpleFilters.isNotEmpty()) cmd.append("-filter_complex \"[0:a]${simpleFilters.joinToString(",")}[out]\" -map \"[out]\" ")

        // Mutu keluaran (persen): untuk format terkompresi, bitrate efektif
        // diskalakan oleh persen mutu; MP3 VBR memakai skala -q:a.
        val kbps = bitrate.replace("k", "").toIntOrNull() ?: 192
        val effKbps = (kbps * qualityPercent / 100).coerceIn(32, 320)
        val effBitrate = "${effKbps}k"
        when (format) {
            "flac" -> cmd.append("-c:a flac -compression_level ${(qualityPercent * 12 / 100)} " + if (bitDepth == "16-bit") "-sample_fmt s16 " else "-sample_fmt s32 ")
            "flac12" -> cmd.append("-c:a flac -compression_level 12 " + if (bitDepth == "16-bit") "-sample_fmt s16 " else "-sample_fmt s32 ")
            // WAV kini menghormati pilihan kedalaman bit 16/24/32 bit.
            "wav" -> cmd.append(when (bitDepth) { "24-bit" -> "-c:a pcm_s24le "; "32-bit" -> "-c:a pcm_s32le "; else -> "-c:a pcm_s16le " })
            "wav24" -> cmd.append("-c:a pcm_s24le ")
            "aiff" -> cmd.append(when (bitDepth) { "16-bit" -> "-c:a pcm_s16be "; "32-bit" -> "-c:a pcm_s32be "; else -> "-c:a pcm_s24be " })
            "mp3vbr" -> cmd.append("-c:a libmp3lame -q:a ${(9 - qualityPercent * 9 / 100).coerceIn(0, 9)} ")
            "mp3" -> cmd.append("-c:a libmp3lame -b:a $effBitrate ")
            "aac" -> cmd.append("-c:a aac -b:a $effBitrate ")
            "m4a" -> cmd.append("-c:a aac -b:a $effBitrate ")
            "opus" -> cmd.append("-c:a libopus -b:a $effBitrate ")
            else -> cmd.append("-b:a $effBitrate ")
        }

        // Laju sampel pilihan pengguna berlaku untuk SEMUA format
        // (sebelumnya hanya mp3/aac/m4a/vbr).
        cmd.append("-ar $sampleRate ")
        if (removeMeta) cmd.append("-map_metadata -1 ")
        cmd.append("\"${outputFile.absolutePath}\"")

        val delivered = AtomicBoolean(false)
        try {
            FFmpegKit.executeAsync(cmd.toString()) { session ->
                try {
                    if (ReturnCode.isSuccess(session.returnCode)) {
                        deliver(delivered, { onSuccess(outputFile) },
                            { onError("Gagal menampilkan hasil ekspor audio.") })
                    } else {
                        val msg = try { session.failStackTrace } catch (t: Throwable) { null }
                            ?: "Gagal memproses audio."
                        deliver(delivered, { onError(msg) },
                            { onError("Gagal memproses audio.") })
                    }
                } catch (t: Throwable) {
                    deliver(delivered, { onError("Gagal memproses audio: ${t.message ?: "kesalahan tak terduga"}") },
                        { onError("Gagal memproses audio.") })
                }
            }
        } catch (t: Throwable) {
            // Termasuk Error pemuatan pustaka native (UnsatisfiedLinkError):
            // ekspor gagal sebagai PESAN, bukan aplikasi tertutup.
            deliver(delivered, { onError("Ekspor tidak dapat dimulai: ${t.message ?: "FFmpeg tidak tersedia"}") },
                { onError("Ekspor tidak dapat dimulai.") })
        }
    }

    /**
     * Pisah kanal stereo menjadi dua file mono (kiri & kanan) memakai
     * filter FFmpeg channelsplit. Hasil disimpan ke PlaProjects/Edit_Audio
     * dengan akhiran _L dan _R. Dipanggil dari AudioProMenuHelper.
     */
    fun splitChannels(context: Context, inputFile: File, notif: NotificationHelper) {
        val outDir = File(Environment.getExternalStorageDirectory(), "PlaProjects/Edit_Audio")
        if (!outDir.exists()) outDir.mkdirs()
        val base = inputFile.nameWithoutExtension
        val stamp = System.currentTimeMillis()
        val leftFile = File(outDir, "${base}_L_$stamp.wav")
        val rightFile = File(outDir, "${base}_R_$stamp.wav")
        val cmd = "-y -i \"${inputFile.absolutePath}\" " +
            "-filter_complex \"[0:a]channelsplit=channel_layout=stereo[left][right]\" " +
            "-map \"[left]\" \"${leftFile.absolutePath}\" " +
            "-map \"[right]\" \"${rightFile.absolutePath}\""
        notif.showEdit("Memisah Kanal", inputFile.name)
        // Callback FFmpegKit berjalan di benang latar tanpa Looper: Toast
        // TIDAK boleh dibuat langsung di sana (membuat Handler di benang
        // tanpa Looper melempar RuntimeException dan aplikasi tertutup).
        // Semua sentuhan UI diantar ke benang utama dan dijaga Throwable.
        val delivered = AtomicBoolean(false)
        try {
            FFmpegKit.executeAsync(cmd) { session ->
                val ok = try { ReturnCode.isSuccess(session.returnCode) } catch (t: Throwable) { false }
                deliver(delivered, {
                    notif.hideEdit()
                    if (ok) {
                        AudioSystemHelper.registerToMediaStore(context, leftFile, "wav")
                        AudioSystemHelper.registerToMediaStore(context, rightFile, "wav")
                        Toast.makeText(context, "Kanal terpisah disimpan di PlaProjects/Edit_Audio", Toast.LENGTH_LONG).show()
                    } else {
                        Toast.makeText(context, "Gagal memisah kanal (audio mungkin bukan stereo).", Toast.LENGTH_LONG).show()
                    }
                }, { notif.hideEdit() })
            }
        } catch (t: Throwable) {
            deliver(delivered, {
                notif.hideEdit()
                Toast.makeText(context, "Gagal memisah kanal: ${t.message ?: "FFmpeg tidak tersedia"}", Toast.LENGTH_LONG).show()
            }, { notif.hideEdit() })
        }
    }
}