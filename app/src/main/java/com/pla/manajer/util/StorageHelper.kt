package com.pla.manajer.util

import android.content.Context
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.os.storage.StorageManager
import java.io.File

object StorageHelper {

    fun formatSize(bytes: Long): String {
        if (bytes <= 0) return "0 B"
        val gb = bytes.toDouble() / (1024.0 * 1024.0 * 1024.0)
        val mb = bytes.toDouble() / (1024.0 * 1024.0)
        return if (gb >= 1.0) String.format("%.1f GB", gb) else String.format("%.1f MB", mb)
    }

    /**
     * Info penyimpanan internal dari StatFs pada volume penyimpanan utama.
     * Total yang ditampilkan adalah total ASLI dari StatFs (totalBytes),
     * bukan lagi kapasitas "marketing" yang dibulatkan ke atas
     * (32/64/128/256/512 GB) seperti sebelumnya — pembulatan itu membuat
     * angka terpakai/total tidak konsisten dengan Pengaturan HP.
     */
    fun getInternalStorageInfo(): String {
        return try {
            val stat = StatFs(Environment.getExternalStorageDirectory().absolutePath)
            val totalBytes = stat.totalBytes
            val freeBytes = stat.availableBytes
            val usedBytes = totalBytes - freeBytes
            "${formatSize(usedBytes)} / ${formatSize(totalBytes)}"
        } catch (e: Exception) { "Tidak tersedia" }
    }

    /**
     * Info kartu SD dari volume removable yang sebenarnya, dicari lewat
     * StorageManager.storageVolumes (isRemovable). Cara lama mengambil
     * getExternalFilesDirs(null)[1] yang tidak dijamin kartu SD removable
     * (bisa berupa penyimpanan eksternal emulasi kedua).
     * Total juga total asli StatFs, tanpa pembulatan marketing.
     */
    fun getSdCardStorageInfo(context: Context): String {
        val sdRoot = getRemovableSdRoot(context) ?: return "Tidak ada"
        return try {
            val stat = StatFs(sdRoot.absolutePath)
            val totalBytes = stat.totalBytes
            val freeBytes = stat.availableBytes
            val usedBytes = totalBytes - freeBytes
            "${formatSize(usedBytes)} / ${formatSize(totalBytes)}"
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
