package com.pla.manajer.util

import androidx.annotation.ColorRes
import androidx.annotation.StyleRes
import com.pla.manajer.R

/**
 * Daftar 20 warna aksen aplikasi (permintaan Lutfi 2026-12-05:
 * "di bagian aksesibilitas tambahkan warna, bisa bebas memilih
 * antara 1 sampai 20 warna"). Dipilih di Pengaturan > menu Editor
 * Teks dan Aksesibilitas > Warna Aksen Aplikasi, disimpan di
 * [Prefs.accentColorIndex], dan diterapkan ke seluruh aplikasi
 * lewat overlay tema oleh PlaApp — titik pewarnaan yang sama yang
 * sudah dipakai aplikasi (atribut colorPrimary tema Material3).
 *
 * Indeks 0 (Nomor 1, Biru #5B8DEF) adalah warna aksen bawaan
 * aplikasi selama ini, jadi tampilan TIDAK berubah sebelum
 * pengguna memilih warna lain.
 */
object AccentColors {

    data class Entry(
        val number: Int,
        val name: String,
        @ColorRes val colorRes: Int,
        @StyleRes val overlayRes: Int
    )

    const val DEFAULT_INDEX = 0

    val ENTRIES: List<Entry> = listOf(
        Entry(1, "Biru", R.color.accent01, R.style.PlaAccentOverlay01),
        Entry(2, "Merah", R.color.accent02, R.style.PlaAccentOverlay02),
        Entry(3, "Merah Muda", R.color.accent03, R.style.PlaAccentOverlay03),
        Entry(4, "Ungu", R.color.accent04, R.style.PlaAccentOverlay04),
        Entry(5, "Biru Dongker", R.color.accent05, R.style.PlaAccentOverlay05),
        Entry(6, "Biru Muda", R.color.accent06, R.style.PlaAccentOverlay06),
        Entry(7, "Toska", R.color.accent07, R.style.PlaAccentOverlay07),
        Entry(8, "Hijau", R.color.accent08, R.style.PlaAccentOverlay08),
        Entry(9, "Hijau Muda", R.color.accent09, R.style.PlaAccentOverlay09),
        Entry(10, "Hijau Lumut", R.color.accent10, R.style.PlaAccentOverlay10),
        Entry(11, "Kuning", R.color.accent11, R.style.PlaAccentOverlay11),
        Entry(12, "Oranye", R.color.accent12, R.style.PlaAccentOverlay12),
        Entry(13, "Cokelat", R.color.accent13, R.style.PlaAccentOverlay13),
        Entry(14, "Abu-abu", R.color.accent14, R.style.PlaAccentOverlay14),
        Entry(15, "Hitam", R.color.accent15, R.style.PlaAccentOverlay15),
        Entry(16, "Putih", R.color.accent16, R.style.PlaAccentOverlay16),
        Entry(17, "Emas", R.color.accent17, R.style.PlaAccentOverlay17),
        Entry(18, "Perak", R.color.accent18, R.style.PlaAccentOverlay18),
        Entry(19, "Magenta", R.color.accent19, R.style.PlaAccentOverlay19),
        Entry(20, "Marun", R.color.accent20, R.style.PlaAccentOverlay20)
    )

    fun entryAt(index: Int): Entry = ENTRIES.getOrElse(index) { ENTRIES[DEFAULT_INDEX] }

    fun nameAt(index: Int): String = entryAt(index).name

    @StyleRes
    fun overlayAt(index: Int): Int = entryAt(index).overlayRes

    @ColorRes
    fun colorAt(index: Int): Int = entryAt(index).colorRes
}
