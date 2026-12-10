package com.pla.manajer

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.Settings
import android.view.LayoutInflater
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.pla.manajer.databinding.ActivityPermissionsBinding
import com.pla.manajer.databinding.ItemPermissionBinding

/**
 * Halaman IZIN APLIKASI — semua izin yang benar-benar dipakai PLA
 * Manajer dikumpulkan di SATU tempat (permintaan Lutfi 2026-12-10:
 * pertama kali aplikasi dipasang, semua izin diminta di awal sekaligus,
 * supaya di tengah pemakaian tidak ada izin yang tiba-tiba muncul).
 *
 * Halaman ini tampil OTOMATIS sekali pada pemasangan baru (diluncurkan
 * MainActivity, dijaga bendera Prefs.permOnboardingDone) dan bisa
 * dibuka lagi kapan pun dari Pengaturan > Izin Aplikasi. Semua butir
 * boleh dilewati — tombol Selesai/Kembali selalu menutup halaman tanpa
 * mengunci apa pun, dan izin yang dilewati tetap diminta fiturnya saat
 * dipakai (titik permintaan lama tidak diubah).
 *
 * Inventaris (dari AndroidManifest + semua titik permintaan di kode):
 * RUNTIME (dialog sistem):
 *  - Berkas media: READ_MEDIA_IMAGES/AUDIO/VIDEO (API 33+),
 *    READ_EXTERNAL_STORAGE (API 30–32), READ+WRITE_EXTERNAL_STORAGE
 *    (API ≤29) — Beranda, halaman kategori, penjelajah.
 *  - Notifikasi: POST_NOTIFICATIONS (API 33+) — pemutar musik, kode
 *    penyambungan ADB Pemisah Suara, layanan latar.
 *  - Bluetooth: BLUETOOTH_CONNECT (API 31+) — nama perangkat Bluetooth
 *    tersambung untuk keluaran pemutar dan Pemisah Suara.
 * AKSES KHUSUS (halaman Pengaturan Android):
 *  - Akses Semua Berkas: MANAGE_EXTERNAL_STORAGE (API 30+).
 *  - Pasang APK: ACTION_MANAGE_UNKNOWN_APP_SOURCES (API 26+) —
 *    memasang berkas .apk yang dibuka dari pengelola berkas.
 *  - Pasang Nada Dering: ACTION_MANAGE_WRITE_SETTINGS — memasang hasil
 *    edit audio langsung sebagai nada dering utama.
 * SENGAJA TIDAK dimasukkan: WRITE_SECURE_SETTINGS (diberikan aplikasi
 * ke dirinya sendiri lewat ADB yang sudah berpasangan — tidak ada
 * halaman pengguna untuk itu), izin Shizuku (diminta di layar Pemisah
 * Suara lewat aplikasi Shizuku), BLUETOOTH_SCAN (dinyatakan di
 * manifest tetapi tidak dipakai fitur mana pun), QUERY_ALL_PACKAGES
 * dan izin normal lain (diberikan saat pemasangan, tanpa dialog).
 */
class PermissionsActivity : AppCompatActivity() {
    private lateinit var b: ActivityPermissionsBinding

    private class PermItem(
        val name: String,
        val desc: String,
        val granted: () -> Boolean,
        val action: () -> Unit
    )

    private class Row(val item: PermItem, val status: TextView, val button: android.widget.Button)

    private val rows = mutableListOf<Row>()

    private val runtimeLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { refreshStatuses() }

