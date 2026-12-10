package com.pla.manajer.util

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.DialogInterface
import android.widget.Toast
import java.io.FileNotFoundException
import java.io.IOException

/**
 * Kegagalan ekspor/simpan yang siap ditampilkan ke pengguna.
 *
 * [userMessage] SELALU Bahasa Indonesia sederhana: sebab yang paling
 * mungkin + saran tindakan. [technicalDetail] berisi teks teknis lengkap
 * (jejak Java / baris log FFmpeg terakhir) yang TIDAK ditampilkan sebagai
 * pesan utama — hanya disalin ke papan klip lewat tombol "Salin Detail
 * Teknis" pada dialog gagal, untuk ditempel pengguna ke chat bila diminta.
 *
 * Latar belakang: sebelumnya jalur ekspor menampilkan e.message /
 * session.failStackTrace mentah (berbahasa Inggris, diawali "java.…")
 * sehingga pengguna tunanetra tidak bisa memahami kenapa ekspor gagal.
 */
data class ExportFailure(
    val userMessage: String,
    val technicalDetail: String
)

object ExportErrorHelper {

    private fun detailFrom(t: Throwable?, extra: String?): String {
        val sb = StringBuilder()
        if (!extra.isNullOrBlank()) sb.append(extra.trim()).append("\n")
        if (t != null) {
            sb.append(t.javaClass.name).append(": ").append(t.message ?: "(tanpa pesan)").append("\n")
            t.stackTrace.take(12).forEach { sb.append("  at ").append(it.toString()).append("\n") }
        }
        return sb.toString().trim().ifEmpty { "(tidak ada detail teknis)" }
    }

    /** Petakan pengecualian Java ke pesan Indonesia. */
    fun fromThrowable(t: Throwable, action: String = "Ekspor"): ExportFailure {
        val raw = (t.message ?: "").lowercase()
        val msg = when {
            t is SecurityException || raw.contains("permission") || raw.contains("eacces") ||
                raw.contains("operation not permitted") ->
                "$action gagal: izin penyimpanan belum diberikan atau dicabut. " +
                    "Periksa izin akses berkas untuk aplikasi ini di Pengaturan HP, lalu coba lagi."
            t is OutOfMemoryError || raw.contains("out of memory") || raw.contains("outofmemory") ->
                "$action gagal: memori HP tidak cukup untuk berkas sebesar ini. " +
                    "Tutup aplikasi lain yang sedang berjalan, lalu coba lagi."
            raw.contains("no space left") || raw.contains("not enough space") ->
                "$action gagal: ruang penyimpanan penuh. Hapus atau pindahkan sebagian berkas, lalu coba lagi."
            t is FileNotFoundException || raw.contains("no such file") || raw.contains("not found") ->
                "$action gagal: berkas yang akan diolah tidak ditemukan — mungkin sudah dipindah atau dihapus. " +
                    "Pilih kembali berkasnya, lalu coba lagi."
            t is IOException ->
                "$action gagal: berkas hasil tidak dapat ditulis ke penyimpanan. " +
                    "Periksa sisa ruang dan izin penyimpanan, lalu coba lagi."
            t is UnsatisfiedLinkError ->
                "$action gagal: mesin pengolah media tidak dapat dimuat di HP ini. " +
                    "Pastikan APK yang dipasang sesuai jenis HP Anda (unduhan 64-bit untuk HP ini; HP 32-bit memakai unduhan 32-bit dari pla-Manager-C30)."
            else ->
                "$action gagal karena kesalahan tak terduga. Coba lagi; bila tetap gagal, " +
                    "salin detail teknisnya dan kirim ke pengembang."
        }
        return ExportFailure(msg, detailFrom(t, null))
    }

