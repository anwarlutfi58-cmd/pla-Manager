package com.pla.manajer.util

import java.io.File

/**
 * Papan salinan TINGKAT APLIKASI (perbaikan paket Salin/Tempel,
 * permintaan Lutfi 2026-12-05).
 *
 * Dulu papan salinan adalah milik satu halaman penjelajah
 * (FileManagerActivity.clipboard): Beranda membuka Memori Internal
 * dan Kartu SD sebagai halaman penjelajah BARU yang lahir dengan
 * papan salinan kosong, jadi tombol Tempel hilang begitu pengguna
 * berpindah penyimpanan — persis kejadian yang dilaporkan Lutfi.
 *
 * Sekarang keadaannya satu untuk seluruh aplikasi: halaman penjelajah
 * mana pun (memori telepon, kartu SD, folder apa pun) dan halaman
 * kategori menulis dan membaca tempat yang sama, jadi salinan yang
 * menunggu selalu bisa ditempel di mana pun pengguna berada.
 */
object FileClipboard {

    /** Berkas/folder yang sedang menunggu ditempel (salinan sumber). */
    @Volatile
    var items: List<File> = emptyList()
        private set

    /** true = Pindah (sumber dihapus sesudah ditempel), false = Salin. */
    @Volatile
    var isCut: Boolean = false
        private set

    private val listeners = mutableListOf<() -> Unit>()

    val isEmpty: Boolean get() = items.isEmpty()
    val count: Int get() = items.size

    /** Catat salinan baru; menggantikan salinan menunggu sebelumnya. */
    fun set(files: List<File>, cut: Boolean) {
        items = files.toList()
        isCut = cut
        notifyChanged()
    }

    /** Kosongkan papan salinan (tombol Batalkan / sesudah Pindah selesai). */
    fun clear() {
        if (items.isEmpty() && !isCut) return
        items = emptyList()
        isCut = false
        notifyChanged()
    }

    fun addListener(listener: () -> Unit) {
        synchronized(listeners) { listeners.add(listener) }
    }

    fun removeListener(listener: () -> Unit) {
        synchronized(listeners) { listeners.remove(listener) }
    }

    private fun notifyChanged() {
        val snapshot = synchronized(listeners) { listeners.toList() }
        snapshot.forEach { try { it() } catch (_: Exception) {} }
    }
}
