package com.pla.manajer.util

import android.app.AlertDialog
import android.content.Intent
import androidx.appcompat.app.AppCompatActivity
import com.pla.manajer.*
import java.io.File

/**
 * Menu konteks cerdas bersama. Audio TIDAK punya "Buka" (duplikat dengan Putar Musik).
 */
object FileMenuHelper {

    val audioExts = listOf("mp3", "wav", "aac", "m4a", "ogg", "flac", "opus")
    val imageExts = listOf("jpg", "jpeg", "png", "webp", "bmp")
    val videoExts = listOf("mp4", "mkv", "avi", "mov", "webm")
    val codeExts = listOf("kt", "java", "py", "js", "html", "css", "json", "md", "xml", "gradle", "kts", "txt", "properties", "yml", "yaml", "cpp", "c", "h")

    /** Bangun daftar opsi menu sesuai jenis file. [txtPdfEnabled] =
     * saklar PLA TXT ke PDF di Pengaturan sedang aktif; hanya saat itu
     * pilihan "Ubah ke PDF" ditawarkan untuk berkas teks. */
    fun buildOptions(f: File, txtPdfEnabled: Boolean = false): List<String> {
        val ext = f.extension.lowercase()
        val options = mutableListOf<String>()

        if (f.isDirectory) {
            options.addAll(listOf("Buka", "Ganti Nama", "Salin", "Pindah", "Sembunyikan", "Hapus", "Jadikan ZIP", "Buat Pintasan Layar Beranda"))
        } else if (ext in audioExts) {
            // FIX: Audio TANPA "Buka" — hanya "Putar Musik"
            options.addAll(listOf("Putar Musik", "Bagikan", "Edit Audio", "Ganti Nama", "Salin", "Pindah", "Sembunyikan", "Hapus", "Jadikan ZIP"))
        } else {
            options.addAll(listOf("Buka", "Bagikan", "Ganti Nama", "Salin", "Pindah", "Sembunyikan", "Hapus"))
            when {
                ext == "zip" -> { options.add("Ekstrak ZIP"); options.add("Lihat Isi ZIP") }
                ext in listOf("rar", "7z", "tar", "gz") -> options.add("Ekstrak Arsip")
                ext in imageExts -> options.add("Edit Gambar")
                ext in videoExts -> options.add("Edit Video")
                ext == "apk" -> options.add("Instal APK")
                ext in codeExts -> options.add("Edit Kode/Teks")
            }
            if (txtPdfEnabled && ext in TextEditorActivity.TEXT_EXTS) options.add("Ubah ke PDF")
            options.add("Jadikan ZIP")
        }
        return options
    }

    /** Tampilkan dialog menu dan handle aksi umum */
    fun showMenu(
        activity: AppCompatActivity,
        f: File,
        onPlayAudio: (File) -> Unit,
        onRename: (File) -> Unit,
        onCopy: (File) -> Unit,
        onMove: (File) -> Unit,
        onDelete: (File) -> Unit,
        onZip: (File) -> Unit,
        onUnzip: (File) -> Unit,
        onViewZip: (File) -> Unit,
        onShortcut: ((File) -> Unit)? = null,
        onHide: ((File) -> Unit)? = null,
        onCloseSelection: () -> Unit
    ) {
        val txtPdfOn = try { Prefs(activity).showTxtPdf } catch (_: Exception) { false }
        val options = buildOptions(f, txtPdfOn)
        AlertDialog.Builder(activity).setTitle(f.name).setItems(options.toTypedArray()) { _, which ->
            when (options[which]) {
                "Buka" -> { /* handled by caller's open() */ }
                "Putar Musik" -> onPlayAudio(f)
                "Bagikan" -> ShareHelper.shareFile(activity, f)
                "Ganti Nama" -> onRename(f)
                "Salin" -> onCopy(f)
                "Pindah" -> onMove(f)
                "Sembunyikan" -> hideByButton(activity, f, onHide)
                "Hapus" -> onDelete(f)
                "Jadikan ZIP" -> onZip(f)
                "Ekstrak ZIP", "Ekstrak Arsip" -> onUnzip(f)
                "Lihat Isi ZIP" -> onViewZip(f)
                "Buat Pintasan Layar Beranda" -> onShortcut?.invoke(f)
                "Edit Audio" -> activity.startActivity(Intent(activity, AudioEditorActivity::class.java).putExtra("file_path", f.absolutePath))
                "Edit Gambar" -> activity.startActivity(Intent(activity, ImageEditorActivity::class.java).putExtra("file_path", f.absolutePath))
                "Edit Video" -> activity.startActivity(Intent(activity, VideoEditorActivity::class.java).putExtra("file_path", f.absolutePath))
                "Edit Kode/Teks" -> activity.startActivity(Intent(activity, CodeEditorActivity::class.java).putExtra("path", f.absolutePath))
                "Ubah ke PDF" -> activity.startActivity(Intent(activity, TxtPdfActivity::class.java).putStringArrayListExtra("paths", arrayListOf(f.absolutePath)))
                "Instal APK" -> installApk(activity, f)
            }
            onCloseSelection()
        }.setNegativeButton("Tutup", null).show()
    }

    /**
     * Aksi tombol "Sembunyikan" (permintaan Lutfi 2026-12-05): SATU
     * ketukan, tanpa dialog berlapis. Jalur butir dicatat di
     * Prefs.hiddenPaths — namanya TIDAK diubah sama sekali — lalu
     * pemanggil diberi tahu lewat [onHide] agar daftarnya dimuat
     * ulang dan butir itu hilang saat itu juga. Jalan kembali:
     * Pengaturan > Berkas Tersembunyi > tombol "Tampilkan Lagi".
     */
    fun hideByButton(activity: AppCompatActivity, f: File, onHide: ((File) -> Unit)? = null) {
        Prefs(activity).hidePath(f.absolutePath)
        android.widget.Toast.makeText(
            activity,
            "Disembunyikan. Buka Pengaturan Berkas Tersembunyi untuk menampilkannya lagi.",
            android.widget.Toast.LENGTH_LONG
        ).show()
        onHide?.invoke(f)
    }

    private fun installApk(activity: AppCompatActivity, f: File) {
        try {
            val uri = androidx.core.content.FileProvider.getUriForFile(activity, "${activity.packageName}.provider", f)
            activity.startActivity(Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            })
        } catch (_: Exception) {
            android.widget.Toast.makeText(activity, "Izinkan instal dari sumber tidak dikenal", android.widget.Toast.LENGTH_SHORT).show()
        }
    }
}