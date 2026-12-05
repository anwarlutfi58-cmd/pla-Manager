// PlaAppRoute — pembantu Pemisah Suara Mode Lanjutan PLA Manajer.
//
// Diadaptasi dari AppRoute.java milik proyek SplitAudio
// (https://github.com/monarchsofchaos004-gif/splitaudio), perangkat lunak
// sumber terbuka berlisensi MIT:
//   Copyright (c) 2026 SplitAudio contributors
//   Permission is hereby granted, free of charge, to any person obtaining a copy
//   of this software and associated documentation files (the "Software"), to deal
//   in the Software without restriction, including without limitation the rights
//   to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
//   copies of the Software, and to permit persons to whom the Software is
//   furnished to do so, subject to the following conditions:
//   The above copyright notice and this permission notice shall be included in all
//   copies or substantial portions of the Software.
//   THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
//   IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
//   FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT.
//
// Cara kerja: proses ini berjalan sebagai pengguna shell (lewat ADB bawaan
// atau Shizuku), yang memegang izin MODIFY_AUDIO_ROUTING, sehingga bisa
// mendaftarkan AudioPolicy sistem berisi campuran RENDER per perangkat
// tujuan dengan aturan RULE_MATCH_UID (uid aplikasi yang dipilih pengguna).
// Berkas peta (dari plaroute.sh startmap) berisi satu baris per tujuan:
//   "speaker:uid,uid" / "bt:uid,..." / "wired:uid,..."
// Aplikasi yang tidak tercatat mengikuti sistem. Tujuan yang perangkatnya
// tidak tersambung tidak diberi campuran, jadi aplikasinya mengikuti sistem
// juga (tidak pernah bisu). Aturan hanya terpasang selagi ada aplikasi yang
// memutar dalam 15 detik terakhir dan tidak ada panggilan/berbincang suara.
// Proses keluar sendiri sesudah 10 menit tidak ada yang memutar; bila proses
// ini mati, aturannya ikut mati — semua suara kembali seperti semula.
//
// Pemakaian:
//   CLASSPATH=/data/local/tmp/plaroute.dex app_process /system/bin PlaAppRoute map /data/local/tmp/plaroute.map
//   ... PlaAppRoute players    -> uid yang sedang memutar (satu per baris)
//   ... PlaAppRoute status     -> baris "PLAY <uid> <tipePerangkat>" untuk status per aplikasi
//   ... PlaAppRoute multifocus on|off|state
import android.media.*;
import android.os.Looper;
import java.lang.reflect.*;

public class PlaAppRoute {
    static Object policy = null;
    static boolean pausedForCall = false;   // musik dijeda oleh kami karena aplikasi lain masuk panggilan / berbincang suara

    public static void main(String[] a) throws Exception {
        if (a.length > 1 && a[0].equals("map")) { mapMain(a[1]); return; }
        if (a.length > 0 && a[0].equals("players")) { for (int u : playingUids()) System.out.println(u); return; }
        if (a.length > 0 && a[0].equals("status")) { statusMain(); return; }
        if (a.length > 0 && a[0].equals("multifocus")) { multiFocusCmd(a.length > 1 ? a[1] : "state"); return; }
        System.out.println("usage: PlaAppRoute map <file> | players | status | multifocus on|off|state");
    }

    // ===== layanan audio lewat refleksi (API tersembunyi, hanya bisa dari shell) =====
    static Object audioService() throws Exception {
        return Class.forName("android.media.IAudioService$Stub").getMethod("asInterface", android.os.IBinder.class)
            .invoke(null, Class.forName("android.os.ServiceManager").getMethod("getService", String.class).invoke(null, "audio"));
    }

    static java.util.List<?> playbackConfigs() throws Exception {
        Object as = audioService();
        return (java.util.List<?>) as.getClass().getMethod("getActivePlaybackConfigurations").invoke(as);
    }

