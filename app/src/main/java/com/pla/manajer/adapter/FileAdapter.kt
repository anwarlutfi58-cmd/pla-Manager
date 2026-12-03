package com.pla.manajer.adapter

import android.graphics.Color
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.pla.manajer.R
import com.pla.manajer.databinding.ItemFileBinding
import com.pla.manajer.util.FileUtils
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class FileAdapter(
    private val onOpen: (File) -> Unit,
    private val onLong: (File) -> Unit,
    private val onSelectToggle: (File) -> Unit,
    private val onMoreOptions: (File) -> Unit = {}
) : RecyclerView.Adapter<FileAdapter.VH>() {
    private var items: List<File> = emptyList()
    private var showDateTime = false
    var displayNames: Map<String, String> = emptyMap()

    var isSelectionMode = false
    var isRootMode = false
    var hideCheckboxAndMore = false
    var showHiddenFiles = false
    val selectedFiles = mutableSetOf<File>()
    var fileCounts: Map<String, Int> = emptyMap()

    fun submit(list: List<File>) { items = list; notifyDataSetChanged() }
    fun setDateTimeMode(showTime: Boolean) { showDateTime = showTime }

    inner class VH(val b: ItemFileBinding) : RecyclerView.ViewHolder(b.root)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH =
        VH(ItemFileBinding.inflate(LayoutInflater.from(parent.context), parent, false))

    override fun onBindViewHolder(h: VH, position: Int) {
        val f = items[position]
        // Nama SELALU nama asli berkas/folder. Jumlah folder TIDAK lagi
        // ditempel ke nama lalu diulang sebagai "N item" di baris bawah
        // (tampilan lama dobel); sekarang pola File Manager+: nama di kiri,
        // "(jumlah)" di kanan baris yang sama, tanpa baris pengulangan.
        h.b.tvName.text = f.name

        val pattern = if (showDateTime) "dd MMM yyyy HH:mm" else "dd MMM yyyy"
        val dateStr = SimpleDateFormat(pattern, Locale.getDefault()).format(Date(f.lastModified()))

        if (f.isDirectory) {
            // Jumlah isi folder dibaca dari fileCounts yang dihitung di
            // LATAR oleh activity. Dulu baris ini memanggil f.listFiles()
            // di benang utama untuk SETIAP baris folder — I/O disk di
            // benang UI itulah yang membuat membuka Memori Telepon/Kartu
            // SD terasa "memproses/loading" dan tersendat saat digulir.
            val count = fileCounts[f.absolutePath]
            h.b.tvCount.text = count?.let { "($it)" } ?: ""
            h.b.tvCount.visibility = if (count != null) View.VISIBLE else View.GONE
            h.b.tvMeta.visibility = View.GONE
            h.b.ivIcon.setImageResource(R.drawable.ic_folder)
            h.b.ivIcon.contentDescription = "Folder"
            h.b.root.contentDescription = buildString {
                append("Folder "); append(f.name)
                if (count != null) append(", $count item")
                if (selectedFiles.contains(f)) append(", ditandai")
            }
        } else {
            h.b.tvCount.visibility = View.GONE
            h.b.tvMeta.visibility = View.VISIBLE
            val format = f.extension.uppercase(Locale.getDefault())
            h.b.tvMeta.text = if (format.isNotEmpty()) "${FileUtils.humanSize(f.length())} • $format • $dateStr" else "${FileUtils.humanSize(f.length())} • $dateStr"
            h.b.ivIcon.setImageResource(R.drawable.ic_file)
            h.b.ivIcon.contentDescription = "File ${f.extension}"
            h.b.root.contentDescription = buildString {
                append("File "); append(f.name)
                append(", ${FileUtils.humanSize(f.length())}")
                if (format.isNotEmpty()) append(", format $format")
                append(", $dateStr")
                if (selectedFiles.contains(f)) append(", ditandai")
            }
        }

        // ATURAN: kategori media = tanpa centang & titik tiga. File manager = centang WAJIB.
        if (isRootMode || hideCheckboxAndMore) {
            h.b.cbSelect.visibility = View.GONE
            h.b.btnMore.visibility = View.GONE
        } else {
            h.b.cbSelect.visibility = View.VISIBLE
            h.b.btnMore.visibility = View.VISIBLE
            h.b.cbSelect.contentDescription = "Tandai ${f.name}"
        }

        val isSelected = selectedFiles.contains(f)
        h.b.cbSelect.isChecked = isSelected

        if (isSelected) h.b.root.setBackgroundColor(Color.parseColor("#8090C0C0"))
        else h.b.root.setBackgroundColor(Color.TRANSPARENT)

        h.b.cbSelect.setOnClickListener { onSelectToggle(f) }
        h.b.btnMore.setOnClickListener { onMoreOptions(f) }
        h.b.root.setOnClickListener { if (isSelectionMode) onSelectToggle(f) else onOpen(f) }
        // Tekan tahan = mulai menandai (sama seperti centang), berlaku juga di mode kategori utk file
        h.b.root.setOnLongClickListener {
            if (isRootMode && f.isDirectory) return@setOnLongClickListener false
            onLong(f); true
        }
    }

    override fun getItemCount() = items.size
}