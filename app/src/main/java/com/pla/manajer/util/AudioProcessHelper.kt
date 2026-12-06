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
        reverb: com.pla.manajer.logic.audio.AudioFilterBuilder.ReverbSpec? = null,
        sourceSampleRate: Int = 44100,
        vinylCrackle: Boolean = false,
        onSuccess: (File) -> Unit,
        onError: (ExportFailure) -> Unit
    ) {
        val cmd = StringBuilder("-y ")
        if (isTrim && endTime != "00:00:00") cmd.append("-ss $startTime -to $endTime ")
        cmd.append("-i \"${inputFile.absolutePath}\" ")

        // Perakitan grafik memakai fungsi BERSAMA
        // AudioFilterBuilder.assembleGraph — fungsi yang sama yang
        // dipakai pratinjau (AudioPreviewManager) — agar hasil simpan =
        // yang didengar, dijamin oleh konstruksi: crossover menggantikan
        // multiband menggantikan rantai serial, lalu Vinyl Crackle,
        // lalu Gema konvolusi, dengan label keluaran yang sama.
        val assembled = com.pla.manajer.logic.audio.AudioFilterBuilder.assembleGraph(
            simpleFilters, hasMb, mbIntensity, xoConfig, reverb, sourceSampleRate, vinylCrackle
        )
        if (assembled.graph != null) {
            cmd.append("-filter_complex \"${assembled.graph}\" -map \"[${assembled.outLabel}]\" ")
        }

        // Mutu keluaran (persen): untuk format terkompresi, bitrate efektif
        // diskalakan oleh persen mutu; MP3 VBR memakai skala -q:a.
        val kbps = bitrate.replace("k", "").toIntOrNull() ?: 192
        val effKbps = (kbps * qualityPercent / 100).coerceIn(32, 320)
        val effBitrate = "${effKbps}k"
        when (format) {
            // FLAC: pilihan "16-bit" -> s16; "24-bit" -> s32 (encoder
            // FLAC menulis tepat 24 bit nyata dari masukan s32 —
            // terbukti ffprobe; kedalaman 32-bit TIDAK ditawarkan
            // untuk FLAC karena encoder-nya memang berhenti di 24).
            "flac" -> cmd.append("-c:a flac -compression_level ${(qualityPercent * 12 / 100)} " + if (bitDepth == "16-bit") "-sample_fmt s16 " else "-sample_fmt s32 ")
            "flac12" -> cmd.append("-c:a flac -compression_level 12 " + if (bitDepth == "16-bit") "-sample_fmt s16 " else "-sample_fmt s32 ")
            // WAV: kedalaman lengkap 8/16/24/32 integer + 32/64 float
            // (semua encoder pcm_* ini ada di kedua pustaka FFmpeg
            // yang terpasang dan perintahnya terverifikasi di VM).
            "wav" -> cmd.append(when (bitDepth) {
                "8-bit" -> "-c:a pcm_u8 "
                "24-bit" -> "-c:a pcm_s24le "
                "32-bit" -> "-c:a pcm_s32le "
                "32-bit float" -> "-c:a pcm_f32le "
                "64-bit float" -> "-c:a pcm_f64le "
                else -> "-c:a pcm_s16le "
            })
            "wav24" -> cmd.append("-c:a pcm_s24le ")
            "aiff" -> cmd.append(when (bitDepth) {
                "8-bit" -> "-c:a pcm_s8 "
                "16-bit" -> "-c:a pcm_s16be "
                "32-bit" -> "-c:a pcm_s32be "
                "32-bit float" -> "-c:a pcm_f32be "
                "64-bit float" -> "-c:a pcm_f64be "
                else -> "-c:a pcm_s24be "
            })
            "mp3vbr" -> cmd.append("-c:a libmp3lame -q:a ${(9 - qualityPercent * 9 / 100).coerceIn(0, 9)} ")
            "mp3" -> cmd.append("-c:a libmp3lame -b:a $effBitrate ")
            "aac" -> cmd.append("-c:a aac -b:a $effBitrate ")
            "m4a" -> cmd.append("-c:a aac -b:a $effBitrate ")
            "opus" -> cmd.append("-c:a libopus -b:a $effBitrate ")
            else -> cmd.append("-b:a $effBitrate ")
        }

        // Laju sampel pilihan pengguna berlaku untuk SEMUA format
        // (sebelumnya hanya mp3/aac/m4a/vbr). PENGECUALIAN MUTU: bila
        // laju terpilih SAMA dengan laju berkas sumber, -ar TIDAK
        // ditulis sama sekali — menulisnya tetap memaksa sinyal
        // melewati resampler walau tidak ada perubahan laju, dan
        // resample yang tidak perlu adalah salah satu jalan diam-diam
        // menurunkan mutu hasil simpan dibanding pratinjau (pratinjau
        // tidak pernah me-resample). Kini tahap akhir penyimpanan
        // netral: tanpa perubahan laju, tanpa pengolahan tambahan.
        val targetRate = sampleRate.toIntOrNull()
        if (targetRate == null || targetRate != sourceSampleRate) {
            cmd.append("-ar $sampleRate ")
        }
        if (removeMeta) cmd.append("-map_metadata -1 ")
        cmd.append("\"${outputFile.absolutePath}\"")

        val delivered = AtomicBoolean(false)
        try {
            FFmpegKit.executeAsync(cmd.toString()) { session ->
                try {
                    if (ReturnCode.isSuccess(session.returnCode)) {
                        deliver(delivered, { onSuccess(outputFile) },
                            { onError(ExportFailure("Ekspor selesai tetapi hasilnya tidak dapat ditampilkan.", "(callback sukses gagal dijalankan)")) })
                    } else {
                        // Kegagalan FFmpeg: pesan utama SELALU Bahasa
                        // Indonesia dari pemetaan pola log; failStackTrace
                        // mentah (berbahasa Inggris, diawali "java.…")
                        // TIDAK PERNAH ditampilkan ke pengguna — ia hanya
                        // masuk detail teknis untuk disalin bila diminta.
                        val logs = try { session.allLogsAsString } catch (t: Throwable) { null }
                        val trace = try { session.failStackTrace } catch (t: Throwable) { null }
                        val failure = ExportErrorHelper.fromFfmpeg(logs, trace, "Ekspor audio")
                        deliver(delivered, { onError(failure) },
                            { onError(ExportFailure("Ekspor audio gagal.", failure.technicalDetail)) })
                    }
                } catch (t: Throwable) {
                    val failure = ExportErrorHelper.fromThrowable(t, "Ekspor audio")
                    deliver(delivered, { onError(failure) },
                        { onError(ExportFailure("Ekspor audio gagal.", failure.technicalDetail)) })
                }
            }
        } catch (t: Throwable) {
            // Termasuk Error pemuatan pustaka native (UnsatisfiedLinkError):
            // ekspor gagal sebagai PESAN, bukan aplikasi tertutup.
            val failure = ExportErrorHelper.fromThrowable(t, "Ekspor audio")
            deliver(delivered, { onError(failure) },
                { onError(ExportFailure("Ekspor audio tidak dapat dimulai.", failure.technicalDetail)) })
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
        // Nama hasil TANPA cap waktu (dulu "${base}_L_<millis>.wav"):
        // pasangan _L/_R memakai akhiran angka pendek yang sama bila
        // nama sudah dipakai, agar kedua berkas tetap sepasang.
        var pairSuffix = ""
        var pairN = 1
        while (File(outDir, "${base}_L$pairSuffix.wav").exists() || File(outDir, "${base}_R$pairSuffix.wav").exists()) {
            pairSuffix = " ($pairN)"; pairN++
        }
        val leftFile = File(outDir, "${base}_L$pairSuffix.wav")
        val rightFile = File(outDir, "${base}_R$pairSuffix.wav")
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
                ExportErrorHelper.show(context, "Pisah Kanal Gagal", ExportErrorHelper.fromThrowable(t, "Pisah kanal"))
            }, { notif.hideEdit() })
        }
    }
}