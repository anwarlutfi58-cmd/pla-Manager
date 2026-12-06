package com.pla.manajer.util

import android.content.Context
import io.github.muntashirakon.adb.android.AdbMdns
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/**
 * Pekerjaan penyambungan ADB untuk alur notifikasi: dijalankan di
 * benang latar oleh AdbPairingService (atau langsung oleh
 * AdbPairingCodeReceiver sebagai cadangan). Mekanisme backend-nya
 * TIDAK berubah dari alur dialog lama — penemuan porta pairing
 * lewat mDNS (layanan TLS pairing yang diiklankan Android selama
 * jendela kode di Debugging Nirkabel terbuka), lalu
 * [RouteAdb.pair], [RouteAdb.ensure], [RouteAdb.grantSecure].
 * Yang baru hanya tempat pengguna mengetik kode (notifikasi) dan
 * cara hasil diberitakan (notifikasi yang sama berganti tahap).
 *
 * Panggil HANYA dari benang latar: fungsi ini memblokir sampai
 * penemuan selesai atau habis waktu (paling lama ±25 detik),
 * ditambah waktu pemasangan dan penyambungan.
 */
object AdbPairingWorker {

    fun run(ctx: Context, code: String) {
        val appCtx = ctx.applicationContext
        RouteAdb.init(appCtx)
        AdbPairingNotifier.showProgress(appCtx)

        // ---- temukan jendela penyambungan lewat mDNS ----
        val foundHost = AtomicReference<String?>(null)
        val foundPort = AtomicInteger(-1)
        val latch = CountDownLatch(1)
        val mdns = AdbMdns(appCtx, AdbMdns.SERVICE_TYPE_TLS_PAIRING) { host, port ->
            if (host != null && port > 0) {
                foundHost.set(host.hostAddress)
                foundPort.set(port)
                latch.countDown()
            }
        }
        var started = false
        try { mdns.start(); started = true } catch (_: Throwable) {}
        if (started) {
            try { latch.await(25, TimeUnit.SECONDS) } catch (_: InterruptedException) {}
            try { mdns.stop() } catch (_: Throwable) {}
        }
        val port = foundPort.get()
        if (port <= 0) {
            AdbPairingNotifier.showCodeEntry(appCtx,
                "Penyambungan belum berhasil: jendela kode tidak ditemukan. " +
                    "Pastikan jendela kode 6 angka di Debugging Nirkabel MASIH TERBUKA, " +
                    "lalu ketik ulang kodenya lewat tombol Kirim Kode di notifikasi ini.")
            return
        }
        val host = foundHost.get() ?: "127.0.0.1"

        // ---- pasangkan dengan kode dari notifikasi ----
        val err = RouteAdb.pair(host, port, code)
        if (err != null) {
            AdbPairingNotifier.showCodeEntry(appCtx,
                "Penyambungan belum berhasil ($err). Kodenya mungkin sudah kedaluwarsa " +
                    "karena jendela kode tertutup atau dibuka ulang — tampilkan kode baru " +
                    "di Debugging Nirkabel, lalu ketik kode barunya lewat tombol Kirim Kode " +
                    "di notifikasi ini.")
            return
        }

        // ---- sambungkan dan beri izin ke diri sendiri ----
        val ok = RouteAdb.ensure(15_000)
        if (ok) RouteAdb.grantSecure()
        if (!ok) {
            AdbPairingNotifier.showCodeEntry(appCtx,
                "Kode diterima dan pemasangan berhasil, tetapi sambungan ADB belum jadi. " +
                    "Pastikan Debugging Nirkabel menyala, lalu ketuk Sambung Ulang ADB di " +
                    "layar Pemisah Suara.")
            return
        }

        // Bila layanan sedang dinyalakan pengguna, terapkan pilihan
        // aplikasinya sekarang juga — jalan yang sama seperti
        // sesudah pairing dari dialog lama.
        val prefs = Prefs(appCtx)
        if (prefs.audioSplitEnabled && RouteBackends.current() != null) {
            try { RouteController.apply(appCtx, prefs) } catch (_: Throwable) {}
        }
        // Notifikasi pairing TIDAK menetap (perintah Lutfi
        // 2026-12-06): begitu ADB tersambung, notifikasi kolom kode
        // ini DIBATALKAN — seperti notifikasi pemutar musik yang
        // hilang sesudah selesai. Ia hanya hidup selama langkah
        // pairing (kolom kode / sedang memasangkan / gagal dan bisa
        // ketik ulang). Keadaan tersambung terbaca di layar Pemisah
        // Suara; tidak ada notifikasi hasil yang tertinggal.
        AdbPairingNotifier.cancel(appCtx)
        // Nada selesai untuk penyambungan ADB yang berhasil
        // (perintah Lutfi 2026-12-06) — lewat titik masuk yang sama
        // dan saklar yang sama seperti operasi lain.
        CompletionSound.play(appCtx)
    }
}