    private val settingsLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { refreshStatuses() }

    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        b = ActivityPermissionsBinding.inflate(layoutInflater)
        setContentView(b.root)
        b.fabBack.setOnClickListener { finish() }
        b.btnPermDone.setOnClickListener { finish() }
        buildItems()
        refreshStatuses()
    }

    override fun onResume() {
        super.onResume()
        refreshStatuses()
    }

    private fun granted(perm: String): Boolean =
        ContextCompat.checkSelfPermission(this, perm) == PackageManager.PERMISSION_GRANTED

    private fun buildItems() {
        val runtime = mutableListOf<PermItem>()
        val special = mutableListOf<PermItem>()

        // --- Berkas media (runtime) ---
        runtime += PermItem(
            name = "Berkas Media",
            desc = "Menampilkan gambar, audio, dan video di Beranda dan halaman kategori.",
            granted = {
                when {
                    Build.VERSION.SDK_INT >= 33 -> listOf(
                        Manifest.permission.READ_MEDIA_IMAGES,
                        Manifest.permission.READ_MEDIA_AUDIO,
                        Manifest.permission.READ_MEDIA_VIDEO
                    ).all { granted(it) }
                    Build.VERSION.SDK_INT >= 30 -> granted(Manifest.permission.READ_EXTERNAL_STORAGE)
                    else -> granted(Manifest.permission.READ_EXTERNAL_STORAGE) &&
                        granted(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                }
            },
            action = {
                val perms = when {
                    Build.VERSION.SDK_INT >= 33 -> arrayOf(
                        Manifest.permission.READ_MEDIA_IMAGES,
                        Manifest.permission.READ_MEDIA_AUDIO,
                        Manifest.permission.READ_MEDIA_VIDEO
                    )
                    Build.VERSION.SDK_INT >= 30 -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
                    else -> arrayOf(
                        Manifest.permission.READ_EXTERNAL_STORAGE,
                        Manifest.permission.WRITE_EXTERNAL_STORAGE
                    )
                }
                runtimeLauncher.launch(perms)
            }
        )

        // --- Notifikasi (runtime, Android 13+) ---
        if (Build.VERSION.SDK_INT >= 33) {
            runtime += PermItem(
                name = "Notifikasi",
                desc = "Menampilkan notifikasi pemutar musik, kolom kode penyambungan ADB, dan layanan yang sedang berjalan.",
                granted = { granted(Manifest.permission.POST_NOTIFICATIONS) },
                action = { runtimeLauncher.launch(arrayOf(Manifest.permission.POST_NOTIFICATIONS)) }
            )
        }

        // --- Bluetooth (runtime, Android 12+) ---
        if (Build.VERSION.SDK_INT >= 31) {
            runtime += PermItem(
                name = "Bluetooth",
                desc = "Menampilkan nama perangkat Bluetooth yang tersambung untuk keluaran suara pemutar dan Pemisah Suara.",
                granted = { granted(Manifest.permission.BLUETOOTH_CONNECT) },
                action = { runtimeLauncher.launch(arrayOf(Manifest.permission.BLUETOOTH_CONNECT)) }
            )
        }

        // --- Akses Semua Berkas (khusus, Android 11+) ---
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            special += PermItem(
                name = "Akses Semua Berkas",
                desc = "Membuka, memindah, menyalin, dan mengelola semua berkas di memori telepon dan kartu SD.",
                granted = { Environment.isExternalStorageManager() },
                action = {
                    try {
                        settingsLauncher.launch(
                            Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION)
                                .apply { data = Uri.parse("package:$packageName") }
                        )
                    } catch (_: Exception) {
                        try {
                            settingsLauncher.launch(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
                        } catch (_: Exception) {}
                    }
                }
            )
        }

        // --- Pasang APK (khusus, Android 8+) ---
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            special += PermItem(
                name = "Pasang Aplikasi dari Berkas APK",
                desc = "Memasang aplikasi saat kamu membuka berkas APK dari pengelola berkas.",
                granted = { packageManager.canRequestPackageInstalls() },
                action = {
                    try {
                        settingsLauncher.launch(
                            Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES)
                                .apply { data = Uri.parse("package:$packageName") }
                        )
                    } catch (_: Exception) {}
                }
            )
        }

        // --- Pasang Nada Dering (khusus) ---
        special += PermItem(
            name = "Pasang Nada Dering",
            desc = "Memasang hasil edit audio langsung sebagai nada dering utama HP.",
            granted = { Settings.System.canWrite(this) },
            action = {
                try {
                    settingsLauncher.launch(
                        Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS)
                            .apply { data = Uri.parse("package:$packageName") }
                    )
                } catch (_: Exception) {}
            }
        )

        addHeader("Izin lewat dialog sistem")
        runtime.forEach { addRow(it) }
        addHeader("Izin lewat halaman Pengaturan")
        special.forEach { addRow(it) }
    }

    private fun addHeader(text: String) {
        val tv = TextView(this)
        tv.text = text
        tv.textSize = 15f
        tv.setTypeface(tv.typeface, android.graphics.Typeface.BOLD)
        tv.setPadding(0, 20, 0, 4)
        b.permContainer.addView(tv)
    }

    private fun addRow(item: PermItem) {
        val row = ItemPermissionBinding.inflate(LayoutInflater.from(this), b.permContainer, false)
        row.tvPermName.text = item.name
        row.tvPermDesc.text = item.desc
        row.btnPermGrant.setOnClickListener { item.action() }
        b.permContainer.addView(row.root)
        rows += Row(item, row.tvPermStatus, row.btnPermGrant)
    }

    private fun refreshStatuses() {
        for (r in rows) {
            val ok = try { r.item.granted() } catch (_: Exception) { false }
            if (ok) {
                r.status.text = "Status: sudah diberikan"
                r.button.text = "Sudah Diberikan"
                r.button.contentDescription = "Izin ${r.item.name} sudah diberikan"
                r.button.isEnabled = false
            } else {
                r.status.text = "Status: belum diberikan"
                r.button.text = "Berikan Izin"
                r.button.contentDescription = "Berikan izin ${r.item.name}. ${r.item.desc}"
                r.button.isEnabled = true
            }
        }
    }
}
