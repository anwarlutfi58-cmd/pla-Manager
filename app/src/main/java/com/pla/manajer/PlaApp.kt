package com.pla.manajer

import android.app.Activity
import android.app.Application
import android.os.Bundle
import android.util.TypedValue
import androidx.core.content.ContextCompat
import com.pla.manajer.data.AppDatabase
import com.pla.manajer.util.AccentColors
import com.pla.manajer.util.Prefs
import com.pla.manajer.util.RouteController
import java.util.Collections
import java.util.WeakHashMap

class PlaApp : Application() {
    val database by lazy { AppDatabase.get(this) }

    /**
     * Activity yang sudah dipasangi overlay warna aksen. Dipakai
     * sebagai penjaga di onActivityResumed: hanya activity yang
     * overlay-nya terpasang yang boleh dibuat ulang saat warna
     * berubah, supaya tidak ada putaran buat-ulang tanpa akhir di
     * Android lama (di bawah API 29 onActivityPreCreated tidak
     * dipanggil, overlay tidak terpasang, dan warna aksen memang
     * tidak berlaku — kedua HP Lutfi Android 11/14, jadi terpasang).
     */
    private val accentAppliedActivities: MutableSet<Activity> =
        Collections.newSetFromMap(WeakHashMap())

    override fun onCreate() {
        super.onCreate()
        // Pemantau perangkat keluaran untuk Pemisah Suara Mode
        // Lanjutan: kelompok gabungan Bluetooth / headset kabel
        // harus berpindah rute mengikuti perangkat yang aktif
        // (colok/cabut headset kabel memicu penerapan ulang peta).
        // Pendaftarannya murah dan badannya hanya bekerja bila
        // layanan menyala dan kelompok itu terisi.
        RouteController.watchDeviceChanges(this)
        // Warna aksen aplikasi (permintaan Lutfi 2026-12-05):
        // sebelum halaman mana pun dibuat, timpa atribut aksen tema
        // (colorPrimary dan keluarganya) dengan overlay warna
        // pilihan pengguna dari Prefs.accentColorIndex. Ini titik
        // pewarnaan yang sama yang sudah dipakai seluruh aplikasi —
        // tombol utama, saklar aktif, tombol melayang, latar kartu
        // dan kepala halaman semuanya membaca ?attr/colorPrimary /
        // colorPrimaryContainer dari tema, jadi tidak ada layar
        // yang dicat ulang satu-satu. Warna teks isi tidak disentuh.
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityPreCreated(activity: Activity, savedInstanceState: Bundle?) {
                val idx = Prefs(activity).accentColorIndex
                activity.theme.applyStyle(AccentColors.overlayAt(idx), true)
                accentAppliedActivities.add(activity)
            }

            override fun onActivityResumed(activity: Activity) {
                // Bila warna diganti saat activity ini sudah ada di
                // tumpukan (mis. Beranda di belakang Pengaturan),
                // buat ulang sekali agar warna barunya tampil.
                if (activity !in accentAppliedActivities) return
                if (activity.isFinishing) return
                val idx = Prefs(activity).accentColorIndex
                val wanted = ContextCompat.getColor(activity, AccentColors.colorAt(idx))
                val tv = TypedValue()
                val resolved = activity.theme.resolveAttribute(
                    com.google.android.material.R.attr.colorPrimary, tv, true
                )
                if (resolved && tv.data != wanted) activity.recreate()
            }

            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {}
            override fun onActivityStarted(activity: Activity) {}
            override fun onActivityPaused(activity: Activity) {}
            override fun onActivityStopped(activity: Activity) {}
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}
            override fun onActivityDestroyed(activity: Activity) {}
        })
    }
}
