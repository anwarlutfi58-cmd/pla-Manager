package com.pla.manajer

import android.Manifest
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.StatFs
import android.provider.Settings
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.view.inputmethod.InputMethodManager
import android.webkit.MimeTypeMap
import android.widget.CheckBox
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.pla.manajer.adapter.FileAdapter
import com.pla.manajer.data.TrashItem
import com.pla.manajer.databinding.ActivityFileManagerBinding
import com.pla.manajer.util.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class FileManagerActivity : AppCompatActivity() {
    private lateinit var b: ActivityFileManagerBinding
    private lateinit var adapter: FileAdapter
    private lateinit var currentDir: File
    // Akar halaman ini: folder tempat halaman dibuka (initial_path
    // dari Beranda/pintasan, atau folder awal dari lastPath).
    private lateinit var rootDir: File
    // Tumpukan folder yang dilewati pengguna saat masuk ke
    // subfolder; tombol Kembali memanjat tumpukan ini satu tingkat
    // demi satu tingkat (dulu halaman ini tidak punya penanganan
    // Kembali sama sekali, jadi Kembali langsung menutup halaman
    // ke Beranda walau pengguna sedang jauh di dalam subfolder).
    private val navStack = ArrayDeque<File>()
    private lateinit var prefs: Prefs
    private lateinit var notif: NotificationHelper
    private lateinit var miniPlayer: MiniPlayerHelper
    private var allFiles: List<File> = emptyList()
    private var currentSortedFiles: List<File> = emptyList()
    // Papan salinan TIDAK lagi milik halaman ini: sejak paket
    // Salin/Tempel, keadaannya tingkat aplikasi (FileClipboard),
    // supaya tombol Tempel tidak hilang saat pengguna berpindah dari
    // memori telepon ke kartu SD (halaman penjelajah baru).
    private val clipboardListener: () -> Unit = { runOnUiThread { updatePasteBar() } }
    // Nilai saklar berkas tersembunyi saat halaman ini dibuat/dimuat terakhir;
    // dibandingkan di onResume agar perubahan saklar di Pengaturan langsung
    // memuat ulang daftar dan hitungan isi folder.
    private var lastShowHidden = false
    // Himpunan jalur tersembunyi-tombol terakhir yang diketahui; dibandingkan
    // di onResume agar "Tampilkan Lagi" dari Pengaturan langsung
    // memunculkan butirnya lagi di sini.
    private var lastHiddenPaths: Set<String> = emptySet()

    private val allFilesPerm = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            if (Environment.isExternalStorageManager()) load(File(prefs.lastPath)) else toast("Izin penyimpanan diperlukan")
        }
    }
    private val legacyPerm = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { res ->
        if (res.values.all { it }) load(File(prefs.lastPath)) else toast("Izin penyimpanan diperlukan")
    }

    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        b = ActivityFileManagerBinding.inflate(layoutInflater)
        setContentView(b.root)
        prefs = Prefs(this); notif = NotificationHelper(this)
        lastShowHidden = prefs.showHiddenFiles
        lastHiddenPaths = prefs.hiddenPaths
        currentDir = File(intent.getStringExtra("initial_path") ?: prefs.lastPath)
        rootDir = currentDir
        onBackPressedDispatcher.addCallback(this, object : androidx.activity.OnBackPressedCallback(true) {
            override fun handleOnBackPressed() { handleBack() }
        })

        adapter = FileAdapter(
            onOpen = { f -> if (!adapter.isSelectionMode) open(f) },
            onLong = { f -> enableSelectionMode(f) },
            onSelectToggle = { f -> toggleSelection(f) },
            onMoreOptions = { f -> showContextMenu(f) }
        ).apply { setDateTimeMode(prefs.showDateTime) }

        b.recycler.layoutManager = LinearLayoutManager(this)
        b.recycler.adapter = adapter

        // Setup mini-player (ketuk lagu → main di bawah, bukan buka pemutar penuh)
        miniPlayer = MiniPlayerHelper(this, b.miniPlayerLayout, b.tvMiniPlayerTitle, b.btnMiniPlay, b.btnMiniStop)
        miniPlayer.setup { getAudioList() }

        b.btnSelectAllTop.visibility = View.GONE
        b.tvSelectCount.visibility = View.GONE
        b.btnSelectAllTop.setOnClickListener { selectAll() }
        b.btnSearchTop.setOnClickListener {
            if (b.searchContainer.visibility == View.VISIBLE) closeSearch() else openSearch()
        }
        b.btnCloseSearch.setOnClickListener { closeSearch() }
        val initialQuery = intent.getStringExtra("search_query")
        if (!initialQuery.isNullOrEmpty()) {
            b.searchContainer.visibility = View.VISIBLE
            b.etSearch.setText(initialQuery)
        }
        b.btnTopNew.setOnClickListener { showCreateDialog() }
        b.btnSort.setOnClickListener { showSortDialog() }
        b.btnRefresh.setOnClickListener { refreshFromButton() }
        b.btnTopBack.setOnClickListener { handleBack() }
        b.btnPaste.setOnClickListener { pasteHere() }
        b.btnCancelPaste.setOnClickListener {
            FileClipboard.clear()
            updatePasteBar()
            toast("Salinan dibatalkan")
        }
        FileClipboard.addListener(clipboardListener)
        updatePasteBar()

        b.btnDeleteSelected.setOnClickListener { val f = adapter.selectedFiles.toList(); if (f.isNotEmpty()) showDeleteDialog(f) }
        b.btnCopySelected.setOnClickListener { val f = adapter.selectedFiles.toList(); if (f.isNotEmpty()) { showCopyMoveDialog(f, false); closeSelectionMode() } }
        b.btnMoveSelected.setOnClickListener { val f = adapter.selectedFiles.toList(); if (f.isNotEmpty()) { showCopyMoveDialog(f, true); closeSelectionMode() } }
        b.btnRenameSelected.setOnClickListener { adapter.selectedFiles.firstOrNull()?.let { renameDialog(it) }; closeSelectionMode() }
        b.btnMoreActions.setOnClickListener { val sel = adapter.selectedFiles.toList(); if (sel.size == 1) showContextMenu(sel[0]) else if (sel.size > 1) showMultiSelectMenu(sel) }

        b.etSearch.doAfterTextChanged { refreshList() }
        ensurePermission()
    }

    // ===== PENCARIAN: satu ketukan tombol Cari harus LANGSUNG menulis =====
    // Dulu tombolnya hanya mengubah tampil/sembunyi kolom (requestFocus
    // saja): fokus TalkBack tetap di tombol, papan ketik tidak selalu
    // muncul, jadi pengguna harus BERBURU kolomnya dulu. Kini membuka
    // pencarian memindahkan fokus teks DAN fokus TalkBack ke kolomnya
    // (yang tempatnya tetap, langsung di bawah bilah atas) dan
    // memunculkan papan ketik — siap mengetik saat itu juga.
    private fun openSearch() {
        b.searchContainer.visibility = View.VISIBLE
        b.etSearch.requestFocus()
        b.etSearch.post {
            val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
            imm.showSoftInput(b.etSearch, InputMethodManager.SHOW_IMPLICIT)
            // Fokus TalkBack ikut pindah ke kolom: TalkBack membacakan
            // labelnya, "Kolom pencarian".
            b.etSearch.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null)
        }
    }

    // Menutup pencarian: teks dibersihkan (daftar kembali utuh lewat
    // doAfterTextChanged), papan ketik disembunyikan, baris pencarian
    // dilipat, dan fokus TalkBack kembali ke daftar berkas.
    private fun closeSearch() {
        b.etSearch.text?.clear()
        val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
        imm.hideSoftInputFromWindow(b.etSearch.windowToken, 0)
        b.searchContainer.visibility = View.GONE
        b.recycler.post {
            b.recycler.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null)
        }
    }

    // Himpunan nama isi folder saat ini pada pemuatan terakhir; dipakai
    // pemeriksaan segar ringan di onResume.
    private var lastChildNames: Set<String> = emptySet()
    // onResume pertama dilewati pemeriksaan ringan: onCreate baru memuat.
    private var firstResume = true

    override fun onResume() {
        super.onResume()
        updatePasteBar()
        miniPlayer.update()
        // Saklar berkas tersembunyi diganti di Pengaturan saat halaman ini
        // masih hidup di latar: muat ulang folder saat ini agar daftar dan
        // jumlah isi folder langsung mengikuti posisi saklar baru (cache
        // lama dihitung dengan posisi saklar sebelumnya).
        if (::prefs.isInitialized && ::currentDir.isInitialized &&
            (prefs.showHiddenFiles != lastShowHidden || prefs.hiddenPaths != lastHiddenPaths)) {
            lastShowHidden = prefs.showHiddenFiles
            lastHiddenPaths = prefs.hiddenPaths
            cachePath = null
            firstResume = false
            load(currentDir)
            return
        }
        // Pemeriksaan segar RINGAN saat halaman kembali tampil: dulu
        // folder yang isinya berubah dari aplikasi lain (unduhan selesai,
        // berkas disalin masuk) tidak pernah dimuat ulang di sini kecuali
        // saklar tersembunyi berubah. Sekarang nama isi folder dibanding-
        // kan di latar; muat ulang hanya bila benar-benar ada perubahan,
        // jadi tidak ada kedip/lompatan fokus bila tidak ada yang baru.
        if (firstResume) { firstResume = false; return }
        if (!::currentDir.isInitialized) return
        val dir = currentDir
        lifecycleScope.launch {
            val names = withContext(Dispatchers.IO) {
                try { dir.listFiles()?.map { it.name }?.toSet() ?: emptySet() } catch (_: Exception) { emptySet() }
            }
            if (names != lastChildNames) load(dir)
        }
    }

    /**
     * Tombol Segarkan: pindai ulang media di penyimpanan (supaya berkas
     * baru juga masuk ke daftar sistem untuk Beranda/kategori), buang
     * cache folder ini, lalu muat ulang folder saat ini saat itu juga.
     */
    private fun refreshFromButton() {
        b.btnRefresh.isEnabled = false
        lifecycleScope.launch {
            try {
                val before = allFiles.size
                MediaRescanHelper.rescan(this@FileManagerActivity)
                cachePath = null
                cacheItems = emptyList()
                cacheCounts = emptyMap()
                val freshCount = withContext(Dispatchers.IO) { FileUtils.listFiles(currentDir).size }
                load(currentDir)
                val added = freshCount - before
                toast(if (added > 0) "Disegarkan — $added berkas baru ditemukan" else "Disegarkan")
                CompletionSound.play(this@FileManagerActivity)
            } finally {
                b.btnRefresh.isEnabled = true
            }
        }
    }

    /** Daftar audio sesuai urutan sort pengguna saat ini */
    private fun getAudioList(): List<String> =
        currentSortedFiles.filter { it.isFile && it.extension.lowercase() in FileMenuHelper.audioExts }.map { it.absolutePath }

    // ===== SELEKSI =====
    // Tombol "Tandai Semua" bersifat SAKLAR: ketuk pertama memilih semua,
    // ketuk tombol yang sama sekali lagi membatalkan semua (jumlah kembali 0).
    private fun selectAll() {
        adapter.isSelectionMode = true
        val allSelected = currentSortedFiles.isNotEmpty() && adapter.selectedFiles.size == currentSortedFiles.size
        adapter.selectedFiles.clear()
        if (!allSelected) adapter.selectedFiles.addAll(currentSortedFiles)
        adapter.notifyDataSetChanged(); updateSelectionUi()
    }
    private fun enableSelectionMode(f: File) { adapter.isSelectionMode = true; adapter.selectedFiles.add(f); adapter.notifyDataSetChanged(); updateSelectionUi() }
    private fun toggleSelection(f: File) { if (adapter.selectedFiles.contains(f)) adapter.selectedFiles.remove(f) else adapter.selectedFiles.add(f); adapter.isSelectionMode = adapter.selectedFiles.isNotEmpty(); adapter.notifyDataSetChanged(); updateSelectionUi() }
    private fun closeSelectionMode() { adapter.isSelectionMode = false; adapter.selectedFiles.clear(); adapter.notifyDataSetChanged(); updateSelectionUi() }

    private fun updateSelectionUi() {
        // Tampilan mengikuti MODE penandaan (bukan hanya jumlah > 0), supaya
        // setelah "Tandai Semua" diketuk dua kali jumlah (0) tetap terlihat.
        val active = adapter.isSelectionMode; val n = adapter.selectedFiles.size
        b.selectionToolbar.visibility = if (active) View.VISIBLE else View.GONE
        b.btnSelectAllTop.visibility = if (active) View.VISIBLE else View.GONE
        b.btnSelectAllTop.text = "Tandai Semua"
        // Jumlah yang ditandai tepat DI SEBELAH tombol Tandai Semua.
        b.tvSelectCount.visibility = if (active) View.VISIBLE else View.GONE
        b.tvSelectCount.text = "($n)"
        b.tvSelectCount.contentDescription = "$n ditandai"
        b.btnTopNew.visibility = if (!active) View.VISIBLE else View.GONE
        b.btnSort.visibility = if (!active) View.VISIBLE else View.GONE
        b.btnRefresh.visibility = if (!active) View.VISIBLE else View.GONE
        b.btnSearchTop.visibility = if (!active) View.VISIBLE else View.GONE
        if (active) b.searchContainer.visibility = View.GONE
        b.tvStorageInfo.visibility = if (!active) View.VISIBLE else View.GONE
    }

    // ===== MENU KONTEKS (pakai helper bersama, audio tanpa duplikat Buka) =====
    private fun showContextMenu(f: File) {
        FileMenuHelper.showMenu(this, f,
            onPlayAudio = { file -> miniPlayer.playViaService(file.absolutePath, getAudioList()) },
            onRename = { renameDialog(it) },
            onCopy = { FileClipboard.set(listOf(it), cut = false); updatePasteBar(); toast("Disalin: ${it.name}") },
            onMove = { FileClipboard.set(listOf(it), cut = true); updatePasteBar(); toast("Siap pindah: ${it.name}") },
            onDelete = { showDeleteDialog(listOf(it)) },
            onZip = { zipFile(it) },
            onUnzip = { unzipFile(it) },
            onViewZip = { showZipContents(it) },
            onShortcut = { createShortcut(it) },
            onHide = { lastHiddenPaths = prefs.hiddenPaths; cachePath = null; load(currentDir) },
            onCloseSelection = { closeSelectionMode() }
        )
    }

    // ===== TOMBOL KEMBALI: naik satu folder, bukan lompat keluar =====
    // Di dalam subfolder: naik SATU tingkat ke folder induk yang
    // dilewati (dari tumpukan navigasi; cadangan: folder induk di
    // dalam akar halaman). Pencarian/Tandai yang masih terbuka
    // ditutup dengan wajar lebih dulu, daftar dimuat lewat jalan
    // load() yang sudah ada, dan fokus TalkBack kembali ke daftar.
    // Hanya di akar halaman (Memori Telepon / Kartu SD / Unduhan
    // tingkat teratas) Kembali berperilaku seperti semula: selesai,
    // kembali ke Beranda.
    private fun handleBack() {
        val parent = navStack.removeLastOrNull()
            ?: currentDir.parentFile?.takeIf { isWithinRoot(it) }
        if (parent == null) { finish(); return }
        if (b.searchContainer.visibility == View.VISIBLE) closeSearch()
        if (adapter.isSelectionMode) closeSelectionMode()
        load(parent)
        b.recycler.post {
            b.recycler.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null)
        }
    }

    private fun isWithinRoot(dir: File): Boolean {
        val root = rootDir.absolutePath
        val p = dir.absolutePath
        return p == root || p.startsWith(root + File.separator)
    }

    // ===== BUKA FILE (audio → service + mini-player, BUKAN pemutar penuh) =====
    private fun open(f: File) {
        if (f.isDirectory) { navStack.addLast(currentDir); closeSelectionMode(); load(f); return }
        val ext = f.extension.lowercase()
        when {
            ext == "pdf" -> startActivity(Intent(this, PdfReaderActivity::class.java).putExtra("path", f.absolutePath))
            ext in TextEditorActivity.TEXT_EXTS -> startActivity(Intent(this, TextEditorActivity::class.java).putExtra("path", f.absolutePath))
            ext in FileMenuHelper.codeExts -> startActivity(Intent(this, CodeEditorActivity::class.java).putExtra("path", f.absolutePath))
            ext in FileMenuHelper.audioExts -> miniPlayer.playViaService(f.absolutePath, getAudioList())
            else -> openWith(f)
        }
    }

    private fun openWith(f: File) {
        try { val uri = FileProvider.getUriForFile(this, "$packageName.provider", f); var mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(f.extension.lowercase()) ?: "*/*"; if (mime == "*/*" && f.extension.lowercase() == "apk") mime = "application/vnd.android.package-archive"; startActivity(Intent.createChooser(Intent(Intent.ACTION_VIEW).apply { setDataAndType(uri, mime); addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION) }, "Buka dengan")) }
        catch (_: Exception) { toast("Tidak ada aplikasi untuk membuka file ini") }
    }

    // ===== HAPUS =====
    private fun showDeleteDialog(files: List<File>) {
        val cb = CheckBox(this).apply { text = "Pindah ke Sampah?"; isChecked = true; setPadding(50, 20, 50, 20) }
        AlertDialog.Builder(this).setTitle("Hapus ${files.size} item?").setView(cb)
            .setPositiveButton("Hapus") { _, _ -> if (cb.isChecked) deleteToTrash(files) else deletePermanent(files); closeSelectionMode() }
            .setNegativeButton("Batal", null).show()
    }

    private fun deleteToTrash(files: List<File>) {
        lifecycleScope.launch {
            notif.showFile("Menghapus", "Memindah ke Sampah..."); val dao = (application as PlaApp).database.trashDao()
            withContext(Dispatchers.IO) { val trashDir = File(prefs.trashFolder).apply { mkdirs() }; files.forEach { f -> val target = File(trashDir, "${System.currentTimeMillis()}_${f.name}"); FileUtils.move(f, target); dao.add(TrashItem(originalPath = f.absolutePath, trashPath = target.absolutePath, name = f.name, isDir = f.isDirectory)) } }
            load(currentDir); notif.showFile("Selesai", "Dipindah ke Sampah"); CompletionSound.play(this@FileManagerActivity)
        }
    }

    private fun deletePermanent(files: List<File>) {
        lifecycleScope.launch { notif.showFile("Menghapus", "Menghapus permanen..."); withContext(Dispatchers.IO) { files.forEach { if (it.isDirectory) it.deleteRecursively() else it.delete() } }; load(currentDir); notif.showFile("Selesai", "Dihapus permanen"); CompletionSound.play(this@FileManagerActivity) }
    }

    // ===== SALIN / PINDAH =====
    private fun showCopyMoveDialog(files: List<File>, isMove: Boolean) {
        val options = arrayOf("Memori Internal", "Kartu SD", "Folder Saat Ini")
        AlertDialog.Builder(this).setTitle(if (isMove) "Pindah ${files.size} item ke..." else "Salin ${files.size} item ke...")
            .setItems(options) { _, which ->
                val destRoot = when (which) { 0 -> Environment.getExternalStorageDirectory(); 1 -> getSdCard(); else -> currentDir }
                if (destRoot == null) { toast("Kartu SD tidak ditemukan"); return@setItems }
                // Sama seperti pemilih tujuan halaman kategori:
                // sesudah penyimpanan dipilih, telusuri folder di
                // dalamnya dan ketuk "Pilih folder ini" di tingkat
                // mana pun (memilih akar langsung tetap bisa).
                FileActionsHelper.showFolderPicker(this, destRoot) { chosen ->
                    performCopyMove(files, chosen, isMove)
                }
            }.show()
    }

    private fun performCopyMove(files: List<File>, destDir: File, isMove: Boolean) {
        // Lewat mesin tempel bersama: ada kotak proses, penanganan
        // nama sama, dan suara selesai — bukan lagi salin diam-diam.
        FileTransferManager.start(this, files, destDir, isMove) { load(currentDir) }
    }

    // ===== MULTI-SELECT =====
    private fun showMultiSelectMenu(files: List<File>) {
        val options = mutableListOf("Bagikan Semua", "Jadikan ZIP Bersama", "Sembunyikan Semua")
        // PLA TXT ke PDF: tawarkan hanya bila saklarnya aktif di
        // Pengaturan dan ada berkas teks di antara yang ditandai.
        val textFiles = files.filter { it.isFile && it.extension.lowercase() in TextEditorActivity.TEXT_EXTS }
        if (prefs.showTxtPdf && textFiles.isNotEmpty()) options.add("Ubah ke PDF")
        options.add("Batalkan Tanda")
        AlertDialog.Builder(this).setTitle("Opsi Lainnya (${files.size} item)").setItems(options.toTypedArray()) { _, which -> when (options[which]) {
            "Bagikan Semua" -> shareMultiple(files)
            "Jadikan ZIP Bersama" -> zipMultiple(files)
            "Sembunyikan Semua" -> {
                files.forEach { prefs.hidePath(it.absolutePath) }
                toast("${files.size} item disembunyikan. Buka Pengaturan Berkas Tersembunyi untuk menampilkannya lagi.")
                lastHiddenPaths = prefs.hiddenPaths
                cachePath = null
                closeSelectionMode()
                load(currentDir)
            }
            "Ubah ke PDF" -> {
                startActivity(Intent(this, TxtPdfActivity::class.java)
                    .putStringArrayListExtra("paths", ArrayList(textFiles.map { it.absolutePath })))
                closeSelectionMode()
            }
            "Batalkan Tanda" -> closeSelectionMode()
        } }.show()
    }

    private fun shareMultiple(files: List<File>) {
        try { val uris = ArrayList<Uri>(); files.filter { it.isFile }.forEach { uris.add(FileProvider.getUriForFile(this, "$packageName.provider", it)) }; if (uris.isEmpty()) { toast("Tidak ada file"); return }; startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND_MULTIPLE).apply { type = "*/*"; putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris); addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION) }, "Bagikan via")); CompletionSound.play(this) }
        catch (e: Exception) { toast("Gagal: ${e.message}") }
    }

    private fun zipMultiple(files: List<File>) {
        lifecycleScope.launch { notif.showFile("Kompres ZIP", "${files.size} item..."); val out = File(currentDir, "PLA_${System.currentTimeMillis()}.zip"); withContext(Dispatchers.IO) { java.util.zip.ZipOutputStream(out.outputStream().buffered()).use { zos -> files.forEach { f -> fun add(file: File, base: String) { val name = if (base.isEmpty()) file.name else "$base/${file.name}"; if (file.isDirectory) file.listFiles()?.forEach { add(it, name) } else { zos.putNextEntry(java.util.zip.ZipEntry(name)); file.inputStream().copyTo(zos); zos.closeEntry() } }; add(f, "") } } }; load(currentDir); notif.showFile("ZIP selesai", out.name); closeSelectionMode() }
    }

    // ===== UTILITAS =====
    private fun getSdCard(): File? { val dirs = getExternalFilesDirs(null); if (dirs.size > 1 && dirs[1] != null) { var sd = dirs[1]!!.absolutePath; val idx = sd.indexOf("/Android"); if (idx != -1) sd = sd.substring(0, idx); return File(sd) }; return null }

    // ===== JEJAK FOLDER (breadcrumb, gaya File Manager Plus) =====
    // Tulisan jalur lama menumpuk jadi satu teks sempit di sebelah
    // pencarian ("Kartu SD Musik") — tidak enak dibaca maupun
    // disapu TalkBack. Sekarang tiap tingkat adalah tombol terpisah
    // dalam satu baris yang bisa digeser menyamping:
    // Beranda › Memori Telepon/Kartu SD/Unduhan › folder › subfolder.
    // Ketuk satu tingkat = lompat langsung ke tingkat itu, tanpa
    // menekan Kembali berkali-kali; tingkat terakhir ditandai
    // sebagai folder saat ini dan tidak bisa diketuk.
    // Rantai tingkat dibangun dari potongan jalur antara akar
    // halaman (rootDir) dan folder sekarang — cerminan persis
    // tumpukan navigasi (navStack + currentDir) yang dipakai
    // tombol Kembali bertingkat.
    private fun breadcrumbChain(): List<File> {
        val chain = mutableListOf(rootDir)
        val root = rootDir.absolutePath
        val cur = currentDir.absolutePath
        if (cur != root && cur.startsWith(root + File.separator)) {
            var acc = rootDir
            cur.removePrefix(root + File.separator)
                .split(File.separatorChar)
                .filter { it.isNotEmpty() }
                .forEach { seg -> acc = File(acc, seg); chain.add(acc) }
        }
        return chain
    }

    /** Nama tingkat akar sesuai halaman yang dibuka dari Beranda. */
    private fun rootDisplayName(): String {
        val internal = Environment.getExternalStorageDirectory().absolutePath
        val sd = getSdCard()?.absolutePath
        val downloads = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS).absolutePath
        return when (rootDir.absolutePath) {
            internal -> "Memori Telepon"
            sd -> "Kartu SD"
            downloads -> "Unduhan"
            else -> rootDir.name.ifEmpty { rootDir.absolutePath }
        }
    }

    private fun updateBreadcrumb() {
        if (!::rootDir.isInitialized || !::currentDir.isInitialized) return
        val bar = b.breadcrumbBar
        bar.removeAllViews()
        val chain = breadcrumbChain()
        // Tingkat pertama selalu Beranda: ketuk = keluar ke Beranda,
        // sama seperti tombol Kembali di akar halaman.
        addCrumb("Beranda", "Ke Beranda", isCurrent = false) { finish() }
        chain.forEachIndexed { i, dir ->
            addCrumbSeparator()
            val label = if (i == 0) rootDisplayName() else dir.name
            if (i == chain.lastIndex) {
                addCrumb(label, "$label, folder saat ini", isCurrent = true, onClick = null)
            } else {
                addCrumb(label, "Ke $label", isCurrent = false) { jumpToLevel(chain, i) }
            }
        }
        // Geser baris ke ujung kanan agar folder saat ini terlihat.
        b.breadcrumbScroll.post { b.breadcrumbScroll.fullScroll(View.FOCUS_RIGHT) }
    }

    private fun addCrumb(label: String, description: String, isCurrent: Boolean, onClick: (() -> Unit)?) {
        val density = resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()
        val tv = TextView(this).apply {
            text = label
            contentDescription = description
            textSize = 13f
            setPadding(dp(8), dp(6), dp(8), dp(6))
            isFocusable = true
            val colorValue = android.util.TypedValue()
            if (theme.resolveAttribute(android.R.attr.textColorPrimary, colorValue, true)) {
                setTextColor(colorValue.data)
            }
            if (isCurrent) {
                setTypeface(typeface, android.graphics.Typeface.BOLD)
            } else if (onClick != null) {
                val bgValue = android.util.TypedValue()
                if (theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, bgValue, true)) {
                    setBackgroundResource(bgValue.resourceId)
                }
                setOnClickListener { onClick() }
            }
        }
        b.breadcrumbBar.addView(tv)
    }

    private fun addCrumbSeparator() {
        val tv = TextView(this).apply {
            text = "›"
            textSize = 13f
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        b.breadcrumbBar.addView(tv)
    }

    /**
     * Lompat langsung ke satu tingkat jejak: tumpukan navigasi
     * dipotong ke kedalaman tingkat itu (hanya leluhur folder tujuan
     * yang tersisa), lalu foldernya dimuat lewat load() yang sama
     * seperti tombol Kembali bertingkat — termasuk menutup
     * pencarian/penandaan yang masih terbuka dan mengembalikan
     * fokus TalkBack ke daftar berkas.
     */
    private fun jumpToLevel(chain: List<File>, index: Int) {
        val target = chain[index]
        if (target.absolutePath == currentDir.absolutePath) return
        if (b.searchContainer.visibility == View.VISIBLE) closeSearch()
        if (adapter.isSelectionMode) closeSelectionMode()
        navStack.clear()
        chain.subList(0, index).forEach { navStack.addLast(it) }
        load(target)
        b.recycler.post {
            b.recycler.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null)
        }
    }

    private fun showZipContents(f: File) { lifecycleScope.launch { val entries = withContext(Dispatchers.IO) { try { val list = mutableListOf<String>(); java.util.zip.ZipInputStream(f.inputStream().buffered()).use { zis -> var e = zis.nextEntry; while (e != null && list.size < 100) { list.add(e.name); e = zis.nextEntry } }; list } catch (_: Exception) { listOf("Gagal membaca ZIP") } }; AlertDialog.Builder(this@FileManagerActivity).setTitle("Isi ${f.name} (${entries.size})").setItems(entries.toTypedArray(), null).setPositiveButton("Tutup", null).show() } }

    private fun createShortcut(folder: File) { try { val intent = Intent(this, FileManagerActivity::class.java).apply { action = Intent.ACTION_MAIN; putExtra("initial_path", folder.absolutePath) }; val shortcut = ShortcutInfoCompat.Builder(this, "shortcut_${folder.name}_${System.currentTimeMillis()}").setShortLabel(folder.name).setLongLabel("Buka folder ${folder.name}").setIcon(IconCompat.createWithResource(this, android.R.drawable.ic_menu_myplaces)).setIntent(intent).build(); ShortcutManagerCompat.requestPinShortcut(this, shortcut, null); toast("Pintasan '${folder.name}' ditambahkan") } catch (e: Exception) { toast("Gagal: ${e.message}") } }

    // ===== SORT / LOAD / CREATE / RENAME / ZIP / PASTE =====
    // Label urutan KANONIS, sama persis dengan halaman kategori (MediaManagerActivity):
    // 0 = Nama A-Z, 1 = Nama Z-A, 2 = Tanggal Terbaru, 3 = Tanggal Terlama,
    // 4 = Ukuran Terbesar, 5 = Ukuran Terkecil. Sebelumnya urutan label di sini
    // berbeda (Terlama/Terbaru dan Terkecil/Terbesar tertukar) padahal memakai
    // preferensi sortMode yang sama, sehingga satu angka preferensi artinya
    // berbeda antara folder file dan musik — pilihan pengguna tidak konsisten.
    private fun showSortDialog() { val options = arrayOf("Nama (A-Z)", "Nama (Z-A)", "Tanggal (Terbaru)", "Tanggal (Terlama)", "Ukuran (Terbesar)", "Ukuran (Terkecil)"); AlertDialog.Builder(this).setTitle("Sortir Berdasarkan").setSingleChoiceItems(options, prefs.sortMode) { dialog, which -> prefs.sortMode = which; refreshList(); dialog.dismiss() }.setNegativeButton("Batal", null).show() }

    private fun refreshList() {
        adapter.showHiddenFiles = prefs.showHiddenFiles
        val q = b.etSearch.text?.toString()?.lowercase() ?: ""
        // Saklar berkas tersembunyi: nonaktif = entri disembunyikan bila
        // namanya ATAU salah satu folder induknya diawali titik — aturan
        // MediaBrowser.isHiddenPath yang sama persis dengan Beranda dan
        // halaman kategori (dulu di sini hanya nama entri yang diperiksa,
        // jadi isi folder bertitik tetap tampil lewat penjelajah ini).
        // Saringan tombol Sembunyikan berlaku SELALU (apa pun posisi
        // saklar titik): butir yang disembunyikan pengguna sendiri —
        // atau berada di dalam folder yang ia sembunyikan — tidak
        // tampil di daftar penjelajah.
        val userHidden = prefs.hiddenPaths
        val visibleFiles = allFiles.filter { f ->
            (prefs.showHiddenFiles || !MediaBrowser.isHiddenPath(f.absolutePath)) &&
                !MediaBrowser.isPathHiddenByUser(f.absolutePath, userHidden)
        }
        val filtered = if (q.isEmpty()) visibleFiles else visibleFiles.filter { it.name.lowercase().contains(q) }
        // Logika mengikuti arti kanonis di atas persis (folder tetap di depan).
        // Cara lama salah arah untuk beberapa mode: mode 1 (Nama Z-A) jatuh ke
        // nama A-Z, mode 2/3 arah tanggalnya tertukar dengan labelnya, dan
        // mode 4/5 sama-sama mengurutkan ukuran menurun.
        val foldersFirst = compareBy<File> { !it.isDirectory }
        val sorted = when (prefs.sortMode) {
            1 -> filtered.sortedWith(foldersFirst.thenByDescending { it.name.lowercase() })
            2 -> filtered.sortedWith(foldersFirst.thenByDescending { it.lastModified() })
            3 -> filtered.sortedWith(foldersFirst.thenBy { it.lastModified() })
            4 -> filtered.sortedWith(foldersFirst.thenByDescending { it.length() })
            5 -> filtered.sortedWith(foldersFirst.thenBy { it.length() })
            else -> filtered.sortedWith(foldersFirst.thenBy { it.name.lowercase() })
        }
        currentSortedFiles = sorted; adapter.submit(sorted)
    }

    private fun ensurePermission() {
        // Izin sekarang diminta di Beranda saat aplikasi PERTAMA dibuka
        // (MainActivity.requestStorageAccessOnFirstLaunch). Mengetuk
        // Memori Telepon/Kartu SD TIDAK lagi memicu permintaan izin —
        // halaman langsung dibuka; bila izin ternyata belum ada/dicabut,
        // pengguna cukup diberi tahu sekali, tanpa dilempar ke layar izin.
        val granted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) Environment.isExternalStorageManager()
        else ContextCompat.checkSelfPermission(this, Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
        if (!granted) toast("Izin penyimpanan belum diberikan. Aktifkan lewat Pengaturan sistem > Aplikasi > PLA Manajer > Izin, atau buka ulang aplikasi dan pilih Izinkan.")
        load(currentDir)
    }

    // Cache hasil terakhir per folder (di memori): membuka folder yang
    // sama menampilkan hasil terakhir SEKETIKA, lalu daftar disegarkan
    // di latar — tidak ada lagi kesan "memproses" saat membuka.
    companion object {
        private var cachePath: String? = null
        private var cacheItems: List<File> = emptyList()
        private var cacheCounts: Map<String, Int> = emptyMap()
    }

    // Nomor urut pemuatan; tahap hitungan yang selesai belakangan
    // untuk folder yang sudah ditinggalkan pengguna tidak boleh
    // menimpa tampilan folder yang sedang dibuka.
    private var loadSeq = 0

    private fun load(dir: File) {
        if (!dir.exists()) dir.mkdirs(); currentDir = dir; prefs.lastPath = dir.absolutePath; updateBreadcrumb()
        try { val stat = StatFs(dir.absolutePath); val used = (stat.blockSizeLong * stat.blockCountLong) - (stat.blockSizeLong * stat.availableBlocksLong); val total = stat.blockSizeLong * stat.blockCountLong; b.tvStorageInfo.text = "${(used.toDouble() / total * 100).toInt()}%" } catch (_: Exception) {}
        // Tampilkan cache folder ini seketika bila ada.
        if (cachePath == dir.absolutePath && cacheItems.isNotEmpty()) {
            allFiles = cacheItems
            lastChildNames = cacheItems.map { it.name }.toSet()
            adapter.fileCounts = cacheCounts
            refreshList()
        }
        val seq = ++loadSeq
        lifecycleScope.launch {
            // TAHAP 1 — DAFTAR DULU: nama isi folder saja, ditampilkan
            // begitu siap. Cara lama menggabungkan daftar + hitungan
            // isi SEMUA subfolder dalam satu pekerjaan latar dan daftar
            // baru tampil SESUDAH semuanya selesai; di akar Memori
            // Telepon / Kartu SD (puluhan subfolder, kartu SD lambat)
            // itulah jeda "memuat" beberapa detik yang dirasakan Lutfi
            // saat memanjat folder dalam perjalanan keluar penjelajah
            // (keluhan 2026-12-10). Hitungan isi folder kini tahap 2.
            val files = withContext(Dispatchers.IO) { FileUtils.listFiles(dir) }
            if (seq != loadSeq || currentDir != dir) return@launch
            allFiles = files
            lastChildNames = files.map { it.name }.toSet()
            refreshList()
            // TAHAP 2 — HITUNGAN ISI TIAP SUBFOLDER di latar; angka
            // terakhir (dari cache/pemuatan sebelumnya) tetap tampil
            // selama tahap ini berjalan, lalu diganti begitu siap.
            // Hasil akhir yang tampil sama persis seperti cara lama.
            val counts = withContext(Dispatchers.IO) {
                val showHidden = prefs.showHiddenFiles
                val userHidden = prefs.hiddenPaths
                val map = HashMap<String, Int>()
                for (f in files) if (f.isDirectory) {
                    // Isi yang disembunyikan lewat tombol tidak ikut
                    // terhitung dalam angka isi folder.
                    map[f.absolutePath] = f.listFiles()?.count {
                        (showHidden || !MediaBrowser.isHiddenPath(it.absolutePath)) &&
                            !MediaBrowser.isPathHiddenByUser(it.absolutePath, userHidden)
                    } ?: 0
                }
                map
            }
            if (seq != loadSeq || currentDir != dir) return@launch
            adapter.fileCounts = counts
            cachePath = dir.absolutePath; cacheItems = files; cacheCounts = counts
            refreshList()
        }
    }

    private fun showCreateDialog() { val input = EditText(this).apply { hint = "Nama folder / file.kt"; setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 14f) }; AlertDialog.Builder(this).setTitle("Buat Baru").setView(input).setPositiveButton("Buat") { _, _ -> val path = input.text.toString().trim(); if (path.isNotEmpty()) { lifecycleScope.launch { withContext(Dispatchers.IO) { FileUtils.createSmartPath(currentDir, path) }; load(currentDir); toast("Dibuat: $path"); CompletionSound.play(this@FileManagerActivity) } } }.setNegativeButton("Batal", null).show() }
    private fun renameDialog(f: File) { val input = EditText(this).apply { setText(f.name) }; AlertDialog.Builder(this).setTitle("Ganti Nama").setView(input).setPositiveButton("OK") { _, _ -> val target = File(f.parentFile, input.text.toString()); if (f.renameTo(target)) { try { android.media.MediaScannerConnection.scanFile(this, arrayOf(f.absolutePath, target.absolutePath), null, null) } catch (_: Exception) {}; CompletionSound.play(this); load(currentDir) } else toast("Gagal rename") }.setNegativeButton("Batal", null).show() }
    private fun zipFile(f: File) { lifecycleScope.launch { notif.showFile("Kompres ZIP", f.name); val out = File(f.parentFile, f.name + ".zip"); withContext(Dispatchers.IO) { FileUtils.zip(f, out) }; load(currentDir); notif.showFile("Kompres selesai", "Berhasil") } }
    private fun unzipFile(f: File) { lifecycleScope.launch { notif.showFile("Ekstrak", f.name); val out = File(f.parentFile, f.nameWithoutExtension); withContext(Dispatchers.IO) { FileUtils.unzip(f, out) }; load(currentDir); notif.showFile("Ekstrak selesai", "Berhasil") } }
    /** Bilah Tempel + Batalkan mengikuti keadaan papan salinan aplikasi. */
    private fun updatePasteBar() {
        if (!::b.isInitialized) return
        if (FileClipboard.isEmpty) {
            b.pasteBar.visibility = View.GONE
        } else {
            b.pasteBar.visibility = View.VISIBLE
            val label = "Tempel (${FileClipboard.count} berkas)"
            b.btnPaste.text = label
            b.btnPaste.contentDescription = "$label di folder ini"
        }
    }

    private fun pasteHere() {
        if (FileClipboard.isEmpty) return
        val items = FileClipboard.items
        val cut = FileClipboard.isCut
        if (items.none { it.exists() }) {
            FileClipboard.clear(); updatePasteBar()
            toast("Berkas yang disalin sudah tidak ada")
            return
        }
        FileTransferManager.start(this, items, currentDir, cut) { result ->
            // PINDAH yang selesai penuh mengosongkan papan salinan;
            // SALIN membiarkannya supaya bisa ditempel di tempat lain.
            if (cut && !result.stopped && result.failedCount == 0) FileClipboard.clear()
            updatePasteBar()
            load(currentDir)
        }
    }

    override fun onDestroy() {
        FileClipboard.removeListener(clipboardListener)
        super.onDestroy()
    }
    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()
}