    static java.util.TreeSet<Integer> playingUids() {
        java.util.TreeSet<Integer> s = new java.util.TreeSet<>();
        try {
            for (Object c : playbackConfigs())
                if ((Integer) c.getClass().getMethod("getPlayerState").invoke(c) == 2 /* STARTED */)
                    s.add((Integer) c.getClass().getMethod("getClientUid").invoke(c));
        } catch (Throwable e) { log("players err " + e); }
        return s;
    }

    // Baris status untuk aplikasi: uid + jenis perangkat keluaran yang terbaca.
    static void statusMain() {
        try {
            for (Object c : playbackConfigs()) {
                if ((Integer) c.getClass().getMethod("getPlayerState").invoke(c) != 2 /* STARTED */) continue;
                int uid = (Integer) c.getClass().getMethod("getClientUid").invoke(c);
                int dev = -1;
                try {
                    Object d = c.getClass().getMethod("getAudioDeviceInfo").invoke(c);
                    if (d != null) dev = (Integer) d.getClass().getMethod("getType").invoke(d);
                } catch (Throwable e) { /* perangkat tidak terbaca di ROM ini */ }
                System.out.println("PLAY " + uid + " " + dev);
            }
        } catch (Throwable e) { System.out.println("ERR " + e); }
    }

    static boolean anyPlaying(java.util.Set<Integer> uids) {
        try {
            for (Object c : playbackConfigs()) {
                int uid = (Integer) c.getClass().getMethod("getClientUid").invoke(c);
                int st = (Integer) c.getClass().getMethod("getPlayerState").invoke(c);
                if (st == 2 /* STARTED */ && (uids == null || uids.contains(uid))) return true;
            }
        } catch (Throwable e) { log("playing err " + e); }
        return false;
    }

    // Sedang panggilan (telepon atau VoIP) = mode audio bukan NORMAL (0)
    static boolean inCall() {
        try { Object as = audioService(); return ((Integer) as.getClass().getMethod("getMode").invoke(as)) != 0; }
        catch (Throwable e) { return false; }
    }

    static AudioDeviceInfo[] outputs() throws Exception {
        return (AudioDeviceInfo[]) AudioManager.class.getMethod("getDevicesStatic", int.class).invoke(null, AudioManager.GET_DEVICES_OUTPUTS);
    }

    static String sh(String cmd) {
        try {
            Process p = Runtime.getRuntime().exec(new String[]{"sh", "-c", cmd});
            String out = new java.io.BufferedReader(new java.io.InputStreamReader(p.getInputStream())).readLine();
            p.waitFor();
            return out == null ? "" : out.trim();
        } catch (Throwable e) { return ""; }
    }

    static void log(String s) { System.out.println(new java.text.SimpleDateFormat("MM-dd HH:mm:ss").format(new java.util.Date()) + " " + s); }

    // ===== mode peta (pilihan per aplikasi dari pengguna) =====
    static final String[] TARGETS = {"speaker", "bt", "wired"};
    static final java.util.HashMap<String, int[]> map = new java.util.HashMap<>();

    static String targetOf(int type) {
        if (type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER) return "speaker";
        if (type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP || type == 26 /* BLE_HEADSET */ || type == 27 /* BLE_SPEAKER */) return "bt";
        if (type == AudioDeviceInfo.TYPE_WIRED_HEADSET || type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES
            || type == AudioDeviceInfo.TYPE_USB_HEADSET || type == AudioDeviceInfo.TYPE_USB_DEVICE) return "wired";
        return null;
    }

    static void readMap(java.io.File f) {
        map.clear();
        try (java.io.BufferedReader r = new java.io.BufferedReader(new java.io.FileReader(f))) {
            for (String l; (l = r.readLine()) != null; ) {
                int c = l.indexOf(':');
                if (c < 0) continue;
                String t = l.substring(0, c).trim();
                java.util.ArrayList<Integer> u = new java.util.ArrayList<>();
                for (String s : l.substring(c + 1).split(",")) try { if (!s.trim().isEmpty()) u.add(Integer.parseInt(s.trim())); } catch (NumberFormatException e) {}
                if (u.isEmpty() || java.util.Arrays.asList(TARGETS).indexOf(t) < 0) continue;
                int[] arr = new int[u.size()];
                for (int i = 0; i < arr.length; i++) arr[i] = u.get(i);
                map.put(t, arr);
            }
        } catch (Throwable e) { log("map read fail " + e); }
        log("map speaker=" + len("speaker") + " bt=" + len("bt") + " wired=" + len("wired"));
    }

