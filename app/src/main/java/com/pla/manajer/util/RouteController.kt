package com.pla.manajer.util

import android.content.Context
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import java.security.MessageDigest
import kotlin.concurrent.thread

/**
 * Pengendali Pemisah Suara Mode Lanjutan: menyebarkan berkas pembantu
 * (plaroute.dex + plaroute.sh) ke /data/local/tmp lewat backend shell,
 * menulis peta pilihan aplikasi pengguna, menyalakan/mematikan pembantu,
 * dan membaca status per aplikasi. Semua fungsi memblokir — panggil dari
 * benang latar.
 *
 * Mekanismenya mengikuti proyek SplitAudio (MIT,
 * https://github.com/monarchsofchaos004-gif/splitaudio): pembantu
 * berjalan terlepas sebagai pengguna shell dan memasang AudioPolicy
 * per uid; bila pembantu mati, aturannya ikut mati (suara kembali
 * seperti semula, tidak pernah bisu permanen).
 */
object RouteController {
    const val DIR = "/data/local/tmp"
    const val DEX_PATH = "$DIR/plaroute.dex"
    const val SH_PATH = "$DIR/plaroute.sh"
    const val PKGMAP_PATH = "$DIR/plaroute.pkgmap"
    const val MAP_PATH = "$DIR/plaroute.map"

    private fun assetBytes(ctx: Context, name: String): ByteArray =
        ctx.assets.open(name).use { it.readBytes() }

