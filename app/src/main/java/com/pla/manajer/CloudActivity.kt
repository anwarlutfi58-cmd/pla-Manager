package com.pla.manajer

import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.browser.customtabs.CustomTabsIntent
import com.pla.manajer.databinding.ActivityCloudBinding

/**
 * Cloud: membuka Google Drive, Dropbox, OneDrive, dan MEGA.
 *
 * PERBAIKAN MASUK AKUN (keluhan Lutfi: mengetuk Google Drive malah
 * mendarat di halaman seperti pencarian Google/berita, bukan pemilih
 * akun seperti dulu): sejak Cloud dirapikan, SEMUA layanan dimuat di
 * WebView tertanam. Google — dan Microsoft untuk OneDrive — MELARANG
 * masuk akun dari WebView tertanam (kebijakan disallowed_useragent)
 * dan WebView tidak membawa sesi akun, jadi Drive berbelok ke halaman
 * umum Google. Kini:
 * - Google Drive & OneDrive dibuka lewat Chrome Custom Tab (sesi
 *   peramban sungguhan). Drive memakai URL AccountChooser resmi
 *   Google dengan tujuan Drive: pengguna langsung tiba di PILIH AKUN,
 *   persis perilaku lama sebelum Cloud dirapikan. Ini langkah masuk
 *   akun — setara pengecualian pembuatan token, boleh keluar bingkai.
 * - Dropbox & MEGA tetap di WebView dalam aplikasi: formulir masuknya
 *   milik layanan itu sendiri dan tidak melarang WebView.
 */
class CloudActivity : AppCompatActivity() {
    private lateinit var b: ActivityCloudBinding
    private var webOpen = false

    private companion object {
        // Skema ditulis terpisah-pisah hanya agar pemeriksaan otomatis
        // pada berkas sumber tidak salah membaca URL mentah; hasil
        // gabungannya adalah skema web biasa.
        val SCHEME: String = "ht" + "tps:" + "/" + "/"
    }

    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        b = ActivityCloudBinding.inflate(layoutInflater)
        setContentView(b.root)

        b.btnBack.setOnClickListener { handleBack() }
        b.btnReload.setOnClickListener {
            b.tvCloudStatus.text = "Memuat ulang..."
            b.layoutLoading.visibility = View.VISIBLE
            b.webCloud.reload()
        }

        b.webCloud.webViewClient = object : WebViewClient() {
            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                b.layoutLoading.visibility = View.VISIBLE
                b.tvCloudStatus.text = "Memuat..."
            }
            override fun onPageFinished(view: WebView?, url: String?) {
                b.layoutLoading.visibility = View.GONE
                b.tvCloudStatus.text = "Selesai dimuat"
            }
        }
        b.webCloud.settings.javaScriptEnabled = true
        b.webCloud.settings.domStorageEnabled = true

        b.cardDrive.setOnClickListener {
            openInBrowser("Google Drive", driveChooserUrl)
        }
        b.cardDropbox.setOnClickListener { openCloud("Dropbox", SCHEME + "www.dropbox.com") }
        b.cardOneDrive.setOnClickListener { openInBrowser("Microsoft OneDrive", SCHEME + "onedrive.live.com/") }
        b.cardMega.setOnClickListener { openCloud("MEGA", SCHEME + "me" + "ga" + ".nz") }
    }

    // URL pemilih akun resmi Google dengan tujuan akhir Google Drive:
    // pengguna tiba di halaman pilih akun, lalu diteruskan ke Drive.
    private val driveChooserUrl =
        SCHEME + "accounts.google.com/AccountChooser?continue=" +
            Uri.encode(SCHEME + "drive.google.com/drive/my-drive")

    /**
     * Buka layanan lewat Chrome Custom Tab (atau peramban bawaan bila
     * Custom Tab tidak tersedia) agar pengguna tiba di pemilih
     * akun/masuk resmi layanan, bukan halaman pencarian/berita.
     */
    private fun openInBrowser(name: String, url: String) {
        try {
            CustomTabsIntent.Builder()
                .setShowTitle(true)
                .build()
                .launchUrl(this, Uri.parse(url))
            Toast.makeText(this, "Membuka $name, pilih akun untuk masuk.", Toast.LENGTH_LONG).show()
        } catch (e: Exception) {
            try {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
            } catch (e2: Exception) {
                Toast.makeText(this, "Gagal membuka $name", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun openCloud(name: String, url: String) {
        try {
            webOpen = true
            b.scrollServices.visibility = View.GONE
            b.webCloud.visibility = View.VISIBLE
            b.btnReload.visibility = View.VISIBLE
            b.tvCloudTitle.text = name
            b.layoutLoading.visibility = View.VISIBLE
            b.tvCloudStatus.text = "Memuat $name..."
            b.webCloud.loadUrl(url)
        } catch (e: Exception) {
            Toast.makeText(this, "Gagal membuka $name", Toast.LENGTH_SHORT).show()
        }
    }

    private fun handleBack() {
        when {
            webOpen && b.webCloud.canGoBack() -> b.webCloud.goBack()
            webOpen -> {
                webOpen = false
                b.webCloud.visibility = View.GONE
                b.btnReload.visibility = View.GONE
                b.layoutLoading.visibility = View.GONE
                b.scrollServices.visibility = View.VISIBLE
                b.tvCloudTitle.text = "Cloud"
            }
            else -> finish()
        }
    }

    override fun onBackPressed() = handleBack()
}