    static int len(String t) { int[] a = map.get(t); return a == null ? 0 : a.length; }

    static java.util.HashSet<Integer> uidSet(String... targets) {
        java.util.HashSet<Integer> s = new java.util.HashSet<>();
        for (String t : targets) if (map.containsKey(t)) for (int u : map.get(t)) s.add(u);
        return s;
    }

    static void mapMain(String path) throws Exception {
        Looper.prepareMainLooper();
        java.io.File f = new java.io.File(path);
        long mtime = -1; String regKey = "";
        long now = System.currentTimeMillis(), lastPlay = 0, startAt = now;
        log("start (map mode)");
        while (true) {
            now = System.currentTimeMillis();
            if (f.lastModified() != mtime) { mtime = f.lastModified(); readMap(f); if (policy != null) unregister(); regKey = ""; }
            java.util.HashSet<Integer> all = uidSet(TARGETS), onBt = uidSet("bt");
            java.util.HashMap<String, AudioDeviceInfo> dev = new java.util.HashMap<>();
            for (AudioDeviceInfo d : outputs()) { String t = targetOf(d.getType()); if (t != null && !dev.containsKey(t)) dev.put(t, d); }
            boolean call = inCall();
            // sama seperti mode sederhana rujukan: aplikasi yang diarahkan ke Bluetooth akan mengikuti
            // panggilan/berbincang suara ke earpiece -> jeda dulu selama panggilan, lanjutkan sesudahnya
            if (call && !pausedForCall && dev.containsKey("bt") && !onBt.isEmpty() && anyPlaying(onBt)) {
                sh("cmd media_session dispatch pause"); pausedForCall = true; log("call/voice mode -> music paused");
            }
            if (!call && pausedForCall) {
                pausedForCall = false;
                if (!anyPlaying(onBt)) { sh("cmd media_session dispatch play"); log("call/voice mode over -> music resumed"); }
            }
            // pemain mana pun dihitung, bukan hanya yang tercatat: aplikasi tercatat (mis. mesin TTS
            // pembaca notifikasi) yang mulai bersuara saat hanya aplikasi tak tercatat yang memutar
            // harus sudah terarahkan sejak kata pertamanya
            if (anyPlaying(null) || pausedForCall || focusArmed) lastPlay = now;
            StringBuilder key = new StringBuilder();
            java.util.LinkedHashMap<AudioDeviceInfo, int[]> targets = new java.util.LinkedHashMap<>();
            for (String t : TARGETS) if (dev.containsKey(t) && map.containsKey(t)) {
                key.append(t).append('=').append(dev.get(t).getId()).append(';');
                targets.put(dev.get(t), map.get(t));
            }
            boolean want = !targets.isEmpty() && now - lastPlay < 15000 && !call;
            if (want && (policy == null || !key.toString().equals(regKey))) {
                if (policy != null) unregister();
                try { registerAll(targets); regKey = key.toString(); log("rule on " + regKey); }
                catch (Throwable e) { log("register fail " + e); policy = null; regKey = ""; }
            }
            if (policy != null) multiFocusOnce(all);
            if (!want && policy != null) { unregister(); regKey = ""; log((call ? "call/voice mode" : targets.isEmpty() ? "no target device" : "nothing playing") + " -> rule off"); }
            if (now - Math.max(lastPlay, startAt) > 600000) {
                if (policy != null) unregister();
                log("nothing played 10min -> exit");
                System.exit(0);
            }
            focusWait(all, 2000);
        }
    }