    private fun hashOf(vararg parts: ByteArray): String {
        val md = MessageDigest.getInstance("SHA-256")
        for (p in parts) md.update(p)
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    /**
     * Tulis dex + skrip ke /data/local/tmp bila belum ada di HP atau
     * versinya berubah (sidik jari disimpan di Prefs). Mengembalikan
     * (0, "") bila beres, selain itu (kode, sebab).
     */
    fun deploy(ctx: Context, prefs: Prefs): Pair<Int, String> {
        val dex = assetBytes(ctx, "plaroute.dex")
        val sh = assetBytes(ctx, "plaroute.sh")
        val hash = hashOf(dex, sh)
        val exists = RouteBackends.run("test -f $DEX_PATH && test -f $SH_PATH && echo ok", 15)
        if (prefs.routeDeployedHash == hash && exists.first == 0 && exists.second.contains("ok")) return Pair(0, "")
        var r = RouteBackends.writeFile(DEX_PATH, dex, "644", 60)
        if (r.first != 0) return r
        r = RouteBackends.writeFile(SH_PATH, sh, "644", 30)
        if (r.first != 0) return r
        prefs.routeDeployedHash = hash
        return Pair(0, "")
    }

    /**
     * Jenis keluaran KABEL yang oleh pembantu diperlakukan sebagai
     * tujuan "wired" (harus sama dengan targetOf() di PlaAppRoute):
     * 3 = headset kabel, 4 = headphone kabel, 11 = perangkat USB,
     * 22 = headset USB.
     */
    private val WIRED_TYPES = intArrayOf(3, 4, 11, 22)

    /**
     * Apakah keluaran kabel (headset/headphone kabel atau USB) sedang
     * tersambung. Kelompok kedua Pemisah Suara adalah kelompok
     * GABUNGAN Bluetooth / headset kabel (permintaan Lutfi
     * 2026-12-07): himpunan aplikasinya tetap satu (Prefs
     * audioSplitBtPkgs), tanpa kelompok ketiga. Sejak perbaikan
     * 2026-12-10 fungsi ini TIDAK lagi menentukan kunci peta —
     * apply() menulis kelompok itu di bawah "bt" DAN "wired"
     * sekaligus dan pembantu yang memilih mengikuti perangkat yang
     * tersambung. Fungsi ini tinggal dipakai Periksa Status Aplikasi
     * untuk menyebut target yang sedang berlaku.
     */
    fun wiredOutputConnected(ctx: Context): Boolean {
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return false
        return try {
            am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any { it.type in WIRED_TYPES }
        } catch (_: Throwable) { false }
    }

    @Volatile private var watchingDevices = false

    /**
     * Pantau colok/cabut perangkat keluaran selama proses aplikasi
     * hidup (dipanggil sekali dari PlaApp). Sejak perbaikan
     * 2026-12-10 isi peta TIDAK lagi berubah karena colok/cabut —
     * kelompok gabungan ditulis di baris "bt" dan "wired" sekaligus
     * dan pembantu memilih sendiri mengikuti perangkat yang
     * tersambung — jadi penerapan ulang di sini kini hanya pengaman
     * tak berbahaya: penjaga peta tak berubah di apply() membuatnya
     * tidak menulis apa pun. Dipertahankan untuk keadaan tepi
     * (mis. peta di HP terhapus pihak lain selagi layanan menyala).
     * Pembantu sendiri juga aman tanpa ini: tujuan yang perangkatnya
     * hilang tidak diberi aturan, jadi suaranya mengikuti sistem.
     */
    fun watchDeviceChanges(ctx: Context) {
        if (watchingDevices) return
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val appCtx = ctx.applicationContext
        val am = appCtx.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        watchingDevices = true
        try {
            am.registerAudioDeviceCallback(object : AudioDeviceCallback() {
                override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) =
                    reapplyOnDeviceChange(appCtx)
                override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) =
                    reapplyOnDeviceChange(appCtx)
            }, null)
        } catch (_: Throwable) { watchingDevices = false }
    }

    private fun reapplyOnDeviceChange(appCtx: Context) {
        val prefs = Prefs(appCtx)
        if (!prefs.audioSplitEnabled) return
        if (prefs.audioSplitBtPkgs.isEmpty()) return
        thread {
            try {
                if (RouteBackends.current() != null) apply(appCtx, prefs)
            } catch (_: Throwable) {}
        }
    }

    /** Terapkan persetujuan fokus ganda pengguna ke berkas penanda + pengaturan sistem. */
    fun applyMultiFocusConsent(ctx: Context, prefs: Prefs): Pair<Int, String> {
        return when (prefs.audioSplitMfConsent) {
            1 -> RouteBackends.run("sh $SH_PATH multifocus on", 30)
            2 -> RouteBackends.run("sh $SH_PATH multifocus off", 30)
            else -> Pair(0, "")
        }
    }

    /**
     * Tulis peta pilihan (paket per tujuan) dan nyalakan pembantu.
     * Kelompok kosong tidak ditulis; bila kedua kelompok kosong,
     * pembantu dimatikan. Kelompok kedua (gabungan Bluetooth /
     * headset kabel) ditulis di bawah DUA kunci sekaligus — "bt"
     * dan "wired" dengan uid yang sama persis (cara SplitAudio
     * asli: semua baris ditulis bersamaan, pembantu memilih sendiri
     * mengikuti perangkat yang sedang tersambung). Perbaikan
     * 2026-12-10: cara lama menulis SATU kunci yang dipilih saat
     * apply() berjalan membuat peta tertahan di "bt" selamanya bila
     * tidak ada apply() yang berjalan sesudah headset kabel dicolok
     * (proses aplikasi bisa sudah dibunuh Samsung), sehingga rute
     * kabel tidak pernah kebagian. Dengan dua baris, isi peta juga
     * tidak lagi berubah karena colok/cabut.
     */
    fun apply(ctx: Context, prefs: Prefs): Pair<Int, String> {
        var r = deploy(ctx, prefs)
        if (r.first != 0) return r
        val speaker = prefs.audioSplitSpeakerPkgs.sorted()
        val bt = prefs.audioSplitBtPkgs.sorted()
        if (speaker.isEmpty() && bt.isEmpty()) {
            prefs.routeLastMap = ""
            return stopVerified(prefs)
        }
        val sb = StringBuilder()
        if (speaker.isNotEmpty()) sb.append("speaker:").append(speaker.joinToString(",")).append('\n')
        if (bt.isNotEmpty()) {
            val line = bt.joinToString(",")
            sb.append("bt:").append(line).append('\n')
            sb.append("wired:").append(line).append('\n')
        }
        val mapContent = sb.toString()
        // PENJAGA PETA TAK BERUBAH: apply() dipanggil dari banyak
        // jalan (saklar kartu Beranda, sambung ulang ADB, bootstrap
        // layar) — juga saat pilihan pengguna TIDAK berubah sama
        // sekali. Menulis ulang berkas peta pada keadaan itu membuat
        // pembantu membaca ulang petanya dan memasang ulang
        // kebijakan dari nol (putaran utamanya mencabut kebijakan
        // setiap waktu-ubah berkas berubah), sehingga suara yang
        // sedang terputar tersentak tanpa sebab. Bila isinya sama
        // dengan yang terakhir ditulis DAN pembantu masih berjalan,
        // tidak ada yang perlu dilakukan.
        if (mapContent == prefs.routeLastMap && routerPid() != null) {
            return Pair(0, "")
        }
        r = RouteBackends.writeFile(PKGMAP_PATH, mapContent.toByteArray(Charsets.UTF_8), "644", 30)
        if (r.first != 0) return r
        prefs.routeLastMap = mapContent
        applyMultiFocusConsent(ctx, prefs)
        return RouteBackends.run("sh $SH_PATH startmap", 30)
    }

    /** Matikan pembantu; kebijakannya tercabut bersama prosesnya. */
    fun stop(): Pair<Int, String> = RouteBackends.run("sh $SH_PATH stop", 20)

    /**
     * Sabuk pengaman jalur mati: kosongkan berkas peta paket dan
     * hapus berkas peta uid di HP. Pembantu mengawasi waktu ubah
     * plaroute.map dan membaca ulang petanya sendiri — peta yang
     * kosong/hilang membuatnya mencabut semua aturannya sendiri.
     * Jadi pembantu yang LOLOS dari perintah bunuh pun berhenti
     * memisahkan suara. Pilihan pengguna di Prefs tidak disentuh;
     * apply() berikutnya menulis ulang kedua berkas dari Prefs.
     * Kegagalan di sini ditelan: fungsi ini hanya pengaman.
     */
    private fun clearMapFiles() {
        try { RouteBackends.writeFile(PKGMAP_PATH, ByteArray(0), "644", 20) } catch (_: Throwable) {}
        try { RouteBackends.run("rm -f $MAP_PATH", 20) } catch (_: Throwable) {}
    }

    private fun adbPairedSafe(): Boolean = try { RouteAdb.paired() } catch (_: Throwable) { false }

    /** Pid pembantu sesudah perintah berhenti, ditunggu sebentar:
     * proses yang dibunuh bisa perlu waktu sesaat untuk benar-benar
     * hilang dari daftar proses. Null = sudah tidak ada. */
    private fun pidAfterStopWait(): Int? {
        var pid = routerPid()
        var tries = 0
        while (pid != null && tries < 6) {
            try { Thread.sleep(350) } catch (_: InterruptedException) { break }
            pid = routerPid()
            tries++
        }
        return pid
    }

    /**
     * Matikan pembantu DENGAN verifikasi (perbaikan 2026-12-10,
     * Temuan 2 penyelidikan Pemisah Suara). Cara lama: hasil stop()
     * tidak pernah diperiksa — bila backend sedang putus, perintah
     * berhenti terbuang diam-diam (kode -2 "no_backend") sementara
     * pengguna diberi tahu pemisahan sudah mati, padahal pembantu
     * terus berjalan. Kini:
     * 1. Peta di HP dikosongkan lebih dulu (sabuk pengaman di atas).
     * 2. Perintah berhenti dijalankan; hasilnya DIPERIKSA.
     * 3. Bila gagal dan ADB sudah berpasangan, sambungan dipulihkan
     *    diam-diam (RouteAdb.ensure) lalu berhenti diulangi sekali.
     * 4. Keberhasilan hanya diklaim bila pid pembantu terbukti
     *    sudah tidak ada; selain itu kode gagal dikembalikan apa
     *    adanya supaya pemanggil bisa berkata jujur.
     * routeLastMap selalu dikosongkan di akhir: sesudah jalur mati,
     * apply() berikutnya tidak boleh menganggap peta di HP masih
     * sama dengan pilihan pengguna. Semua fungsi memblokir —
     * panggil dari benang latar.
     */
    fun stopVerified(prefs: Prefs): Pair<Int, String> {
        clearMapFiles()
        var r = stop()
        if (r.first != 0 && adbPairedSafe()) {
            val reconnected = try { RouteAdb.ensure(15_000) } catch (_: Throwable) { false }
            if (reconnected) {
                clearMapFiles()
                r = stop()
            }
        }
        if (r.first == 0 && pidAfterStopWait() != null) {
            // Perintahnya mengaku berhasil tetapi prosesnya masih
            // terbaca: coba sekali lagi, lalu nilai dengan jujur.
            clearMapFiles()
            r = stop()
            if (r.first == 0 && pidAfterStopWait() != null) {
                r = Pair(-6, "router_still_alive")
            }
        }
        prefs.routeLastMap = ""
        return r
    }

    /** Pid pembantu yang sedang berjalan, atau null. */
    fun routerPid(): Int? {
        val r = RouteBackends.run("sh $SH_PATH status", 20)
        if (r.first != 0) return null
        val m = Regex("pid=(\\d+)").find(r.second) ?: return null
        return m.groupValues[1].toIntOrNull()
    }

    /** Keadaan putar sekarang: uid -> jenis perangkat keluaran yang terbaca (-1 = tidak terbaca). */
    fun playState(): Map<Int, Int> {
        val r = RouteBackends.run("sh $SH_PATH playstate", 30)
        if (r.first != 0) return emptyMap()
        val out = HashMap<Int, Int>()
        for (line in r.second.lineSequence()) {
            val p = line.trim().split(Regex("\\s+"))
            if (p.size == 3 && p[0] == "PLAY") {
                val uid = p[1].toIntOrNull(); val dev = p[2].toIntOrNull()
                if (uid != null && dev != null) out[uid] = dev
            }
        }
        return out
    }
}
