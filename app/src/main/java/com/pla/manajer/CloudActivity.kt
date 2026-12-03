package com.pla.manajer

import android.graphics.Bitmap
import android.os.Bundle
import android.view.View
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.pla.manajer.databinding.ActivityCloudBinding

/**
 * Cloud: tampil bersih seperti layar aplikasi. Layanan web kini dibuka di
 * WebView DI DALAM bingkai aplikasi (bilah judul aplikasi, tombol kembali /
 * muat ulang, dan status memuat berlabel TalkBack) — bukan lagi dilempar
 * ke peramban luar yang terasa seperti halaman web tempelan.
 * Fungsi tetap sama: membuka Google Drive, Dropbox, OneDrive, dan MEGA.
 */
class CloudActivity : AppCompatActivity() {
    private lateinit var b: ActivityCloudBinding
    private var webOpen = false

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

        b.cardDrive.setOnClickListener { openCloud("Google Drive", "https://drive.google.com") }
        b.cardDropbox.setOnClickListener { openCloud("Dropbox", "https://www.dropbox.com") }
        b.cardOneDrive.setOnClickListener { openCloud("Microsoft OneDrive", "https://onedrive.live.com") }
        b.cardMega.setOnClickListener { openCloud("MEGA", "https://mega.nz") }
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
