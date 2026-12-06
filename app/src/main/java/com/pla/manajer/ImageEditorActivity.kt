package com.pla.manajer

import android.app.AlertDialog
import android.content.ContentValues
import android.graphics.*
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.view.MotionEvent
import android.view.View
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.tabs.TabLayout
import com.pla.manajer.databinding.ActivityImageEditorBinding
import com.pla.manajer.util.*
import java.io.File
import java.io.FileOutputStream

class ImageEditorActivity : AppCompatActivity() {
    private lateinit var b: ActivityImageEditorBinding
    private lateinit var originalBitmap: Bitmap
    private lateinit var mutableBitmap: Bitmap
    private lateinit var canvas: Canvas
    private lateinit var notif: NotificationHelper

    private var currentMode = 0 // 0 = Normal, 1 = Eraser, 2 = Brush, 3 = Shape
    private var lastX = 0f
    private var lastY = 0f
    private var startX = 0f
    private var startY = 0f
    private var currentColor = Color.RED
    private var shapeType = 0

    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        b = ActivityImageEditorBinding.inflate(layoutInflater)
        setContentView(b.root)
        notif = NotificationHelper(this)

        val path = intent.getStringExtra("file_path") ?: run { finish(); return }
        val file = File(path)

        try {
            originalBitmap = BitmapFactory.decodeFile(file.absolutePath)
            mutableBitmap = originalBitmap.copy(Bitmap.Config.ARGB_8888, true)
            canvas = Canvas(mutableBitmap)
            b.ivImage.setImageBitmap(mutableBitmap)
        } catch (e: Exception) {
            Toast.makeText(this, "Gagal memuat gambar", Toast.LENGTH_SHORT).show()
            finish()
            return
        }

        b.tabLayoutImage.addOnTabSelectedListener(object : TabLayout.OnTabSelectedListener {
            override fun onTabSelected(tab: TabLayout.Tab?) {
                b.layoutTabUkuran.visibility = View.GONE
                b.layoutTabPutar.visibility = View.GONE
                b.layoutTabWarna.visibility = View.GONE
                b.layoutTabLainnya.visibility = View.GONE
                b.layoutTabFilter.visibility = View.GONE
                b.layoutTabEfek.visibility = View.GONE
                when(tab?.position) {
                    0 -> b.layoutTabUkuran.visibility = View.VISIBLE
                    1 -> b.layoutTabPutar.visibility = View.VISIBLE
                    2 -> b.layoutTabWarna.visibility = View.VISIBLE
                    3 -> b.layoutTabLainnya.visibility = View.VISIBLE
                    4 -> b.layoutTabFilter.visibility = View.VISIBLE
                    5 -> b.layoutTabEfek.visibility = View.VISIBLE
                }
            }
            override fun onTabUnselected(tab: TabLayout.Tab?) {}
            override fun onTabReselected(tab: TabLayout.Tab?) {}
        })

