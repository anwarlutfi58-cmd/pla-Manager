package com.pla.manajer.util

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.MediaPlayer
import android.os.Build
import android.provider.Settings

/**
 * Pemisah Suara — pengatur keluaran PEMUTAR MUSIK aplikasi ini sendiri.
 *
 * Dasar teknis (terverifikasi dari dokumentasi Android resmi):
 * - MediaPlayer/AudioTrack menerapkan antarmuka AudioRouting;
 *   setPreferredDevice(deviceInfo) mengarahkan keluaran OBJEK pemutar
 *   itu saja. Dokumentasi resminya sendiri menyatakan pilihan ini
 *   adalah preferensi ("not guaranteed to correspond to the actual
 *   device being used") — keputusan akhir tetap di AudioPolicyService.
 * - TIDAK ada API publik bagi aplikasi biasa untuk mengatur keluaran
 *   aplikasi LAIN: izin android.permission.MODIFY_AUDIO_ROUTING
 *   ("modify audio routing and override policy decisions — Not for
 *   use by third-party applications") berlevel signature|privileged,
 *   jadi tidak akan pernah diberikan ke aplikasi seperti ini.
 * - Jalan paksa global (MODE_IN_COMMUNICATION + setSpeakerphoneOn /
 *   setCommunicationDevice) menurut dokumentasi resminya hanya untuk
 *   kasus komunikasi (panggilan suara/video), bukan aliran media, dan
 *   mengubah mode audio SATU HP: berisiko mengacaukan panggilan dan
 *   tidak andal untuk musik — karena itu SENGAJA tidak dibangun.
 * - Bukti dari aplikasi pihak ketiga yang terkenal: Lesser
 *   AudioSwitch dan SoundAbout memang nyata, tetapi mekanisme mereka
 *   persis jalan paksa global di atas — mereka mengganti keluaran
 *   SATU HP per JENIS aliran (media/panggilan/TTS), bukan per
 *   aplikasi, dan hanya memakai izin biasa MODIFY_AUDIO_SETTINGS.
 *   Lesser AudioSwitch sendiri dinyatakan tidak berfungsi di
 *   Android 11 ke atas (perubahan platform; jalan di 11+ hanya lewat
 *   modul root/Magisk), dan SoundAbout sudah lama tidak dirawat.
 *   Pemisahan benar-benar per aplikasi hanya ada bila OEM
 *   menanamkannya di sistem (Samsung: paket sistem
 *   com.samsung.android.setting.multisound, bertanda tangan Samsung).
 *
 * Yang dibangun di sini hanya yang nyata: pilihan keluaran untuk
 * pemutar pla-Manager sendiri (Ikuti Sistem / Speaker HP / Bluetooth)
 * + pintasan ke Suara Aplikasi Terpisah bawaan Samsung bila HP
 * memang menyediakannya.
 */
object AudioOutputRouter {

    const val MODE_SYSTEM = 0
    const val MODE_SPEAKER = 1
    const val MODE_BLUETOOTH = 2

    private const val SAMSUNG_MULTISOUND_PACKAGE = "com.samsung.android.setting.multisound"

    private val BLUETOOTH_OUTPUT_TYPES = intArrayOf(
        AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
        AudioDeviceInfo.TYPE_BLE_HEADSET,
        AudioDeviceInfo.TYPE_BLE_SPEAKER,
        AudioDeviceInfo.TYPE_HEARING_AID
    )

    private fun audioManager(context: Context): AudioManager? =
        context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager

    private fun outputDevices(context: Context): Array<AudioDeviceInfo> =
        audioManager(context)?.getDevices(AudioManager.GET_DEVICES_OUTPUTS) ?: emptyArray()

