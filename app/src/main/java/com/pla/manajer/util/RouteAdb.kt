package com.pla.manajer.util

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import io.github.muntashirakon.adb.AbsAdbConnectionManager
import io.github.muntashirakon.adb.AdbPairingRequiredException
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.cert.Certificate
import java.security.cert.CertificateFactory
import java.security.spec.PKCS8EncodedKeySpec

/**
 * Pengelola sambungan libadb-android: kunci RSA + sertifikat disimpan di
 * folder privat aplikasi (filesDir, aplikasi lain tidak bisa membaca).
 *
 * Diadaptasi dari Adb.kt (kelas AdbManager) milik proyek SplitAudio (MIT,
 * https://github.com/monarchsofchaos004-gif/splitaudio). Pustaka
 * libadb-android sendiri berlisensi ganda GPL-3.0 / Apache-2.0 dan
 * dipakai di sini di bawah Apache-2.0.
 */
class RouteAdbManager(ctx: Context) : AbsAdbConnectionManager() {
    private val priv: PrivateKey
    private val cert: Certificate

    init {
        setApi(Build.VERSION.SDK_INT)
        setTimeout(15, java.util.concurrent.TimeUnit.SECONDS)
        val kf = File(ctx.filesDir, "plaroute_adbkey.pk8"); val cf = File(ctx.filesDir, "plaroute_adbkey.crt")
        var p: PrivateKey? = null; var c: Certificate? = null
        try {
            if (kf.exists() && cf.exists()) {
                p = KeyFactory.getInstance("RSA").generatePrivate(PKCS8EncodedKeySpec(kf.readBytes()))
                c = CertificateFactory.getInstance("X.509").generateCertificate(cf.inputStream())
            }
        } catch (_: Exception) { p = null; c = null }
        if (p == null || c == null) {
            val kp: KeyPair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
            p = kp.private; c = RouteCertGen.selfSigned(kp, "PlaManajer")
            kf.writeBytes(p.encoded); cf.writeBytes(c.encoded)
            // Kunci baru = pasangan lama tidak berlaku lagi.
            RouteAdb.prefs(ctx).edit().putBoolean("paired", false).apply()
        }
        priv = p!!; cert = c!!
    }

    override fun getPrivateKey(): PrivateKey = priv
    override fun getCertificate(): Certificate = cert
    override fun getDeviceName(): String = "PlaManajer"
}

/**
 * Sambungan ADB aplikasi ini ke adbd HP-nya sendiri (jalur Mode Lanjutan
 * Pemisah Suara, menggantikan Shizuku bila Shizuku tidak ada).
 * run() mengembalikan (kode hasil, keluaran); kode negatif = masalah
 * sambungan: -2 belum berpasangan, -4 tidak tersambung, -1 habis waktu,
 * -5 keluaran tanpa penanda kode hasil, -3 pengecualian.
 *
 * Diadaptasi dari Adb.kt (objek Adb) milik proyek SplitAudio (MIT).
 */
object RouteAdb {
    lateinit var app: Context
    @Volatile private var mgr: RouteAdbManager? = null
    private val connLock = Any()
    @Volatile var lastError = ""

    fun init(c: Context) { app = c.applicationContext }
    fun prefs(c: Context) = c.getSharedPreferences("route_adb", Context.MODE_PRIVATE)

    fun paired(): Boolean = prefs(app).getBoolean("paired", false)
    fun setPaired(v: Boolean) { prefs(app).edit().putBoolean("paired", v).apply() }
    fun manager(): RouteAdbManager = mgr ?: synchronized(connLock) { mgr ?: RouteAdbManager(app).also { mgr = it } }
    fun connected(): Boolean = try { mgr?.isConnected == true } catch (_: Throwable) { false }
    fun secureGranted(): Boolean = app.checkSelfPermission("android.permission.WRITE_SECURE_SETTINGS") == PackageManager.PERMISSION_GRANTED
    fun wirelessDebugOn(): Boolean = try { Settings.Global.getInt(app.contentResolver, "adb_wifi_enabled", 0) == 1 } catch (_: Throwable) { false }
    fun devOptionsOn(): Boolean = try { Settings.Global.getInt(app.contentResolver, Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, 0) == 1 } catch (_: Throwable) { false }

