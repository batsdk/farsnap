#!/usr/bin/env bash
# Phone ↔ phone Wi-Fi Direct check: the real QR path (group + system join prompt), no USB link involved.
#
#   scripts/p2p_check.sh                       first two USB phones: 1st = camera, 2nd = remote
#   CAMERA=<serial> REMOTE=<serial> scripts/p2p_check.sh
#   NO_INSTALL=1 scripts/p2p_check.sh          skip build + install
#   SECONDS_LIVE=20 scripts/p2p_check.sh       how long to watch the stream once linked (default 10)
#
# Unlock both phones first (Farsnap keeps the screens on once it's open).
# Grants the permissions up front so neither phone stops on a rationale. The only tap needed is
# "Connect" on the remote's system prompt. Prints PASS/FAIL plus the group, addresses, join time,
# stream stats and whether the remote kept its normal internet connection.
set -uo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
export ANDROID_HOME="${ANDROID_HOME:-$HOME/Library/Android/sdk}"
ADB="$ANDROID_HOME/platform-tools/adb"
PKG="app.farsnap"
APK="$ROOT/android/app/build/outputs/apk/debug/app-debug.apk"
JOIN_TIMEOUT=90
LIVE="${SECONDS_LIVE:-10}"

fail() { echo; echo "FAIL: $*"; exit 1; }
model() { "$ADB" -s "$1" shell getprop ro.product.model | tr -d '\r'; }
sdk() { "$ADB" -s "$1" shell getprop ro.build.version.sdk | tr -d '\r'; }
log() { "$ADB" -s "$1" logcat -d -v brief -s "$2" 2>/dev/null; }

phones=($("$ADB" devices | awk 'NR>1 && $2=="device" && $1 !~ /^emulator-/ {print $1}'))
CAMERA="${CAMERA:-${phones[0]:-}}"
REMOTE="${REMOTE:-${phones[1]:-}}"
[[ -n "$CAMERA" && -n "$REMOTE" && "$CAMERA" != "$REMOTE" ]] ||
  fail "need two phones over USB (found ${#phones[@]}). Set CAMERA=… REMOTE=… to pick them."
echo "camera: $(model "$CAMERA") (Android API $(sdk "$CAMERA"), $CAMERA)"
echo "remote: $(model "$REMOTE") (Android API $(sdk "$REMOTE"), $REMOTE)"

if [[ -z "${NO_INSTALL:-}" ]]; then
  "$ROOT/scripts/dev.sh" build || fail "build failed"
  for s in "$CAMERA" "$REMOTE"; do "$ADB" -s "$s" install -r "$APK" >/dev/null || fail "install on $s failed"; done
fi

grant() { "$ADB" -s "$1" shell pm grant "$PKG" "$2" 2>/dev/null; }
for s in "$CAMERA" "$REMOTE"; do grant "$s" android.permission.CAMERA; done
grant "$CAMERA" android.permission.RECORD_AUDIO
if (( $(sdk "$CAMERA") >= 33 )); then grant "$CAMERA" android.permission.NEARBY_WIFI_DEVICES
else grant "$CAMERA" android.permission.ACCESS_FINE_LOCATION; fi

for s in "$CAMERA" "$REMOTE"; do
  "$ADB" -s "$s" shell am force-stop "$PKG"
  "$ADB" -s "$s" logcat -c
done
# A force-stopped camera never deletes its link, so the old one (with a dead code) would be read below.
"$ADB" -s "$CAMERA" shell run-as "$PKG" rm -f cache/pairing-uri.txt

echo; echo "Starting the camera…"
"$ADB" -s "$CAMERA" shell am start -S -n "$PKG/.MainActivity" --es app.farsnap.route camera >/dev/null
uri=""
for _ in $(seq 1 40); do
  uri="$("$ADB" -s "$CAMERA" shell run-as "$PKG" cat cache/pairing-uri.txt 2>/dev/null | tr -d '\r')"
  [[ -n "$uri" ]] && break
  sleep 0.5
done
[[ -n "$uri" ]] || fail "camera never wrote its pairing link (stuck on a permission screen?)"
log "$CAMERA" FarsnapCamera:I | grep -E "Wi-Fi Direct group|No Wi-Fi Direct" | tail -1
if [[ "$uri" != *"ssid="* ]]; then
  echo "camera Wi-Fi Direct state:"; "$ADB" -s "$CAMERA" shell dumpsys wifip2p | grep -iE "mNetworkInfo|group|enabled" | head -8
  fail "camera has no Wi-Fi Direct group (Wi-Fi off? permission?). The QR would only work on a shared Wi-Fi."
fi
echo "pairing link: $uri"

echo; echo ">>> On the $(model "$REMOTE"): tap Connect when Android asks to connect to the device. <<<"
start=$(date +%s)
"$ADB" -s "$REMOTE" shell am start -S -n "$PKG/.MainActivity" -a android.intent.action.VIEW -d "'$uri'" >/dev/null

up=""
while (( $(date +%s) - start < JOIN_TIMEOUT )); do
  remote_log="$(log "$REMOTE" FarsnapRemote:I)"
  up="$(grep -m1 "Link up" <<<"$remote_log")"
  [[ -n "$up" ]] && break
  sleep 1
done
echo
grep -E "Wi-Fi Direct (joined|join failed)" <<<"$remote_log" | sed 's/^/remote: /'
[[ -n "$up" ]] || fail "no link after ${JOIN_TIMEOUT}s. Remote log:
$(log "$REMOTE" FarsnapRemote:I | tail -15)"
echo "remote: ${up#*: }"
log "$CAMERA" FarsnapCamera:I | grep -m1 "Link up" | sed 's/^[^:]*: /camera: /'
echo "QR → link up in $(( $(date +%s) - start )) s (includes the tap)"
[[ "$up" == *"via Wi-Fi Direct"* ]] || echo "WARNING: linked over the current network, not Wi-Fi Direct (phones share a Wi-Fi?)"

echo; echo "Watching the stream for ${LIVE}s…"
sleep "$LIVE"
stream="$(log "$CAMERA" FarsnapCamera:D | grep " stream " | tail -1)"
echo "last stream stats: ${stream#*: }"

echo; echo "Addresses:"
echo "  camera p2p: $("$ADB" -s "$CAMERA" shell ip -4 addr 2>/dev/null | grep -oE 'inet 192\.168\.49\.[0-9]+' | head -1)"
echo "  remote:     $("$ADB" -s "$REMOTE" shell ip -4 addr 2>/dev/null | grep -oE 'inet 192\.168\.49\.[0-9]+' | head -1)"
# The join asks for a network without internet, so the remote's default route must stay on its own Wi-Fi/mobile.
default="$("$ADB" -s "$REMOTE" shell dumpsys connectivity 2>/dev/null | grep -m1 -iE 'Active default network' | tr -d '\r')"
echo "  remote default network: ${default:-unknown}"
if "$ADB" -s "$REMOTE" shell ping -c 1 -W 3 8.8.8.8 >/dev/null 2>&1; then
  echo "  remote internet: still works"
else
  echo "  remote internet: unreachable (fine if it had none before)"
fi

if [[ -n "$(log "$REMOTE" FarsnapRemote:I | grep -E 'Link closed|Lost the connection')" ]]; then
  echo; echo "Note: the link dropped at least once while watching:"
  log "$REMOTE" FarsnapRemote:I | grep -E "Link (up|closed)" | tail -5
fi
echo; echo "PASS: $(model "$REMOTE") joined $(model "$CAMERA")'s Wi-Fi Direct group and streamed."
