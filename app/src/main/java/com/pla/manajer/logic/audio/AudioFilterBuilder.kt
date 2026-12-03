package com.pla.manajer.logic.audio

import com.pla.manajer.databinding.ActivityAudioEditorBinding

/**
 * Pembangun rantai filter FFmpeg editor audio.
 *
 * SATU fungsi ini dipakai BAIK oleh pratinjau (AudioPreviewManager) MAUPUN
 * oleh penyimpanan/ekspor (AudioProcessHelper lewat AudioEditorActivity),
 * sehingga hasil simpan selalu sama dengan yang didengar saat menyunting.
 *
 * Perbaikan ronde ini:
 * - Mastering & Limiter SEBELUMNYA tidak dibaca sama sekali di sini
 *   (slider digeser sampai 70 pun bunyi tidak berubah). Sekarang terhubung.
 * - Gema (Reverb) SEBELUMNYA tidak dibaca sama sekali di jalur ini; di jalur
 *   lama (AudioEngineHelper) ia diaproksimasi SATU pantulan aecho berjeda
 *   500-1000 ms — itulah bunyi "tenggelam seperti kipas". Sekarang Gema
 *   memakai banyak pantulan pendek berjenjang (early reflections) dengan
 *   peredaman frekuensi tinggi, suara asli tetap di depan.
 * - Eko punya saklarnya SENDIRI (cbEchoAktif), Gema saklarnya SENDIRI
 *   (cbReverbAktif); keduanya tidak menumpang pengolahan yang sama.
 * - Kontrol yang sebelumnya mati kini terhubung: AGC, attack/release
 *   kompresor, lebar stereo, Stereo Pro (enhancer & widener), karakter
 *   vokal (doubler, whisper, breath control, auto-tune), Radio.
 * - Alat BARU (belum pernah ada): Noise Gate, Karaoke (kurangi vokal),
 *   Tukar Kanal Kiri-Kanan.
 */
object AudioFilterBuilder {

    /** Preset ruangan mastering (butir 10b) — indeks sama dengan spinner. */
    val MASTERING_ROOMS = arrayOf(
        "Tanpa Ruangan",
        "Studio Kecil",
        "Ruang Sedang",
        "Aula Besar",
        "Katedral"
    )

