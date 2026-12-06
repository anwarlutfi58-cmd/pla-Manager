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
            .setPositiveButton("HAPUS") { _, _ -> activity.lifecycleScope.launch { withContext(Dispatchers.IO) { files.forEach { it.delete() } }; Toast.makeText(activity, "${files.size} file dihapus", Toast.LENGTH_SHORT).show(); CompletionSound.play(activity); onDone() } }
            .setNegativeButton("Batal", null).show()
    }

    fun copyOrMove(activity: AppCompatActivity, files: List<File>, isMove: Boolean, notif: NotificationHelper, onDone: () -> Unit) {
        val options = arrayOf("Memori Internal", "Kartu SD", "Folder Unduhan")
        AlertDialog.Builder(activity).setTitle(if (isMove) "Pindah ${files.size} file ke..." else "Salin ${files.size} file ke...")
            .setItems(options) { _, which ->
                val dest = when (which) { 0 -> Environment.getExternalStorageDirectory(); 1 -> MediaBrowser.getSdCard(activity); else -> Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS) }
                if (dest == null) { Toast.makeText(activity, "Tujuan tidak tersedia", Toast.LENGTH_SHORT).show(); return@setItems }
                // Sesudah penyimpanan dipilih, pengguna menelusuri
                // folder di dalamnya dan mengetuk "Pilih folder ini"
                // di tingkat mana pun (perintah Lutfi 2026-12-06:
                // memilih "Kartu SD" saja tidak cukup — harus bisa
                // memilih folder tujuannya). Memilih akar penyimpanan
                // langsung tetap bisa: ketuk "Pilih folder ini" tanpa
                // masuk folder mana pun.
                showFolderPicker(activity, dest) { chosen ->
                    // Lewat mesin tempel bersama (FileTransferManager):
                    // kotak proses, penanganan nama sama, suara selesai.
                    FileTransferManager.start(activity, files, chosen, isMove) { onDone() }
                }
            }.show()
    }

    /**
     * Pemilih folder tujuan Salin/Pindah: mulai dari [startDir]
     * (akar penyimpanan atau folder awal), pengguna bisa masuk ke
     * folder di dalamnya, naik ke folder atas (tidak melewati akar
     * volumenya), dan mengetuk tombol "Pilih folder ini" di tingkat
     * mana pun untuk menetapkan folder yang sedang tampil sebagai
     * tujuan. Semua baris berlabel TalkBack; daftar folder dimuat di
     * latar. Folder titik dan folder yang disembunyikan lewat tombol
     * Sembunyikan mengikuti saringan aplikasi seperti di penjelajah.
     */
    fun showFolderPicker(activity: AppCompatActivity, startDir: File, onPicked: (File) -> Unit) {
        val prefs = Prefs(activity)
        // Batas naik: akar volume tempat startDir berada.
        val internalRoot = Environment.getExternalStorageDirectory().absolutePath
        val sdRoot = try { MediaBrowser.getSdCard(activity)?.absolutePath } catch (_: Exception) { null }
        val limit = when {
            startDir.absolutePath == internalRoot || startDir.absolutePath.startsWith("$internalRoot/") -> internalRoot
            sdRoot != null && (startDir.absolutePath == sdRoot || startDir.absolutePath.startsWith("$sdRoot/")) -> sdRoot
            else -> startDir.absolutePath
        }
        fun simpleLabel(path: String): String = when {
            path == internalRoot -> "Memori Internal"
            path.startsWith("$internalRoot/") -> "Memori Internal" + path.removePrefix(internalRoot)
            sdRoot != null && path == sdRoot -> "Kartu SD"
            sdRoot != null && path.startsWith("$sdRoot/") -> "Kartu SD" + path.removePrefix(sdRoot)
            else -> path
        }

        var current = startDir
        // Baris yang tampil: null = baris "Naik ke folder atas".
        val entries = mutableListOf<File?>()
        val labels = mutableListOf<String>()

        val density = activity.resources.displayMetrics.density
        val pathView = android.widget.TextView(activity).apply {
            textSize = 14f
            setPadding((16 * density).toInt(), (12 * density).toInt(), (16 * density).toInt(), (4 * density).toInt())
        }
        val listView = android.widget.ListView(activity)
        val adapter = android.widget.ArrayAdapter(
            activity, android.R.layout.simple_list_item_1, labels
        )
        listView.adapter = adapter
        val container = android.widget.LinearLayout(activity).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            addView(pathView)
            addView(listView, android.widget.LinearLayout.LayoutParams(
                android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                (activity.resources.displayMetrics.heightPixels * 0.45).toInt()
            ))
        }

        val dialog = AlertDialog.Builder(activity)
            .setTitle("Pilih Folder Tujuan")
            .setView(container)
            .setPositiveButton("Pilih folder ini") { _, _ -> onPicked(current) }
            .setNegativeButton("Batal", null)
            .create()

        fun reload() {
            val dir = current
            val label = simpleLabel(dir.absolutePath)
            pathView.text = "Folder sekarang: $label"
            pathView.contentDescription = "Folder sekarang: $label. Ketuk nama folder untuk masuk ke dalamnya, atau ketuk tombol Pilih folder ini untuk memakai folder ini."
            activity.lifecycleScope.launch {
                val folders = withContext(Dispatchers.IO) {
                    try {
                        dir.listFiles()
                            ?.filter { it.isDirectory }
                            ?.filter { f ->
                                (prefs.showHiddenFiles || !MediaBrowser.isHiddenPath(f.absolutePath)) &&
                                    !MediaBrowser.isPathHiddenByUser(f.absolutePath, prefs.hiddenPaths)
                            }
                            ?.sortedBy { it.name.lowercase() }
                            ?: emptyList()
                    } catch (_: Exception) { emptyList() }
                }
                if (current != dir) return@launch
                entries.clear(); labels.clear()
                if (dir.absolutePath != limit && dir.parentFile != null) {
                    entries.add(null); labels.add("Naik ke folder atas")
                }
                for (f in folders) { entries.add(f); labels.add(f.name) }
                adapter.notifyDataSetChanged()
            }
        }
        listView.setOnItemClickListener { _, _, position, _ ->
            val target = entries.getOrNull(position)
            if (target == null) {
                // Baris naik: pindah ke folder induk (di dalam batas volume).
                current.parentFile?.let { current = it }
            } else {
                current = target
            }
            reload()
        }
        reload()
        dialog.show()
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
                Toast.makeText(activity, "Berhasil diganti", Toast.LENGTH_SHORT).show(); CompletionSound.play(activity); onDone()
            }
            else Toast.makeText(activity, "Gagal mengganti nama", Toast.LENGTH_SHORT).show()
        }.setNegativeButton("Batal", null).show()
    }

    fun zipOne(activity: AppCompatActivity, f: File, notif: NotificationHelper, onDone: () -> Unit) {
        activity.lifecycleScope.launch { notif.showFile("Kompres ZIP", f.name); withContext(Dispatchers.IO) { FileUtils.zip(f, File(f.parentFile, f.name + ".zip")) }; notif.showFile("ZIP selesai", "Berhasil"); CompletionSound.play(activity); onDone() }
    }

    fun unzip(activity: AppCompatActivity, f: File, notif: NotificationHelper, onDone: () -> Unit) {
        activity.lifecycleScope.launch { notif.showFile("Ekstrak", f.name); withContext(Dispatchers.IO) { FileUtils.unzip(f, File(f.parentFile, f.nameWithoutExtension)) }; notif.showFile("Ekstrak selesai", "Berhasil"); CompletionSound.play(activity); onDone() }
    }

    fun showZipContents(activity: AppCompatActivity, f: File) {
        activity.lifecycleScope.launch {
            val entries = withContext(Dispatchers.IO) { try { val list = mutableListOf<String>(); java.util.zip.ZipInputStream(f.inputStream().buffered()).use { zis -> var e = zis.nextEntry; while (e != null && list.size < 100) { list.add(e.name); e = zis.nextEntry } }; list } catch (_: Exception) { listOf("Gagal membaca ZIP") } }
            AlertDialog.Builder(activity).setTitle("Isi ${f.name}").setItems(entries.toTypedArray(), null).setPositiveButton("Tutup", null).show()
        }
    }

    fun shareMultiple(activity: AppCompatActivity, files: List<File>) {
        try { val uris = ArrayList<Uri>(); files.forEach { uris.add(FileProvider.getUriForFile(activity, "${activity.packageName}.provider", it)) }; activity.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND_MULTIPLE).apply { type = "*/*"; putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris); addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION) }, "Bagikan via")); CompletionSound.play(activity) }
        catch (e: Exception) { Toast.makeText(activity, "Gagal: ${e.message}", Toast.LENGTH_SHORT).show() }
    }

    fun zipMultiple(activity: AppCompatActivity, files: List<File>, notif: NotificationHelper, onDone: () -> Unit) {
        activity.lifecycleScope.launch {
            notif.showFile("Kompres ZIP", "${files.size} file..."); val outDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS); val out = File(outDir, "PLA_${System.currentTimeMillis()}.zip")
            withContext(Dispatchers.IO) { java.util.zip.ZipOutputStream(out.outputStream().buffered()).use { zos -> files.forEach { f -> zos.putNextEntry(java.util.zip.ZipEntry(f.name)); f.inputStream().copyTo(zos); zos.closeEntry() } } }
            notif.showFile("ZIP selesai", out.name); CompletionSound.play(activity); onDone()
        }
    }
}