    // ===== pemasangan kebijakan =====
    // AudioPolicy bawaan sistem menampung paling banyak 20 kriteria per campuran
    // (MAX_CRITERIA_PER_MIX); uid berlebih dibuang diam-diam. Jadi: 20 uid per
    // campuran, paling banyak 50 campuran, semua dalam satu kebijakan.
    static final int CHUNK = 20;
    static void registerAll(java.util.Map<AudioDeviceInfo, int[]> targets) throws Exception {
        Class<?> pb = Class.forName("android.media.audiopolicy.AudioPolicy$Builder");
        Object pbi = pb.getConstructor(android.content.Context.class).newInstance((Object) null);
        int mixes = 0, total = 0;
        for (java.util.Map.Entry<AudioDeviceInfo, int[]> e : targets.entrySet()) {
            int[] u = e.getValue();
            int n = Math.min(u.length, CHUNK * (50 - mixes));   // anggaran 50 campuran dibagi semua perangkat
            if (n < u.length) log("too many apps, routing first " + n + " of " + u.length);
            for (int i = 0; i < n; i += CHUNK) {
                Class<?> rb = Class.forName("android.media.audiopolicy.AudioMixingRule$Builder");
                Object rbi = rb.getConstructor().newInstance();
                for (int k = i; k < Math.min(n, i + CHUNK); k++)
                    rb.getMethod("addMixRule", int.class, Object.class).invoke(rbi, 4 /* RULE_MATCH_UID */, Integer.valueOf(u[k]));
                Object rule = rb.getMethod("build").invoke(rbi);
                Class<?> mb = Class.forName("android.media.audiopolicy.AudioMix$Builder");
                Object mbi = mb.getConstructor(Class.forName("android.media.audiopolicy.AudioMixingRule")).newInstance(rule);
                mb.getMethod("setFormat", AudioFormat.class).invoke(mbi, new AudioFormat.Builder().setSampleRate(48000)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build());
                mb.getMethod("setRouteFlags", int.class).invoke(mbi, 1 /* ROUTE_FLAG_RENDER */);
                mb.getMethod("setDevice", AudioDeviceInfo.class).invoke(mbi, e.getKey());
                pb.getMethod("addMix", Class.forName("android.media.audiopolicy.AudioMix")).invoke(pbi, mb.getMethod("build").invoke(mbi));
                mixes++;
            }
            total += n;
        }
        if (mixes == 0) throw new RuntimeException("no mixes");
        log("mixes=" + mixes + " uids=" + total);
        Object p = pb.getMethod("build").invoke(pbi);
        Method reg = AudioManager.class.getDeclaredMethod("registerAudioPolicyStatic", Class.forName("android.media.audiopolicy.AudioPolicy"));
        reg.setAccessible(true);
        int r = (Integer) reg.invoke(null, p);
        if (r != 0) throw new RuntimeException("registerAudioPolicy=" + r);
        policy = p;
    }

    static void unregister() {
        try {
            Method un = AudioManager.class.getDeclaredMethod("unregisterAudioPolicyAsyncStatic", Class.forName("android.media.audiopolicy.AudioPolicy"));
            un.setAccessible(true); un.invoke(null, policy);
        } catch (Throwable e) { log("unregister fail " + e); }
        policy = null;
    }