    /** Dengan WRITE_SECURE_SETTINGS, debugging nirkabel bisa dinyalakan
     * sendiri (sistem mematikannya lagi sesudah HP dinyalakan ulang). */
    fun enableWirelessDebug(): Boolean = try {
        if (!secureGranted()) false else Settings.Global.putInt(app.contentResolver, "adb_wifi_enabled", 1)
    } catch (_: Throwable) { false }

    /** Pastikan tersambung (bila perlu nyalakan debugging nirkabel dulu,
     * lalu cari layanan sambungan lewat mDNS). Panggil dari benang latar. */
    fun ensure(timeoutMs: Long = 10_000): Boolean = synchronized(connLock) {
        val m = manager()
        if (m.isConnected) return true
        try { m.disconnect() } catch (_: Throwable) {}
        var t = timeoutMs
        if (!wirelessDebugOn() && enableWirelessDebug()) { Thread.sleep(1500); t += 5000 }
        try {
            m.connectTls(app, t)
            if (m.isConnected) { lastError = ""; true } else { lastError = "not_connected"; false }
        } catch (e: AdbPairingRequiredException) {
            lastError = "pairing_required"; setPaired(false); false
        } catch (e: Throwable) {
            lastError = e.javaClass.simpleName + ":" + (e.message ?: "").take(80); false
        }
    }

    fun disconnect() { try { mgr?.disconnect() } catch (_: Throwable) {} }

    /** Berpasangan (panggil dari benang latar). Sukses = null, gagal = sebabnya. */
    fun pair(host: String, port: Int, code: String): String? = synchronized(connLock) {
        try {
            val m = manager()
            if (m.pair(host, port, code)) { setPaired(true); null } else "rejected"
        } catch (e: Throwable) { e.javaClass.simpleName + ":" + (e.message ?: "").take(80) }
    }

    /** Sesudah tersambung, beri diri sendiri WRITE_SECURE_SETTINGS. */
    fun grantSecure(): Boolean {
        if (secureGranted()) return true
        val r = run("pm grant ${app.packageName} android.permission.WRITE_SECURE_SETTINGS", 20)
        return r.first == 0 && secureGranted()
    }

    /** Jalankan satu perintah shell; sambungan putus dicoba sambung ulang sekali. */
    fun run(cmd: String, timeoutSec: Int = 30): Pair<Int, String> {
        if (!paired()) return Pair(-2, "not_paired")
        var last = Pair(-4, "no_adb")
        for (attempt in 0..1) {
            if (!connected() && !ensure()) return Pair(-4, "no_adb:$lastError")
            try { return exec(cmd, timeoutSec) }
            catch (e: IOException) { last = Pair(-3, "io:" + (e.message ?: "").take(60)); disconnect() }
            catch (e: Throwable) { return Pair(-3, e.javaClass.simpleName + ":" + (e.message ?: "").take(100)) }
        }
        return last
    }

    private fun exec(cmd: String, timeoutSec: Int): Pair<Int, String> {
        val st = manager().openStream("shell:" + RouteShellCmd.withRc(cmd))
        val bo = ByteArrayOutputStream()
        val t = Thread {
            try { val b = ByteArray(4096); while (bo.size() < 16384) { val n = st.read(b, 0, b.size); if (n < 0) break; synchronized(bo) { bo.write(b, 0, n) } } }
            catch (_: IOException) {}
        }
        t.isDaemon = true; t.start(); t.join(timeoutSec * 1000L)
        val done = !t.isAlive
        try { st.close() } catch (_: Throwable) {}
        if (!done) return Pair(-1, synchronized(bo) { bo.toString("UTF-8") }.take(200))
        t.join(500)
        return RouteShellCmd.parseRc(synchronized(bo) { bo.toString("UTF-8") })
    }

    /** Tulis berkas ke path di HP (base64 berpotongan, .new lalu ganti nama). */
    fun writeFile(path: String, data: ByteArray, mode: String = "644"): Pair<Int, String> {
        for (c in RouteShellCmd.writeFileCmds(path, data, mode)) {
            val r = run(c, 20)
            if (r.first != 0) return Pair(r.first, "write_fail ${r.second.trim().take(60)}")
        }
        return Pair(0, "")
    }
}
