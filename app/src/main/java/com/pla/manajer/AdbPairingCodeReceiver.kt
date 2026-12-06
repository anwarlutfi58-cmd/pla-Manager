package com.pla.manajer

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.RemoteInput
import androidx.core.content.ContextCompat
import com.pla.manajer.util.AdbPairingNotifier
import com.pla.manajer.util.AdbPairingWorker
import kotlin.concurrent.thread

/**
 * Penerima kode penyambungan ADB yang diketik pengguna di KOLOM
 * NOTIFIKASI (RemoteInput) — alur pairing baru Pemisah Suara
 * (permintaan Lutfi 2026-12-06): pengguna TIDAK meninggalkan layar
 * kode di Debugging Nirkabel; ia menarik tirai notifikasi, mengetik
 * kode 6 angka di notifikasi PLA Manajer, dan kode itu tiba di sini.
 *
 * Kode yang sah diteruskan ke [AdbPairingService] (layanan latar
 * depan) yang menjalankan pemasangan; bila layanan itu ditolak
 * sistem, pekerjaan dijalankan langsung di benang latar penerima
 * ini lewat goAsync sebagai cadangan. Kode yang tidak sah membuat
 * notifikasi kolom kode dipasang lagi dengan pesan perbaikan.
 */
class AdbPairingCodeReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != AdbPairingNotifier.ACTION_CODE) return
        val results = RemoteInput.getResultsFromIntent(intent) ?: return
        val code = results.getCharSequence(AdbPairingNotifier.KEY_CODE)
            ?.toString()?.trim().orEmpty()
        if (code.length != 6 || !code.all { it.isDigit() }) {
            AdbPairingNotifier.showCodeEntry(context,
                "Kodenya harus 6 angka persis seperti di jendela penyambungan. " +
                    "Ketik ulang kodenya lewat tombol Kirim Kode di notifikasi ini.")
            return
        }
        AdbPairingNotifier.showProgress(context)
        val svc = Intent(context, AdbPairingService::class.java)
            .putExtra(AdbPairingService.EXTRA_CODE, code)
        try {
            ContextCompat.startForegroundService(context, svc)
        } catch (_: Throwable) {
            val pending = goAsync()
            thread {
                try { AdbPairingWorker.run(context.applicationContext, code) }
                finally { pending.finish() }
            }
        }
    }
}