    fun buildFilters(
        b: ActivityAudioEditorBinding,
        sourceSampleRate: Int,
        customEffectFilter: String,
        masteringRoom: Int = 0
    ): List<String> {
        val filters = mutableListOf<String>()

        if (b.cbTabSpeed.isChecked) {
            val tempo = (b.seekTempo.progress + 50) / 100f
            filters.add("atempo=$tempo")
            val semis = (b.seekPitch.progress - 50) / 10f
            if (semis != 0f) {
                val factor = Math.pow(2.0, semis / 12.0)
                if (com.pla.manajer.util.FfmpegCaps.RUBBERBAND) {
                    filters.add("rubberband=pitch=$factor")
                } else {
                    // Padanan 32-bit (FFmpeg 4.4 tanpa rubberband): geser
                    // nada lewat laju sampel lalu pulihkan durasi dengan
                    // atempo — karakter hasil setara untuk rentang kecil.
                    val shiftedRate = (sourceSampleRate * factor).toInt().coerceAtLeast(1000)
                    filters.add("asetrate=$shiftedRate,atempo=${1.0 / factor},aresample=$sourceSampleRate")
                }
            }
        }

        if (b.cbTabEq.isChecked) {
            val vol = b.seekVolume.progress / 100f
            if (vol != 1f) filters.add("volume=$vol")
            // EQ PROFESIONAL (penalaan ulang): sebelumnya setiap pita
            // memakai width_type=h width=2 — lebar pita 2 Hz! Itu lonjakan
            // resonansi sangat sempit (Q belasan di pita bass) sehingga
            // bass terasa kasar dan menonjol tidak wajar. Sekarang lebar
            // pita dinyatakan sebagai Q per pita sesuai karakter
            // frekuensinya: pita terendah paling lebar & lembut (31 Hz
            // untuk rumble panjang bergetar, Q 0.7), 44 Hz Q 0.85
            // (memanjangkan bass), 60 Hz Q 1.0 (halus sedikit panjang),
            // naik bertahap ke tengah lalu melandai lagi di atas —
            // transisi antar pita tumpang tindih mulus tanpa lompatan.
            // Gain kini (progress-15) x 1 dB: rentang tetap +/-15 dB
            // tetapi langkahnya 1 dB (sebelumnya 1,5 dB) agar perubahan
            // bertahap halus di seluruh rentang penggeser (penggeser di
            // layout kini max=30, tengah=15).
            val eqFreqs = intArrayOf(31, 44, 60, 80, 150, 250, 360, 460, 700, 900, 1500, 2500, 4000, 6000, 8000, 12000)
            val eqQ = floatArrayOf(0.7f, 0.85f, 1.0f, 1.1f, 1.2f, 1.3f, 1.4f, 1.4f, 1.4f, 1.4f, 1.3f, 1.2f, 1.1f, 1.0f, 1.0f, 0.9f)
            val eqBars = arrayOf(b.eq31, b.eq44, b.eq60, b.eq80, b.eq150, b.eq250, b.eq360, b.eq460, b.eq700, b.eq900, b.eq1500, b.eq2500, b.eq4000, b.eq6000, b.eq8000, b.eq12000)
            val eqParts = mutableListOf<String>()
            var anyEqBoost = false
            for (i in eqFreqs.indices) {
                val gain = (eqBars[i].progress - 15) * 1.0f
                if (gain > 0f) anyEqBoost = true
                if (gain != 0f) eqParts.add("equalizer=f=${eqFreqs[i]}:width_type=q:width=${eqQ[i]}:g=$gain")
            }
            if (eqParts.isNotEmpty()) filters.add(eqParts.joinToString(","))

            // MASTERING: rantai penguat mastering — kompresor lembut +
            // makeup gain bertingkat + pilihan ruangan. Nilai 70 kini
            // menghasilkan perubahan yang nyata (dulu slider ini mati).
            val master = b.seekMaster.progress
            if (master > 0) {
                val m = master / 100f
                val threshold = 0.9 - 0.5 * m            // 0.90 .. 0.40
                val makeupDb = (m * 8).toInt()           // 0 .. +8 dB
                filters.add("acompressor=threshold=$threshold:ratio=${2 + (m * 3).toInt()}:attack=15:release=250:makeup=1")
                if (makeupDb > 0) filters.add("volume=${makeupDb}dB")
                // Pilihan ruangan mastering: pantulan awal sangat halus.
                when (masteringRoom) {
                    1 -> filters.add("aecho=0.85:0.25:25|45:0.18|0.10")
                    2 -> filters.add("aecho=0.85:0.30:45|80|120:0.22|0.14|0.08")
                    3 -> filters.add("aecho=0.85:0.35:80|140|210:0.26|0.17|0.10")
                    4 -> filters.add("aecho=0.85:0.40:120|210|320:0.30|0.20|0.12")
                }
            }
            // LIMITER: saklar kekuatannya sendiri, kini benar-benar terhubung.
            val limiter = b.seekLimiter.progress
            if (limiter > 0) {
                val limit = 0.99 - (limiter / 100f) * 0.29   // 0.99 .. 0.70
                filters.add("alimiter=limit=$limit:attack=5:release=50")
            } else if (anyEqBoost || b.seekMaster.progress > 0 || vol > 1f) {
                // PERLINDUNGAN UJUNG RANTAI OTOMATIS: bila ada dorongan
                // gain (EQ/mastering/volume) tetapi penggeser limiter
                // pengguna di nol, pasang limiter pengaman lembut
                // (0.95, attack cepat, release halus) agar bass yang
                // didorong tinggi tetap panjang dan halus — tidak pecah
                // dan tidak terpotong kasar. Bila pengguna mengatur
                // limiternya sendiri, limiter itulah perlindungannya.
                filters.add("alimiter=limit=0.95:attack=5:release=80:level=false")
            }
        }

        if (b.cbTabStereo.isChecked) {
            val pan = b.seekPanning.progress - 100
            if (pan != 0) filters.add("pan=stereo|c0=c0*${if (pan < 0) 1 + pan / 100f else 1f}|c1=c1*${if (pan > 0) 1 - pan / 100f else 1f}")
            // Lebar stereo (dulu mati): extrastereo mempertegas perbedaan kanal.
            val width = b.seekStereo.progress
            if (width > 0) filters.add("extrastereo=m=${1 + width / 100f}")
            // Alat BARU: Tukar Kanal Kiri-Kanan.
            if (b.cbSwapChannels.isChecked) filters.add("pan=stereo|c0=c1|c1=c0")
        }

        if (b.cbTabStereoPro.isChecked) {
            if (b.cbStereoEnhancer.isChecked) {
                val inten = b.seekEnhancerIntensity.progress
                if (inten > 0) filters.add("extrastereo=m=${1 + inten / 100f}")
            }
            if (b.cbStereoWidener.isChecked) {
                val mid = b.seekWidenerMid.progress / 100f
                val side = b.seekWidenerSide.progress / 100f
                filters.add("stereotools=mlev=$mid:slev=$side")
            }
        }

        if (b.cbTabLoudness.isChecked) {
            if (b.cbNormalizeLufs.isChecked) filters.add("loudnorm=I=-14:LRA=11:TP=-1.5")
            if (b.cbNormalizePeak.isChecked) filters.add("loudnorm=I=-14:TP=-1.5:linear=true")
            // AGC (dulu mati): penyeimbang dinamis dynaudnorm.
            if (b.cbAgc.isChecked) filters.add("dynaudnorm=f=150:g=15:p=0.9")
        }

        if (b.cbTabDinamika.isChecked) {
            if (b.cbCompressor.isChecked) {
                val thresh = b.seekCompThreshold.progress - 50
                val ratio = b.seekCompRatio.progress / 10f + 1
                val attack = (b.seekCompAttack.progress * 2).coerceIn(1, 200)
                val release = (b.seekCompRelease.progress * 10).coerceIn(50, 1000)
                filters.add("acompressor=threshold=${thresh}dB:ratio=$ratio:attack=$attack:release=$release")
            }
            // Alat BARU: Noise Gate (gerbang kebisingan).
            if (b.cbGate.isChecked) filters.add("agate=threshold=0.02:ratio=4:attack=5:release=120")
        }

        if (b.cbTabResample.isChecked) {
            filters.add("aresample=${b.spinnerResampleRate.selectedItem}")
        }

        if (b.cbTabVokal.isChecked) {
            if (b.cbChorus.isChecked) filters.add("chorus=0.7:0.9:55:0.4:0.25:2")
            if (b.cbDeEsser.isChecked) filters.add("deesser=i=0.5:m=0.5:f=0.5")
            // Karakter vokal (dulu semuanya mati):
            if (b.cbVocalDoubler.isChecked) filters.add("aecho=0.85:0.35:28:0.30")
            if (b.cbWhisper.isChecked) filters.add("highpass=f=1200,lowpass=f=7500,volume=1.4")
            if (b.cbBreathControl.isChecked) filters.add("agate=threshold=0.015:ratio=3:attack=3:release=90")
            // Alat BARU: Karaoke (kurangi vokal di tengah).
            if (b.cbKaraoke.isChecked) filters.add("pan=stereo|c0=c0-c1|c1=c1-c0")
        }

        if (b.cbTabEfekSpesial.isChecked) {
            if (b.cbRobotVoice.isChecked) filters.add("aphaser=in_gain=0.4")
            if (b.cbChipmunk.isChecked) filters.add("asetrate=44100*1.5,atempo=0.667")
            if (b.cbDeepVoice.isChecked) filters.add("asetrate=44100*0.8,atempo=1.25")
            if (b.cbTelephone.isChecked) filters.add("highpass=f=300,lowpass=f=3000")
            if (b.cbRadio.isChecked) filters.add("highpass=f=400,lowpass=f=3400,volume=1.3,acompressor=threshold=0.5:ratio=4")
            if (b.cb8DAudio.isChecked) filters.add("apulsator=hz=0.125")
        }

        if (b.cbTabEchoReverb.isChecked) {
            // EKO — saklar SENDIRI (cbEchoAktif). Algoritmanya TIDAK diubah
            // (aecho dengan jeda & umpan balik dari penggesernya).
            if (b.cbEchoAktif.isChecked) {
                val delay = b.seekEchoDelay.progress
                val feedback = b.seekEchoFeedback.progress / 100f
                if (delay > 0 && feedback > 0) filters.add("aecho=0.8:0.9:${delay / 1000f}:$feedback")
            }
            // GEMA (Reverb) — saklar SENDIRI (cbReverbAktif), pengolahan
            // SENDIRI: banyak pantulan pendek berjenjang mengikuti ukuran
            // ruangan + peredaman (lowpass) mengikuti kelembutan. Suara asli
            // (dry) tetap paling depan lewat in_gain 0.9.
            if (b.cbReverbAktif.isChecked) {
                val room = b.seekReverbRoom.progress          // 0..100
                val damp = b.seekReverbDamping.progress       // 0..100
                if (room > 0) {
                    val base = 20 + room * 1.6                    // 20..180 ms pantulan pertama
                    val d1 = base.toInt()
                    val d2 = (base * 1.7).toInt()
                    val d3 = (base * 2.6).toInt()
                    val d4 = (base * 3.9).toInt()
                    val wet = 0.15 + (room / 100f) * 0.35
                    filters.add("aecho=0.9:$wet:$d1|$d2|$d3|$d4:0.45|0.32|0.22|0.13")
                    val cutoff = 9000 - (damp * 60)               // 9000..3000 Hz
                    filters.add("lowpass=f=$cutoff")
                }
            }
        }

        val fadeIn = b.seekFadeIn.progress
        val fadeOut = b.seekFadeOut.progress
        if (fadeIn > 0) filters.add("afade=t=in:st=0:d=$fadeIn")
        if (fadeOut > 0) filters.add("afade=t=out:st=9999:d=$fadeOut")

        if (b.cbNoiseReduction.isChecked) filters.add("afftdn=nf=-20")
        if (b.cbHighPass.isChecked) filters.add("highpass=f=80")
        // Penghapus Hening Otomatis: SUDAH ADA di UI sejak lama tetapi
        // sebelumnya tidak pernah dibaca di sini (mati). Kini terhubung.
        if (b.cbSilenceRemove.isChecked) filters.add("silenceremove=start_periods=1:start_threshold=-50dB:start_silence=0.5:stop_periods=1:stop_threshold=-50dB:stop_silence=0.5")
        if (b.cbDeClick.isChecked) filters.add("adeclick")
        // Alat BARU: Pengurang Dengung & Desis — takik listrik 50/100 Hz
        // (dengung) + penekan desis spektral.
        if (b.cbHumRemover.isChecked) {
            filters.add("bandreject=f=50:width_type=h:width=10")
            filters.add("bandreject=f=100:width_type=h:width=10")
            filters.add("afftdn=nf=-25")
        }

        if (customEffectFilter.isNotEmpty()) filters.add(customEffectFilter)
        return filters
    }

