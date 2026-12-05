#!/bin/sh
# Kompilasi route/PlaAppRoute.java menjadi app/src/main/assets/plaroute.dex
# (dibutuhkan sebelum membangun APK; langkah CI menjalankannya, dan dex hasil
# kompilasi juga disimpan di repo sebagai cadangan).
# Pola ini mengikuti route/build_dex.sh milik proyek SplitAudio (MIT).
# Kebutuhan: JDK 17, Android SDK dengan platform android-34 dan build-tools
# yang memuat d8 (ANDROID_HOME atau ANDROID_SDK_ROOT terisi).
set -e
cd "$(dirname "$0")"
SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:?set ANDROID_HOME}}"
AJ="$SDK/platforms/android-34/android.jar"
if [ ! -f "$AJ" ]; then
  NEWEST="$(ls -1 "$SDK/platforms" 2>/dev/null | sort -V | tail -1)"
  AJ="$SDK/platforms/$NEWEST/android.jar"
fi
[ -f "$AJ" ] || { echo "missing android.jar under $SDK/platforms" >&2; exit 1; }
BT="$(ls -1 "$SDK/build-tools" 2>/dev/null | sort -V | tail -1)"
D8="$SDK/build-tools/$BT/d8"
[ -n "$BT" ] && [ -x "$D8" ] || { echo "no build-tools with d8 under $SDK/build-tools" >&2; exit 1; }
echo "using $AJ and build-tools/$BT"
rm -rf out && mkdir -p out/classes
javac --release 8 -encoding UTF-8 -nowarn -cp "$AJ" -d out/classes PlaAppRoute.java
"$D8" --release --min-api 31 --lib "$AJ" --output out out/classes/*.class
mkdir -p ../app/src/main/assets
cp out/classes.dex ../app/src/main/assets/plaroute.dex
rm -rf out
echo "built app/src/main/assets/plaroute.dex"
