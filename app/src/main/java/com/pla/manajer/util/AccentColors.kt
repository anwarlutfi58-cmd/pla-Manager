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
        Entry(1, "Biru", R.color.accent01, R.style.ThemeOverlay_Pla_Accent01),
        Entry(2, "Merah", R.color.accent02, R.style.ThemeOverlay_Pla_Accent02),
        Entry(3, "Merah Muda", R.color.accent03, R.style.ThemeOverlay_Pla_Accent03),
        Entry(4, "Ungu", R.color.accent04, R.style.ThemeOverlay_Pla_Accent04),
        Entry(5, "Biru Dongker", R.color.accent05, R.style.ThemeOverlay_Pla_Accent05),
        Entry(6, "Biru Muda", R.color.accent06, R.style.ThemeOverlay_Pla_Accent06),
        Entry(7, "Toska", R.color.accent07, R.style.ThemeOverlay_Pla_Accent07),
        Entry(8, "Hijau", R.color.accent08, R.style.ThemeOverlay_Pla_Accent08),
        Entry(9, "Hijau Muda", R.color.accent09, R.style.ThemeOverlay_Pla_Accent09),
        Entry(10, "Hijau Lumut", R.color.accent10, R.style.ThemeOverlay_Pla_Accent10),
        Entry(11, "Kuning", R.color.accent11, R.style.ThemeOverlay_Pla_Accent11),
        Entry(12, "Oranye", R.color.accent12, R.style.ThemeOverlay_Pla_Accent12),
        Entry(13, "Cokelat", R.color.accent13, R.style.ThemeOverlay_Pla_Accent13),
        Entry(14, "Abu-abu", R.color.accent14, R.style.ThemeOverlay_Pla_Accent14),
        Entry(15, "Hitam", R.color.accent15, R.style.ThemeOverlay_Pla_Accent15),
        Entry(16, "Putih", R.color.accent16, R.style.ThemeOverlay_Pla_Accent16),
        Entry(17, "Emas", R.color.accent17, R.style.ThemeOverlay_Pla_Accent17),
        Entry(18, "Perak", R.color.accent18, R.style.ThemeOverlay_Pla_Accent18),
        Entry(19, "Magenta", R.color.accent19, R.style.ThemeOverlay_Pla_Accent19),
        Entry(20, "Marun", R.color.accent20, R.style.ThemeOverlay_Pla_Accent20)
    )

    fun entryAt(index: Int): Entry = ENTRIES.getOrElse(index) { ENTRIES[DEFAULT_INDEX] }

    fun nameAt(index: Int): String = entryAt(index).name

    @StyleRes
    fun overlayAt(index: Int): Int = entryAt(index).overlayRes

    @ColorRes
    fun colorAt(index: Int): Int = entryAt(index).colorRes
}
