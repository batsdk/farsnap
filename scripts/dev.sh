#!/usr/bin/env bash
# Farsnap dev helper — build, install and run without Android Studio.
#   scripts/dev.sh build            assemble debug APK
#   scripts/dev.sh emu              boot the emulator (background)
#   scripts/dev.sh devices          list devices
#   scripts/dev.sh install [serial] build + install + launch (all devices if no serial)
#   scripts/dev.sh link             forward Mac:47820 -> phone:47820 so the emulator can reach the phone
#   scripts/dev.sh link-rev         reverse: emulator is camera, phone is remote (connect to 127.0.0.1:47820)
#   scripts/dev.sh logs [serial]    logcat filtered to Farsnap
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
export ANDROID_HOME="${ANDROID_HOME:-$HOME/Library/Android/sdk}"
# Gradle/AGP need JDK 17-25; Homebrew's default JDK may be newer.
if [[ -z "${JAVA_HOME:-}" ]]; then
  JBR="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
  if [[ -d "$JBR" ]]; then export JAVA_HOME="$JBR"; else export JAVA_HOME="$(/usr/libexec/java_home -v 21)"; fi
fi
ADB="$ANDROID_HOME/platform-tools/adb"
EMU="$ANDROID_HOME/emulator/emulator"
AVD="${FARSNAP_AVD:-Medium_Phone_API_37.0}"
PKG="app.farsnap"
APK="$ROOT/android/app/build/outputs/apk/debug/app-debug.apk"
PORT=47820

build() { (cd "$ROOT/android" && ./gradlew assembleDebug --console=plain -q); }

# Physical devices only (excludes emulator-*).
phone() { "$ADB" devices | awk 'NR>1 && $2=="device" && $1 !~ /^emulator-/ {print $1; exit}'; }

case "${1:-}" in
  build) build ;;
  emu) nohup "$EMU" -avd "$AVD" -no-snapshot-save -camera-back virtualscene >/dev/null 2>&1 &
       "$ADB" wait-for-device && echo "emulator booting" ;;
  devices) "$ADB" devices -l ;;
  install)
    build
    serials="${2:-$("$ADB" devices | awk 'NR>1 && $2=="device" {print $1}')}"
    for s in $serials; do
      "$ADB" -s "$s" install -r "$APK" >/dev/null && echo "installed on $s"
      "$ADB" -s "$s" shell am start -n "$PKG/.MainActivity" >/dev/null
    done ;;
  link)
    p="$(phone)"; [[ -n "$p" ]] || { echo "no physical phone connected"; exit 1; }
    "$ADB" -s "$p" forward tcp:$PORT tcp:$PORT
    echo "Mac:$PORT -> $p:$PORT. On the emulator remote, connect to 10.0.2.2:$PORT" ;;
  link-rev)
    p="$(phone)"; [[ -n "$p" ]] || { echo "no physical phone connected"; exit 1; }
    e="$("$ADB" devices | awk 'NR>1 && $2=="device" && $1 ~ /^emulator-/ {print $1; exit}')"
    [[ -n "$e" ]] || { echo "no emulator running"; exit 1; }
    "$ADB" -s "$e" forward tcp:$((PORT+1)) tcp:$PORT
    "$ADB" -s "$p" reverse tcp:$PORT tcp:$((PORT+1))
    echo "$p:$PORT -> Mac:$((PORT+1)) -> $e:$PORT. On the phone remote, connect to 127.0.0.1:$PORT" ;;
  logs) "$ADB" ${2:+-s "$2"} logcat -v color --pid="$("$ADB" ${2:+-s "$2"} shell pidof -s $PKG)" ;;
  *) sed -n '2,10p' "$0"; exit 1 ;;
esac