    // ===== fokus audio ganda (multi audio focus) =====
    // Tanpa ini, video/pesan suara di aplikasi lain mengambil fokus audio dan
    // aplikasi musik menjeda sendiri; pengalihan saja tidak bisa mencegahnya.
    // Fitur ini bawaan Android 11+, mati secara bawaan. Hanya dinyalakan sendiri
    // sesudah pengguna menyetujui di aplikasi (berkas penanda plaroute.mf_ok);
    // plaroute.nomf = pengguna menolak. Kedua berkas tidak ada = belum memutuskan
    // = pengaturan sistem tidak disentuh. Pengaturan ini disimpan Android, jadi
    // bertahan sesudah nyala ulang. Panggilan dan alarm tetap menjeda semuanya.
    static final String NO_MF = "/data/local/tmp/plaroute.nomf", MF_OK = "/data/local/tmp/plaroute.mf_ok";
    static boolean mfChecked = false;
    static boolean mfShouldEnable(boolean okFile, boolean nomfFile, boolean alreadyOn) { return okFile && !nomfFile && !alreadyOn; }
    static void multiFocusOnce(java.util.Set<Integer> uids) {
        if (mfChecked) return;
        mfChecked = true;
        if (!mfShouldEnable(new java.io.File(MF_OK).exists(), new java.io.File(NO_MF).exists(), false)) return;
        if ("1".equals(sh("settings get system multi_audio_focus_enabled"))) return;
        setMultiFocus(true, uids);
    }
    static void flag(String path, boolean present) {
        try { if (present) new java.io.File(path).createNewFile(); else new java.io.File(path).delete(); }
        catch (Throwable e) { log("flag " + path + " fail " + e); }
    }
    static void multiFocusCmd(String c) {
        if (c.equals("on")) { flag(NO_MF, false); flag(MF_OK, true); setMultiFocus(true, null); }
        else if (c.equals("off")) { flag(MF_OK, false); flag(NO_MF, true); setMultiFocus(false, null); }
        System.out.println("multifocus=" + ("1".equals(sh("settings get system multi_audio_focus_enabled")) ? "on" : "off"));
    }
    static void setMultiFocus(boolean on, java.util.Set<Integer> uids) {
        boolean was = anyPlaying(uids);
        try {
            Object as = audioService();
            as.getClass().getMethod("setMultiAudioFocusEnabled", boolean.class).invoke(as, on);
        } catch (Throwable e) { log("multi focus fail " + e); return; }
        sh("settings put system multi_audio_focus_enabled " + (on ? 1 : 0));
        log("multi focus " + (on ? "on" : "off"));
        // mengganti pengaturan ini membuat Android mengirim satu kehilangan fokus ke pemegang
        // fokus sekarang, jadi musik terjeda sekali: lanjutkan lagi
        for (int i = 0; was && i < 8; i++) {
            try { Thread.sleep(1000); } catch (InterruptedException e) { return; }
            if (!anyPlaying(uids)) { sh("cmd media_session dispatch play"); log("music paused by the switch -> resumed"); return; }
        }
    }

    // ===== pemegang fokus sementara (dikte suara / asisten / pesan suara) =====
    // Pemegang fokus sementara membuat aplikasi musik menjeda. Dengan fokus ganda
    // menyala, Android tidak pernah mengembalikan fokus ke aplikasi di daftar fokus
    // ganda, jadi musik tetap terjeda sesudah mikrofon ditutup. Di sela-sela putaran
    // utama, tumpukan fokus diperiksa tiap 250 ms; bila musik sedang diputar tepat
    // sebelum pemegang sementara muncul dan masih terjeda 1 detik sesudah pemegang
    // itu pergi, tombol putar ditekan sekali.
    // "Mikrofon tidak menjeda musik" (bawaan menyala): dengan fokus ganda menyala,
    // aplikasi musik yang meminta fokus lagi tidak mengambil fokus dari mikrofon,
    // jadi keduanya bisa berjalan bersamaan; tombol putar ditekan 0,3 detik sesudah
    // pemegang muncul. Tidak dipakai saat mode audio menyatakan panggilan/berbincang
    // suara (aturan panggilan di mapMain menjeda musik dengan sengaja) dan saat
    // fokus ganda mati.
    // Pemegang fokus yang tidak memakai audio sama sekali (mis. equalizer, UI sistem)
    // tidak dihitung: musik berhenti karena pengguna yang menjeda, dan menekan putar
    // akan membatalkannya (holderUsesAudio).
    static boolean focusArmed = false, holderSeen = false, playedBefore = false, focusErrLogged = false;
    static boolean holderReal = false, holderDone = false, recErrLogged = false;
    static int holderUid = -1;
    static String heldBy = null;
    static final long MIC_KEEP_WAIT_MS = 300;

