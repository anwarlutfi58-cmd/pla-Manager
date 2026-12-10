package com.pla.manajer

import android.content.Intent
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import com.pla.manajer.databinding.ActivitySettingsBinding

/**
 * Pengaturan kini berbentuk DAFTAR MENU (permintaan Lutfi 2026-12-05,
 * meniru pola aplikasi keyboard miliknya): halaman ini hanya daftar
 * menu, dan setiap menu membuka halamannya sendiri di
 * [SettingsSectionActivity] yang berisi hanya pengaturannya sendiri.
 * Semua butir pengaturan lama ada di salah satu menu — tidak ada yang
 * hilang, hanya tempatnya yang pindah.
 */
class SettingsActivity : AppCompatActivity() {
    private lateinit var b: ActivitySettingsBinding

    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        b = ActivitySettingsBinding.inflate(layoutInflater)
        setContentView(b.root)
        b.fabBack.setOnClickListener { finish() }

        fun open(section: String) {
            startActivity(
                Intent(this, SettingsSectionActivity::class.java)
                    .putExtra(SettingsSectionActivity.EXTRA_SECTION, section)
            )
        }

        b.btnMenuHome.setOnClickListener { open(SettingsSectionActivity.SECTION_HOME) }
        b.btnMenuFeatures.setOnClickListener { open(SettingsSectionActivity.SECTION_FEATURES) }
        b.btnMenuHidden.setOnClickListener { open(SettingsSectionActivity.SECTION_HIDDEN) }
        b.btnMenuFileDetail.setOnClickListener { open(SettingsSectionActivity.SECTION_FILE_DETAIL) }
        b.btnMenuSound.setOnClickListener { open(SettingsSectionActivity.SECTION_SOUND) }
        b.btnMenuEditorAccess.setOnClickListener { open(SettingsSectionActivity.SECTION_EDITOR) }
        // Izin Aplikasi bukan halaman seksi: ia membuka halaman izin
        // bersama (alur izin awal yang sama), supaya bisa dibuka lagi
        // kapan pun sesudah pemasangan pertama.
        b.btnMenuPermissions.setOnClickListener {
            startActivity(Intent(this, PermissionsActivity::class.java))
        }
    }
}
