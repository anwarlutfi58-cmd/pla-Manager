package com.pla.manajer

import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.widget.SeekBar
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.pla.manajer.databinding.ActivitySettingsBinding
import com.pla.manajer.service.GlobalEqualizerService
import com.pla.manajer.util.PlaAudioFx
import com.pla.manajer.util.Prefs

class SettingsActivity : AppCompatActivity() {
    private lateinit var b: ActivitySettingsBinding

    /** Label saklar tersembunyi selalu menegaskan keadaan saat ini. */
    private fun updateHiddenSwitchLabel(show: Boolean) {
        b.swShowHidden.contentDescription =
            if (show) "Tampilkan berkas tersembunyi, aktif. Berkas yang namanya diawali titik sedang ditampilkan dan ikut terhitung."
            else "Tampilkan berkas tersembunyi, nonaktif. Berkas yang namanya diawali titik sedang disembunyikan dan tidak terhitung."
    }

    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        b = ActivitySettingsBinding.inflate(layoutInflater)
        setContentView(b.root)
        b.fabBack.setOnClickListener { finish() }

        val prefs = Prefs(this)
        PlaAudioFx.init(this)

        b.seekFont.progress = prefs.editorFontSize
        b.tvFont.text = "Ukuran Font Editor: ${prefs.editorFontSize}"
        b.seekFont.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, p: Int, f: Boolean) {
                b.tvFont.text = "Ukuran Font Editor: $p"
                prefs.editorFontSize = p
            }
            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {}
        })

        b.swReader.isChecked = prefs.screenReaderHints
        b.swReader.setOnCheckedChangeListener { _, v -> prefs.screenReaderHints = v }

        b.tvTrash.text = prefs.trashFolder

        b.swShowImageEditor.isChecked = prefs.showImageEditor
        b.swShowAudioEditor.isChecked = prefs.showAudioEditor
        b.swShowVideoEditor.isChecked = prefs.showVideoEditor
        b.swShowGithubBuilder.isChecked = prefs.showGithubBuilder

        b.swShowImageEditor.setOnCheckedChangeListener { _, isChecked -> prefs.showImageEditor = isChecked }
        b.swShowAudioEditor.setOnCheckedChangeListener { _, isChecked -> prefs.showAudioEditor = isChecked }
        b.swShowVideoEditor.setOnCheckedChangeListener { _, isChecked -> prefs.showVideoEditor = isChecked }
        b.swShowGithubBuilder.setOnCheckedChangeListener { _, isChecked -> prefs.showGithubBuilder = isChecked }

        b.swShowTxtPdf.isChecked = prefs.showTxtPdf
        b.swShowTxtPdf.setOnCheckedChangeListener { _, isChecked ->
            prefs.showTxtPdf = isChecked
            Toast.makeText(this,
                if (isChecked) "PLA TXT ke PDF AKTIF: kartunya tampil di Beranda dan pilihan Ubah ke PDF muncul di halaman berkas."
                else "PLA TXT ke PDF NONAKTIF: kartunya disembunyikan dari Beranda dan pilihan Ubah ke PDF tidak muncul di halaman berkas.",
                Toast.LENGTH_LONG).show()
        }

        // ===== TAMPILAN BERANDA: kartu-kartu ini bisa diatur pengguna =====
        // Bawaan semuanya TAMPIL (keadaan Beranda tidak berubah); saklar
        // mati menyembunyikan kartunya dari Beranda saja — halamannya
        // sendiri tetap ada dan bisa dibuka dari tempat lain.
        b.swShowHomeCloud.isChecked = prefs.showHomeCloud
        b.swShowHomeCloud.setOnCheckedChangeListener { _, isChecked ->
            prefs.showHomeCloud = isChecked
            Toast.makeText(this,
                if (isChecked) "Kartu Cloud DITAMPILKAN di Beranda." else "Kartu Cloud DISEMBUNYIKAN dari Beranda.",
                Toast.LENGTH_SHORT).show()
        }
        b.swShowHomeTrash.isChecked = prefs.showHomeTrash
        b.swShowHomeTrash.setOnCheckedChangeListener { _, isChecked ->
            prefs.showHomeTrash = isChecked
            Toast.makeText(this,
                if (isChecked) "Kartu Sampah DITAMPILKAN di Beranda." else "Kartu Sampah DISEMBUNYIKAN dari Beranda.",
                Toast.LENGTH_SHORT).show()
        }
        b.swShowHomeFavorites.isChecked = prefs.showHomeFavorites
        b.swShowHomeFavorites.setOnCheckedChangeListener { _, isChecked ->
            prefs.showHomeFavorites = isChecked
            Toast.makeText(this,
                if (isChecked) "Kartu Favorit DITAMPILKAN di Beranda." else "Kartu Favorit DISEMBUNYIKAN dari Beranda.",
                Toast.LENGTH_SHORT).show()
        }
        b.swShowHomeProjects.isChecked = prefs.showHomeProjects
        b.swShowHomeProjects.setOnCheckedChangeListener { _, isChecked ->
            prefs.showHomeProjects = isChecked
            Toast.makeText(this,
                if (isChecked) "Kartu Proyek DITAMPILKAN di Beranda." else "Kartu Proyek DISEMBUNYIKAN dari Beranda.",
                Toast.LENGTH_SHORT).show()
        }

        b.swShowHidden.isChecked = prefs.showHiddenFiles
        updateHiddenSwitchLabel(prefs.showHiddenFiles)
        b.swShowHidden.setOnCheckedChangeListener { _, isChecked ->
            prefs.showHiddenFiles = isChecked
            updateHiddenSwitchLabel(isChecked)
            // Pengumuman tegas dua arah: pengguna kemarin mengira saklar
            // ini saklar "sembunyikan", padahal NYALA artinya MENAMPILKAN.
            Toast.makeText(this,
                if (isChecked) "Berkas tersembunyi AKTIF: berkas titik sekarang DITAMPILKAN dan IKUT TERHITUNG di Beranda dan kategori."
                else "Berkas tersembunyi NONAKTIF: berkas titik sekarang DISEMBUNYIKAN dan TIDAK terhitung di Beranda dan kategori.",
                Toast.LENGTH_LONG).show()
        }

        b.switchDateTime.isChecked = prefs.showDateTime
        b.switchDateTime.setOnCheckedChangeListener { _, isChecked -> prefs.showDateTime = isChecked }

        // ===== EQUALIZER: SAKLAR UTAMA (tersimpan & sinkron dengan beranda) =====
        b.swEqualizer.isChecked = prefs.eqEnabled
        b.swEqualizer.setOnCheckedChangeListener { _, isChecked ->
            prefs.eqEnabled = isChecked
            PlaAudioFx.applyAll()
            if (isChecked) {
                val intent = Intent(this, GlobalEqualizerService::class.java)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(intent) else startService(intent)
                Toast.makeText(this, "Equalizer AKTIF. Kartu EQ muncul di beranda.", Toast.LENGTH_SHORT).show()
            } else {
                stopService(Intent(this, GlobalEqualizerService::class.java))
                Toast.makeText(this, "Equalizer MATI. Kartu EQ disembunyikan dari beranda.", Toast.LENGTH_SHORT).show()
            }
        }
    }
}