    /**
     * Petakan kegagalan FFmpeg: ambil baris log terakhir yang relevan dan
     * terjemahkan polanya ke Bahasa Indonesia. Log mentah TIDAK pernah
     * menjadi pesan utama; ia masuk ke detail teknis untuk disalin.
     */
    fun fromFfmpeg(logs: String?, failTrace: String?, action: String = "Ekspor"): ExportFailure {
        val logText = logs ?: ""
        val combined = (logText + "\n" + (failTrace ?: "")).lowercase()
        val msg = when {
            combined.contains("permission denied") || combined.contains("operation not permitted") ->
                "$action gagal: izin menulis ke folder hasil belum diberikan. " +
                    "Periksa izin akses berkas untuk aplikasi ini di Pengaturan HP, lalu coba lagi."
            combined.contains("no space left") ->
                "$action gagal: ruang penyimpanan penuh. Hapus atau pindahkan sebagian berkas, lalu coba lagi."
            combined.contains("out of memory") || combined.contains("cannot allocate memory") ->
                "$action gagal: memori HP tidak cukup untuk berkas sebesar ini. " +
                    "Tutup aplikasi lain yang sedang berjalan, lalu coba lagi."
            combined.contains("unknown encoder") || combined.contains("encoder not found") ||
                combined.contains("could not find tag for codec") ->
                "$action gagal: format keluaran yang dipilih tidak didukung mesin pengolah di HP ini. " +
                    "Coba format lain (misalnya MP3 atau WAV untuk audio, MP4 untuk video)."
            // Pola EFEK/FILTER sengaja diperiksa SEBELUM pola berkas
            // masukan (perbaikan urutan): log kegagalan grafik filter
            // hampir selalu ikut memuat baris "Input #0, ..." dan kata
            // "Invalid argument", sehingga urutan lama memetakan
            // kegagalan EFEK (mis. di bagian Nada & Kecepatan) menjadi
            // "berkas masukan ... formatnya tidak didukung" — pesan
            // yang salah sasaran dan membingungkan. Kini kegagalan
            // filter/efek disebut apa adanya.
            combined.contains("no such filter") ||
                (combined.contains("option") && combined.contains("not found")) ||
                combined.contains("error parsing") ||
                (combined.contains("failed to") && combined.contains("filter")) ->
                "$action gagal: salah satu efek atau setelan yang dipilih tidak dapat dijalankan mesin pengolah. " +
                    "Coba matikan efek terakhir yang dinyalakan, lalu ekspor lagi."
            combined.contains("no such file or directory") ->
                "$action gagal: berkas masukan atau folder hasil tidak ditemukan. " +
                    "Pastikan berkas asal masih ada, lalu coba lagi."
            combined.contains("invalid data found") || combined.contains("moov atom not found") ||
                combined.contains("error opening input") || combined.contains("could not open input") ->
                "$action gagal: berkas masukan tidak dapat dibaca — kemungkinan rusak atau formatnya tidak didukung. " +
                    "Coba berkas lain."
            combined.contains("could not write header") || combined.contains("error writing") ||
                combined.contains("error opening output") ->
                "$action gagal: berkas hasil tidak dapat ditulis. Periksa sisa ruang penyimpanan dan izin berkas, lalu coba lagi."
            else ->
                "$action gagal: mesin pengolah media menolak perintah ini. " +
                    "Coba lagi; bila tetap gagal, coba format keluaran lain atau salin detail teknisnya untuk diperiksa."
        }
        return ExportFailure(msg, ffmpegDetail(logText, failTrace))
    }

    /** Detail teknis dari log FFmpeg (baris terakhir) + jejak kegagalan. */
    private fun ffmpegDetail(logText: String, failTrace: String?): String {
        val tail = logText.lines().map { it.trim() }.filter { it.isNotEmpty() }.takeLast(25)
            .joinToString("\n")
        val detail = buildString {
            append("== Log FFmpeg (baris terakhir) ==\n")
            append(if (tail.isNotEmpty()) tail else "(log kosong)")
            if (!failTrace.isNullOrBlank()) {
                append("\n\n== Jejak kegagalan ==\n").append(failTrace.trim())
            }
        }
        return detail.take(6000)
    }

