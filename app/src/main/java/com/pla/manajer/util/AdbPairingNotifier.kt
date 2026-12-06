package com.pla.manajer.util

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.RemoteInput
import com.pla.manajer.AdbPairingCodeReceiver
import com.pla.manajer.AudioSplitActivity
import com.pla.manajer.R

/**
 * Notifikasi penyambungan ADB Pemisah Suara Mode Lanjutan — jantung
 * alur pairing BARU (permintaan Lutfi 2026-12-06).
 *
 * Masalah alur lama: kode 6 angka hanya bisa dibaca di layar
 * Debugging Nirkabel (Opsi Pengembang), tetapi harus diketik di
 * kolom DALAM aplikasi — begitu pengguna keluar dari layar kode itu
 * untuk membuka aplikasi, jendela penyambungan tertutup dan pairing
 * tidak akan pernah berhasil.
 *
 * Alur baru meniru aplikasi rujukan: aplikasi memasang NOTIFIKASI
 * berisi KOLOM ISIAN KODE (RemoteInput). Pengguna membuka layar kode
 * di Debugging Nirkabel, lalu menarik tirai notifikasi dan mengetik
 * kodenya DI NOTIFIKASI ITU tanpa meninggalkan layar kode.
 * [AdbPairingCodeReceiver] menerima kodenya, [AdbPairingService]
 * menjalankan pemasangan di latar, dan hasil akhirnya diberitakan
 * lewat notifikasi yang sama (ID yang sama, isinya berganti tahap).
 */
object AdbPairingNotifier {

    const val ACTION_CODE = "com.pla.manajer.ADB_PAIRING_CODE"
    const val KEY_CODE = "pair_code"
    const val NOTIF_ID = 7701
    const val CHANNEL_ID = "pla_pairing_channel"

    private fun manager(ctx: Context): NotificationManager =
        ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

    /** Kanal khusus pairing (kepentingan tinggi agar tirai mudah
     * ditemukan TalkBack); dibuat di sini juga secara defensif —
     * pembuatan kanal yang sama dua kali tidak berpengaruh. */
    fun ensureChannel(ctx: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel(
                CHANNEL_ID, "Penyambungan Pemisah Suara",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Kolom kode dan hasil penyambungan ADB Pemisah Suara"
                setShowBadge(false)
            }
            manager(ctx).createNotificationChannel(ch)
        }
    }

    private fun openScreenIntent(ctx: Context): PendingIntent {
        val i = Intent(ctx, AudioSplitActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
        return PendingIntent.getActivity(
            ctx, 7702, i,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
    }

    /** PendingIntent siaran EKSPILIT ke penerima kode. RemoteInput
     * mewajibkan PendingIntent yang bisa diubah (MUTABLE) agar teks
     * ketikan pengguna bisa diselipkan sistem ke dalamnya. */
    private fun codePendingIntent(ctx: Context): PendingIntent {
        val i = Intent(ctx, AdbPairingCodeReceiver::class.java).setAction(ACTION_CODE)
        return PendingIntent.getBroadcast(
            ctx, NOTIF_ID, i,
            PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
    }

    private fun codeAction(ctx: Context): NotificationCompat.Action {
        val remoteInput = RemoteInput.Builder(KEY_CODE)
            .setLabel("Kode penyambungan 6 angka")
            .build()
        return NotificationCompat.Action.Builder(
            R.drawable.ic_music_note, "Kirim Kode", codePendingIntent(ctx)
        ).addRemoteInput(remoteInput).build()
    }

    private fun baseBuilder(ctx: Context, text: String): NotificationCompat.Builder =
        NotificationCompat.Builder(ctx, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_music_note)
            .setContentTitle("Sambungkan ADB — Pemisah Suara")
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(openScreenIntent(ctx))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)

    /**
     * Pasang notifikasi berisi kolom kode. [note] menggantikan teks
     * petunjuk bawaan — dipakai untuk memberitakan kegagalan sambil
     * langsung menyediakan kolom ketik ulang, tanpa pengguna harus
     * meninggalkan layar kode di Pengaturan Pengembang.
     */
    fun showCodeEntry(ctx: Context, note: String? = null) {
        ensureChannel(ctx)
        val text = note
            ?: "Kode 6 angka sedang tampil di layar Debugging Nirkabel. " +
            "Ketik kodenya lewat tombol Kirim Kode di notifikasi ini — " +
            "Anda tidak perlu keluar dari layar kode itu. Bila jendela " +
            "kodenya belum tampil: di Debugging Nirkabel, ketuk " +
            "\"Sambungkan perangkat dengan kode penyambungan\"."
        val notif = baseBuilder(ctx, text)
            .addAction(codeAction(ctx))
            .setOngoing(true)
            .setAutoCancel(false)
            .build()
        try { manager(ctx).notify(NOTIF_ID, notif) } catch (_: Throwable) {}
    }

    /** Bangun notifikasi tahap "sedang memasangkan" (dipakai juga
     * sebagai notifikasi layanan latar oleh AdbPairingService). */
    fun buildProgress(ctx: Context): Notification {
        ensureChannel(ctx)
        return baseBuilder(ctx,
            "Kode diterima. Sedang memasangkan dan menyambung ADB di latar… " +
                "Biarkan jendela kode di Debugging Nirkabel tetap terbuka sampai ada pemberitahuan hasil.")
            .setOngoing(true)
            .setAutoCancel(false)
            .build()
    }

    fun showProgress(ctx: Context) {
        try { manager(ctx).notify(NOTIF_ID, buildProgress(ctx)) } catch (_: Throwable) {}
    }

    /** Beritakan hasil akhir (sukses) lewat notifikasi yang sama. */
    fun showResult(ctx: Context, message: String) {
        ensureChannel(ctx)
        val notif = baseBuilder(ctx, message)
            .setOngoing(false)
            .setAutoCancel(true)
            .build()
        try { manager(ctx).notify(NOTIF_ID, notif) } catch (_: Throwable) {}
    }

    fun cancel(ctx: Context) {
        try { manager(ctx).cancel(NOTIF_ID) } catch (_: Throwable) {}
    }
}
