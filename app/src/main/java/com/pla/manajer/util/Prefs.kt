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

    // Warna aksen aplikasi terpilih (permintaan Lutfi 2026-12-05):
    // indeks ke AccentColors.ENTRIES (0 = Nomor 1). Bawaan 0 = Biru
    // #5B8DEF, yaitu warna aksen aplikasi yang sudah ada, jadi
    // tampilan tidak berubah sebelum pengguna memilih warna lain.
    // Diterapkan sebagai overlay tema oleh PlaApp.
    var accentColorIndex: Int
        get() = prefs.getInt("accent_color_index", 0)
        set(value) = prefs.edit().putInt("accent_color_index", value).apply()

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

    // Arah saklar BARU di halaman menu Berkas Tersembunyi (permintaan
    // Lutfi 2026-12-05): saklarnya bernama SEMBUNYIKAN — NYALA =
    // berkas/folder berawalan titik MENGHILANG di mana-mana, MATI =
    // semuanya tampil berkumpul. Ini hanya arah tampilan saklar di
    // Pengaturan: nilai yang disimpan tetap showHiddenFiles di atas
    // (hideDotFiles adalah kebalikan persisnya), dan SEMUA pemakai
    // saringan tetap membaca showHiddenFiles seperti sebelumnya.
    // Karena kunci dan makna simpanan tidak berubah, keadaan tampil
    // di HP pengguna sesudah memasang build ini PERSIS sama dengan
    // sebelumnya — arah saklar berbalik tanpa mengubah keadaan.
    var hideDotFiles: Boolean
        get() = !showHiddenFiles
        set(value) { showHiddenFiles = !value }

    // Berkas/folder yang disembunyikan pengguna LEWAT TOMBOL
    // "Sembunyikan" di menu konteks tiap berkas/folder (permintaan
    // Lutfi 2026-12-05). Yang dicatat aplikasi hanyalah JALURNYA di
    // himpunan ini — nama berkas/folder TIDAK diubah sama sekali
    // (tidak diawali titik, tidak diganti apa pun), dan butir hanya
    // hilang karena pengguna menekannya sendiri. Menyembunyikan
    // FOLDER menyembunyikan seluruh isinya (pemeriksaan awalan jalur
    // di MediaBrowser.isPathHiddenByUser). Jalan kembali: daftar di
    // Pengaturan > Berkas Tersembunyi dengan tombol "Tampilkan Lagi".
    // Mekanisme ini hidup BERDAMPINGAN dengan saklar titik di atas;
    // keduanya dihormati di semua daftar dan hitungan.
    var hiddenPaths: Set<String>
        get() = prefs.getStringSet("hidden_paths", emptySet()) ?: emptySet()
        set(value) = prefs.edit().putStringSet("hidden_paths", value).apply()

    /** Sembunyikan satu jalur (berkas atau folder) lewat tombol. */
    fun hidePath(path: String) { hiddenPaths = hiddenPaths + path }

    /** Tampilkan lagi satu jalur yang disembunyikan lewat tombol. */
    fun unhidePath(path: String) { hiddenPaths = hiddenPaths - path }

    // Model AI terpilih untuk Asisten AI (ID format penerbit/nama dari
    // katalog GitHub Models). Kosong = bawaan AiHelper.DEFAULT_MODEL.
    var aiModel: String
        get() = prefs.getString("ai_model", "") ?: ""
        set(value) = prefs.edit().putString("ai_model", value).apply()

    // Penanda izin penyimpanan sudah pernah diminta (peluncuran pertama).
    var storagePermRequested: Boolean
        get() = prefs.getBoolean("storage_perm_requested", false)
        set(value) = prefs.edit().putBoolean("storage_perm_requested", value).apply()

    // Penanda alur izin awal (halaman Izin Aplikasi) sudah ditangani:
    // tampil otomatis SEKALI pada pemasangan baru; pada pemasangan lama
    // yang naik versi, penanda ini langsung dianggap selesai dan halaman
    // izin dibuka lewat Pengaturan > Izin Aplikasi.
    var permOnboardingDone: Boolean
        get() = prefs.getBoolean("perm_onboarding_done", false)
        set(value) = prefs.edit().putBoolean("perm_onboarding_done", value).apply()

    // Pilihan ruangan mastering editor audio (indeks preset ruang).
    var masteringRoom: Int
        get() = prefs.getInt("mastering_room", 0)
        set(value) = prefs.edit().putInt("mastering_room", value).apply()

    // Batas durasi pratinjau editor audio: false (bawaan) = pratinjau
    // me-render SELURUH berkas, sama seperti hasil simpan. true hanya
    // bila pengguna sendiri mencentang kotak "Pratinjau 60 detik
    // pertama saja" di editor — tidak ada batas yang berlaku diam-diam.
    var previewLimit60: Boolean
        get() = prefs.getBoolean("preview_limit_60", false)
        set(value) = prefs.edit().putBoolean("preview_limit_60", value).apply()

    // ===== Pilihan terakhir MENU EKSPOR editor audio (permintaan
    // Lutfi 2026-12-06) =====
    // Pilihan format tidak lagi berupa halaman/tab di editor: halaman
    // Format DIHAPUS, dan pilihan format/kedalaman/bitrate/laju/mutu
    // kini diatur di menu Ekspor yang muncul saat tombol Simpan
    // diketuk. Pilihan yang terakhir dipakai MENYIMPAN disimpan di
    // sini dan menjadi bawaan menu Ekspor berikutnya; jalur lain yang
    // memakai bawaan format (Nada Dering) membaca mutu dari sini.
    // Bawaan-bawaan ini sama persis dengan bawaan halaman Format lama:
    // format MP3, bitrate 192k, laju "Ikuti Sumber", mutu 100%.
    var exportFormatId: String
        get() = prefs.getString("export_format_id", "mp3") ?: "mp3"
        set(value) = prefs.edit().putString("export_format_id", value).apply()

    // Label kedalaman bit terpilih (mis. "16-bit"); kosong = pakai
    // bawaan format dari AudioFormatConfig saat menu Ekspor dibuka.
    var exportBitDepth: String
        get() = prefs.getString("export_bit_depth", "") ?: ""
        set(value) = prefs.edit().putString("export_bit_depth", value).apply()

    // Label bitrate terpilih (mis. "192k"); kosong = pakai bawaan
    // aturan format (192k bila tersedia) saat menu Ekspor dibuka.
    var exportBitrate: String
        get() = prefs.getString("export_bitrate", "") ?: ""
        set(value) = prefs.edit().putString("export_bitrate", value).apply()

    // Label laju sampel terpilih (angka, mis. "44100", atau entri
    // "Ikuti Sumber" dari AudioFormatConfig.SOURCE_RATE_LABEL).
    var exportSampleRate: String
        get() = prefs.getString("export_sample_rate", "Ikuti Sumber") ?: "Ikuti Sumber"
        set(value) = prefs.edit().putString("export_sample_rate", value).apply()

    // Mutu keluaran persen (penggeser Mutu di menu Ekspor; juga
    // mengatur MP3 VBR dan dipakai Nada Dering).
    var exportQuality: Int
        get() = prefs.getInt("export_quality", 100)
        set(value) = prefs.edit().putInt("export_quality", value.coerceIn(0, 100)).apply()

    // Kotak "Hapus Metadata Privasi" di menu Ekspor.
    var exportRemoveMeta: Boolean
        get() = prefs.getBoolean("export_remove_meta", false)
        set(value) = prefs.edit().putBoolean("export_remove_meta", value).apply()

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

    // Saklar fitur PLA TXT ke PDF. Pola sama dengan saklar editor lain:
    // bawaan NONAKTIF — kartu di Beranda dan pilihan "Ubah ke PDF" di
    // halaman berkas hanya tampil bila pengguna mengaktifkannya di
    // Pengaturan.
    var showTxtPdf: Boolean
        get() = prefs.getBoolean("show_txt_pdf", false)
        set(value) = prefs.edit().putBoolean("show_txt_pdf", value).apply()

    // Ukuran huruf (pt) untuk PDF hasil PLA TXT ke PDF, 9–20.
    var pdfFontSize: Int
        get() = prefs.getInt("pdf_font_size", 12)
        set(value) = prefs.edit().putInt("pdf_font_size", value.coerceIn(9, 20)).apply()

    // ===== Pengaturan halaman & teks PLA TXT ke PDF (semua tersimpan) =====
    // Ukuran kertas: 0 = A4, 1 = Letter, 2 = Legal/F4.
    var pdfPaperSize: Int
        get() = prefs.getInt("pdf_paper_size", 0)
        set(value) = prefs.edit().putInt("pdf_paper_size", value.coerceIn(0, 2)).apply()

    // Orientasi: false = tegak (potret), true = rebah (lanskap).
    var pdfLandscape: Boolean
        get() = prefs.getBoolean("pdf_landscape", false)
        set(value) = prefs.edit().putBoolean("pdf_landscape", value).apply()

    // Margin: 0 = sempit (36 pt), 1 = sedang (54 pt), 2 = lebar (72 pt).
    var pdfMargin: Int
        get() = prefs.getInt("pdf_margin", 1)
        set(value) = prefs.edit().putInt("pdf_margin", value.coerceIn(0, 2)).apply()

    // Spasi baris dalam persen (100–200; bawaan 140 = 1,4 kali ukuran huruf).
    var pdfLineSpacing: Int
        get() = prefs.getInt("pdf_line_spacing", 140)
        set(value) = prefs.edit().putInt("pdf_line_spacing", value.coerceIn(100, 200)).apply()

    // Perataan: false = kiri, true = rata kanan-kiri (justify).
    var pdfJustify: Boolean
        get() = prefs.getBoolean("pdf_justify", false)
        set(value) = prefs.edit().putBoolean("pdf_justify", value).apply()

    // Jenis huruf: false = biasa (Helvetica), true = monospace (Courier).
    var pdfMonoFont: Boolean
        get() = prefs.getBoolean("pdf_mono_font", false)
        set(value) = prefs.edit().putBoolean("pdf_mono_font", value).apply()

    // Judul dokumen sebagai kepala halaman pertama.
    var pdfShowTitle: Boolean
        get() = prefs.getBoolean("pdf_show_title", true)
        set(value) = prefs.edit().putBoolean("pdf_show_title", value).apply()

    // Nomor halaman "Halaman X dari Y" di kaki halaman.
    var pdfPageNumbers: Boolean
        get() = prefs.getBoolean("pdf_page_numbers", true)
        set(value) = prefs.edit().putBoolean("pdf_page_numbers", value).apply()

    // Tanggal pembuatan di kaki halaman (opsional).
    var pdfShowDate: Boolean
        get() = prefs.getBoolean("pdf_show_date", false)
        set(value) = prefs.edit().putBoolean("pdf_show_date", value).apply()

    // Nama penulis untuk metadata PDF. Kosong = diisi nama aplikasi
    // ("PLA TXT ke PDF") — BUKAN nama pengguna karangan.
    var pdfAuthor: String
        get() = prefs.getString("pdf_author", "") ?: ""
        set(value) = prefs.edit().putString("pdf_author", value).apply()

    // Pola nama hasil: false = nama asli, true = nama asli + tanggal.
    var pdfNameWithDate: Boolean
        get() = prefs.getBoolean("pdf_name_with_date", false)
        set(value) = prefs.edit().putBoolean("pdf_name_with_date", value).apply()

    // Teks tanda air (kosong = tanpa tanda air). Dgambar miring pudar di
    // tengah tiap halaman.
    var pdfWatermark: String
        get() = prefs.getString("pdf_watermark", "") ?: ""
        set(value) = prefs.edit().putString("pdf_watermark", value).apply()

    // Mode konversi: 0 = satu berkas satu PDF, 1 = banyak berkas banyak
    // PDF (keduanya: tiap berkas jadi PDF sendiri), 2 = banyak berkas
    // DIGABUNG jadi satu PDF.
    var pdfMode: Int
        get() = prefs.getInt("pdf_mode", 1)
        set(value) = prefs.edit().putInt("pdf_mode", value.coerceIn(0, 2)).apply()

    // Riwayat hasil PLA TXT ke PDF (JSON array; tiap entri: name, path,
    // source, pages, time). Dibatasi 50 entri terbaru.
    var pdfHistoryJson: String
        get() = prefs.getString("pdf_history", "[]") ?: "[]"
        set(value) = prefs.edit().putString("pdf_history", value).apply()

    var showDateTime: Boolean
        get() = prefs.getBoolean("show_date_time", false)
        set(value) = prefs.edit().putBoolean("show_date_time", value).apply()

    // Efek equalizer global nyala/mati. HANYA dikendalikan saklar di
    // dalam menu Equalizer (GlobalEqualizerActivity); mesin efek
    // (GlobalFxEngine/PlaAudioFx) membaca kunci ini.
    var eqEnabled: Boolean
        get() = prefs.getBoolean("eq_enabled", false)
        set(value) = prefs.edit().putBoolean("eq_enabled", value).apply()

    // Tombol Equalizer tampil/sembunyi di Beranda. HANYA dikendalikan
    // saklar di Pengaturan > Suara dan Equalizer (perintah Lutfi
    // 2026-12-11: kedua saklar harus terpisah — mematikan efek di
    // menu Equalizer tidak boleh menghilangkan tombol di Beranda,
    // dan saklar Pengaturan tidak menyalakan/mematikan efek).
    // Migrasi: sebelum kunci ini ada, tampilnya tombol mengikuti
    // eq_enabled, jadi nilai awalnya diambil dari sana supaya
    // keadaan tombol pengguna sekarang tidak berubah.
    var showEqualizerOnHome: Boolean
        get() = if (prefs.contains("show_equalizer_on_home"))
            prefs.getBoolean("show_equalizer_on_home", false)
        else eqEnabled
        set(value) = prefs.edit().putBoolean("show_equalizer_on_home", value).apply()

    // Suara penanda SELESAI operasi berkas (permintaan Lutfi
    // 2026-12-05): bunyi singkat ±1 detik diputar HANYA saat operasi
    // berhasil — menempel (salin/pindah), menghapus, ganti nama,
    // mengirim. Bawaan MENYALA; bunyinya disintesis CompletionSound,
    // tidak ada berkas suara berhak cipta.
    var soundOpsComplete: Boolean
        get() = prefs.getBoolean("sound_ops_complete", true)
        set(value) = prefs.edit().putBoolean("sound_ops_complete", value).apply()

    // ===== Pemisah Suara: keluaran PEMUTAR MUSIK aplikasi ini =====
    // 0 = Ikuti Sistem (bawaan), 1 = Speaker HP, 2 = Bluetooth.
    // Diterapkan ke MediaPlayer pemutar kita sendiri lewat
    // setPreferredDevice (AudioOutputRouter) — hanya suara aplikasi
    // ini; keluaran aplikasi lain diatur sistem/OEM, bukan aplikasi.
    var playerOutputMode: Int
        get() = prefs.getInt("player_output_mode", 0)
        set(value) = prefs.edit().putInt("player_output_mode", value).apply()

    // ===== Pemisah Suara MODE LANJUTAN (aplikasi lain, lewat shell) =====
    // Meniru mekanisme SplitAudio (MIT): pembantu shell (ADB bawaan atau
    // Shizuku) memasang aturan keluaran per aplikasi. Saklar utama:
    var audioSplitEnabled: Boolean
        get() = prefs.getBoolean("audio_split_enabled", false)
        set(value) = prefs.edit().putBoolean("audio_split_enabled", value).apply()

    // Saklar pengaktifan fitur Mode Lanjutan di Pengaturan > Pemisah
    // Suara (permintaan Lutfi 2026-12-06, meniru fitur sistem): bila
    // MENYALA, kartu "Pemisah Suara" muncul di Beranda — dari kartu itu
    // layanan (audioSplitEnabled di atas) dinyalakan/dimatikan langsung
    // tanpa membuka Pengaturan. Bila MATI, kartu hilang dari Beranda;
    // pilihan aplikasi dan saklar utama tidak ikut berubah.
    var audioSplitCardEnabled: Boolean
        get() = prefs.getBoolean("audio_split_card_enabled", false)
        set(value) = prefs.edit().putBoolean("audio_split_card_enabled", value).apply()

    // Paket yang dicentang pengguna ke tiap kelompok keluaran. Satu
    // paket hanya boleh di satu kelompok; tidak dicentang = mengikuti
    // sistem. Disimpan sebagai himpunan nama paket.
    var audioSplitSpeakerPkgs: Set<String>
        get() = prefs.getStringSet("audio_split_speaker_pkgs", emptySet()) ?: emptySet()
        set(value) = prefs.edit().putStringSet("audio_split_speaker_pkgs", value).apply()

    var audioSplitBtPkgs: Set<String>
        get() = prefs.getStringSet("audio_split_bt_pkgs", emptySet()) ?: emptySet()
        set(value) = prefs.edit().putStringSet("audio_split_bt_pkgs", value).apply()

    // Persetujuan fokus audio ganda (multi_audio_focus_enabled):
    // 0 = belum memutuskan, 1 = setuju, 2 = menolak. Pembantu hanya
    // menyalakannya sendiri bila 1 (berkas penanda plaroute.mf_ok).
    var audioSplitMfConsent: Int
        get() = prefs.getInt("audio_split_mf_consent", 0)
        set(value) = prefs.edit().putInt("audio_split_mf_consent", value).apply()

    // Sidik jari (SHA-256) berkas pembantu yang terakhir disebarkan ke
    // /data/local/tmp; untuk melewati penyebaran ulang yang tidak perlu.
    var routeDeployedHash: String
        get() = prefs.getString("route_deployed_hash", "") ?: ""
        set(value) = prefs.edit().putString("route_deployed_hash", value).apply()

    // Isi peta pilihan terakhir yang ditulis RouteController.apply.
    // Dipakai penjaga di apply(): bila isi petanya sama dengan yang
    // sedang berlaku dan pembantu masih berjalan, berkas peta TIDAK
    // ditulis ulang — menulis ulang memicu pembantu membaca ulang
    // peta dan memasang ulang kebijakannya (suara yang sedang diputar
    // bisa tersentak) tanpa ada perubahan apa pun.
    var routeLastMap: String
        get() = prefs.getString("route_last_map", "") ?: ""
        set(value) = prefs.edit().putString("route_last_map", value).apply()

    // ===== Efek suara PEMUTAR (hanya sesi pemutar aplikasi ini) =====
    // Aturan centang Lutfi: saklar mati = efek TIDAK ditempelkan sama
    // sekali ke sesi pemutar (bukan sekadar dinonaktifkan). Bawaan MATI:
    // equalizer layar pemutar lama memang selalu menyala tetapi pitanya
    // datar dan tidak pernah tersimpan, jadi mati tidak mengubah bunyi
    // siapa pun — pengguna menyalakan sendiri dari menu Efek Suara
    // Pemutar bila ingin memakai.
    var playerEqEnabled: Boolean
        get() = prefs.getBoolean("player_eq_enabled", false)
        set(value) = prefs.edit().putBoolean("player_eq_enabled", value).apply()

    // Level pita equalizer pemutar disimpan per frekuensi tengah (Hz),
    // dalam milibel, mengikuti pola penyimpanan EQ global.
    fun setPlayerEqLevel(freqHz: Int, levelMb: Int) {
        prefs.edit().putInt("player_eq_freq_$freqHz", levelMb).apply()
    }

    fun getPlayerEqLevel(freqHz: Int): Int? {
        val key = "player_eq_freq_$freqHz"
        return if (prefs.contains(key)) prefs.getInt(key, 0) else null
    }

    var playerBassEnabled: Boolean
        get() = prefs.getBoolean("player_bass_enabled", false)
        set(value) = prefs.edit().putBoolean("player_bass_enabled", value).apply()

    // Kekuatan BassBoost pemutar, 0–1000 (satuan audiofx).
    var playerBassStrength: Int
        get() = prefs.getInt("player_bass_strength", 0)
        set(value) = prefs.edit().putInt("player_bass_strength", value.coerceIn(0, 1000)).apply()

    // ===== Saklar tampilan kartu Beranda (Pengaturan) =====
    // Bawaan TAMPIL (true) untuk semua kartu yang selama ini selalu
    // tampil, agar keadaan awal Beranda tidak berubah bagi pengguna.
    var showHomeCloud: Boolean
        get() = prefs.getBoolean("show_home_cloud", true)
        set(value) = prefs.edit().putBoolean("show_home_cloud", value).apply()

    var showHomeTrash: Boolean
        get() = prefs.getBoolean("show_home_trash", true)
        set(value) = prefs.edit().putBoolean("show_home_trash", value).apply()

    var showHomeFavorites: Boolean
        get() = prefs.getBoolean("show_home_favorites", true)
        set(value) = prefs.edit().putBoolean("show_home_favorites", value).apply()

    var showHomeProjects: Boolean
        get() = prefs.getBoolean("show_home_projects", true)
        set(value) = prefs.edit().putBoolean("show_home_projects", value).apply()

    // Saklar bilah mini "Pemutar Terakhir" di Beranda (permintaan
    // Lutfi 2026-12-06): bawaan MENYALA. Bila menyala DAN ada lagu
    // yang terakhir diputar (simpanan di bawah), tombol pemutar kecil
    // mengambang di bawah kanan Beranda sebagai pengingat — dari situ
    // putar dilanjutkan tanpa membuka berkas lagi. Mati = tombol
    // tidak muncul sama sekali.
    var showHomeMiniPlayer: Boolean
        get() = prefs.getBoolean("show_home_mini_player", true)
        set(value) = prefs.edit().putBoolean("show_home_mini_player", value).apply()

    // ===== Simpanan lagu terakhir diputar =====
    // Diisi MusicPlaybackService tiap lagu mulai diputar (jalur +
    // judul) dan posisinya diperbarui berkala saat memutar serta
    // saat jeda. Dipakai bilah mini Beranda untuk melanjutkan putar
    // (termasuk sesudah aplikasi ditutup paksa/dibuka ulang).
    var lastPlayedPath: String
        get() = prefs.getString("last_played_path", "") ?: ""
        set(value) = prefs.edit().putString("last_played_path", value).apply()

    var lastPlayedTitle: String
        get() = prefs.getString("last_played_title", "") ?: ""
        set(value) = prefs.edit().putString("last_played_title", value).apply()

    var lastPlayedPosition: Int
        get() = prefs.getInt("last_played_position", 0)
        set(value) = prefs.edit().putInt("last_played_position", value.coerceAtLeast(0)).apply()

    // ===== Konteks antrean lagu terakhir (keluhan Lutfi 2026-12-11) =====
    // Dulu simpanan terakhir hanya SATU lagu (jalur + judul + posisi),
    // jadi melanjutkan dari bilah mini Beranda antreannya tinggal satu
    // lagu — tidak ada lagu berikutnya dan jumlahnya tidak seperti
    // folder aslinya (64 lagu terbaca 1). Sekarang konteks antreannya
    // ikut disimpan oleh LastQueueStore: sumbernya ("folder" = dibangun
    // ulang dari folder asal dengan urutan kanonis yang sama, "list" =
    // daftar eksplisit di berkas pribadi untuk sumber yang tidak bisa
    // dibangun ulang, mis. kategori Audio keseluruhan), lagu pertama
    // antrean (jangkar rotasi), kedudukan lagu sekarang, dan jumlahnya.
    var lastQueueSourceType: String
        get() = prefs.getString("last_queue_source_type", "") ?: ""
        set(value) = prefs.edit().putString("last_queue_source_type", value).apply()

    var lastQueueFolder: String
        get() = prefs.getString("last_queue_folder", "") ?: ""
        set(value) = prefs.edit().putString("last_queue_folder", value).apply()

    var lastQueueSortMode: Int
        get() = prefs.getInt("last_queue_sort_mode", 0)
        set(value) = prefs.edit().putInt("last_queue_sort_mode", value).apply()

    var lastQueueFirstPath: String
        get() = prefs.getString("last_queue_first_path", "") ?: ""
        set(value) = prefs.edit().putString("last_queue_first_path", value).apply()

    var lastQueueIndex: Int
        get() = prefs.getInt("last_queue_index", 0)
        set(value) = prefs.edit().putInt("last_queue_index", value.coerceAtLeast(0)).apply()

    var lastQueueTotal: Int
        get() = prefs.getInt("last_queue_total", 0)
        set(value) = prefs.edit().putInt("last_queue_total", value.coerceAtLeast(0)).apply()

    // ===== Mode putar pemutar (ulangi + acak) =====
    // Sumber kebenaran TUNGGAL yang dibaca layar pemutar DAN layanan.
    // Dulu mode hanya hidup sebagai variabel lokal di layar pemutar dan
    // hanya dikirim ke layanan saat daftar putar dimulai — mengaktifkan
    // "Ulangi Lagu Ini" selagi lagu berjalan tidak pernah sampai ke
    // layanan, jadi lagu selesai tetap lanjut ke berikutnya (keluhan
    // Lutfi 2026-12-11). 0 = ulangi mati, 1 = ulangi semua,
    // 2 = ulangi lagu ini.
    var playerRepeatMode: Int
        get() = prefs.getInt("player_repeat_mode", 0)
        set(value) = prefs.edit().putInt("player_repeat_mode", value.coerceIn(0, 2)).apply()

    var playerShuffle: Boolean
        get() = prefs.getBoolean("player_shuffle", false)
        set(value) = prefs.edit().putBoolean("player_shuffle", value).apply()

    var bassBoost: Int
        get() = prefs.getInt("eq_bass_boost", 0)
        set(value) = prefs.edit().putInt("eq_bass_boost", value.coerceIn(0, 1000)).apply()

    fun setEqLevel(bandIndex: Int, db: Int) {
        prefs.edit().putInt("eq_band_$bandIndex", db).apply()
    }

    fun getEqLevel(bandIndex: Int): Int {
        return prefs.getInt("eq_band_$bandIndex", 0)
    }

    // ===== Crossover 4-Way equalizer GLOBAL (langsung) — permintaan
    // Lutfi 2026-12-11. Terpisah penuh dari crossover editor audio
    // (kunci xo_* di bawah): kelompok 0 Subwoofer, 1 Bass,
    // 2 Menengah, 3 Tinggi. Bawaan semua menyala volume 0 dB,
    // jadi pengguna lama tidak mendengar perubahan apa pun.
    fun getEqXoOn(group: Int): Boolean =
        prefs.getBoolean("eq_xo_on_$group", true)

    fun setEqXoOn(group: Int, on: Boolean) {
        prefs.edit().putBoolean("eq_xo_on_$group", on).apply()
    }

    fun getEqXoLevel(group: Int): Int =
        prefs.getInt("eq_xo_level_$group", 0).coerceIn(-15, 15)

    fun setEqXoLevel(group: Int, db: Int) {
        prefs.edit().putInt("eq_xo_level_$group", db.coerceIn(-15, 15)).apply()
    }

    /**
     * Volume kelompok crossover global dalam PERSEN DARI NOL (cara
     * analog Bos, 2026-12-17): crossover bukan equalizer — tidak ada
     * minus, tidak ada plus, tidak ada titik tengah. 0 persen di
     * ujung kiri = tidak dinaikkan (datar apa adanya), 50 persen =
     * dinaikkan setengah, 100 persen = dinaikkan penuh, di atas
     * 100 persen sampai mentok 200 persen = ditingkatkan lagi.
     * Kunci baru _v2 supaya arti persen lama (100 = normal) tidak
     * terbaca salah: nilai lama diubah sekali, 100 lama menjadi
     * 0 baru, 200 lama menjadi 100 baru.
     */
    fun getEqXoVolumePercent(group: Int): Int {
        val key = "eq_xo_volume_percent_v2_$group"
        if (prefs.contains(key)) return prefs.getInt(key, 0).coerceIn(0, 200)
        val oldKey = "eq_xo_volume_percent_$group"
        if (prefs.contains(oldKey)) {
            return (prefs.getInt(oldKey, 100) - 100).coerceIn(0, 200)
        }
        return 0
    }

    fun setEqXoVolumePercent(group: Int, percent: Int) {
        prefs.edit().putInt("eq_xo_volume_percent_v2_$group", percent.coerceIn(0, 200)).apply()
    }

    /**
     * Batas atas Subwoofer crossover global. Subwoofer selalu mulai
     * 20 Hz; bawaan batas atasnya 120 Hz dan pengguna dapat
     * menggesernya 20–150 Hz (mis. 44 Hz) sesuai arahan Lutfi
     * 2026-12-17. Nilai yang sudah dipilih pengguna tidak ditimpa.
     */
    fun getEqXoSubTop(): Int =
        prefs.getInt("eq_xo_sub_top", 120).coerceIn(20, 150)

    fun setEqXoSubTop(hz: Int) {
        prefs.edit().putInt("eq_xo_sub_top", hz.coerceIn(20, 150)).apply()
    }

    /**
     * Batas bawah Tinggi crossover global: bawaan 1000 Hz sesuai
     * keputusan Lutfi 2026-12-17 (mulai 4 kHz terlalu tajam), dapat
     * digeser pengguna 1000–8000 Hz. Nilai pilihan pengguna yang
     * sudah tersimpan tidak ditimpa oleh bawaan ini.
     */
    fun getEqXoTrebleLow(): Int =
        prefs.getInt("eq_xo_treble_low", 1000).coerceIn(1000, 8000)

    fun setEqXoTrebleLow(hz: Int) {
        prefs.edit().putInt("eq_xo_treble_low", hz.coerceIn(1000, 8000)).apply()
    }

    /**
     * Awal Menengah crossover global: bawaan 300 Hz (Menengah
     * 300–950 Hz, arahan Lutfi 2026-12-17), dapat digeser pengguna
     * 150–950 Hz. Batas atas Menengah mengikuti batas bawah
     * Tinggi dikurangi 50 Hz (bawaan 950 Hz saat Tinggi 1000 Hz).
     */
    fun getEqXoMidLow(): Int =
        prefs.getInt("eq_xo_mid_low", 300).coerceIn(150, 950)

    fun setEqXoMidLow(hz: Int) {
        prefs.edit().putInt("eq_xo_mid_low", hz.coerceIn(150, 950)).apply()
    }

    /**
     * Batas Bass crossover global: bawaan 80–250 Hz (keputusan
     * Lutfi 2026-12-17), dapat digeser pengguna. Tumpukan 80–120 Hz
     * dengan Subwoofer memang disengaja; pita di daerah tumpukan
     * menerima volume kedua kelompoknya.
     */
    fun getEqXoBassLow(): Int =
        prefs.getInt("eq_xo_bass_low", 80).coerceIn(20, 300)

    fun setEqXoBassLow(hz: Int) {
        prefs.edit().putInt("eq_xo_bass_low", hz.coerceIn(20, 300)).apply()
    }

    fun getEqXoBassTop(): Int =
        prefs.getInt("eq_xo_bass_top", 250).coerceIn(100, 1000)

    fun setEqXoBassTop(hz: Int) {
        prefs.edit().putInt("eq_xo_bass_top", hz.coerceIn(100, 1000)).apply()
    }

    /**
     * Kembalikan equalizer GLOBAL ke normal (tombol Segarkan,
     * laporan Lutfi 2026-12-16): semua pita 0 dB, Bass Boost 0,
     * Crossover 4-Way semua kelompok menyala volume 0 persen
     * (benar-benar nol, cara analog Bos) — dalam
     * satu suntingan supaya tidak ada keadaan setengah normal.
     * Saklar utama (eqEnabled) TIDAK diubah. Kunci pita memakai
     * frekuensi Hz, sama seperti setEqLevel/getEqLevel.
     */
    fun resetEqualizerToNormal(freqs: IntArray) {
        val editor = prefs.edit()
        editor.putInt("eq_bass_boost", 0)
        for (freq in freqs) editor.putInt("eq_band_$freq", 0)
        for (group in 0..3) {
            editor.putBoolean("eq_xo_on_$group", true)
            editor.putInt("eq_xo_level_$group", 0)
            editor.putInt("eq_xo_volume_percent_v2_$group", 0)
        }
        editor.putInt("eq_xo_sub_top", 120)
        editor.putInt("eq_xo_bass_low", 80)
        editor.putInt("eq_xo_bass_top", 250)
        editor.putInt("eq_xo_mid_low", 300)
        editor.putInt("eq_xo_treble_low", 1000)
        editor.apply()
    }

    // ===== Crossover 4-Way (editor audio) — pilihan tersimpan =====
    var xoEnabled: Boolean
        get() = prefs.getBoolean("xo_enabled", false)
        set(value) = prefs.edit().putBoolean("xo_enabled", value).apply()

    fun getXoGain(way: Int): Int = prefs.getInt("xo_gain_$way", 0)
    fun setXoGain(way: Int, db: Int) {
        prefs.edit().putInt("xo_gain_$way", db.coerceIn(-15, 15)).apply()
    }

    /**
     * Volume pita crossover editor dalam PERSEN DARI NOL (cara
     * analog Bos): 0 = tidak dinaikkan, 50 = setengah, 100 =
     * penuh, sampai mentok 200. Kunci _v2; nilai persen lama
     * (100 = normal) diubah sekali menjadi persen dari nol.
     */
    fun getXoVolumePercent(way: Int): Int {
        val key = "xo_volume_percent_v2_$way"
        if (prefs.contains(key)) return prefs.getInt(key, 0).coerceIn(0, 200)
        val oldKey = "xo_volume_percent_$way"
        if (prefs.contains(oldKey)) {
            return (prefs.getInt(oldKey, 100) - 100).coerceIn(0, 200)
        }
        return 0
    }

    fun setXoVolumePercent(way: Int, percent: Int) {
        prefs.edit().putInt("xo_volume_percent_v2_$way", percent.coerceIn(0, 200)).apply()
    }

    /** Reset crossover editor: semua volume kembali 0 persen, benar-benar nol. */
    fun resetXoVolumesToZero() {
        val editor = prefs.edit()
        for (way in 0..3) editor.putInt("xo_volume_percent_v2_$way", 0)
        editor.apply()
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