    /**
     * Grafik multiband 3-pita. Dulu pratinjau dan penyimpanan memakai DUA
     * implementasi berbeda (di kelas ini vs AudioEngineHelper) sehingga
     * hasil simpan bisa berbeda dari pratinjau; sekarang SATU implementasi
     * ini dipakai keduanya.
     */
    /**
     * Grafik Crossover 4-Way. Sinyal (sesudah filter sederhana lain)
     * dipecah 4 way dengan kaskade lowpass/highpass Butterworth: setiap
     * tepi potong memakai DUA biquad yang sama berurutan (orde 4,
     * -6 dB tepat di titik potong, fase saling meniadakan saat
     * dicampur) — itulah perilaku Linkwitz-Riley. Tiap way lalu diberi
     * gain/bisu sendiri dan semuanya dicampur kembali dengan amix.
     *
     * Cara ini dipakai di KEDUA build FFmpeg (8.1 arm64 dan 4.4 32-bit)
     * karena hanya memakai asplit/lowpass/highpass/volume/amix yang
     * terbukti ada di keduanya. Filter `acrossover` sebenarnya juga ada
     * di kedua build (terverifikasi dari libavfilter.so masing-masing),
     * tetapi ia mempartisi pita tanpa tumpang tindih dan tidak memberi
     * tepi bebas per way seperti spesifikasi (Way 1 sampai 150 Hz
     * sementara Way 2 mulai 60 Hz), jadi tidak dipakai.
     *
     * Bila crossover nonaktif, fungsi ini tidak dipanggil sama sekali
     * dan rantai audio persis seperti sebelumnya.
     */
    fun buildCrossoverFilterGraph(simpleFilters: List<String>, cfg: CrossoverConfig): String {
        fun vol(way: Int): String = when {
            cfg.mutes[way] -> ",volume=0"
            cfg.gainsDb[way] != 0 -> ",volume=${cfg.gainsDb[way]}dB"
            else -> ""
        }
        val prefix = if (simpleFilters.isEmpty()) "" else simpleFilters.joinToString(",") + ","
        return "[0:a]${prefix}asplit=4[x1][x2][x3][x4];" +
            "[x1]highpass=f=20,lowpass=f=${cfg.subTop},lowpass=f=${cfg.subTop}${vol(0)}[xo1];" +
            "[x2]highpass=f=${cfg.bassLow},highpass=f=${cfg.bassLow},lowpass=f=${cfg.bassTop},lowpass=f=${cfg.bassTop}${vol(1)}[xo2];" +
            "[x3]highpass=f=${cfg.midLow},highpass=f=${cfg.midLow},lowpass=f=${cfg.midTop},lowpass=f=${cfg.midTop}${vol(2)}[xo3];" +
            "[x4]highpass=f=${cfg.trebleLow},highpass=f=${cfg.trebleLow},lowpass=f=16000${vol(3)}[xo4];" +
            "[xo1][xo2][xo3][xo4]amix=inputs=4[xo_out]"
    }

    fun buildMultibandFilterGraph(simpleFilters: List<String>, intensity: Int): String {
        val th = (0.3 - (intensity / 100.0) * 0.25).coerceAtLeast(0.05)
        val comp = "acompressor=threshold=$th:ratio=4:attack=20:release=250"
        val prefix = if (simpleFilters.isEmpty()) "" else simpleFilters.joinToString(",") + ","
        return "[0:a]${prefix}asplit=3[mb_lo][mb_mi][mb_hi];" +
            "[mb_lo]lowpass=f=200,$comp[mb_lo2];" +
            "[mb_mi]highpass=f=200,lowpass=f=2000,$comp[mb_mi2];" +
            "[mb_hi]highpass=f=2000,$comp[mb_hi2];" +
            "[mb_lo2][mb_mi2][mb_hi2]amix=inputs=3[mb_out]"
    }
}
