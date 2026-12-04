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
 * Cara kerja pemeriksaan (resolveAsync, sekali per proses) — UJI
 * FUNGSI NYATA (diganti dari pemeriksaan daftar filter, lihat bawah):
 * - Aplikasi menjalankan perintah rubberband SUNGGUHAN pada sumber
 *   diam 0,1 detik (anullsrc sebagai sumber filter, tanpa berkas dan
 *   tanpa perangkat lavfi): perintah `-filter_complex
 *   anullsrc=...,rubberband=pitch=1.0 -t 0.1 -f null -`.
 * - Perintah BERHASIL → rubberband terbukti ada dan bekerja: didukung.
 *   Perintah GAGAL dan lognya menyebut rubberband (filter tidak
 *   ditemukan/grafik ditolak karenanya) → terbukti tidak ada: jalur
 *   geser nada memakai padanan asetrate (tetap berfungsi, bukan
 *   dimatikan). Kegagalan tanpa kaitan rubberband → TIDAK PASTI:
 *   dianggap DIDUKUNG (bawaan flavor).
 * - KENAPA DIGANTI: pemeriksaan lama membaca daftar `-filters` dari
 *   log sesi. Daftar itu panjang (ratusan baris) dan baris rubberband
 *   berada jauh di tengah; log yang tertangkap tidak utuh bisa memuat
 *   atempo & aresample (huruf a, di awal) tetapi TIDAK memuat baris
 *   rubberband — dan kode lama membaca keadaan itu sebagai "terbukti
 *   tidak ada", sehingga HP 64-bit yang mesinnya lengkap justru
 *   terkunci ke jalur cadangan. Jalur cadangan lama itu menghitung
 *   asetrate dari laju sampel tebakan (bawaan 44100, diisi FFprobe
 *   secara asinkron): pada berkas 48000 Hz hasilnya nada TURUN dan
 *   tempo melambat — bunyi tenggelam seperti di gua (terbukti dengan
 *   uji nyata di FFmpeg 8.1.2: 440 Hz → 428,3 Hz, durasi 4,00 → 4,35
 *   dtk). Uji fungsi tidak bisa tertipu daftar log: lognya pendek dan
 *   yang dinilai kode kembali perintahnya sendiri.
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
                // UJI FUNGSI: jalankan rubberband sungguhan pada 0,1
                // detik kesunyian. anullsrc adalah SUMBER FILTER
                // (libavfilter, selalu ada) — bukan perangkat lavfi —
                // jadi perintah ini tidak butuh berkas masukan apa pun.
                // Bentuk perintah ini diverifikasi di FFmpeg 8.1.2:
                // rubberband ada → selesai dengan kode sukses; filter
                // tidak dikenal → gagal dengan log yang menyebut
                // filternya.
                val session = FFmpegKit.execute(
                    "-filter_complex anullsrc=r=44100:cl=stereo,rubberband=pitch=1.0 -t 0.1 -f null -"
                )
                val ok = try { ReturnCode.isSuccess(session.returnCode) } catch (t: Throwable) { false }
                if (ok) {
                    // Berhasil dijalankan: terbukti ada dan bekerja.
                    resolved = true
                } else {
                    val logs = try { session.allLogsAsString } catch (t: Throwable) { null } ?: ""
                    // Gagal DAN lognya menunjuk rubberband (filter
                    // tidak ditemukan / grafik ditolak karenanya):
                    // baru boleh dinyatakan tidak didukung. Kegagalan
                    // lain tidak membuktikan apa pun → resolved tetap
                    // null → dianggap didukung (bawaan flavor).
                    if (logs.contains("rubberband")) resolved = false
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
