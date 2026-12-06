package com.pla.manajer

import android.content.Intent
import android.os.Bundle
import android.view.ViewGroup
import android.widget.LinearLayout
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.checkbox.MaterialCheckBox
import com.pla.manajer.databinding.ActivitySplitAppPickerBinding
import com.pla.manajer.util.Prefs
import com.pla.manajer.util.RouteAdb
import com.pla.manajer.util.RouteBackends
import com.pla.manajer.util.RouteController
import kotlin.concurrent.thread

/**
 * Halaman pilih aplikasi untuk SATU kelompok keluaran Pemisah Suara
 * Mode Lanjutan (speaker HP atau Bluetooth / headset kabel —
 * kelompok kedua adalah gabungan yang mengikuti perangkat aktif),
 * dibuka dari baris kelompok di layar Pemisah Suara (AudioSplitActivity).
 *
 * Susunan ini meniru tangkapan layar rujukan (SplitAudio) yang dikirim
 * Lutfi 2026-12-05: pilihan aplikasi tidak lagi satu daftar panjang
 * dua centang di halaman Pengaturan, melainkan dua menu kelompok yang
 * masing-masing membuka halaman pilihnya sendiri.
 *
 * Aturannya sama seperti sebelumnya: mencentang aplikasi di kelompok
 * ini mengeluarkannya dari kelompok lain (satu aplikasi hanya di satu
 * kelompok); tidak dicentang di mana pun = mengikuti sistem. Pilihan
 * disimpan di himpunan Prefs yang sama dan, bila saklar utama menyala,
 * langsung diterapkan ke pembantu lewat RouteController.apply —
 * persis perilaku daftar centang lama.
 */
class SplitAppPickerActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_GROUP = "group"
        const val GROUP_SPEAKER = "speaker"
        const val GROUP_BT = "bt"
    }

    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        val b = ActivitySplitAppPickerBinding.inflate(layoutInflater)
        setContentView(b.root)
        b.fabBack.setOnClickListener { finish() }

        val prefs = Prefs(this)
        RouteAdb.init(this)

        val isSpeaker = intent.getStringExtra(EXTRA_GROUP) != GROUP_BT
        val groupName = if (isSpeaker) "speaker HP" else "Bluetooth / headset kabel"
        b.tvPickerTitle.text = if (isSpeaker) "Aplikasi di speaker HP" else "Aplikasi di Bluetooth / headset kabel"
        b.tvPickerTitle.contentDescription = "Pilih aplikasi di $groupName"

        fun selected(): Set<String> =
            if (isSpeaker) prefs.audioSplitSpeakerPkgs else prefs.audioSplitBtPkgs

        fun refreshInfo() {
            // Perintah Lutfi 2026-12-06: tanpa teks penjelasan di
            // halaman ini — yang tampil hanya nilai yang hidup
            // (jumlah aplikasi yang sedang dipilih di kelompok ini).
            val t = "${selected().size} aplikasi dipilih di kelompok ini."
            b.tvPickerInfo.text = t
            b.tvPickerInfo.contentDescription = t
        }

        // Pencacahan aplikasi peluncur berjalan di LATAR (dulu di
        // utas utama saat halaman dibuat — kerja berat yang membuat
        // halaman lama dibuka dan berisiko dianggap tidak
        // merespons). Selama daftar dimuat, tampil teks memuat yang
        // dibacakan TalkBack; kotak centangnya dibangun di utas
        // utama begitu daftarnya siap.
        val loadingView = android.widget.TextView(this).apply {
            text = "Memuat daftar aplikasi…"
            contentDescription = "Memuat daftar aplikasi"
            setPadding(0, 24, 0, 24)
        }
        b.llPickerApps.addView(loadingView)
        thread {
            val apps = try {
                val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                packageManager.queryIntentActivities(launcherIntent, 0)
                    .map { it.activityInfo.packageName to it.loadLabel(packageManager).toString() }
                    .distinctBy { it.first }
                    .sortedBy { it.second.lowercase() }
            } catch (_: Throwable) { emptyList() }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                b.llPickerApps.removeView(loadingView)
                for ((pkg, label) in apps) {
                    val cb = MaterialCheckBox(this)
                    cb.text = label
                    cb.contentDescription = "$label, di $groupName"
                    cb.isChecked = pkg in selected()
                    cb.layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                    cb.minHeight = (48 * resources.displayMetrics.density).toInt()
                    cb.setOnCheckedChangeListener { _, checked ->
                        if (checked) {
                            if (isSpeaker) {
                                prefs.audioSplitSpeakerPkgs = prefs.audioSplitSpeakerPkgs + pkg
                                prefs.audioSplitBtPkgs = prefs.audioSplitBtPkgs - pkg
                            } else {
                                prefs.audioSplitBtPkgs = prefs.audioSplitBtPkgs + pkg
                                prefs.audioSplitSpeakerPkgs = prefs.audioSplitSpeakerPkgs - pkg
                            }
                        } else {
                            if (isSpeaker) prefs.audioSplitSpeakerPkgs = prefs.audioSplitSpeakerPkgs - pkg
                            else prefs.audioSplitBtPkgs = prefs.audioSplitBtPkgs - pkg
                        }
                        refreshInfo()
                        // Terapkan saat itu juga bila layanan menyala — perilaku
                        // yang sama dengan daftar centang lama di Pengaturan.
                        if (prefs.audioSplitEnabled) {
                            thread {
                                if (RouteBackends.current() != null) {
                                    RouteController.apply(applicationContext, prefs)
                                }
                            }
                        }
                    }
                    b.llPickerApps.addView(cb)
                }
            }
        }

        refreshInfo()
    }
}
