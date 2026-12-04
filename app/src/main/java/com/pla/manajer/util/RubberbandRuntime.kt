package com.pla.manajer.util

import com.arthenica.ffmpegkit.FFmpegKit
import com.arthenica.ffmpegkit.ReturnCode
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Deteksi dukungan filter `rubberband` dari PUSTAKANYA SENDIRI yang
 * benar-benar termuat di HP, bukan dari perkiraan varian.
 *
 * Latar belakang (keluhan pengguna di Samsung A06 64-bit): di bagian
 * Nada & Kecepatan terasa ada penilaian "tidak mendukung", padahal
 * mesinnya ada. Pemeriksaan lama hanya konstanta kompilasi per flavor
 * (FfmpegCaps) — benar untuk APK yang terpasang tepat, tetapi ia tidak
 * membuktikan apa pun tentang pustaka yang sungguhan termuat, dan tidak
 * ada jalan pemulihan bila ternyata berbeda.
 *
 * Cara kerja pemeriksaan (resolveAsync, sekali per proses):
 * - Aplikasi meminta DAFTAR FILTER dari mesin yang termuat (perintah
 *   `-filters`) dan mencari baris filter `rubberband` di daftar itu.
 * - Hasil PASTI: rubberband ditemukan → didukung. Daftar terbukti
 *   daftar filter yang utuh (filter inti seperti atempo & aresample
 *   ada di dalamnya) tetapi rubberband TIDAK ada → tidak didukung,
 *   jalur geser nada memakai padanan asetrate+atempo (tetap berfungsi,
 *   bukan dimatikan).
 * - Hasil TIDAK PASTI (perintah gagal, daftar kosong/tidak terbaca
 *   utuh, pengecualian): dianggap DIDUKUNG (memakai bawaan flavor) dan
 *   perintah nada yang sebenarnya yang membuktikan; kegagalannya
 *   berakhir sebagai pesan Bahasa Indonesia. Pemeriksaan yang goyah
 *   TIDAK PERNAH mematikan bagian nada/kecepatan, dan daftar yang
 *   tidak terbaca utuh TIDAK PERNAH dinyatakan "rubberband tidak ada".
 * - Varian 32-bit (MobileFFmpeg 4.4) dilewati: ketiadaan rubberband di
 *   sana sudah terbukti dari bita AAR-nya, jadi langsung dianggap tidak
 *   didukung tanpa menjalankan perintah daftar.
 *
 * KUNCI SESI (perbaikan nada hasil simpan naik-turun): keputusan jalur
 * nada DIBEKUKAN pada pemakaian pertama di dalam satu sesi editor
 * (isAvailable mengunci nilai terbaik saat itu ke sessionLatched).
 * Sebelumnya nilai `resolved` bisa berubah di tengah sesi begitu
 * benang pemeriksaan selesai, sehingga pratinjau yang dibangun lebih
 * dulu dan ekspor yang dibangun kemudian bisa memakai JALUR NADA YANG
 * BERBEDA (rubberband vs asetrate) — bunyi hasil simpan pun berbeda
 * dari yang didengar. Kini: hasil pemeriksaan yang selesai belakangan
 * hanya berlaku mulai sesi editor BERIKUTNYA; di dalam sesi yang
 * sedang berjalan, pratinjau dan ekspor selalu memakai jalur yang
 * sama. beginSession() dipanggil AudioEditorActivity saat dibuka.
 */
object RubberbandRuntime {

    @Volatile
    private var resolved: Boolean? = null

    /** Keputusan jalur nada yang dibekukan untuk sesi editor berjalan. */
    @Volatile
    private var sessionLatched: Boolean? = null

    private val started = AtomicBoolean(false)

    /** Mulai sesi editor baru: bebaskan kunci sesi sebelumnya. */
    fun beginSession() {
        sessionLatched = null
    }

    /**
     * True bila jalur rubberband boleh dipakai. Pemanggilan pertama di
     * dalam satu sesi MEMBEKUKAN keputusannya untuk seluruh sesi itu,
     * agar pratinjau dan ekspor tidak pernah berbeda jalur.
     */
    fun isAvailable(): Boolean {
        sessionLatched?.let { return it }
        val value = resolved ?: FfmpegCaps.RUBBERBAND
        sessionLatched = value
        return value
    }

    /** Jalankan pemeriksaan satu kali di benang latar. Aman dipanggil berulang. */
    fun resolveAsync() {
        if (!FfmpegCaps.RUBBERBAND) {
            // 32-bit: terbukti tidak ada dari pemeriksaan AAR (lihat
            // FfmpegCaps g32) — tidak perlu perintah daftar.
            resolved = false
            return
        }
        if (!started.compareAndSet(false, true)) return
        Thread {
            try {
                val session = FFmpegKit.execute("-filters")
                val ok = try { ReturnCode.isSuccess(session.returnCode) } catch (t: Throwable) { false }
                val logs = try { session.allLogsAsString } catch (t: Throwable) { null } ?: ""
                if (ok && logs.isNotBlank()) {
                    when {
                        // Ditemukan: pasti didukung.
                        logs.lineSequence().any { it.contains(" rubberband ") } ->
                            resolved = true
                        // Tidak ditemukan TETAPI daftar terbukti utuh
                        // (filter inti yang pasti ada di semua build
                        // terbaca di dalamnya): baru boleh dinyatakan
                        // tidak didukung.
                        logs.contains("atempo") && logs.contains("aresample") ->
                            resolved = false
                        // Selain itu daftar tidak terbaca utuh →
                        // TIDAK PASTI: resolved tetap null → dianggap
                        // didukung (bawaan flavor). Jangan pernah
                        // mematikan fitur karena daftar yang goyah.
                    }
                }
                // Tidak pasti → resolved tetap null → isAvailable()
                // memakai bawaan flavor (didukung). Sengaja: jangan
                // pernah mematikan fitur karena pemeriksaan yang gagal.
            } catch (t: Throwable) {
                // Sama: biarkan null (dianggap didukung).
            }
        }.start()
    }
}
