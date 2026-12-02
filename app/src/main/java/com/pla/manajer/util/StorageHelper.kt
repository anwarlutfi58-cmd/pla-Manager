package com.pla.manajer.util

import android.app.usage.StorageStatsManager
import android.content.Context
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.os.storage.StorageManager
import java.io.File
import java.util.Locale

object StorageHelper {

    /**
     * Format ukuran ala File Manager+ (ronde 2): basis DESIMAL
     * (1 GB = 1.000.000.000 byte, bukan 1.073.741.824), koma sebagai
     * pemisah desimal (Indonesia), dan nol di belakang koma dibuang —
     * contoh: "50,5 GB", "64 GB", "811 MB", "66,7 MB".
     * Cara lama memakai basis 1024 sehingga angka yang tampil selalu
     * lebih kecil daripada yang ditampilkan File Manager+.
     */
    fun formatSize(bytes: Long): String {
        if (bytes <= 0) return "0 B"
        val locale = Locale.forLanguageTag("id-ID")
        fun fmt(value: Double, unit: String): String {
            val raw = if (value >= 100.0) String.format(locale, "%.0f", value)
                      else String.format(locale, "%.1f", value)
            return raw.removeSuffix(",0") + " " + unit
        }
        val tb = bytes / 1_000_000_000_000.0
        val gb = bytes / 1_000_000_000.0
        val mb = bytes / 1_000_000.0
        val kb = bytes / 1_000.0
        return when {
            tb >= 1.0 -> fmt(tb, "TB")
            gb >= 1.0 -> fmt(gb, "GB")
            mb >= 1.0 -> fmt(mb, "MB")
            kb >= 1.0 -> fmt(kb, "KB")
            else -> "$bytes B"
        }
    }

    /**
     * Info penyimpanan internal dari StorageStatsManager untuk volume
     * utama (UUID_DEFAULT), ditampilkan seperti File Manager+:
     * total yang tampil adalah kapasitas NOMINAL perangkat
     * (16/32/64/128/256/512/1024 GB) dan terpakai = total nominal −
     * ruang bebas ASLI ("50,8 GB / 64 GB" pada HP 64 GB).
     * Total asli dari sistem adalah 68,7 GB desimal (= 64 GiB persis),
     * yang terasa "tidak akurat" bagi pengguna karena HP-nya dikenal
     * sebagai 64 GB; ruang bebasnya sendiri sama persis (13,2 GB).
     * Bila StorageStatsManager gagal (atau API < 26), angka StatFs
     * diberi perlakuan nominal yang sama.
     */
    fun getInternalStorageInfo(context: Context): String {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            try {
                val ssm = context.getSystemService(Context.STORAGE_STATS_SERVICE) as StorageStatsManager
                val total = ssm.getTotalBytes(StorageManager.UUID_DEFAULT)
                val free = ssm.getFreeBytes(StorageManager.UUID_DEFAULT)
                if (total > 0) return nominalInternalInfo(total, free)
            } catch (e: Exception) { /* jatuh ke fallback StatFs */ }
        }
        return try {
            val stat = StatFs(Environment.getExternalStorageDirectory().absolutePath)
            nominalInternalInfo(stat.totalBytes, stat.availableBytes)
        } catch (e: Exception) { "Tidak tersedia" }
    }

    /**
     * Ubah total asli volume internal menjadi tampilan nominal ala
     * File Manager+: total asli diubah ke GiB (bagi 2^30), dibulatkan
     * ke kelas kapasitas nominal terdekat, lalu total tampil = kelas
     * itu × 1.000.000.000 byte. Terpakai tampil = total tampil − ruang
     * bebas asli. Bila hasilnya tidak masuk akal, pakai angka asli.
     * HANYA untuk penyimpanan internal — kartu SD tetap menampilkan
     * total asli volumenya.
     */
    private fun nominalInternalInfo(totalBytes: Long, freeBytes: Long): String {
        val gib = totalBytes / 1_073_741_824.0
        val classes = longArrayOf(16, 32, 64, 128, 256, 512, 1024)
        val nominal = classes.minByOrNull { kotlin.math.abs(it - gib) } ?: 0L
        if (nominal > 0) {
            val displayTotal = nominal * 1_000_000_000L
            val displayUsed = displayTotal - freeBytes
            if (displayUsed >= 0) return "${formatSize(displayUsed)} / ${formatSize(displayTotal)}"
        }
        return "${formatSize(totalBytes - freeBytes)} / ${formatSize(totalBytes)}"
    }

    /**
     * Info kartu SD dari volume removable yang sebenarnya
     * (StorageManager.storageVolumes, isRemovable). Total & bebas diambil
     * dari StorageStatsManager dengan UUID volume SD itu (API 30+),
     * selain itu dari StatFs pada akar volume SD. Total adalah total
     * ASLI volume (tanpa pembulatan "marketing"), ditampilkan dengan
     * format desimal seperti File Manager+ ("121 GB / 127 GB").
     */
    fun getSdCardStorageInfo(context: Context): String {
        val sdRoot = getRemovableSdRoot(context) ?: return "Tidak ada"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                val sm = context.getSystemService(Context.STORAGE_SERVICE) as StorageManager
                val uuid = sm.storageVolumes.firstOrNull { it.isRemovable }?.storageUuid
                if (uuid != null) {
                    val ssm = context.getSystemService(Context.STORAGE_STATS_SERVICE) as StorageStatsManager
                    val total = ssm.getTotalBytes(uuid)
                    val free = ssm.getFreeBytes(uuid)
                    if (total > 0) return "${formatSize(total - free)} / ${formatSize(total)}"
                }
            } catch (e: Exception) { /* jatuh ke fallback StatFs */ }
        }
        return statFsInfo(sdRoot.absolutePath)
    }

    private fun statFsInfo(path: String): String {
        return try {
            val stat = StatFs(path)
            val totalBytes = stat.totalBytes
            val freeBytes = stat.availableBytes
            "${formatSize(totalBytes - freeBytes)} / ${formatSize(totalBytes)}"
        } catch (e: Exception) { "Tidak tersedia" }
    }

    /** Root folder kartu SD removable, atau null bila tidak ada. */
    fun getRemovableSdRoot(context: Context): File? {
        try {
            val sm = context.getSystemService(Context.STORAGE_SERVICE) as StorageManager
            for (volume in sm.storageVolumes) {
                if (volume.isRemovable) {
                    val dir: File? = if (Build.VERSION.SDK_INT >= 30) {
                        volume.directory
                    } else {
                        // API 24-29: StorageVolume belum membuka directory-nya;
                        // ambil lewat metode getPath() (tersedia di kelas itu).
                        try {
                            val m = volume.javaClass.getMethod("getPath")
                            (m.invoke(volume) as? String)?.let { File(it) }
                        } catch (e: Exception) { null }
                    }
                    if (dir != null) return dir
                }
            }
        } catch (e: Exception) { /* jatuh ke fallback di bawah */ }
        // Fallback: cara lama, hanya bila StorageManager tidak memberi hasil.
        val dirs = context.getExternalFilesDirs(null)
        if (dirs.size > 1 && dirs[1] != null) {
            var sd = dirs[1]!!.absolutePath
            val idx = sd.indexOf("/Android")
            if (idx != -1) sd = sd.substring(0, idx)
            return File(sd)
        }
        return null
    }
}
