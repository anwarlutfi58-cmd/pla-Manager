package com.pla.manajer.util

import java.util.Base64

/**
 * Logika murni untuk menjalankan perintah lewat sambungan ADB bawaan:
 * menempelkan penanda kode hasil di akhir keluaran dan menulis berkas ke
 * HP lewat potongan base64.
 *
 * Diadaptasi dari ShellCmd.kt milik proyek SplitAudio (MIT,
 * https://github.com/monarchsofchaos004-gif/splitaudio).
 */
object RouteShellCmd {
    /** Panjang satu potongan base64 dalam satu perintah shell. */
    const val CHUNK = 3000
    private val SAFE_PATH = Regex("^/[A-Za-z0-9_./-]+$")

    /** Perintah ditambah penanda kode hasil di akhir keluarannya. */
    fun withRc(cmd: String): String = "$cmd; echo \"__rc=\$?\""

    /** Ambil kode hasil dari keluaran; -5 = penanda tidak ditemukan. */
    fun parseRc(out: String): Pair<Int, String> {
        val i = out.lastIndexOf("__rc=")
        if (i < 0) return Pair(-5, out)
        val rc = out.substring(i + 5).trim().takeWhile { it.isDigit() }.toIntOrNull() ?: return Pair(-5, out)
        return Pair(rc, out.substring(0, i))
    }

    /**
     * Daftar perintah untuk menulis [data] ke [path]: potongan base64
     * ditambahkan ke path.b64, lalu didekode ke path.new, chmod, dan
     * diganti nama (program yang sedang berjalan masih memegang berkas
     * lama, jadi tidak boleh ditimpa di tempat).
     */
    fun writeFileCmds(path: String, data: ByteArray, mode: String = "644", chunk: Int = CHUNK): List<String> {
        require(SAFE_PATH.matches(path)) { "unsafe path" }
        require(mode.matches(Regex("^[0-7]{3}$")))
        val b64 = Base64.getEncoder().encodeToString(data)
        val cmds = ArrayList<String>()
        cmds += ": > $path.b64"
        var i = 0
        while (i < b64.length) {
            val part = b64.substring(i, minOf(b64.length, i + chunk))
            cmds += "printf %s '$part' >> $path.b64"
            i += chunk
        }
        cmds += "base64 -d $path.b64 > $path.new && chmod $mode $path.new && mv -f $path.new $path; r=\$?; rm -f $path.b64 $path.new; [ \$r = 0 ]"
        return cmds
    }
}
