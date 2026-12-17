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
 * - Gema (Reverb) kini REVERB KONVOLUSI (impulse response terprogram +
 *   filter afir, lihat ReverbSpec/buildReverbStage) — bukan lagi
 *   pantulan-pantulan aecho terpisah yang berbunyi seperti gua. Eko
 *   diperbaiki satuan milidetiknya (dulu terbagi 1000 sehingga jeda
 *   nyata hanya 0-2 ms) dan menjadi tiga ketukan meluruh berperedaman.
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

    /**
     * Spesifikasi GEMA KONVOLUSI. Gema tidak lagi dibangun dari pantulan
     * aecho terpisah (kesan "gua"); ia kini reverb konvolusi sungguhan
     * seperti mixer/studio: impulse response (IR) ruangan dibuat
     * terprogram — derau stereo yang meluruh eksponensial dengan
     * peredaman frekuensi tinggi — lalu dikonvolusikan ke sinyal lewat
     * filter afir (terverifikasi ADA di libavfilter kedua build:
     * arm64 ffmpeg-kit 8.1.9 dan v7a MobileFFmpeg 4.4, bersama
     * anoisesrc/afade/adelay/amix yang dipakai tahap ini).
     *
     * @param tailSec    panjang ekor gema (detik)
     * @param predelayMs jeda sebelum gema mulai (ms) — memisahkan gema
     *                   dari suara asli agar asli tetap di depan & jernih
     * @param irLowpassHz peredaman frekuensi tinggi IR (Hz): makin
     *                   rendah, ekor makin lembut/gelap (ruang besar)
     * @param wet        bobot aliran basah pada campuran akhir (dry=1)
     */
    data class ReverbSpec(
        val tailSec: Double,
        val predelayMs: Int,
        val irLowpassHz: Int,
        val wet: Float,
        val label: String
    )

    /** Spec dari penggeser Gema tab Echo & Reverb (room & damp 0..100). */
    fun reverbSpecFromSliders(room: Int, damp: Int): ReverbSpec {
        val tail = 0.4 + (room / 100.0) * 2.6            // 0.4 .. 3.0 detik
        val predelay = 8 + (room * 0.35).toInt()         // 8 .. 43 ms
        val lp = 9000 - damp * 55                        // 9000 .. 3500 Hz
        val wet = 0.15f + room * 0.0035f                 // 0.15 .. 0.50
        return ReverbSpec(tail, predelay, lp, wet, "Penggeser Gema")
    }

    /** Spec dari preset ruangan mastering (indeks sama MASTERING_ROOMS). */
    fun reverbSpecForMasteringRoom(roomIndex: Int): ReverbSpec? = when (roomIndex) {
        1 -> ReverbSpec(0.9, 12, 7500, 0.22f, "Studio Kecil")
        2 -> ReverbSpec(1.6, 20, 6500, 0.28f, "Ruang Sedang")
        3 -> ReverbSpec(2.6, 32, 5200, 0.34f, "Aula Besar")
        4 -> ReverbSpec(3.8, 45, 4200, 0.40f, "Katedral")
        else -> null
    }

    /**
     * Tahap grafik reverb konvolusi, ditempel SESUDAH rantai utama.
     * [inLabel] = label aliran hasil rantai sebelumnya ("0:a" bila
     * rantai kosong, "chain_out"/"mb_out"/"xo_out" bila ada). Hasil
     * akhir berlabel [rv_out]. Struktur:
     * - aliran masuk dipecah: dry apa adanya + jalur basah ber-predelay
     *   yang dibatasi pita 220-7200 Hz (gema tidak mengotori sub-bass
     *   dan desis atas),
     * - IR dibuat dari anoisesrc: derau putih sepanjang ekor dengan
     *   fade-out eksponensial (peluruhan alami rapat, tanpa pantulan
     *   terpisah) + lowpass peredaman + highpass 100 Hz,
     * - afir mengonvolusikan jalur basah dengan IR (dry afir = gain
     *   masukan, wet = gain keluaran; keluaran afir MURNI basah),
     * - dry + basah dicampur amix (dry bobot 1, basah bobot spec),
     *   diakhiri limiter pengaman agar konvolusi tidak memuncak.
     * Dipakai IDENTIK oleh pratinjau dan ekspor.
     */
    fun buildReverbStage(inLabel: String, spec: ReverbSpec, sampleRate: Int): String {
        val sr = if (sampleRate > 0) sampleRate else 44100
        val tail = String.format(java.util.Locale.US, "%.2f", spec.tailSec)
        val wet = String.format(java.util.Locale.US, "%.2f", spec.wet.toDouble())
        val makeup = String.format(java.util.Locale.US, "%.2f", 1.0 + spec.wet)
        return "[$inLabel]asplit=2[rv_dry][rv_in];" +
            "[rv_in]adelay=delays=${spec.predelayMs}:all=1,highpass=f=220,lowpass=f=7200[rv_pre];" +
            "anoisesrc=color=white:duration=$tail:sample_rate=$sr:amplitude=0.85," +
            "afade=t=out:st=0:d=$tail:curve=exp,lowpass=f=${spec.irLowpassHz},highpass=f=100[rv_ir];" +
            "[rv_pre][rv_ir]afir=dry=1:wet=5[rv_wet];" +
            // amix di KEDUA build menormalkan bobot dengan jumlahnya
            // (4.4 selalu; 8.1 bawaan normalize=1) sehingga dry menjadi
            // 1/(1+wet); volume (1+wet) sesudahnya mengembalikan dry ke
            // 1.0 persis. Opsi normalize TIDAK ditulis: ia belum ada
            // di FFmpeg 4.4 dan akan menggagalkan grafik di C30.
            "[rv_dry][rv_wet]amix=inputs=2:weights='1 $wet':duration=first,volume=$makeup," +
            "alimiter=limit=0.95:attack=5:release=80:level=false[rv_out]"
    }

    /**
     * Tahap grafik Vinyl Crackle (suara permukaan piringan hitam).
     * Kotak ini SEBELUMNYA MATI TOTAL — dan memang tidak bisa dibuat di
     * rantai serial karena butuh SUMBER derau yang dicampurkan. Kini
     * tahap grafik seperti Gema: derau merah muda (pink noise, karakter
     * desis permukaan vinyl) dibatasi pita 1500-6500 Hz pada level
     * sangat rendah dicampur di bawah sinyal asli. Hasil [vc_out].
     * Dipakai identik oleh pratinjau dan ekspor.
     */
    fun buildVinylStage(inLabel: String, sampleRate: Int): String {
        val sr = if (sampleRate > 0) sampleRate else 44100
        return "anoisesrc=color=pink:duration=3600:sample_rate=$sr:amplitude=0.5," +
            "highpass=f=1500,lowpass=f=6500,volume=0.05[vc_noise];" +
            // amix menormalkan dua masukan menjadi separuh-separuh
            // di kedua build; volume=2 mengembalikan sinyal asli utuh.
            "[$inLabel][vc_noise]amix=inputs=2:duration=first,volume=2[vc_out]"
    }

    fun buildFilters(
        b: ActivityAudioEditorBinding,
        sourceSampleRate: Int,
        customEffectFilter: String,
        masteringRoom: Int = 0,
        durationSec: Double = 0.0
    ): List<String> {
        val filters = mutableListOf<String>()

        if (b.cbTabSpeed.isChecked) {
            val tempo = (b.seekTempo.progress + 50) / 100f
            // Tempo tepat 1.0 = tanpa perubahan: atempo TIDAK ditambahkan
            // sama sekali (dulu tetap ditambahkan sehingga sinyal tetap
            // melewati pengolahan WSOLA walau pengguna tidak mengubah
            // apa pun — nilai netral penggeser tidak boleh berpengaruh).
            if (tempo != 1.0f) filters.add("atempo=$tempo")
            val semis = (b.seekPitch.progress - 50) / 10f
            if (semis != 0f) {
                val factor = Math.pow(2.0, semis / 12.0)
                if (com.pla.manajer.util.RubberbandRuntime.isAvailable()) {
                    // MUTU NADA (keluhan awal: hasil ubah nada tidak
                    // bersih & loyo) — formant dipertahankan dan
                    // pitchq=quality agar karakter suara tidak berubah
                    // dan tenaga tidak turun.
                    //
                    // PERBAIKAN GEMA-DI-DALAM-NADA (keluhan: menaikkan
                    // nada membuat bunyi MENGGEMA seperti di aula, dan
                    // gema membesar mengikuti geseran — terbukti dengan
                    // UJI NYATA di FFmpeg 8.1.2, BUKAN dari Mastering:
                    // pada skenario hanya tab ini yang menyala, grafik
                    // hanya memuat rubberband ini sendiri, jadi gemanya
                    // memang lahir di dalam alat nada). Susunan lama
                    // (window=long + smoothing=on + transients=mixed)
                    // mengoles bunyi melewati jeda: pada berkas musik
                    // uji, sisa bunyi di celah antar-nada hanya
                    // -21..-31 dB dari puncak (terdengar sebagai gema
                    // ruangan), dan hentakan 20 ms berdering sampai
                    // 0,16 detik dengan cuping dering tambahan.
                    // Penyebabnya terpisah terbukti: window=long
                    // sendirian menghasilkan cuping dering + ekor
                    // 0,10 detik; smoothing=on mengisi celah
                    // (-37 dB lawan -73 dB tanpa smoothing).
                    // Susunan baru — window=standard (bawaan pustaka),
                    // smoothing=off, transients=crisp — terukur:
                    // celah antar-nada bersih -52..-78 dB, ekor
                    // hentakan <= 0,01 detik di +1/+2/+4 seminada,
                    // dan nada 440 Hz tetap tepat sasaran
                    // (466,0 / 494,0 / 554,0 Hz untuk +1/+2/+4;
                    // target 466,16 / 493,88 / 554,37). window=short
                    // ditolak: ekornya mirip tetapi nadanya meleset
                    // (467,3 Hz pada +1).
                    //
                    // PERBAIKAN NAMA OPSI (terbukti dengan UJI NYATA):
                    // opsi detektor rubberband bernama "detector",
                    // BUKAN "detection". String lama memakai
                    // "detection=compound" sehingga FFmpeg selalu
                    // menolak grafik nada dengan "Error applying option
                    // 'detection' to filter 'rubberband': Option not
                    // found" — inilah sebab pratinjau/ekspor selalu
                    // gagal setiap nada digeser (dan pesan kegagalannya
                    // dulu terbaca sebagai kesalahan efek umum).
                    // Verifikasi: string persis ini dijalankan bersih
                    // di FFmpeg 8.1.2 (keluarga 8.1 yang sama dengan
                    // ffmpeg-kit 8.1.9) pada nada +2/-2 seminada, tempo,
                    // gabungan, dan skenario Mastering; nada 440 Hz
                    // terukur bergeser ke 494 Hz (+2 seminada); nama
                    // opsi juga cocok dengan string libavfilter.so
                    // arm64 di AAR ffmpeg-kit-full-gpl 8.1.9.
                    filters.add("rubberband=pitch=$factor:formant=preserved:pitchq=quality:transients=crisp:detector=compound:phase=laminar:window=standard:smoothing=off:channels=together")
                } else {
                    // Padanan 32-bit (FFmpeg 4.4 tanpa rubberband): geser
                    // nada lewat laju sampel lalu pulihkan durasi dengan
                    // atempo; resampling memakai resampler SoX bermutu
                    // tinggi (soxr, precision 28 — tersedia di
                    // libswresample build 4.4) agar lebih bersih.
                    //
                    // PERBAIKAN LAJU (terbukti dengan UJI NYATA di
                    // FFmpeg 8.1.2): rantai lama menghitung asetrate
                    // dari sourceSampleRate tebakan aplikasi. Nilai itu
                    // diisi FFprobe secara asinkron dan bawaannya 44100
                    // — pada berkas 48000 Hz yang tertebak 44100,
                    // asetrate justru MENURUNKAN nada (440 Hz terukur
                    // menjadi 428 Hz padahal penggeser DINAIKKAN) dan
                    // durasi memanjang 9% (4,00 → 4,35 dtk): bunyi
                    // tenggelam seperti di gua. Kini laju aliran
                    // DISAMAKAN DULU ke 44100 dengan resampler yang
                    // benar (nada & durasi tidak berubah oleh langkah
                    // ini), sehingga hitungan asetrate mutlak sesudahnya
                    // tepat untuk berkas berapa pun lajunya. Terukur:
                    // berkas 44100 dan 48000 sama-sama menghasilkan
                    // 466,2 Hz (target +1 seminada 466,16) dan durasi
                    // 3,998 dtk.
                    val shiftedRate = (44100 * factor).toInt().coerceAtLeast(1000)
                    filters.add("aresample=44100:resampler=soxr:precision=28,asetrate=$shiftedRate,atempo=${1.0 / factor},aresample=44100:resampler=soxr:precision=28")
                }
                // KOMPENSASI TENAGA (dulu "ANTI-LOYO" OTOMATIS): geser
                // nada cenderung menurunkan tingkat kekerasan yang
                // dirasakan; pasangan dynaudnorm + limiter pengaman ini
                // memulihkan tenaganya. DULU pasangan ini menempel
                // SENDIRI setiap nada digeser — tanpa saklar, tanpa
                // pengguna menyalakan apa pun — dan dynaudnorm mengubah
                // dinamika bunyi secara nyata. Kini ia alat bersaklar
                // SENDIRI (cbPitchDynamics): tidak dicentang = kedua
                // tahap ini ABSEN SEPENUHNYA dari grafik pratinjau dan
                // ekspor, sesuai aturan centang pengguna.
                if (b.cbPitchDynamics.isChecked) {
                    filters.add("dynaudnorm=p=0.9:m=5")
                    filters.add("alimiter=limit=0.95:attack=5:release=80:level=false")
                }
            }
        }

        if (b.cbTabEq.isChecked) {
            // ATURAN CENTANG (perintah pengguna): setiap alat di tab ini
            // kini bersaklar sendiri — Volume (cbVolumeAktif), Equalizer
            // 16 pita (cbEqAktif), Mastering (cbMasteringAktif), Limiter
            // (cbLimiterAktif), dan Limiter Pengaman Otomatis
            // (cbAutoLimiter). Tidak dicentang = alat itu absen
            // sepenuhnya, berapa pun posisi penggesernya.
            val vol = b.seekVolume.progress / 100f
            val volOn = b.cbVolumeAktif.isChecked && vol != 1f
            if (volOn) filters.add("volume=$vol")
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
            // MASTERING — KINI SEBELUM EQ (perbaikan denyut keras-pelan,
            // terbukti dengan UJI NYATA di FFmpeg 8.1.2): urutan lama
            // EQ → kompresor mastering membuat bass yang DIDORONG EQ
            // (total bisa +12 dB) menghantam kompresor, sehingga reduksi
            // gain kompresor berayun mengikuti denyut bass dan seluruh
            // bunyi ikut keras-pelan (nada tetap 1 kHz terukur berayun
            // 5,44 dB sesudah format grafik dipatok float; 13,67 dB
            // sebelumnya). Kini kompresor mastering bekerja pada musik
            // ASLI lebih dulu, EQ diterapkan statis sesudahnya — ayunan
            // terukur turun ke 0,80 dB, sama persis dengan mastering
            // sendirian. Isi tahap mastering TIDAK berubah sama sekali
            // (ambang/rasio/makeup sama), jadi mastering tanpa EQ
            // bunyinya persis seperti sebelumnya.
            //
            // MASTERING: rantai penguat mastering — kompresor lembut +
            // makeup gain bertingkat + pilihan ruangan. Nilai 70 kini
            // menghasilkan perubahan yang nyata (dulu slider ini mati).
            // Kini bersaklar sendiri (cbMasteringAktif).
            val master = b.seekMaster.progress
            val masterOn = b.cbMasteringAktif.isChecked && master > 0
            if (masterOn) {
                val m = master / 100f
                val threshold = 0.9 - 0.5 * m            // 0.90 .. 0.40
                val makeupDb = (m * 8).toInt()           // 0 .. +8 dB
                filters.add("acompressor=threshold=$threshold:ratio=${2 + (m * 3).toInt()}:attack=15:release=250:makeup=1")
                if (makeupDb > 0) filters.add("volume=${makeupDb}dB")
                // Pilihan ruangan mastering TIDAK lagi memakai pantulan
                // aecho di sini: gema ruangannya kini gema KONVOLUSI yang
                // sama mutunya dengan tab Gema, diterapkan sebagai tahap
                // grafik oleh pemanggil (lihat reverbSpecForMasteringRoom
                // + buildReverbStage) karena konvolusi butuh aliran IR
                // tersendiri di grafik filter.
            }
            val eqParts = mutableListOf<String>()
            var anyEqBoost = false
            if (b.cbEqAktif.isChecked) {
                for (i in eqFreqs.indices) {
                    val gain = (eqBars[i].progress - 15) * 1.0f
                    if (gain > 0f) anyEqBoost = true
                    if (gain != 0f) eqParts.add("equalizer=f=${eqFreqs[i]}:width_type=q:width=${eqQ[i]}:g=$gain")
                }
            }
            if (eqParts.isNotEmpty()) filters.add(eqParts.joinToString(","))
            // LIMITER: kini bersaklar sendiri (cbLimiterAktif) di
            // samping penggeser kekuatannya.
            val limiter = b.seekLimiter.progress
            if (b.cbLimiterAktif.isChecked && limiter > 0) {
                val limit = 0.99 - (limiter / 100f) * 0.29   // 0.99 .. 0.70
                filters.add("alimiter=limit=$limit:attack=5:release=50")
            } else if (b.cbAutoLimiter.isChecked && (anyEqBoost || masterOn || volOn && vol > 1f)) {
                // LIMITER PENGAMAN — DULU OTOMATIS & DIAM-DIAM: limiter
                // 0.95 ini menempel sendiri setiap ada dorongan gain
                // (EQ/mastering/volume) walau penggeser limiter di nol
                // dan tanpa pengguna menyalakan apa pun — salah satu
                // tahap tersembunyi yang membuat hasil simpan berbeda
                // dari yang pengguna kira. Kini ia alat bersaklar
                // SENDIRI (cbAutoLimiter): tidak dicentang = absen
                // sepenuhnya. Bila pengguna mengatur limiternya sendiri,
                // limiter itulah perlindungannya.
                filters.add("alimiter=limit=0.95:attack=5:release=80:level=false")
            }
        }

        if (b.cbTabStereo.isChecked) {
            // Panning dan Pelebaran Stereo kini bersaklar sendiri
            // (cbPanAktif / cbStereoWidthAktif) di samping penggesernya.
            val pan = b.seekPanning.progress - 100
            if (b.cbPanAktif.isChecked && pan != 0) filters.add("pan=stereo|c0=c0*${if (pan < 0) 1 + pan / 100f else 1f}|c1=c1*${if (pan > 0) 1 - pan / 100f else 1f}")
            // Lebar stereo (dulu mati): extrastereo mempertegas perbedaan kanal.
            val width = b.seekStereo.progress
            if (b.cbStereoWidthAktif.isChecked && width > 0) filters.add("extrastereo=m=${1 + width / 100f}")
            // Alat BARU: Tukar Kanal Kiri-Kanan.
            if (b.cbSwapChannels.isChecked) filters.add("pan=stereo|c0=c1|c1=c0")
        }

        if (b.cbTabStereoPro.isChecked) {
            if (b.cbStereoEnhancer.isChecked) {
                val inten = b.seekEnhancerIntensity.progress
                if (inten > 0) filters.add("extrastereo=m=${1 + inten / 100f}")
            }
            if (b.cbStereoWidener.isChecked) {
                // SKALA DIPERBAIKI (audit): dulu progress/100 memberi
                // 0..1 dengan bawaan (50) = 0.5 — menyalakan widener
                // langsung MENGECILKAN mid/side separuh, padahal label
                // bawaan menulis 100%. Kini 0..2 dengan tengah (50) =
                // 1.0 = utuh 100%, sesuai label dan standar mid/side.
                val mid = b.seekWidenerMid.progress / 50f
                val side = b.seekWidenerSide.progress / 50f
                filters.add("stereotools=mlev=$mid:slev=$side")
            }
        }

        if (b.cbTabLoudness.isChecked) {
            // Dua loudnorm TIDAK boleh bertumpuk: bila keduanya dicentang
            // dulu hasilnya dua normalisasi berurutan (yang kedua menimpa
            // yang pertama secara membingungkan). Kini LUFS didahulukan;
            // mode Peak hanya jalan bila LUFS mati.
            if (b.cbNormalizeLufs.isChecked) filters.add("loudnorm=I=-14:LRA=11:TP=-1.5")
            else if (b.cbNormalizePeak.isChecked) filters.add("loudnorm=I=-14:TP=-1.5:linear=true")
            // AGC (dulu mati): penyeimbang dinamis dynaudnorm.
            if (b.cbAgc.isChecked) filters.add("dynaudnorm=f=150:g=15:p=0.9")
        }

        if (b.cbTabDinamika.isChecked) {
            if (b.cbCompressor.isChecked) {
                // PEMETAAN STANDAR (audit): kode lama threshold =
                // progress-50 memberi rentang -50..+50 dB — ambang di
                // atas 0 dB tidak pernah tercapai sinyal sehingga separuh
                // atas penggeser mati rasa, dan bawaan (progress 50)
                // menjadi 0 dB padahal labelnya -30 dB. Kini rentang
                // profesional -60..0 dB (progress 50 = -30 dB, sesuai
                // label). Ratio kini 1:1..10:1 (progress 50 = 5.5:1,
                // sesuai label; kode lama memberi 6:1 dan rentang sampai
                // 11:1). Attack 2..200 ms dan release 50..1000 ms tetap,
                // keduanya rentang yang lazim untuk kompresor serbaguna.
                val thresh = b.seekCompThreshold.progress * 0.6 - 60
                val ratio = 1 + b.seekCompRatio.progress * 0.09
                val attack = (b.seekCompAttack.progress * 2).coerceIn(1, 200)
                val release = (b.seekCompRelease.progress * 10).coerceIn(50, 1000)
                filters.add("acompressor=threshold=${thresh}dB:ratio=$ratio:attack=$attack:release=$release")
            }
            // Alat BARU: Noise Gate (gerbang kebisingan).
            if (b.cbGate.isChecked) filters.add("agate=threshold=0.02:ratio=4:attack=5:release=120")
        }

        if (b.cbTabResample.isChecked) {
            // Kotak "Gunakan SoX High Quality Resampler" SEBELUMNYA
            // MATI (tidak pernah dibaca). Kini terhubung: dicentang =
            // resampler SoX precision 28; tidak = resampler bawaan.
            // Pilihan dibaca aman-null: bila entah bagaimana belum ada
            // pilihan, pakai laju sampel berkas sumber (tanpa perubahan)
            // — jangan sampai tertulis "aresample=null" yang tidak
            // valid bagi FFmpeg.
            val rate = b.spinnerResampleRate.selectedItem?.toString()?.toIntOrNull() ?: sourceSampleRate
            // Laju tujuan SAMA dengan laju berkas sumber dan SoX tidak
            // dicentang = tidak ada perubahan apa pun: tahap aresample
            // dilewati sepenuhnya (dulu tetap ditambahkan, sehingga
            // sinyal tetap melewati resampler walau tidak ada yang
            // diubah — pengolahan tanpa sepengetahuan pengguna).
            if (rate != sourceSampleRate || b.cbSoxResample.isChecked) {
                filters.add(
                    if (b.cbSoxResample.isChecked) "aresample=$rate:resampler=soxr:precision=28"
                    else "aresample=$rate")
            }
        }

        // Hapus Watermark Suno: kotak ini SEBELUMNYA MATI. Watermark
        // Suno berada di frekuensi sangat tinggi; mitigasi yang lazim
        // adalah lowpass 16 kHz — kini terhubung. Gerbangnya kini
        // kotak alatnya SENDIRI: dulu digerbang ganda dengan kotak
        // pengaktif tab Format, tetapi tab Format sudah tidak ada
        // (pilihan format pindah ke menu Ekspor, 2026-12-06) dan kotak
        // Watermark pindah ke halaman Fade & Noise — sesuai aturan
        // Lutfi bahwa tiap alat digerbang kotak centangnya sendiri:
        // tidak dicentang = tahap ini absen dari pratinjau dan ekspor.
        if (b.cbRemoveWatermark.isChecked) {
            filters.add("lowpass=f=16000")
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
            // AUTO-TUNE RINGAN: penggeser ini SEBELUMNYA MATI TOTAL —
            // tidak pernah dibaca pembangun filter, digeser berapa pun
            // bunyi tidak berubah. Kini terhubung ke jalur koreksi nada
            // rubberband bermutu tinggi yang sama dengan menu pro
            // (AudioProHelper.getAutoTuneFilter). CATATAN JUJUR: tidak
            // ada filter pendeteksi nada di kedua build FFmpeg, jadi
            // koreksi ke tangga nada otomatis ala Auto-Tune asli tidak
            // dapat dilakukan di aplikasi ini; yang dikerjakan jalur ini
            // adalah pemrosesan rubberband mutu tinggi yang menstabilkan
            // nada apa adanya (pitch=1.0) — sesuai nama "Ringan".
            val autoTune = b.seekAutoTune.progress
            if (b.cbAutoTuneAktif.isChecked && autoTune > 0) filters.add(com.pla.manajer.util.AudioProHelper.getAutoTuneFilter(autoTune))
        }

        if (b.cbTabEfekSpesial.isChecked) {
            if (b.cbRobotVoice.isChecked) filters.add("aphaser=in_gain=0.4")
            // Chipmunk/Deep Voice: kode lama memakai asetrate=44100*…
            // yang MENGANDAIKAN laju sampel berkas selalu 44100 —
            // untuk berkas 48000/22050 besar geserannya meleset. Di
            // 64-bit kini rubberband (bebas laju sampel, formant ikut
            // bergeser = karakter chipmunk/raksasa yang dimaksud); di
            // 32-bit lajunya disamakan dulu ke 44100 dengan resampler
            // yang benar (pola yang sama dengan jalur cadangan nada),
            // sehingga hitungan asetrate mutlaknya tepat untuk berkas
            // berapa pun lajunya.
            if (b.cbChipmunk.isChecked) filters.add(
                if (com.pla.manajer.util.RubberbandRuntime.isAvailable()) "rubberband=pitch=1.5:formant=shifted"
                else "aresample=44100:resampler=soxr:precision=28,asetrate=44100*1.5,atempo=0.667,aresample=44100:resampler=soxr:precision=28")
            if (b.cbDeepVoice.isChecked) filters.add(
                if (com.pla.manajer.util.RubberbandRuntime.isAvailable()) "rubberband=pitch=0.8:formant=shifted"
                else "aresample=44100:resampler=soxr:precision=28,asetrate=44100*0.8,atempo=1.25,aresample=44100:resampler=soxr:precision=28")
            if (b.cbTelephone.isChecked) filters.add("highpass=f=300,lowpass=f=3000")
            if (b.cbRadio.isChecked) filters.add("highpass=f=400,lowpass=f=3400,volume=1.3,acompressor=threshold=0.5:ratio=4")
            if (b.cb8DAudio.isChecked) filters.add("apulsator=hz=0.125")
            // Tape Stop: SEBELUMNYA MATI di pembangun ini (hanya ada di
            // pembangun lama yang sudah tidak dipakai). Terhubung lagi
            // sebagai perlambatan kaset (atempo 0.3, perilaku pembangun
            // lama). Catatan jujur: ini perlambatan seluruh berkas —
            // penurunan nada bertahap hanya-di-akhir butuh grafik
            // tersegmentasi yang tidak tersedia di rantai serial.
            if (b.cbTapeStop.isChecked) filters.add("atempo=0.3")
        }

        if (b.cbTabEchoReverb.isChecked) {
            // EKO — saklar SENDIRI (cbEchoAktif), karakternya tetap eko.
            // DUA perbaikan mutu: (1) BUG SATUAN — penggeser jeda isinya
            // milidetik (labelnya pun "ms", maks 2000), tetapi kode lama
            // membaginya 1000 seolah detik, padahal parameter delays
            // aecho memang milidetik; akibatnya jeda nyata hanya 0-2 ms
            // (sisir logam, bukan eko). Kini milidetik dipakai apa
            // adanya. (2) Dari SATU pantulan mentah menjadi eko studio:
            // tiga ketukan meluruh (jeda, 2x jeda, 3x jeda; kekuatan
            // menurun geometris dari umpan balik pengguna) + peredaman
            // nada tinggi lembut sesudahnya agar pengulangan tidak
            // menusuk. Penggeser jeda & tingkat tetap yang mengatur.
            if (b.cbEchoAktif.isChecked) {
                val delay = b.seekEchoDelay.progress          // milidetik
                val feedback = b.seekEchoFeedback.progress / 100f
                if (delay > 0 && feedback > 0) {
                    val d = delay.coerceIn(50, 2000)
                    val fb = feedback.coerceAtMost(0.85f)
                    val fb2 = fb * 0.62f
                    val fb3 = fb * 0.38f
                    filters.add("aecho=0.85:0.9:$d|${d * 2}|${d * 3}:$fb|$fb2|$fb3")
                    filters.add("lowpass=f=8500")
                }
            }
            // GEMA (Reverb) — saklar SENDIRI (cbReverbAktif). TIDAK lagi
            // dibangun di rantai serial ini: gema sekarang REVERB
            // KONVOLUSI sungguhan (impulse response ruangan yang dibuat
            // terprogram + filter afir) yang diterapkan sebagai tahap
            // grafik oleh pemanggil — lihat reverbSpecFromSliders() dan
            // buildReverbStage(). Pantulan-pantulan terpisah aecho yang
            // lama adalah penyebab kesan "suara gua"; konvolusi memberi
            // ekor gema rapat yang meluruh alami seperti mixer studio.
        }

        // Tab Fade & Noise: blok ini SEBELUMNYA tidak dijaga saklar
        // tabnya (cbTabFade) — tidak seperti tab lain, mematikannya
        // tidak mematikan fade/pengurang noise/dll. Kini dijaga sama.
        if (b.cbTabFade.isChecked) {
            // Fade Masuk/Keluar kini bersaklar sendiri (cbFadeAktif) di
            // samping kedua penggesernya; penggeser di atas nol tanpa
            // centang tidak menghasilkan apa pun.
            val fadeIn = b.seekFadeIn.progress
            val fadeOut = b.seekFadeOut.progress
            if (b.cbFadeAktif.isChecked && fadeIn > 0) filters.add("afade=t=in:st=0:d=$fadeIn")
            if (b.cbFadeAktif.isChecked && fadeOut > 0) {
                // BUG LAMA: fade keluar memakai st=9999 (mulai di detik
                // 9999) sehingga untuk berkas biasa fade keluar TIDAK
                // PERNAH terjadi. Kini dihitung dari durasi berkas:
                // mulai (durasi - lama fade). Bila durasi belum
                // diketahui, fade keluar dilewati daripada salah tempat.
                if (durationSec > fadeOut) {
                    val st = String.format(java.util.Locale.US, "%.2f", durationSec - fadeOut)
                    filters.add("afade=t=out:st=$st:d=$fadeOut")
                }
            }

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
        }

        if (customEffectFilter.isNotEmpty()) filters.add(customEffectFilter)
        return filters
    }

    /** Hasil perakitan grafik: string -filter_complex (null = tanpa grafik) + label aliran keluaran. */
    data class AssembledGraph(val graph: String?, val outLabel: String)

    /**
     * SATU-SATUNYA perakitan grafik editor audio — dipakai oleh
     * pratinjau (AudioPreviewManager) DAN ekspor/simpan
     * (AudioProcessHelper.renderAudio) tanpa kecuali. Sebelumnya kedua
     * jalur menyalin logika perakitan yang sama di dua tempat (rawan
     * berbeda diam-diam); kini kesamaan bunyi pratinjau = hasil simpan
     * dijamin oleh konstruksi: tidak ada cara merakit grafik selain
     * lewat fungsi ini. Urutan tahap: rantai dasar (crossover
     * menggantikan multiband menggantikan rantai serial), lalu Vinyl
     * Crackle, lalu Gema konvolusi — sama untuk kedua jalur; yang
     * membedakan pratinjau dan ekspor hanyalah hal di luar grafik
     * (durasi render dan encoder keluaran).
     */
    fun assembleGraph(
        simpleFilters: List<String>,
        hasMb: Boolean,
        mbIntensity: Int,
        xoConfig: CrossoverConfig?,
        reverb: ReverbSpec?,
        sampleRate: Int,
        vinylCrackle: Boolean
    ): AssembledGraph {
        // PATOK FORMAT FLOAT (perbaikan denyut keras-pelan, terbukti
        // dengan UJI NYATA di FFmpeg 8.1.2): tanpa patok ini, negosiasi
        // format grafik bisa memilih format titik-tetap s16 di antara
        // pita-pita equalizer (masukan berkas s16/WAV). Bass yang
        // didorong EQ (total bisa +12 dB) lalu JENUH di dalam grafik
        // di antara filter, dan jenuh itu memodulasi nada tengah
        // mengikuti denyut bass — bunyi keras-pelan-keras-pelan walau
        // EQ itu sendiri statis (nada tetap 1 kHz terukur berayun
        // 11,29 dB; dengan aformat float di kepala grafik: 0,00 dB).
        // Satu patok di titik rakit bersama ini menutup semua bentuk
        // grafik (rantai sederhana, multiband, crossover — semuanya
        // memakai simpleFilters sebagai awalan) untuk pratinjau DAN
        // ekspor. aformat ada di kedua build FFmpeg (8.1 dan 4.4).
        val pinnedFilters = if (simpleFilters.isNotEmpty() || hasMb || xoConfig != null)
            listOf("aformat=sample_fmts=flt") + simpleFilters else simpleFilters
        val baseGraph: String?
        val inLabel: String
        when {
            xoConfig != null -> { baseGraph = buildCrossoverFilterGraph(pinnedFilters, xoConfig); inLabel = "xo_out" }
            hasMb -> { baseGraph = buildMultibandFilterGraph(pinnedFilters, mbIntensity); inLabel = "mb_out" }
            pinnedFilters.isNotEmpty() -> { baseGraph = "[0:a]${pinnedFilters.joinToString(",")}[chain_out]"; inLabel = "chain_out" }
            reverb != null || vinylCrackle -> { baseGraph = "[0:a]aformat=sample_fmts=flt[chain_out]"; inLabel = "chain_out" }
            else -> { baseGraph = null; inLabel = "0:a" }
        }
        var graph = baseGraph
        var outLabel = inLabel
        if (vinylCrackle) {
            val stage = buildVinylStage(outLabel, sampleRate)
            graph = if (graph != null) "$graph;$stage" else stage
            outLabel = "vc_out"
        }
        if (reverb != null) {
            val stage = buildReverbStage(outLabel, reverb, sampleRate)
            graph = if (graph != null) "$graph;$stage" else stage
            outLabel = "rv_out"
        }
        return AssembledGraph(graph, outLabel)
    }

    /**
     * Grafik multiband 3-pita. Dulu pratinjau dan penyimpanan memakai DUA
     * implementasi berbeda (di kelas ini vs AudioEngineHelper) sehingga
     * hasil simpan bisa berbeda dari pratinjau; sekarang SATU implementasi
     * ini dipakai keduanya.
     */
    /**
     * Grafik Crossover 4-Way. Sinyal (sesudah filter sederhana lain)
     * dipecah per way dengan kaskade lowpass/highpass Butterworth:
     * setiap tepi potong memakai DUA biquad yang sama berurutan (orde
     * 4, -6 dB tepat di titik potong) — itulah perilaku Linkwitz-Riley.
     * Tiap way lalu diberi gain sendiri dan way-way yang MENYALA
     * dicampur kembali dengan amix.
     *
     * SAKLAR PITA BERSIFAT STRUKTURAL (perbaikan atas keluhan Lutfi
     * 2026-12-06: menyalakan/mematikan pita "tidak ada bedanya").
     * Penyelidikan terukur di FFmpeg 8.1.2 komputer ini atas grafik
     * LAMA membuktikan tiga hal: (1) pita yang dibisukan dulu tetap
     * masuk amix dengan volume=0 — bunyinya memang hilang, tetapi
     * (2) mematikan Subwoofer SAJA hanya mengubah total 0,5 dB karena
     * rentang pita bertumpuk (Bass 60–250 Hz menutupi hampir semua isi
     * Subwoofer), dan (3) saklar utama nyala/mati pada setelan bawaan
     * memang hampir tak mengubah bunyi (total beda 2,8 dB) karena
     * crossover penjumlahan memang dirancang meniru bunyi asli. Kini
     * pita yang mati TIDAK ADA di grafik sama sekali: grafik dibangun
     * hanya dari pita yang menyala (satu pita menyala = rantainya
     * langsung, tanpa pecah/campur — isolasinya mutlak; terbukti
     * terukur: hanya Subwoofer menyala → pita 1000–4000 Hz turun
     * 41 dB dan 4000–16000 Hz turun 66 dB dibanding sinyal penuh).
     * Penimbangan amix dikompensasi sesuai JUMLAH pita yang
     * benar-benar dicampur (volume=N), seperti multiband. Bila
     * keempat pita mati, keluarannya HENING dengan jujur (dialog
     * memberi tahu pengguna keadaan ini), bukan bunyi utuh yang
     * menyamar sebagai hasil crossover.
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
        val prefix = if (simpleFilters.isEmpty()) "" else simpleFilters.joinToString(",") + ","
        // Rantai satu way: tepi-tepi Linkwitz-Riley-nya + gain way itu
        // (pita mati tidak pernah sampai ke sini — ia tidak dibangun).
        // Tepi dalam memakai Linkwitz-Riley orde 8 (dua seksi
        // Butterworth orde 4, Q 0,541 dan 1,307, diulang): ekornya
        // jauh lebih curam daripada orde 4 lama, jadi menaikkan
        // Tinggi tidak lagi bercampur mengangkat Menengah.
        fun lr8(kind: String, hz: Int): String =
            "$kind=f=$hz:t=q:w=0.5412,$kind=f=$hz:t=q:w=1.3066," +
            "$kind=f=$hz:t=q:w=0.5412,$kind=f=$hz:t=q:w=1.3066"
        fun bandChain(way: Int): String {
            val edges = when (way) {
                0 -> "highpass=f=20,highpass=f=20," + lr8("lowpass", cfg.subTop)
                1 -> lr8("highpass", cfg.bassLow) + "," + lr8("lowpass", cfg.bassTop)
                2 -> lr8("highpass", cfg.midLow) + "," + lr8("lowpass", cfg.midTop)
                else -> lr8("highpass", cfg.trebleLow) + ",lowpass=f=16000,lowpass=f=16000"
            }
            // Volume persen DARI NOL (cara analog Bos): 0 persen =
            // datar apa adanya (faktor 1), 50 persen = +3 dB,
            // 100 persen = +6 dB (amplitudo dua kali), mentok
            // 200 persen = +12 dB. Sama persis dengan pemetaan
            // crossover equalizer global.
            val factor = Math.pow(10.0, cfg.volumesPercent[way].coerceIn(0, 200) * 0.06 / 20.0)
            return if (factor != 1.0) "$edges,volume=$factor" else edges
        }
        // Pita mati hanya oleh saklarnya: cabangnya tidak dibangun
        // sama sekali. Volume 0 persen bukan mati — itu nol
        // analog, pita datar dan tetap masuk campuran.
        val enabled = (0..3).filter { !cfg.mutes[it] }
        return when {
            // Semua pita mati → hening (dialog sudah memperingatkan).
            enabled.isEmpty() -> "[0:a]${prefix}volume=0[xo_out]"
            // Satu pita menyala → rantainya langsung; pita lain absen
            // total dari grafik sehingga yang terdengar HANYA pita itu.
            enabled.size == 1 -> "[0:a]${prefix}${bandChain(enabled[0])}[xo_out]"
            // Dua pita atau lebih → hanya pita menyala yang dipecah
            // dan dicampur; kompensasi amix mengikuti jumlah nyatanya.
            else -> {
                val n = enabled.size
                val splits = enabled.indices.joinToString("") { "[x$it]" }
                val branches = enabled.mapIndexed { i, way -> "[x$i]${bandChain(way)}[xo$i]" }.joinToString(";")
                val mixIns = enabled.indices.joinToString("") { "[xo$it]" }
                "[0:a]${prefix}asplit=$n$splits;$branches;${mixIns}amix=inputs=$n,volume=$n[xo_out]"
            }
        }
    }

    fun buildMultibandFilterGraph(simpleFilters: List<String>, intensity: Int): String {
        // CATATAN LEVEL: amix menormalkan bobot masukan dengan
        // jumlah bobotnya (perilaku di kedua build FFmpeg), jadi
        // tiap pita tertimbang 1/3 dan volume=3 sesudah amix
        // mengembalikan level gabungan ke semula — tanpa ini hasil
        // multiband turun ~9,5 dB (terdengar loyo).
        val th = (0.3 - (intensity / 100.0) * 0.25).coerceAtLeast(0.05)
        val comp = "acompressor=threshold=$th:ratio=4:attack=20:release=250"
        val prefix = if (simpleFilters.isEmpty()) "" else simpleFilters.joinToString(",") + ","
        return "[0:a]${prefix}asplit=3[mb_lo][mb_mi][mb_hi];" +
            "[mb_lo]lowpass=f=200,$comp[mb_lo2];" +
            "[mb_mi]highpass=f=200,lowpass=f=2000,$comp[mb_mi2];" +
            "[mb_hi]highpass=f=2000,$comp[mb_hi2];" +
            "[mb_lo2][mb_mi2][mb_hi2]amix=inputs=3,volume=3[mb_out]"
    }
}