    /**
     * Nama filter yang gagal, dikenali dari baris log FFmpeg seperti
     * "Error applying option 'x' to filter 'rubberband': ..." atau
     * "No such filter: 'afir'". Null bila tidak dikenali.
     */
    private fun failingFilterName(logText: String): String? {
        val patterns = listOf(
            Regex("""to filter '([a-z0-9_]+)'""", RegexOption.IGNORE_CASE),
            Regex("""no such filter:?\s*'?([a-z0-9_]+)'?""", RegexOption.IGNORE_CASE),
            Regex("""unknown filter\s+'?([a-z0-9_]+)'?""", RegexOption.IGNORE_CASE)
        )
        for (p in patterns) {
            val m = p.find(logText)
            if (m != null) return m.groupValues[1].lowercase()
        }
        return null
    }

    /** Nama filter FFmpeg → sebutan Bahasa Indonesia sederhana untuk pengguna. */
    private fun friendlyFilterName(filter: String): String = when (filter) {
        "rubberband" -> "penggeser nada bermutu tinggi di halaman Nada dan Kecepatan"
        "atempo" -> "pengatur kecepatan di halaman Nada dan Kecepatan"
        "asetrate" -> "penggeser nada cadangan di halaman Nada dan Kecepatan"
        "afir" -> "gema ruangan"
        "loudnorm" -> "penormal kenyaringan otomatis"
        "dynaudnorm" -> "penstabil keras suara"
        "acompressor" -> "kompresor"
        "alimiter" -> "pembatas keras suara (limiter)"
        "equalizer" -> "equalizer"
        "aecho" -> "eko"
        "aresample" -> "pengubah laju sampel"
        "volume" -> "pengatur volume"
        "chorus" -> "efek chorus"
        "aphaser" -> "efek phaser"
        "apulsator" -> "efek 8D"
        "extrastereo", "stereotools" -> "pengatur stereo"
        "pan" -> "pengatur panning atau kanal"
        "highpass" -> "penyaring nada tinggi"
        "lowpass" -> "penyaring nada rendah"
        "afftdn" -> "pengurang derau"
        "agate" -> "gerbang kebisingan"
        "deesser" -> "pengurang desis"
        "adeclick" -> "penghapus bunyi klik"
        "silenceremove" -> "penghapus hening otomatis"
        "bandreject" -> "penyaring dengung listrik"
        "afade" -> "pengatur memudar masuk atau keluar (fade)"
        else -> "efek '$filter'"
    }