    /** Perangkat speaker bawaan HP, bila dilaporkan sistem. */
    fun builtinSpeaker(context: Context): AudioDeviceInfo? =
        outputDevices(context).firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }

    /** Perangkat keluaran Bluetooth (jalur musik A2DP dsb.) yang sedang tersambung. */
    fun connectedBluetoothDevice(context: Context): AudioDeviceInfo? =
        outputDevices(context).firstOrNull { it.type in BLUETOOTH_OUTPUT_TYPES }

    /** Nama perangkat Bluetooth tersambung untuk ditampilkan ke pengguna. */
    fun connectedBluetoothName(context: Context): String? =
        connectedBluetoothDevice(context)?.productName?.toString()?.takeIf { it.isNotBlank() }

    /**
     * Terapkan pilihan keluaran tersimpan ke pemutar yang diberikan.
     * Ikuti Sistem = preferred device dikosongkan (null) sehingga
     * perutean bawaan sistem berlaku persis seperti sebelumnya.
     * MediaPlayer baru menerapkan AudioRouting sejak API 26; di bawah
     * itu pilihan hanya tersimpan (kedua HP Lutfi API 30+, jadi di
     * sana berlaku penuh).
     */
    fun applyToPlayer(context: Context, player: MediaPlayer?) {
        if (player == null) return
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        try {
            val target: AudioDeviceInfo? = when (Prefs(context).playerOutputMode) {
                MODE_SPEAKER -> builtinSpeaker(context)
                MODE_BLUETOOTH -> connectedBluetoothDevice(context)
                else -> null
            }
            player.setPreferredDevice(target)
        } catch (t: Throwable) {
            // Perutean adalah preferensi; kegagalan menerapkannya tidak
            // boleh menghentikan musik — sistem memakai rute bawaannya.
        }
    }

    /**
     * Daftarkan pemantau sambungan perangkat: bila pilihan Bluetooth
     * aktif tetapi Bluetooth baru tersambung SESUDAH lagu mulai,
     * terapkan ulang ke pemutar yang sedang berjalan.
     */
    fun watchDeviceChanges(context: Context, onChanged: () -> Unit) {
        val am = audioManager(context) ?: return
        try {
            am.registerAudioDeviceCallback(object : AudioDeviceCallback() {
                override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) = onChanged()
                override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) = onChanged()
            }, null)
        } catch (t: Throwable) {
            // Pemantau hanya penyegar; tanpa dia pilihan tetap diterapkan
            // setiap lagu baru dimulai.
        }
    }

    /**
     * Intent membuka Suara Aplikasi Terpisah bawaan Samsung, atau null
     * bila HP ini tidak menyediakannya. Deteksi aman berlapis:
     * 1. intent peluncur paket com.samsung.android.setting.multisound
     *    (paket resmi fitur itu di HP Galaxy, terdaftar di daftar
     *    aplikasi Samsung Knox);
     * 2. paketnya ada tetapi tidak punya intent peluncur → buka halaman
     *    Pengaturan Suara sistem, tempat menu itu tinggal;
     * 3. paketnya tidak ada → null (tombol disembunyikan, diganti teks
     *    penjelasan yang jujur).
     */
    fun samsungSeparateAppSoundIntent(context: Context): Intent? {
        val pm = context.packageManager
        try {
            pm.getPackageInfo(SAMSUNG_MULTISOUND_PACKAGE, 0)
        } catch (t: Throwable) {
            return null
        }
        val launch = pm.getLaunchIntentForPackage(SAMSUNG_MULTISOUND_PACKAGE)
        if (launch != null) return launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val candidates = listOf(
            "com.samsung.android.setting.multisound.MultisoundActivity",
            "com.samsung.android.setting.multisound.SeparateAppSoundActivity",
            "com.samsung.android.setting.multisound.MainActivity"
        )
        for (name in candidates) {
            val intent = Intent().setComponent(ComponentName(SAMSUNG_MULTISOUND_PACKAGE, name))
            if (pm.queryIntentActivities(intent, 0).isNotEmpty()) {
                return intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }
        return Intent(Settings.ACTION_SOUND_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}
