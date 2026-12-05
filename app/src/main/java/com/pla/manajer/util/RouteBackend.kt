package com.pla.manajer.util

import android.content.pm.PackageManager
import rikka.shizuku.Shizuku
import java.io.BufferedReader
import java.io.InputStreamReader

/**
 * Bagaimana aplikasi mendapatkan "identitas shell" (pembantu Pemisah
 * Suara Mode Lanjutan membutuhkan hak shell untuk memasang aturan
 * keluaran suara per aplikasi). Dua jalan: Shizuku bila ada dan
 * diizinkan, kalau tidak ADB bawaan (sambungan ADB ke HP sendiri).
 *
 * Diadaptasi dari Backend.kt + ShizukuBackend.kt + AdbBackend.kt milik
 * proyek SplitAudio (MIT, https://github.com/monarchsofchaos004-gif/splitaudio).
 * run() mengembalikan (kode hasil, keluaran); kode negatif: -2 backend
 * belum bisa dipakai, -1 habis waktu, -3 pengecualian, -4 sambungan
 * ADB terputus.
 */
interface RouteBackend {
    val name: String
    /** Backend-nya sendiri hidup/tersambung (Shizuku = layanan jalan; ADB = tersambung). */
    fun alive(): Boolean
    /** Backend ini sekarang bisa dipakai (Shizuku = izin diberikan; ADB = sudah berpasangan). */
    fun granted(): Boolean
    fun run(cmd: String, timeoutSec: Int = 30, stdin: ByteArray? = null): Pair<Int, String>

    /** Tulis data ke path di HP (.new dulu lalu ganti nama). */
    fun writeFile(path: String, data: ByteArray, mode: String = "644", timeoutSec: Int = 20): Pair<Int, String> =
        run("cat > $path.new && chmod $mode $path.new && mv -f $path.new $path", timeoutSec, data)
}

object ShizukuRouteBackend : RouteBackend {
    const val REQ = 4101
    override val name = "Shizuku"
    override fun alive(): Boolean = try { Shizuku.pingBinder() } catch (_: Throwable) { false }
    override fun granted(): Boolean = try { alive() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED } catch (_: Throwable) { false }
    fun request() { try { if (alive() && !granted()) Shizuku.requestPermission(REQ) } catch (_: Throwable) {} }
    fun installed(pkg: android.content.pm.PackageManager): Boolean = try {
        pkg.getPackageInfo("moe.shizuku.privileged.api", 0); true
    } catch (_: Throwable) { false }

    private fun newProcess(cmd: String): Process {
        // newProcess adalah metode tersembunyi Shizuku; dipanggil lewat refleksi.
        val m = Shizuku::class.java.getDeclaredMethod("newProcess", Array<String>::class.java, Array<String>::class.java, String::class.java)
        m.isAccessible = true
        return m.invoke(null, arrayOf("sh", "-c", cmd), null, null) as Process
    }

    override fun run(cmd: String, timeoutSec: Int, stdin: ByteArray?): Pair<Int, String> {
        if (!granted()) return Pair(-2, if (alive()) "not_granted" else "shizuku_dead")
        return try {
            val p = newProcess(cmd)
            if (stdin != null) { p.outputStream.use { it.write(stdin); it.flush() } } else p.outputStream.close()
            val sb = StringBuilder()
            val t = Thread { try { BufferedReader(InputStreamReader(p.inputStream)).use { r -> var l = r.readLine(); while (l != null && sb.length < 16384) { sb.append(l).append('\n'); l = r.readLine() } } } catch (_: Exception) {} }
            t.isDaemon = true; t.start()
            val deadline = System.currentTimeMillis() + timeoutSec * 1000L; var rc: Int? = null
            while (System.currentTimeMillis() < deadline) { try { rc = p.exitValue(); break } catch (_: Exception) { Thread.sleep(100) } }
            if (rc == null) try { p.destroy() } catch (_: Exception) {}
            t.join(1500)
            Pair(rc ?: -1, sb.toString())
        } catch (e: Throwable) { Pair(-3, e.javaClass.simpleName + ":" + (e.message ?: "").take(100)) }
    }
}

object AdbRouteBackend : RouteBackend {
    override val name = "ADB"
    override fun alive(): Boolean = RouteAdb.connected()
    override fun granted(): Boolean = RouteAdb.paired()

    private const val STDIN_TMP = "/data/local/tmp/.plaroute_stdin"
    private val stdinLock = Any()

    /** Aliran shell ADB tidak bisa jadi pipa stdin → tulis dulu ke berkas
     * sementara di HP, perintah membaca dari berkas itu. */
    fun wrapStdin(cmd: String, tmp: String): String = "( $cmd ) < $tmp; r=\$?; rm -f $tmp; (exit \$r)"

    override fun run(cmd: String, timeoutSec: Int, stdin: ByteArray?): Pair<Int, String> {
        if (stdin == null) return RouteAdb.run(cmd, timeoutSec)
        synchronized(stdinLock) {
            val w = RouteAdb.writeFile(STDIN_TMP, stdin)
            if (w.first != 0) return w
            return RouteAdb.run(wrapStdin(cmd, STDIN_TMP), timeoutSec)
        }
    }

    override fun writeFile(path: String, data: ByteArray, mode: String, timeoutSec: Int): Pair<Int, String> =
        RouteAdb.writeFile(path, data, mode)
}

/** Pemilihan backend: yang pertama bisa dipakai (Shizuku dulu, lalu ADB bawaan). */
object RouteBackends {
    fun list(): List<RouteBackend> = listOf(ShizukuRouteBackend, AdbRouteBackend)
    fun current(): RouteBackend? = list().firstOrNull { try { it.granted() } catch (_: Throwable) { false } }
    fun run(cmd: String, timeoutSec: Int = 30, stdin: ByteArray? = null): Pair<Int, String> =
        current()?.run(cmd, timeoutSec, stdin) ?: Pair(-2, "no_backend")
    fun writeFile(path: String, data: ByteArray, mode: String = "644", timeoutSec: Int = 20): Pair<Int, String> =
        current()?.writeFile(path, data, mode, timeoutSec) ?: Pair(-2, "no_backend")
}