    static boolean multiFocusOn() { return "1".equals(sh("settings get system multi_audio_focus_enabled")); }
    static boolean holderCounts(boolean holderThere, boolean real, boolean done) { return holderThere && real && !done; }
    static boolean isVoiceSource(int source) { return source != 8 && source != 1999; }   // bukan REMOTE_SUBMIX, bukan HOTWORD

    static boolean holderUsesAudio(int uid) {
        try {
            Object as = audioService();
            for (Object c : (java.util.List<?>) as.getClass().getMethod("getActiveRecordingConfigurations").invoke(as))
                if (isVoiceSource((Integer) c.getClass().getMethod("getClientAudioSource").invoke(c))) return true;
        } catch (Throwable e) {
            if (!recErrLogged) { recErrLogged = true; log("recording check err " + e); }
            return true;
        }
        java.util.Set<Integer> holderOnly = new java.util.HashSet<>();
        holderOnly.add(uid);
        return anyPlaying(holderOnly);
    }

    static void micKeepPlaying(java.util.Set<Integer> uids, String holder) throws InterruptedException {
        Thread.sleep(MIC_KEEP_WAIT_MS);
        if (inCall()) log(holder + " took transient focus in call/voice mode -> left to the call rule");
        else if (!anyPlaying(uids)) { sh("cmd media_session dispatch play"); log(holder + " took transient focus -> music kept playing"); }
        else log(holder + " took transient focus -> music still playing");
    }

    static int micAction(boolean newHolder, boolean playedBefore, boolean keepOn) {
        if (!newHolder || !playedBefore) return 0;
        return keepOn ? 2 : 1;
    }

    static void focusWait(java.util.Set<Integer> uids, long ms) throws InterruptedException {
        long end = System.currentTimeMillis() + ms;
        do {
            String holder = transientHolder(uids);
            if (holder != null && !holderSeen) { holderReal = false; holderDone = false; heldBy = holder; }
            if (holder != null && !holderReal) holderReal = holderUsesAudio(holderUid);
            boolean counts = holderCounts(holder != null, holderReal, holderDone);
            boolean keep = counts && playedBefore && multiFocusOn();
            int act = micAction(counts, playedBefore, keep);
            if (counts) holderDone = true;
            if (act != 0) focusArmed = true;
            if (act == 1) log(holder + " took transient focus -> resume music after it");
            if (act == 2) micKeepPlaying(uids, holder);
            if (holder == null) {
                if (holderSeen && !holderReal && playedBefore) log(heldBy + " held the focus without using audio -> left alone");
                if (focusArmed) {
                    focusArmed = false; Thread.sleep(1000);
                    if (!anyPlaying(uids)) { sh("cmd media_session dispatch play"); log("transient focus over -> music resumed"); }
                }
                playedBefore = !uids.isEmpty() && anyPlaying(uids);
            }
            holderSeen = holder != null;
            Thread.sleep(250);
        } while (System.currentTimeMillis() < end);
    }

    // Nama paket aplikasi bukan tercatat yang memegang fokus sementara
    // (GAIN_TRANSIENT / _MAY_DUCK / _EXCLUSIVE), atau null
    static String transientHolder(java.util.Set<Integer> uids) {
        try {
            Object as = audioService();
            java.util.List<?> l = (java.util.List<?>) as.getClass().getMethod("getFocusStack").invoke(as);
            for (Object f : l) {
                int g = (Integer) f.getClass().getMethod("getGainRequest").invoke(f);
                int uid = (Integer) f.getClass().getMethod("getClientUid").invoke(f);
                if (g >= 2 && g <= 4 && !uids.contains(uid)) { holderUid = uid; return (String) f.getClass().getMethod("getPackageName").invoke(f); }
            }
        } catch (Throwable e) { if (!focusErrLogged) { focusErrLogged = true; log("focus stack err " + e); } }
        return null;
    }
}