    /**
     * Petakan kegagalan FFmpeg khusus JALUR PRATINJAU (tombol Putar di
     * editor audio). Kata-katanya kata-kata PRATINJAU semua — TIDAK
     * menyebut "ekspor" sama sekali. Latar belakang: jalur pratinjau
     * dulu memakai pemetaan ekspor, sehingga pengguna yang menekan
     * tombol Putar menerima pesan "...lalu ekspor lagi" — salah tempat
     * dan membingungkan. Jalur ekspor tetap memakai [fromFfmpeg].
     * Bila filter yang gagal dikenali dari log, namanya disebut dalam
     * Bahasa Indonesia sederhana agar pengguna tahu efek mana yang
     * harus dimatikan.
     */
    fun fromFfmpegPreview(logs: String?, failTrace: String?): ExportFailure {
        val logText = logs ?: ""
        val combined = (logText + "\n" + (failTrace ?: "")).lowercase()
        val msg = when {
            combined.contains("permission denied") || combined.contains("operation not permitted") ->
                "Putar contoh belum bisa dijalankan: izin menulis berkas contoh belum diberikan. " +
                    "Periksa izin akses berkas untuk aplikasi ini di Pengaturan HP, lalu ketuk Putar lagi."
            combined.contains("no space left") ->
                "Putar contoh belum bisa dijalankan: ruang penyimpanan penuh. " +
                    "Hapus atau pindahkan sebagian berkas, lalu ketuk Putar lagi."
            combined.contains("out of memory") || combined.contains("cannot allocate memory") ->
                "Putar contoh belum bisa dijalankan: memori HP tidak cukup untuk berkas sebesar ini. " +
                    "Tutup aplikasi lain yang sedang berjalan, lalu ketuk Putar lagi."
            combined.contains("unknown encoder") || combined.contains("encoder not found") ||
                combined.contains("could not find tag for codec") ->
                "Putar contoh belum bisa dijalankan: mesin pengolah di HP ini tidak menyediakan format suara untuk contoh putar."
            combined.contains("no such filter") ||
                (combined.contains("option") && combined.contains("not found")) ||
                combined.contains("error parsing") ||
                (combined.contains("failed to") && combined.contains("filter")) -> {
                val filter = failingFilterName(logText)
                val which = if (filter != null) " Efek yang bermasalah: ${friendlyFilterName(filter)}." else ""
                "Putar contoh belum bisa dijalankan: salah satu efek tidak dapat dijalankan mesin pengolah." +
                    which + " Coba matikan efek itu, lalu ketuk Putar lagi."
            }
            combined.contains("no such file or directory") ->
                "Putar contoh belum bisa dijalankan: berkas asal tidak ditemukan — mungkin sudah dipindah atau dihapus. " +
                    "Pilih kembali berkasnya, lalu ketuk Putar lagi."
            combined.contains("invalid data found") || combined.contains("moov atom not found") ||
                combined.contains("error opening input") || combined.contains("could not open input") ->
                "Putar contoh belum bisa dijalankan: berkas asal tidak dapat dibaca — kemungkinan rusak atau formatnya tidak didukung. " +
                    "Coba berkas lain."
            combined.contains("could not write header") || combined.contains("error writing") ||
                combined.contains("error opening output") ->
                "Putar contoh belum bisa dijalankan: berkas contoh tidak dapat ditulis. " +
                    "Periksa sisa ruang penyimpanan, lalu ketuk Putar lagi."
            else ->
                "Putar contoh belum bisa dijalankan: mesin pengolah menolak perintah ini. " +
                    "Coba matikan salah satu efek, lalu ketuk Putar lagi."
        }
        return ExportFailure(msg, ffmpegDetail(logText, failTrace))
    }

    /**
     * Tampilkan kegagalan sebagai dialog Bahasa Indonesia dengan tombol
     * "Salin Detail Teknis" (berlabel TalkBack). Bila konteks bukan
     * Activity, tampilkan pesan penggunanya saja lewat Toast.
     */
    fun show(context: Context, title: String, failure: ExportFailure) {
        val activity = context as? Activity
        if (activity == null || activity.isFinishing || activity.isDestroyed) {
            Toast.makeText(context, failure.userMessage, Toast.LENGTH_LONG).show()
            return
        }
        try {
            val dialog = AlertDialog.Builder(activity)
                .setTitle(title)
                .setMessage(failure.userMessage)
                .setPositiveButton("Tutup", null)
                .setNeutralButton("Salin Detail Teknis") { _, _ ->
                    try {
                        val cm = activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        cm.setPrimaryClip(ClipData.newPlainText("Detail teknis kegagalan ekspor", failure.technicalDetail))
                        Toast.makeText(activity, "Detail teknis tersalin. Tempelkan ke chat bila diminta.", Toast.LENGTH_LONG).show()
                    } catch (_: Throwable) {
                        Toast.makeText(activity, "Gagal menyalin detail teknis.", Toast.LENGTH_LONG).show()
                    }
                }
                .create()
            dialog.setOnShowListener {
                dialog.getButton(DialogInterface.BUTTON_NEUTRAL)?.contentDescription =
                    "Salin detail teknis kegagalan untuk ditempel ke chat"
                dialog.getButton(DialogInterface.BUTTON_POSITIVE)?.contentDescription = "Tutup dialog kegagalan"
            }
            dialog.show()
        } catch (_: Throwable) {
            Toast.makeText(context, failure.userMessage, Toast.LENGTH_LONG).show()
        }
    }
}
