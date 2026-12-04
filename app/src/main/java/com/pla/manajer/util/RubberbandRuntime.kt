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
 * Cara kerja kini:
 * - Sekali saja (resolveAsync, dipanggil saat editor audio dibuka),
 *   aplikasi meminta DAFTAR FILTER dari mesin yang termuat
 *   (perintah `-filters`) dan mencari baris filter `rubberband` di
 *   daftar itu. Daftar filter adalah registrasi resmi pustaka yang
 *   sedang berjalan — sumber kebenaran paling langsung yang tersedia.
 * - Hasil PASTI (perintah berhasil + daftar terbaca): rubberband ada →
 *   didukung; tidak ada di daftar → tidak didukung, jalur geser nada
 *   memakai padanan asetrate+atempo (tetap berfungsi, bukan dimatikan).
 * - Hasil TIDAK PASTI (perintah gagal, daftar kosong, pengecualian):
 *   dianggap DIDUKUNG (memakai bawaan flavor) dan perintah nada yang
 *   sebenarnya yang membuktikan; kegagalannya berakhir sebagai pesan
 *   Bahasa Indonesia. Pemeriksaan yang goyah TIDAK PERNAH mematikan
 *   bagian nada/kecepatan.
 * - Varian 32-bit (MobileFFmpeg 4.4) dilewati: ketiadaan rubberband di
 *   sana sudah terbukti dari bita AAR-nya, jadi langsung dianggap tidak
 *   didukung tanpa menjalankan perintah daftar.
 */
object RubberbandRuntime {

    @Volatile
    private var resolved: Boolean? = null

    private val started = AtomicBoolean(false)

    /** True bila jalur rubberband boleh dipakai saat ini. */
    fun isAvailable(): Boolean = resolved ?: FfmpegCaps.RUBBERBAND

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
                    resolved = logs.lineSequence().any { it.contains(" rubberband ") }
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
