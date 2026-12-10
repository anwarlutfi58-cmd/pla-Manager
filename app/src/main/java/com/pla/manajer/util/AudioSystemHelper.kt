package com.pla.manajer.util

import android.content.Context
import android.media.MediaPlayer
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Environment
import android.widget.Toast
import java.io.File
import java.io.FileOutputStream

object AudioSystemHelper {

    fun copyUriToCache(context: Context, uri: Uri, fileName: String): File? {
        return try {
            val tempFile = File(context.cacheDir, fileName)
            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(tempFile).use { output -> input.copyTo(output) }
            }
            tempFile
        } catch (e: Exception) {
            null
        }
    }

    /**
     * Daftarkan berkas hasil olahan ke pustaka media sistem.
     *
     * DULU fungsi ini memakai INSERT baris MediaStore dengan
     * RELATIVE_PATH. Di Android 10+ cara itu TIDAK menunjuk berkas
     * hasil yang sudah ditulis FFmpeg: penyedia media membuat berkas
     * KOSONG baru bernama unik (mis. "X (1).mp3", ukuran 0) beserta
     * baris untuk berkas kosong itu, sedangkan berkas hasil ASLI
     * tidak pernah mendapat baris — angka Beranda tidak bergerak
     * walau berkasnya sudah ada (terbukti pada uji Lutfi 2026-12-10:
     * edit satu lagu, jumlah lagu tetap 7). SEKARANG berkas hasil
     * asli diserahkan ke pemindai sistem (scanFile) — cara yang sama
     * seperti jalur Nada Dering — supaya barisnya menunjuk berkas
     * yang benar dengan ukuran sebenarnya. Parameter [ext] tidak
     * lagi dipakai (pemindai membaca jenis dari berkasnya), dipertahan-
     * kan hanya agar titik panggil lama tidak berubah.
     */
    fun registerToMediaStore(context: Context, file: File, ext: String) {
        try {
            MediaScannerConnection.scanFile(context, arrayOf(file.absolutePath), null) { _, _ -> }
        } catch (_: Exception) {}
    }

    /** Bersihkan teks menjadi bakal nama berkas yang sah. */
    fun sanitizeFileBase(raw: String): String =
        raw.replace(Regex("[\\\\/:*?\"<>|]"), "_").trim().ifEmpty { "Audio" }

    /**
     * Rincian format untuk nama hasil simpan — pola Lutfi 2026-12-06:
     * - Format berkedalaman bit (WAV/FLAC/AIFF): "<bit> bit <laju> khz"
     *   (label spinner "16-bit" dibaca "16 bit", "32-bit float" dibaca
     *   "32 bit float"). Laju yang tertulis adalah laju PILIHAN
     *   pengguna; bila pilihannya "Ikuti Sumber", yang tertulis laju
     *   sebenarnya dari berkas sumber.
     * - Format berbitrate (MP3/AAC/M4A/Opus): "<bitrate> kbps",
     *   ditambah "<laju> khz" bila laju dipilih eksplisit selain
     *   "Ikuti Sumber".
     * - MP3 VBR tidak punya angka bitrate (diatur penggeser Mutu):
     *   rinciannya tertulis "VBR", tanpa angka karangan.
     */
    fun masteringDetail(fmtId: String, bitDepth: String?, bitrate: String?, sampleRateLabel: String?, sourceSampleRate: Int): String {
        val depthFormats = setOf("wav", "flac", "aiff", "wav24", "flac12")
        val rateIsSource = sampleRateLabel.isNullOrBlank() ||
            sampleRateLabel == com.pla.manajer.data.audio.AudioFormatConfig.SOURCE_RATE_LABEL
        val chosenRate = sampleRateLabel?.toIntOrNull()
        return if (fmtId in depthFormats) {
            val depthText = (bitDepth ?: "24-bit").replace("-bit", " bit")
            val rate = if (rateIsSource) sourceSampleRate else (chosenRate ?: sourceSampleRate)
            "$depthText $rate khz"
        } else {
            val brNum = Regex("^(\\d+)k$").find(bitrate?.trim().orEmpty())?.groupValues?.get(1)
            val head = when {
                brNum != null -> "$brNum kbps"
                fmtId == "mp3vbr" -> "VBR"
                else -> ""
            }
            val tail = if (!rateIsSource && chosenRate != null) "$chosenRate khz" else ""
            listOf(head, tail).filter { it.isNotEmpty() }.joinToString(" ")
        }
    }

    /**
     * Nama berkas hasil olahan: judul asli + " Mastering " + rincian
     * format + ekstensi SESUAI format pilihan pengguna — pola Lutfi
     * 2026-12-06, contohnya "A Mastering 16 bit 44100 khz.wav":
     * tanpa tanda kurung dan TANPA angka panjang (dulu nama hasil
     * memakai " (Mastering)" dan, bila nama sudah dipakai, disisipi
     * cap waktu System.currentTimeMillis() belasan digit).
     */
    fun masteringFileName(baseName: String, ext: String, detail: String): String {
        val clean = sanitizeFileBase(baseName)
        val d = detail.trim()
        return if (d.isEmpty()) "$clean Mastering.${ext.lowercase()}"
        else "$clean Mastering $d.${ext.lowercase()}"
    }

    /**
     * Nama unik TANPA cap waktu: bila nama sudah dipakai, tambahkan
     * akhiran angka pendek " (1)", " (2)", ... sebelum ekstensi —
     * pola yang sama dengan uniqueName di FileTransferManager.
     */
    fun uniqueFile(dir: File, fileName: String): File {
        val wanted = File(dir, fileName)
        if (!wanted.exists()) return wanted
        val base = fileName.substringBeforeLast('.', fileName)
        val ext = fileName.substringAfterLast('.', "")
        var n = 1
        while (true) {
            val candidate = if (ext.isEmpty()) File(dir, "$base ($n)") else File(dir, "$base ($n).$ext")
            if (!candidate.exists()) return candidate
            n++
        }
    }

    /** Berkas hasil mastering di PlaProjects/Edit_Audio dengan pola nama baru. */
    fun getMasteringOutputFile(baseName: String, ext: String, detail: String): File {
        val outDir = File(Environment.getExternalStorageDirectory(), "PlaProjects/Edit_Audio")
        if (!outDir.exists()) outDir.mkdirs()
        return uniqueFile(outDir, masteringFileName(baseName, ext, detail))
    }

    /**
     * Berkas hasil dari nama yang DIKETIK pengguna di kolom Simpan
     * Sebagai: ekstensi audio yang terlanjur tertulis dibuang lalu
     * ekstensi format terpilih dipasang; aksara terlarang dibersihkan;
     * nama dibuat unik tanpa cap waktu.
     */
    fun getOutputFileForName(displayName: String, ext: String): File {
        val outDir = File(Environment.getExternalStorageDirectory(), "PlaProjects/Edit_Audio")
        if (!outDir.exists()) outDir.mkdirs()
        val base = sanitizeFileBase(
            displayName.trim().replace(Regex("(?i)\\.(wav|mp3|aac|m4a|flac|aiff|opus|ogg|wma)$"), "")
        )
        return uniqueFile(outDir, "$base.${ext.lowercase()}")
    }
}