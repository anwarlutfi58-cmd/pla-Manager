package com.pla.manajer

import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.view.inputmethod.InputMethodManager
import android.webkit.MimeTypeMap
import android.widget.EditText
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.pla.manajer.adapter.FileAdapter
import com.pla.manajer.databinding.ActivityMediaManagerBinding
import com.pla.manajer.util.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class MediaManagerActivity : AppCompatActivity() {
    private lateinit var b: ActivityMediaManagerBinding
    private lateinit var adapter: FileAdapter
    private lateinit var prefs: Prefs
    private lateinit var notif: NotificationHelper
    private lateinit var miniPlayer: MiniPlayerHelper
    private var mediaType = "AUDIO"
    private var currentDir: File? = null
    private var allMediaFiles: List<File> = emptyList()
    private var currentItems: List<File> = emptyList()
    private var searchQuery = ""
    // Nilai saklar berkas tersembunyi saat halaman ini dibuat/dimuat terakhir;
    // dibandingkan di onResume agar perubahan saklar di Pengaturan langsung
    // memuat ulang daftar tanpa halaman harus dibuat ulang.
    private var lastShowHidden = false
    // Himpunan jalur tersembunyi-tombol terakhir yang diketahui (alasan sama:
    // "Tampilkan Lagi" dari Pengaturan harus langsung memunculkan butir).
    private var lastHiddenPaths: Set<String> = emptySet()
    // Agregat isi tiap folder kategori (path folder -> waktu file terbaru / total ukuran isi),
    // dipakai untuk mengurutkan daftar folder mengikuti preferensi urutan yang aktif.
    private var folderLatest = HashMap<String, Long>()
    private var folderSizes = HashMap<String, Long>()
    private lateinit var crumbBar: LinearLayout
    private lateinit var searchBar: EditText
    private lateinit var searchContainer: LinearLayout
    private lateinit var btnCloseSearch: ImageButton
    private lateinit var btnSearchTop: ImageButton
    private lateinit var tvSelectCount: TextView
    private lateinit var tvSelCount: TextView

    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        b = ActivityMediaManagerBinding.inflate(layoutInflater); setContentView(b.root)
        prefs = Prefs(this); notif = NotificationHelper(this)
        lastShowHidden = prefs.showHiddenFiles
        lastHiddenPaths = prefs.hiddenPaths
        mediaType = intent.getStringExtra("media_type") ?: "AUDIO"
        b.tvTitle.text = when (mediaType) { "AUDIO" -> "Audio"; "VIDEO" -> "Video"; "IMAGE" -> "Gambar"; "DOC" -> "Dokumen"; else -> "Media" }

        adapter = FileAdapter(onOpen = { f -> if (!adapter.isSelectionMode) open(f) }, onLong = { enableSelection(it) }, onSelectToggle = { toggleSelection(it) }, onMoreOptions = {}).apply { setDateTimeMode(prefs.showDateTime); hideCheckboxAndMore = true; showHiddenFiles = prefs.showHiddenFiles }
        b.recyclerMedia.layoutManager = LinearLayoutManager(this); b.recyclerMedia.adapter = adapter
        b.selectionToolbar.visibility = View.GONE; b.miniPlayerLayout.visibility = View.GONE

        miniPlayer = MiniPlayerHelper(this, b.miniPlayerLayout, b.tvMiniPlayerTitle, b.btnMiniPlay, b.btnMiniStop)
        miniPlayer.setup { getAudioList() }

        b.btnDeleteSelected.setOnClickListener { val f = adapter.selectedFiles.toList(); if (f.isNotEmpty()) FileActionsHelper.confirmDelete(this, f, notif) { refresh() } }
        b.btnCopySelected.setOnClickListener { val f = adapter.selectedFiles.toList(); if (f.isNotEmpty()) FileActionsHelper.copyOrMove(this, f, false, notif) { refresh() } }
        b.btnMoveSelected.setOnClickListener { val f = adapter.selectedFiles.toList(); if (f.isNotEmpty()) FileActionsHelper.copyOrMove(this, f, true, notif) { refresh() } }
        b.btnRenameSelected.setOnClickListener { adapter.selectedFiles.firstOrNull()?.let { FileActionsHelper.rename(this, it) { refresh() } } }
        b.btnMoreSelected.setOnClickListener { val f = adapter.selectedFiles.toList(); if (f.size == 1) showSmartMenu(f[0]) else if (f.size > 1) showMultiMenu(f) }

        crumbBar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(24, 12, 24, 12) }
        val parent = b.recyclerMedia.parent as LinearLayout; parent.addView(crumbBar, 1)
        searchBar = EditText(this).apply { hint = "Cari..."; contentDescription = "Kolom pencarian"; setSingleLine(); textSize = 14f; setPadding(32, 12, 32, 12); addTextChangedListener(object : android.text.TextWatcher { override fun beforeTextChanged(s: CharSequence?, a: Int, c: Int, d: Int) {}; override fun onTextChanged(s: CharSequence?, a: Int, c: Int, d: Int) { searchQuery = s?.toString() ?: ""; applyFilter() }; override fun afterTextChanged(s: android.text.Editable?) {} }) }
        btnCloseSearch = ImageButton(this).apply { setImageResource(android.R.drawable.ic_menu_close_clear_cancel); contentDescription = "Tutup Pencarian"; val tv = android.util.TypedValue(); context.theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, tv, true); setBackgroundResource(tv.resourceId); setOnClickListener { closeSearch() } }
        // Kolom pencarian dibungkus wadah berisi tombol tutup, tempatnya
        // tetap di bawah bilah atas (indeks 2 pada induk yang sama).
        searchContainer = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; visibility = View.GONE
            val btnSize = (48 * resources.displayMetrics.density).toInt()
            addView(searchBar, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(btnCloseSearch, LinearLayout.LayoutParams(btnSize, btnSize))
        }
        parent.addView(searchContainer, 2)
        // Tombol cari kini dari layout (btnSearchTop): posisi, ukuran 48dp,
        // ikon, dan label "Cari" sama persis dengan Beranda & File Manager.
        btnSearchTop = b.btnSearchTop
        btnSearchTop.setOnClickListener { if (searchContainer.visibility == View.VISIBLE) closeSearch() else openSearch() }
        tvSelectCount = TextView(this).apply { textSize = 13f; setTextColor(Color.parseColor("#00BFA5")); setPadding(16, 0, 4, 0); gravity = Gravity.CENTER; visibility = View.GONE; contentDescription = "Tandai Semua"; setOnClickListener { selectAll() } }
        (b.btnSort.parent as LinearLayout).addView(tvSelectCount, 2)
        tvSelCount = TextView(this).apply { textSize = 13f; setTextColor(Color.parseColor("#00BFA5")); setPadding(0, 0, 16, 0); gravity = Gravity.CENTER; visibility = View.GONE }
        (b.btnSort.parent as LinearLayout).addView(tvSelCount, 3)

        b.btnTopBack.setOnClickListener { handleBack() }; b.btnSort.setOnClickListener { showSortDialog() }
        b.btnRefresh.setOnClickListener { refreshFromButton() }
        loadRoots()
    }

    // ===== PENCARIAN: satu ketukan tombol Cari harus LANGSUNG menulis =====
    // Pola lama sama cacatnya dengan penjelajah dulu: tombolnya hanya
    // mengubah tampil/sembunyi kolom, TANPA memindahkan fokus sama
    // sekali — pengguna harus berburu kolomnya. Kini membuka pencarian
    // memindahkan fokus teks DAN fokus TalkBack ke kolomnya dan
    // memunculkan papan ketik, persis seperti di FileManagerActivity.
    private fun openSearch() {
        searchContainer.visibility = View.VISIBLE
        searchBar.requestFocus()
        searchBar.post {
            val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
            imm.showSoftInput(searchBar, InputMethodManager.SHOW_IMPLICIT)
            searchBar.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null)
        }
    }

    // Menutup pencarian: teks dibersihkan (saringan lepas), papan ketik
    // disembunyikan, baris pencarian dilipat, fokus TalkBack kembali ke
    // daftar berkas.
    private fun closeSearch() {
        searchBar.setText("")
        val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
        imm.hideSoftInputFromWindow(searchBar.windowToken, 0)
        searchContainer.visibility = View.GONE
        b.recyclerMedia.post {
            b.recyclerMedia.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null)
        }
    }

    // onResume pertama dilewati pemeriksaan segar ringan: onCreate baru
    // saja memuat data, memeriksa ulang seketika hanya membuang waktu.
    private var firstResume = true

    override fun onResume() {
        super.onResume(); miniPlayer.update()
        // Saklar berkas tersembunyi diganti di Pengaturan saat halaman ini
        // masih hidup di latar: muat ulang akar/isi kategori sekarang juga,
        // agar angka dan daftar langsung mengikuti posisi saklar baru.
        if (::prefs.isInitialized &&
            (prefs.showHiddenFiles != lastShowHidden || prefs.hiddenPaths != lastHiddenPaths)) {
            firstResume = false
            val pathsChanged = prefs.hiddenPaths != lastHiddenPaths
            lastShowHidden = prefs.showHiddenFiles
            lastHiddenPaths = prefs.hiddenPaths
            if (::adapter.isInitialized) adapter.showHiddenFiles = prefs.showHiddenFiles
            if (pathsChanged && currentDir != null) {
                // Hasil kueri lama disaring oleh himpunan tersembunyi
                // yang lama, jadi butir yang baru ditampilkan lagi
                // belum ada di allMediaFiles — kueri ulang dulu, baru
                // muat isi foldernya.
                val dir = currentDir
                lifecycleScope.launch {
                    allMediaFiles = withContext(Dispatchers.IO) {
                        MediaBrowser.queryAllMediaFiles(this@MediaManagerActivity, mediaType)
                    }
                    loadDir(dir!!)
                }
            } else refresh()
            return
        }
        // Pemeriksaan segar RINGAN saat halaman kembali tampil: dulu
        // halaman ini hanya memuat ulang bila saklar titik / himpunan
        // tersembunyi berubah, jadi berkas yang masuk dari aplikasi lain
        // selagi halaman ini di latar tidak pernah muncul sampai halaman
        // dibuat ulang. Sekarang kueri segar berjalan di latar dan
        // tampilan HANYA ditukar bila himpunan jalurnya benar-benar
        // berubah — tidak ada kedip atau lompatan fokus TalkBack bila
        // tidak ada yang baru.
        if (firstResume) { firstResume = false; return }
        if (!::prefs.isInitialized || !::adapter.isInitialized) return
        lifecycleScope.launch {
            val fresh = withContext(Dispatchers.IO) {
                MediaBrowser.queryAllMediaFiles(this@MediaManagerActivity, mediaType)
            }
            val oldPaths = allMediaFiles.map { it.absolutePath }.toHashSet()
            val newPaths = fresh.map { it.absolutePath }.toHashSet()
            if (oldPaths != newPaths) {
                mediaCache[mediaType + "|" + prefs.showHiddenFiles + "|" + prefs.hiddenPaths.hashCode()] = fresh
                allMediaFiles = fresh
                if (currentDir != null) loadDir(currentDir!!) else buildRoots()
            }
        }
    }

    /**
     * Tombol Segarkan: pindai ulang media di penyimpanan lebih dulu
     * (berkas salinan aplikasi lain / kabel data masuk ke daftar
     * sistem), buang cache kueri halaman ini, lalu kueri ulang dan
     * muat ulang daftar + hitungan saat itu juga.
     */
    private fun refreshFromButton() {
        b.btnRefresh.isEnabled = false
        lifecycleScope.launch {
            try {
                val before = allMediaFiles.size
                MediaRescanHelper.rescan(this@MediaManagerActivity)
                // Buang semua entri cache jenis media ini (semua posisi
                // saklar) supaya hasil lama tidak disajikan lagi.
                val prefix = "$mediaType|"
                mediaCache.keys.filter { it.startsWith(prefix) }.forEach { mediaCache.remove(it) }
                val fresh = withContext(Dispatchers.IO) {
                    MediaBrowser.queryAllMediaFiles(this@MediaManagerActivity, mediaType)
                }
                mediaCache[mediaType + "|" + prefs.showHiddenFiles + "|" + prefs.hiddenPaths.hashCode()] = fresh
                allMediaFiles = fresh
                if (currentDir != null) loadDir(currentDir!!) else buildRoots()
                val added = fresh.size - before
                toast(if (added > 0) "Disegarkan — $added berkas baru ditemukan" else "Disegarkan")
                CompletionSound.play(this@MediaManagerActivity)
            } finally {
                b.btnRefresh.isEnabled = true
            }
        }
    }
    // Antrean putar mengikuti URUTAN TAMPIL yang sedang aktif (preferensi urutan yang sama),
    // bukan urutan mentah hasil kueri MediaStore seperti sebelumnya.
    private fun getAudioList() = sortByPref(currentItems).filter { it.isFile && it.extension.lowercase() in FileMenuHelper.audioExts }.map { it.absolutePath }
    private fun refresh() { closeSelection(); currentDir?.let { loadDir(it) } ?: loadRoots() }

    /** Urutan kanonis dari preferensi bersama (Prefs.sortMode) — arti tiap nilai sama di semua halaman:
     *  0 = Nama A-Z, 1 = Nama Z-A, 2 = Tanggal Terbaru, 3 = Tanggal Terlama,
     *  4 = Ukuran Terbesar, 5 = Ukuran Terkecil. */
    private fun sortByPref(files: List<File>): List<File> = when (prefs.sortMode) {
        1 -> files.sortedByDescending { it.name.lowercase() }
        2 -> files.sortedByDescending { it.lastModified() }
        3 -> files.sortedBy { it.lastModified() }
        4 -> files.sortedByDescending { it.length() }
        5 -> files.sortedBy { it.length() }
        else -> files.sortedBy { it.name.lowercase() }
    }

    // ===== NAVIGASI =====
    private fun updateCrumb() { crumbBar.removeAllViews(); crumbBar.addView(TextView(this).apply { text = "🏠"; textSize = 20f; contentDescription = "Beranda"; setOnClickListener { loadRoots() } }); val dir = currentDir ?: return; crumbBar.addView(TextView(this).apply { text = "  ›  "; textSize = 18f; setTextColor(Color.GRAY) }); crumbBar.addView(TextView(this).apply { text = "📁 ${dir.name}"; textSize = 15f; setTextColor(Color.parseColor("#00BFA5")) }) }
    // Cache hasil kueri media terakhir per jenis DAN posisi saklar berkas
    // tersembunyi (di memori): membuka halaman kategori berikutnya
    // menampilkan hasil terakhir SEKETIKA, lalu kueri segar berjalan di
    // latar dan memperbarui tampilan. Kunci cache memuat posisi saklar
    // karena hasil kueri disaring oleh saklar itu — cache posisi lama
    // tidak boleh tampil untuk posisi baru.
    companion object {
        private val mediaCache = HashMap<String, List<File>>()
    }

    private fun loadRoots() { currentDir = null; closeSelection(); searchQuery = ""; searchBar.setText(""); updateCrumb(); lifecycleScope.launch { val cacheKey = mediaType + "|" + prefs.showHiddenFiles + "|" + prefs.hiddenPaths.hashCode(); val cached = mediaCache[cacheKey]; if (cached != null) { allMediaFiles = cached; buildRoots() }; val fresh = withContext(Dispatchers.IO) { MediaBrowser.queryAllMediaFiles(this@MediaManagerActivity, mediaType) }; mediaCache[cacheKey] = fresh; if (fresh !== cached) { allMediaFiles = fresh; buildRoots() } } }

    private suspend fun buildRoots() { val (folders, counts) = withContext(Dispatchers.IO) { val map = LinkedHashMap<String, File>(); val cnt = HashMap<String, Int>(); val latest = HashMap<String, Long>(); val sizes = HashMap<String, Long>(); val userHidden = prefs.hiddenPaths; for (f in allMediaFiles) { val p = f.parentFile ?: continue; if (!prefs.showHiddenFiles && MediaBrowser.isHiddenPath(f.absolutePath)) continue; if (MediaBrowser.isPathHiddenByUser(f.absolutePath, userHidden)) continue; if (!map.containsKey(p.absolutePath)) map[p.absolutePath] = p; cnt[p.absolutePath] = (cnt[p.absolutePath] ?: 0) + 1; val key = p.absolutePath; if (f.lastModified() > (latest[key] ?: 0L)) latest[key] = f.lastModified(); sizes[key] = (sizes[key] ?: 0L) + f.length() }; folderLatest = latest; folderSizes = sizes; Pair(map.values.sortedBy { it.name.lowercase() }, cnt) }; currentItems = folders; adapter.fileCounts = counts; adapter.displayNames = folders.associate { it.absolutePath to "${it.name} (${counts[it.absolutePath] ?: 0})" }; applyFilter() }
    private fun loadDir(dir: File) { currentDir = dir; closeSelection(); searchQuery = ""; searchBar.setText(""); updateCrumb(); lifecycleScope.launch { val userHidden = prefs.hiddenPaths; currentItems = withContext(Dispatchers.IO) { allMediaFiles.filter { it.parentFile?.absolutePath == dir.absolutePath && (prefs.showHiddenFiles || !MediaBrowser.isHiddenPath(it.absolutePath)) && !MediaBrowser.isPathHiddenByUser(it.absolutePath, userHidden) } }; adapter.fileCounts = emptyMap(); adapter.displayNames = emptyMap(); applyFilter() } }
    private fun applyFilter() { val q = searchQuery.lowercase(); val filtered = if (q.isEmpty()) currentItems else currentItems.filter { it.name.lowercase().contains(q) }; val sorted = if (currentDir == null) { // Daftar folder kategori dikelompokkan per FOLDER ASAL (path lengkap — folder bernama sama dari lokasi berbeda tetap entri terpisah). Untuk urutan tanggal/ukuran, yang dipakai adalah ISI folder (file terbaru / total ukuran isinya), meniru urutan grup folder File Manager+; tanggal folder itu sendiri tidak mewakili isinya.
        when (prefs.sortMode) { 1 -> filtered.sortedByDescending { it.name.lowercase() }; 2 -> filtered.sortedByDescending { folderLatest[it.absolutePath] ?: it.lastModified() }; 3 -> filtered.sortedBy { folderLatest[it.absolutePath] ?: it.lastModified() }; 4 -> filtered.sortedByDescending { folderSizes[it.absolutePath] ?: 0L }; 5 -> filtered.sortedBy { folderSizes[it.absolutePath] ?: 0L }; else -> filtered.sortedBy { it.name.lowercase() } } } else sortByPref(filtered); adapter.submit(sorted) }
    private fun showSortDialog() { val opts = arrayOf("Nama (A-Z)", "Nama (Z-A)", "Tanggal (Terbaru)", "Tanggal (Terlama)", "Ukuran (Terbesar)", "Ukuran (Terkecil)"); AlertDialog.Builder(this).setTitle("Urutkan").setSingleChoiceItems(opts, prefs.sortMode) { d, w -> prefs.sortMode = w; applyFilter(); d.dismiss() }.setNegativeButton("Batal", null).show() }

    // ===== SELEKSI =====
    // "Tandai Semua" bersifat SAKLAR: ketuk pertama memilih semua berkas,
    // ketuk tombol yang sama sekali lagi membatalkan semua (jumlah kembali 0).
    private fun selectAll() {
        val selectable = currentItems.filter { !it.isDirectory }
        val allSelected = selectable.isNotEmpty() && adapter.selectedFiles.size == selectable.size
        adapter.isSelectionMode = true
        adapter.selectedFiles.clear()
        if (!allSelected) adapter.selectedFiles.addAll(selectable)
        adapter.notifyDataSetChanged(); updateSelectionUi()
    }
    private fun enableSelection(f: File) { if (f.isDirectory) return; adapter.isSelectionMode = true; adapter.selectedFiles.add(f); adapter.notifyDataSetChanged(); updateSelectionUi() }
    private fun toggleSelection(f: File) { if (f.isDirectory) return; if (adapter.selectedFiles.contains(f)) adapter.selectedFiles.remove(f) else adapter.selectedFiles.add(f); adapter.isSelectionMode = adapter.selectedFiles.isNotEmpty(); adapter.notifyDataSetChanged(); updateSelectionUi() }
    private fun closeSelection() { adapter.isSelectionMode = false; adapter.selectedFiles.clear(); adapter.notifyDataSetChanged(); updateSelectionUi() }
    private fun updateSelectionUi() {
        val active = adapter.isSelectionMode; val n = adapter.selectedFiles.size
        b.selectionToolbar.visibility = if (active) View.VISIBLE else View.GONE
        if (active && ::searchContainer.isInitialized) searchContainer.visibility = View.GONE
        btnSearchTop.visibility = if (!active) View.VISIBLE else View.GONE
        b.btnSort.visibility = if (!active) View.VISIBLE else View.GONE
        b.btnRefresh.visibility = if (!active) View.VISIBLE else View.GONE
        // Jumlah ditandai tepat DI SEBELAH tombol Tandai Semua.
        tvSelectCount.visibility = if (active) View.VISIBLE else View.GONE
        tvSelectCount.text = if (active) "Tandai Semua" else ""
        tvSelCount.visibility = if (active) View.VISIBLE else View.GONE
        tvSelCount.text = if (active) "($n)" else ""
        tvSelCount.contentDescription = "$n ditandai"
    }

    // ===== MENU & BUKA FILE =====
    private fun showSmartMenu(f: File) { FileMenuHelper.showMenu(this, f, onPlayAudio = { miniPlayer.playViaService(it.absolutePath, getAudioList()) }, onRename = { FileActionsHelper.rename(this, it) { refresh() } }, onCopy = { FileClipboard.set(listOf(it), cut = false); toast("Disalin: ${it.name}. Buka folder tujuan di Penjelajah Berkas, lalu ketuk Tempel.") }, onMove = { FileClipboard.set(listOf(it), cut = true); toast("Siap pindah: ${it.name}. Buka folder tujuan di Penjelajah Berkas, lalu ketuk Tempel.") }, onDelete = { FileActionsHelper.confirmDelete(this, listOf(it), notif) { refresh() } }, onZip = { FileActionsHelper.zipOne(this, it, notif) { refresh() } }, onUnzip = { FileActionsHelper.unzip(this, it, notif) { refresh() } }, onViewZip = { FileActionsHelper.showZipContents(this, it) }, onHide = { lastHiddenPaths = prefs.hiddenPaths; refresh() }, onCloseSelection = { closeSelection() }) }
    private fun showMultiMenu(files: List<File>) {
        val opts = mutableListOf("Bagikan Semua", "Jadikan ZIP Bersama", "Sembunyikan Semua")
        val textFiles = files.filter { it.isFile && it.extension.lowercase() in TextEditorActivity.TEXT_EXTS }
        if (prefs.showTxtPdf && textFiles.isNotEmpty()) opts.add("Ubah ke PDF")
        opts.add("Batalkan Tanda")
        AlertDialog.Builder(this).setTitle("Opsi (${files.size})").setItems(opts.toTypedArray()) { _, w -> when (opts[w]) {
            "Bagikan Semua" -> FileActionsHelper.shareMultiple(this, files)
            "Jadikan ZIP Bersama" -> FileActionsHelper.zipMultiple(this, files, notif) { closeSelection() }
            "Sembunyikan Semua" -> {
                files.forEach { prefs.hidePath(it.absolutePath) }
                toast("${files.size} item disembunyikan. Buka Pengaturan Berkas Tersembunyi untuk menampilkannya lagi.")
                lastHiddenPaths = prefs.hiddenPaths
                refresh()
            }
            "Ubah ke PDF" -> {
                startActivity(Intent(this, TxtPdfActivity::class.java)
                    .putStringArrayListExtra("paths", ArrayList(textFiles.map { it.absolutePath })))
                closeSelection()
            }
            "Batalkan Tanda" -> closeSelection()
        } }.show()
    }
    private fun open(f: File) { if (f.isDirectory) { loadDir(f); return }; val ext = f.extension.lowercase(); when { ext in FileMenuHelper.audioExts -> miniPlayer.playViaService(f.absolutePath, getAudioList()); ext in FileMenuHelper.imageExts -> startActivity(Intent(this, ImageEditorActivity::class.java).putExtra("file_path", f.absolutePath)); ext == "pdf" -> startActivity(Intent(this, PdfReaderActivity::class.java).putExtra("path", f.absolutePath)); else -> openExternal(f) } }
    private fun openExternal(f: File) { try { val uri = FileProvider.getUriForFile(this, "$packageName.provider", f); val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(f.extension.lowercase()) ?: "*/*"; startActivity(Intent.createChooser(Intent(Intent.ACTION_VIEW).apply { setDataAndType(uri, mime); addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION) }, "Buka dengan")) } catch (_: Exception) { toast("Gagal buka file") } }
    private fun handleBack() { if (adapter.isSelectionMode) { closeSelection(); return }; if (currentDir != null) loadRoots() else finish() }
    override fun onBackPressed() { handleBack() }
    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()
}