        val sizes = arrayOf("14", "100", "500", "720", "1080", "1400", "2000", "4000", "6000")
        val sizeAdapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, sizes)
        b.spinnerWidth.adapter = sizeAdapter
        b.spinnerHeight.adapter = sizeAdapter
        b.spinnerWidth.setSelection(5)
        b.spinnerHeight.setSelection(5)

        val presets = arrayOf("Bebas", "1:1 (Persegi)", "3:4 (Pas Foto)", "4:6 (Pas Foto)", "16:9 (Video)")
        b.spinnerPreset.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, presets)

        val formats = arrayOf("JPG", "PNG", "WEBP")
        b.spinnerFormat.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, formats)

        // Spinner Filter & Efek menggunakan ImageProHelper
        b.spinnerFilters.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, ImageProHelper.filters)
        b.spinnerEfek.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, arrayOf(
            "Normal", "Sketch", "Cartoon", "Oil Painting", "Pixelate", "Vignette", "Film Grain"
        ))

        b.btnRotateLeft.setOnClickListener { rotateImage(-90f) }
        b.btnRotateRight.setOnClickListener { rotateImage(90f) }
        b.btnFlip.setOnClickListener { flipImage() }
        b.btnAddText.setOnClickListener { showTextColorDialog() }

        b.btnMagicEraser.setOnClickListener {
            currentMode = if (currentMode == 1) 0 else 1
            b.btnMagicEraser.text = if (currentMode == 1) "MODE HAPUS AKTIF" else "Gosok Hapus Watermark"
            Toast.makeText(this, if(currentMode == 1) "Mode Hapus Aktif" else "Mode Normal", Toast.LENGTH_SHORT).show()
        }

        b.ivImage.setOnTouchListener { _, event ->
            if (currentMode == 0) return@setOnTouchListener false
            
            val scaleX = mutableBitmap.width.toFloat() / b.ivImage.width
            val scaleY = mutableBitmap.height.toFloat() / b.ivImage.height
            val bmpX = event.x * scaleX
            val bmpY = event.y * scaleY

            when (event.action) {
                MotionEvent.ACTION_DOWN -> { 
                    lastX = bmpX; lastY = bmpY
                    startX = bmpX; startY = bmpY
                }
                MotionEvent.ACTION_MOVE -> {
                    if (currentMode == 1) { // Eraser
                        val eraserPaint = Paint().apply {
                            color = Color.TRANSPARENT
                            strokeWidth = 80f
                            style = Paint.Style.STROKE
                            maskFilter = BlurMaskFilter(40f, BlurMaskFilter.Blur.NORMAL)
                        }
                        canvas.drawLine(lastX, lastY, bmpX, bmpY, eraserPaint)
                        lastX = bmpX; lastY = bmpY
                    } else if (currentMode == 2) { // Kuas
                        ImageDrawHelper.drawBrush(canvas, lastX, lastY, bmpX, bmpY, currentColor, 15f)
                        lastX = bmpX; lastY = bmpY
                    } else if (currentMode == 3) { // Bentuk
                        canvas.drawBitmap(mutableBitmap, 0f, 0f, null)
                        ImageDrawHelper.drawShape(canvas, shapeType, startX, startY, bmpX, bmpY, currentColor, false)
                    }
                    b.ivImage.invalidate()
                }
                MotionEvent.ACTION_UP -> {
                    if (currentMode == 3) {
                        canvas.drawBitmap(mutableBitmap, 0f, 0f, null)
                        ImageDrawHelper.drawShape(canvas, shapeType, startX, startY, bmpX, bmpY, currentColor, false)
                        b.ivImage.invalidate()
                    }
                }
            }
            true
        }

        b.btnApplyEffects.setOnClickListener { applyColorAndSizeEffects() }
        b.btnSaveImage.setOnClickListener { saveImageToGallery() }
        b.btnImageExtras.setOnClickListener { showImageExtras() }
    }

    private fun showTextColorDialog() {
        val input = EditText(this).apply { hint = "Ketik teks di sini..." }
        val colors = ImageFilterHelper.get20Colors()
        val colorNames = colors.map { it.first }.toTypedArray()

        AlertDialog.Builder(this)
            .setTitle("Tulis Teks & Pilih Warna")
            .setView(input)
            .setPositiveButton("Lanjut Pilih Warna") { _, _ ->
                val text = input.text.toString()
                if (text.isNotEmpty()) {
                    AlertDialog.Builder(this)
                        .setTitle("Pilih Warna Teks")
                        .setItems(colorNames) { _, which ->
                            val selectedColor = colors[which].second
                            val textPaint = Paint().apply {
                                color = selectedColor
                                textSize = mutableBitmap.width / 15f
                                isAntiAlias = true
                                setShadowLayer(5f, 5f, 5f, Color.BLACK)
                            }
                            canvas.drawText(text, 50f, mutableBitmap.height / 2f, textPaint)
                            b.ivImage.setImageBitmap(mutableBitmap)
                        }.show()
                }
            }
            .setNegativeButton("Batal", null).show()
    }

    private fun rotateImage(degrees: Float) {
        val matrix = Matrix()
        matrix.postRotate(degrees)
        mutableBitmap = Bitmap.createBitmap(mutableBitmap, 0, 0, mutableBitmap.width, mutableBitmap.height, matrix, true)
        canvas = Canvas(mutableBitmap)
        b.ivImage.setImageBitmap(mutableBitmap)
    }

    private fun flipImage() {
        val matrix = Matrix()
        matrix.postScale(-1f, 1f, mutableBitmap.width / 2f, mutableBitmap.height / 2f)
        mutableBitmap = Bitmap.createBitmap(mutableBitmap, 0, 0, mutableBitmap.width, mutableBitmap.height, matrix, true)
        canvas = Canvas(mutableBitmap)
        b.ivImage.setImageBitmap(mutableBitmap)
    }

    private fun applyColorAndSizeEffects() {
        notif.showEdit("Menerapkan Efek", "Memproses gambar...")
        // Baca masukan UI di benang utama; olah bitmap di benang LATAR.
        // Sebelumnya seluruh pengolahan bitmap besar berjalan di benang
        // utama TANPA catch (hanya try/finally): pengecualian apa pun —
        // termasuk OutOfMemoryError pada foto besar — menutup aplikasi.
        val brightness = b.seekBrightness.progress / 100f
        val contrast = b.seekContrast.progress / 100f
        val saturation = b.seekSaturation.progress / 100f
        val filterName = b.spinnerFilters.selectedItem?.toString() ?: "Normal"
        val efekName = b.spinnerEfek.selectedItem?.toString() ?: "Normal"
        val w = b.spinnerWidth.selectedItem?.toString()?.toIntOrNull() ?: 1400
        val h = b.spinnerHeight.selectedItem?.toString()?.toIntOrNull() ?: 1400
        val presetPos = b.spinnerPreset.selectedItemPosition
        val source = mutableBitmap

        Thread {
            try {
                val colorMatrix = ColorMatrix()
                colorMatrix.setSaturation(saturation)

                val scale = brightness * contrast
                val translate = (-0.5f * scale + 0.5f) * 255f
                val brightnessMatrix = ColorMatrix(floatArrayOf(
                    scale, 0f, 0f, 0f, translate,
                    0f, scale, 0f, 0f, translate,
                    0f, 0f, scale, 0f, translate,
                    0f, 0f, 0f, 1f, 0f
                ))
                colorMatrix.postConcat(brightnessMatrix)

                var result = Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888)
                val filterCanvas = Canvas(result)
                val paint = Paint()
                paint.colorFilter = ColorMatrixColorFilter(colorMatrix)
                filterCanvas.drawBitmap(source, 0f, 0f, paint)

                // Terapkan Filter Warna dari Spinner
                if (filterName != "Normal") {
                    result = ImageProHelper.applyFilter(result, filterName)
                }

                // Terapkan Efek Foto dari Spinner
                if (efekName != "Normal") {
                    result = ImageProHelper.applyFilter(result, efekName)
                }

                var finalW = w
                var finalH = h
                when (presetPos) {
                    1 -> finalH = finalW
                    2 -> finalH = (finalW * 4) / 3
                    3 -> finalH = (finalW * 6) / 4
                    4 -> finalH = (finalW * 9) / 16
                }

                result = Bitmap.createScaledBitmap(result, finalW, finalH, true)
                val done = result
                runOnUiThread {
                    mutableBitmap = done
                    canvas = Canvas(mutableBitmap)
                    b.ivImage.setImageBitmap(mutableBitmap)
                    notif.hideEdit()
                    Toast.makeText(this, "Filter dan Efek Diterapkan!", Toast.LENGTH_SHORT).show()
                }
            } catch (t: Throwable) {
                runOnUiThread {
                    notif.hideEdit()
                    Toast.makeText(this, com.pla.manajer.util.ExportErrorHelper.fromThrowable(t, "Menerapkan efek gambar").userMessage, Toast.LENGTH_LONG).show()
                }
            }
        }.start()
    }

    private fun saveImageToGallery() {
        notif.showEdit("Menyimpan Gambar", "Menulis ke PlaProjects/Edit_Gambar...")
        // Masukan UI dibaca di benang utama; penulisan berkas di benang
        // LATAR. Penjaga menangkap Throwable (bukan hanya Exception) agar
        // OutOfMemoryError saat mengompres bitmap besar pun berakhir
        // sebagai pesan gagal, bukan aplikasi tertutup.
        val format = b.spinnerFormat.selectedItem?.toString() ?: "JPG"
        val quality = if (b.cbCompress.isChecked) 50 else 100
        val bmp = mutableBitmap

        Thread {
            try {
                val fileName = "EDIT_${System.currentTimeMillis()}.${format.lowercase()}"

                val dir = File(Environment.getExternalStorageDirectory(), "PlaProjects/Edit_Gambar")
                if (!dir.exists()) dir.mkdirs()
                val file = File(dir, fileName)

                val compressFormat = when(format) {
                    "JPG" -> Bitmap.CompressFormat.JPEG
                    "PNG" -> Bitmap.CompressFormat.PNG
                    else -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) Bitmap.CompressFormat.WEBP_LOSSLESS else Bitmap.CompressFormat.WEBP
                }

                FileOutputStream(file).use { outputStream ->
                    bmp.compress(compressFormat, quality, outputStream)
                    outputStream.flush()
                }

                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
                    put(MediaStore.Images.Media.MIME_TYPE, "image/${format.lowercase()}")
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        put(MediaStore.Images.Media.RELATIVE_PATH, "PlaProjects/Edit_Gambar")
                    } else {
                        put(MediaStore.Images.Media.DATA, file.absolutePath)
                    }
                }
                contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)

                runOnUiThread {
                    notif.hideEdit()
                    Toast.makeText(this, "Gambar disimpan di PlaProjects/Edit_Gambar", Toast.LENGTH_LONG).show()
                    finish()
                }
            } catch (t: Throwable) {
                runOnUiThread {
                    notif.hideEdit()
                    com.pla.manajer.util.ExportErrorHelper.show(this, "Simpan Gambar Gagal", com.pla.manajer.util.ExportErrorHelper.fromThrowable(t, "Menyimpan gambar"))
                }
            }
        }.start()
    }

    // ===== ALAT FOTO TAMBAHAN (saran Lutfi): Kolase, Massal, Perjelas Dokumen =====
    private var massalMode = 0 // 0=kompres+ukuran, 1=format JPG, 2=format PNG, 3=format WebP
    private val kolasePicker = registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.size >= 2) makeCollage(uris.take(4)) else Toast.makeText(this, "Pilih minimal 2 foto untuk kolase.", Toast.LENGTH_LONG).show()
    }
    private val massalPicker = registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) processMassal(uris) else Toast.makeText(this, "Tidak ada foto dipilih.", Toast.LENGTH_SHORT).show()
    }

    private fun showImageExtras() {
        val options = arrayOf("Kolase Foto (2-4 foto jadi satu)", "Kompres & Ubah Ukuran Massal", "Ubah Format Massal (JPG/PNG/WebP)", "Perjelas Dokumen (foto ini)")
        AlertDialog.Builder(this).setTitle("Alat Foto Tambahan").setItems(options) { _, which ->
            when (which) {
                0 -> kolasePicker.launch(arrayOf("image/*"))
                1 -> { massalMode = 0; massalPicker.launch(arrayOf("image/*")) }
                2 -> {
                    val fmts = arrayOf("JPG", "PNG", "WebP")
                    AlertDialog.Builder(this).setTitle("Ubah Format Massal ke").setItems(fmts) { _, fi ->
                        massalMode = fi + 1; massalPicker.launch(arrayOf("image/*"))
                    }.show()
                }
                3 -> enhanceDocument()
            }
        }.show()
    }

    private fun makeCollage(uris: List<android.net.Uri>) {
        try {
            val bitmaps = uris.mapNotNull { uri -> contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) } }
            if (bitmaps.size < 2) { Toast.makeText(this, "Foto tidak terbaca.", Toast.LENGTH_SHORT).show(); return }
            val cell = 512
            val cols = 2
            val rows = (bitmaps.size + cols - 1) / cols
            val result = Bitmap.createBitmap(cols * cell, rows * cell, Bitmap.Config.ARGB_8888)
            val c = Canvas(result)
            c.drawColor(Color.WHITE)
            bitmaps.forEachIndexed { i, bmp ->
                val x = (i % cols) * cell; val y = (i / cols) * cell
                val scaled = Bitmap.createScaledBitmap(bmp, cell, cell, true)
                c.drawBitmap(scaled, x.toFloat(), y.toFloat(), null)
            }
            originalBitmap = result
            mutableBitmap = result.copy(Bitmap.Config.ARGB_8888, true)
            canvas = Canvas(mutableBitmap)
            b.ivImage.setImageBitmap(mutableBitmap)
            Toast.makeText(this, "Kolase ${bitmaps.size} foto dibuat. Tinggal Simpan Gambar.", Toast.LENGTH_LONG).show()
        } catch (t: Throwable) { Toast.makeText(this, com.pla.manajer.util.ExportErrorHelper.fromThrowable(t, "Membuat kolase").userMessage, Toast.LENGTH_LONG).show() }
    }

    private fun processMassal(uris: List<android.net.Uri>) {
        Toast.makeText(this, "Memproses ${uris.size} foto secara massal...", Toast.LENGTH_LONG).show()
        notif.showEdit("Proses Massal", "Memproses ${uris.size} foto...")
        Thread {
            var ok = 0
            val dir = File(Environment.getExternalStorageDirectory(), "PlaProjects/Massal").apply { mkdirs() }
            val fmt = when (massalMode) { 2 -> Bitmap.CompressFormat.PNG; 3 -> Bitmap.CompressFormat.WEBP; else -> Bitmap.CompressFormat.JPEG }
            val ext = when (massalMode) { 2 -> "png"; 3 -> "webp"; else -> "jpg" }
            for (uri in uris) {
                try {
                    val bmp = contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) } ?: continue
                    val out = if (massalMode == 0) {
                        val scale = minOf(1f, 1280f / maxOf(bmp.width, bmp.height))
                        if (scale < 1f) Bitmap.createScaledBitmap(bmp, (bmp.width * scale).toInt(), (bmp.height * scale).toInt(), true) else bmp
                    } else bmp
                    val f = File(dir, "MASSAL_${System.currentTimeMillis()}_$ok.$ext")
                    FileOutputStream(f).use { out.compress(fmt, 80, it) }
                    val values = ContentValues().apply {
                        put(MediaStore.Images.Media.DISPLAY_NAME, f.name)
                        put(MediaStore.Images.Media.MIME_TYPE, "image/$ext")
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) put(MediaStore.Images.Media.RELATIVE_PATH, "PlaProjects/Massal") else put(MediaStore.Images.Media.DATA, f.absolutePath)
                    }
                    contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                    ok++
                } catch (e: Exception) { }
            }
            runOnUiThread { notif.hideEdit(); Toast.makeText(this, "Selesai: $ok dari ${uris.size} foto tersimpan di PlaProjects/Massal", Toast.LENGTH_LONG).show(); if (ok > 0) CompletionSound.play(this) }
        }.start()
    }

    private fun enhanceDocument() {
        try {
            val matrix = ColorMatrix(floatArrayOf(
                0.6f, 0.6f, 0.6f, 0f, -40f,
                0.6f, 0.6f, 0.6f, 0f, -40f,
                0.6f, 0.6f, 0.6f, 0f, -40f,
                0f, 0f, 0f, 1f, 0f
            ))
            val src = mutableBitmap.copy(Bitmap.Config.ARGB_8888, true)
            val paint = Paint().apply { colorFilter = ColorMatrixColorFilter(matrix) }
            canvas.drawBitmap(src, 0f, 0f, paint)
            b.ivImage.setImageBitmap(mutableBitmap)
            Toast.makeText(this, "Dokumen diperjelas (abu-abu kontras tinggi). Tinggal Simpan Gambar.", Toast.LENGTH_LONG).show()
        } catch (t: Throwable) { Toast.makeText(this, com.pla.manajer.util.ExportErrorHelper.fromThrowable(t, "Memperjelas gambar").userMessage, Toast.LENGTH_LONG).show() }
    }

    override fun onDestroy() {
        super.onDestroy()
        notif.hideEdit()
    }
}