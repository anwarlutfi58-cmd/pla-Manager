#!/system/bin/sh
# plaroute.sh — menyalakan/mematikan pembantu Pemisah Suara Mode Lanjutan
# PLA Manajer (berjalan sebagai pengguna shell, lewat ADB bawaan atau Shizuku).
# Diadaptasi dari approute.sh milik proyek SplitAudio (MIT,
# https://github.com/monarchsofchaos004-gif/splitaudio).
#
# Pemakaian: sh /data/local/tmp/plaroute.sh startmap|stop|status|players|playstate|multifocus on|off|state
#   startmap  = mode pilihan per aplikasi: $D/plaroute.pkgmap (ditulis aplikasi,
#               baris "speaker:pkg,pkg" / "bt:pkg,pkg") diubah ke uid lalu
#               pembantu PlaAppRoute map dijalankan. Bila pembantu sudah jalan,
#               berkas petanya saja yang diganti — pembantu membaca ulang
#               petanya sendiri (ia mengawasi waktu ubah berkas).
#   playstate = menjalankan PlaAppRoute status sekali jalan (baris PLAY).
D=/data/local/tmp; LOG=$D/plaroute.log
pid(){ pgrep -f "app_process /system/bin PlaAppRoute" | head -1; }
trimlog(){ S=$(wc -c < $LOG 2>/dev/null); [ "${S:-0}" -gt 1048576 ] && { tail -n 300 $LOG > $LOG.tmp && cat $LOG.tmp > $LOG; rm -f $LOG.tmp; }; return 0; }
case "$1" in
  startmap)
    trimlog
    # nama paket -> uid (semua pengguna/ruang kedua juga); satu panggilan pm,
    # paket yang tidak dikenal dilewati
    ALL=$(pm list packages -U)
    : > $D/plaroute.map.new
    while IFS=: read t pk; do
      [ -z "$t" ] && continue
      L=""; for p in $(echo "$pk" | tr ',' ' '); do u=$(echo "$ALL" | grep "^package:$p " | sed 's/.*uid://'); [ -n "$u" ] && L="$L${L:+,}$u"; done
      [ -n "$L" ] && echo "$t:$L" >> $D/plaroute.map.new
    done < $D/plaroute.pkgmap
    chmod 644 $D/plaroute.map.new; mv -f $D/plaroute.map.new $D/plaroute.map
    [ -s $D/plaroute.map ] || { echo "empty map"; exit 1; }
    P=$(pid); [ -n "$P" ] && { echo "already pid=$P"; exit 0; }
    CLASSPATH=$D/plaroute.dex setsid nohup app_process /system/bin PlaAppRoute map $D/plaroute.map >> $LOG 2>&1 < /dev/null &
    sleep 2; echo "started pid=$(pid)"; tail -2 $LOG ;;
  stop) P=$(pid); [ -n "$P" ] && kill $P; echo "stopped" ;;
  status) P=$(pid); echo "pid=${P:-none}"; tail -3 $LOG 2>/dev/null ;;
  players) CLASSPATH=$D/plaroute.dex app_process /system/bin PlaAppRoute players ;;
  playstate) CLASSPATH=$D/plaroute.dex app_process /system/bin PlaAppRoute status ;;
  multifocus) CLASSPATH=$D/plaroute.dex app_process /system/bin PlaAppRoute multifocus "${2:-state}" 2>&1 | tail -1 ;;
esac
