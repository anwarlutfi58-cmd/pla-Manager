package com.pla.manajer.util

import android.content.Context
import android.content.SharedPreferences

class Prefs(context: Context) {
    private val ctx: Context = context.applicationContext
    private val prefs: SharedPreferences =
        ctx.getSharedPreferences("pla_prefs", Context.MODE_PRIVATE)

    var editorFontSize: Int
        get() = prefs.getInt("editor_font_size", 14)
        set(value) = prefs.edit().putInt("editor_font_size", value).apply()

    var screenReaderHints: Boolean
        get() = prefs.getBoolean("screen_reader_hints", true)
        set(value) = prefs.edit().putBoolean("screen_reader_hints", value).apply()

    var lastPath: String
        get() = prefs.getString("last_path", ctx.getExternalFilesDir(null)?.absolutePath ?: "/") ?: "/"
        set(value) = prefs.edit().putString("last_path", value).apply()

    var trashFolder: String
        get() = prefs.getString("trash_folder", "${ctx.filesDir.absolutePath}/.trash")
            ?: "${ctx.filesDir.absolutePath}/.trash"
        set(value) = prefs.edit().putString("trash_folder", value).apply()

    var sortMode: Int
        get() = prefs.getInt("sort_mode", 0)
        set(value) = prefs.edit().putInt("sort_mode", value).apply()

    // Saklar berkas tersembunyi (nama diawali titik). Bawaan NONAKTIF (false):
    // berkas/folder bertanda titik tidak tampil dan tidak ikut terhitung,
    // sama seperti perilaku bawaan File Manager+.
    var showHiddenFiles: Boolean
        get() = prefs.getBoolean("show_hidden_files", false)
        set(value) = prefs.edit().putBoolean("show_hidden_files", value).apply()

    // Model AI terpilih untuk Asisten AI (ID format penerbit/nama dari
    // katalog GitHub Models). Kosong = bawaan AiHelper.DEFAULT_MODEL.
    var aiModel: String
        get() = prefs.getString("ai_model", "") ?: ""
        set(value) = prefs.edit().putString("ai_model", value).apply()

    // Penanda izin penyimpanan sudah pernah diminta (peluncuran pertama).
    var storagePermRequested: Boolean
        get() = prefs.getBoolean("storage_perm_requested", false)
        set(value) = prefs.edit().putBoolean("storage_perm_requested", value).apply()

    // Pilihan ruangan mastering editor audio (indeks preset ruang).
    var masteringRoom: Int
        get() = prefs.getInt("mastering_room", 0)
        set(value) = prefs.edit().putInt("mastering_room", value).apply()

    // Pilihan tampilan editor teks PLA Teks (tersimpan antar pembukaan).
    var textShowLineNumbers: Boolean
        get() = prefs.getBoolean("text_show_line_numbers", true)
        set(value) = prefs.edit().putBoolean("text_show_line_numbers", value).apply()

    var textWordWrap: Boolean
        get() = prefs.getBoolean("text_word_wrap", true)
        set(value) = prefs.edit().putBoolean("text_word_wrap", value).apply()

    var textFontSize: Int
        get() = prefs.getInt("text_font_size", 16)
        set(value) = prefs.edit().putInt("text_font_size", value).apply()

    // FIX: Default FALSE — user harus aktifkan manual di Pengaturan
    var showImageEditor: Boolean
        get() = prefs.getBoolean("show_image_editor", false)
        set(value) = prefs.edit().putBoolean("show_image_editor", value).apply()

    var showAudioEditor: Boolean
        get() = prefs.getBoolean("show_audio_editor", false)
        set(value) = prefs.edit().putBoolean("show_audio_editor", value).apply()

    var showVideoEditor: Boolean
        get() = prefs.getBoolean("show_video_editor", false)
        set(value) = prefs.edit().putBoolean("show_video_editor", value).apply()

    var showGithubBuilder: Boolean
        get() = prefs.getBoolean("show_github_builder", false)
        set(value) = prefs.edit().putBoolean("show_github_builder", value).apply()

    var showDateTime: Boolean
        get() = prefs.getBoolean("show_date_time", false)
        set(value) = prefs.edit().putBoolean("show_date_time", value).apply()

    var eqEnabled: Boolean
        get() = prefs.getBoolean("eq_enabled", false)
        set(value) = prefs.edit().putBoolean("eq_enabled", value).apply()

    var bassBoost: Int
        get() = prefs.getInt("eq_bass_boost", 0)
        set(value) = prefs.edit().putInt("eq_bass_boost", value.coerceIn(0, 1000)).apply()

    fun setEqLevel(bandIndex: Int, db: Int) {
        prefs.edit().putInt("eq_band_$bandIndex", db).apply()
    }

    fun getEqLevel(bandIndex: Int): Int {
        return prefs.getInt("eq_band_$bandIndex", 0)
    }

    // ===== Crossover 4-Way (editor audio) — pilihan tersimpan =====
    var xoEnabled: Boolean
        get() = prefs.getBoolean("xo_enabled", false)
        set(value) = prefs.edit().putBoolean("xo_enabled", value).apply()

    fun getXoGain(way: Int): Int = prefs.getInt("xo_gain_$way", 0)
    fun setXoGain(way: Int, db: Int) {
        prefs.edit().putInt("xo_gain_$way", db.coerceIn(-15, 15)).apply()
    }

    fun getXoMute(way: Int): Boolean = prefs.getBoolean("xo_mute_$way", false)
    fun setXoMute(way: Int, muted: Boolean) {
        prefs.edit().putBoolean("xo_mute_$way", muted).apply()
    }

    fun getXoCutoff(key: String, def: Int): Int = prefs.getInt("xo_cut_$key", def)
    fun setXoCutoff(key: String, hz: Int) {
        prefs.edit().putInt("xo_cut_$key", hz).apply()
    }
}