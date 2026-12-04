package com.pla.manajer.util

import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.widget.EditText
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

object FileActionsHelper {

    fun confirmDelete(activity: AppCompatActivity, files: List<File>, notif: NotificationHelper, onDone: () -> Unit) {
        AlertDialog.Builder(activity).setTitle("Hapus ${files.size} file?").setMessage("File akan dihapus permanen.")
            .setPositiveButton("HAPUS") { _, _ -> activity.lifecycleScope.launch { withContext(Dispatchers.IO) { files.forEach { it.delete() } }; Toast.makeText(activity, "${files.size} file dihapus", Toast.LENGTH_SHORT).show(); onDone() } }
            .setNegativeButton("Batal", null).show()
    }

    fun copyOrMove(activity: AppCompatActivity, files: List<File>, isMove: Boolean, notif: NotificationHelper, onDone: () -> Unit) {
        val options = arrayOf("Memori Internal", "Kartu SD", "Folder Unduhan")
        AlertDialog.Builder(activity).setTitle(if (isMove) "Pindah ${files.size} file ke..." else "Salin ${files.size} file ke...")
            .setItems(options) { _, which ->
                val dest = when (which) { 0 -> Environment.getExternalStorageDirectory(); 1 -> MediaBrowser.getSdCard(activity); else -> Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS) }
                if (dest == null) { Toast.makeText(activity, "Tujuan tidak tersedia", Toast.LENGTH_SHORT).show(); return@setItems }
                activity.lifecycleScope.launch {
                    notif.showFile(if (isMove) "Memindah" else "Menyalin", "${files.size} file...")
                    try { withContext(Dispatchers.IO) { files.forEach { src -> val dst = File(dest, src.name); if (isMove) FileUtils.move(src, dst) else FileUtils.copy(src, dst) } }; notif.showFile("Selesai", "Berhasil"); onDone() }
                    catch (e: Exception) { Toast.makeText(activity, "Gagal: ${e.message}", Toast.LENGTH_SHORT).show() }
                }
            }.show()
    }

    fun rename(activity: AppCompatActivity, f: File, onDone: () -> Unit) {
        val input = EditText(activity).apply { setText(f.name) }
        AlertDialog.Builder(activity).setTitle("Ganti Nama").setView(input).setPositiveButton("Simpan") { _, _ ->
            val newName = input.text.toString().trim()
            val target = File(f.parentFile, newName)
            if (newName.isNotEmpty() && f.renameTo(target)) {
                // Minta indeks media diperbarui untuk jalur lama dan baru
                // SAAT INI JUGA. Tanpa ini, MediaStore bisa terus memuat
                // nama/jalur lama (baris basi) — misalnya berkas yang baru
                // diganti nama jadi berawalan titik tetap terhitung dengan
                // nama lamanya yang tidak bertitik.
                try {
                    android.media.MediaScannerConnection.scanFile(
                        activity, arrayOf(f.absolutePath, target.absolutePath), null, null
                    )
                } catch (_: Exception) {}
                Toast.makeText(activity, "Berhasil diganti", Toast.LENGTH_SHORT).show(); onDone()
            }
            else Toast.makeText(activity, "Gagal mengganti nama", Toast.LENGTH_SHORT).show()
        }.setNegativeButton("Batal", null).show()
    }

    fun zipOne(activity: AppCompatActivity, f: File, notif: NotificationHelper, onDone: () -> Unit) {
        activity.lifecycleScope.launch { notif.showFile("Kompres ZIP", f.name); withContext(Dispatchers.IO) { FileUtils.zip(f, File(f.parentFile, f.name + ".zip")) }; notif.showFile("ZIP selesai", "Berhasil"); onDone() }
    }

    fun unzip(activity: AppCompatActivity, f: File, notif: NotificationHelper, onDone: () -> Unit) {
        activity.lifecycleScope.launch { notif.showFile("Ekstrak", f.name); withContext(Dispatchers.IO) { FileUtils.unzip(f, File(f.parentFile, f.nameWithoutExtension)) }; notif.showFile("Ekstrak selesai", "Berhasil"); onDone() }
    }

    fun showZipContents(activity: AppCompatActivity, f: File) {
        activity.lifecycleScope.launch {
            val entries = withContext(Dispatchers.IO) { try { val list = mutableListOf<String>(); java.util.zip.ZipInputStream(f.inputStream().buffered()).use { zis -> var e = zis.nextEntry; while (e != null && list.size < 100) { list.add(e.name); e = zis.nextEntry } }; list } catch (_: Exception) { listOf("Gagal membaca ZIP") } }
            AlertDialog.Builder(activity).setTitle("Isi ${f.name}").setItems(entries.toTypedArray(), null).setPositiveButton("Tutup", null).show()
        }
    }

    fun shareMultiple(activity: AppCompatActivity, files: List<File>) {
        try { val uris = ArrayList<Uri>(); files.forEach { uris.add(FileProvider.getUriForFile(activity, "${activity.packageName}.provider", it)) }; activity.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND_MULTIPLE).apply { type = "*/*"; putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris); addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION) }, "Bagikan via")) }
        catch (e: Exception) { Toast.makeText(activity, "Gagal: ${e.message}", Toast.LENGTH_SHORT).show() }
    }

    fun zipMultiple(activity: AppCompatActivity, files: List<File>, notif: NotificationHelper, onDone: () -> Unit) {
        activity.lifecycleScope.launch {
            notif.showFile("Kompres ZIP", "${files.size} file..."); val outDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS); val out = File(outDir, "PLA_${System.currentTimeMillis()}.zip")
            withContext(Dispatchers.IO) { java.util.zip.ZipOutputStream(out.outputStream().buffered()).use { zos -> files.forEach { f -> zos.putNextEntry(java.util.zip.ZipEntry(f.name)); f.inputStream().copyTo(zos); zos.closeEntry() } } }
            notif.showFile("ZIP selesai", out.name); onDone()
        }
    }
}