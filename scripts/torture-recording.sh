#!/usr/bin/env bash
# Records on an emulator while everything that can go wrong does, and checks that the recording survives.
#
#   scripts/torture-recording.sh [emulator serial]
#
# Build first with `gradlew :androidApp:assembleDebug`. Needs an emulator with root, which is any image without Google Play.
# It wipes Glaud's data, so it refuses to run on a real phone.
set -u
export MSYS_NO_PATHCONV=1 # stops Git Bash from rewriting Android paths
cd "$(dirname "$0")/.."

SERIAL=${1:-emulator-5554}
ADB=${ADB:-$(command -v adb || ls "${ANDROID_HOME:-${LOCALAPPDATA:-$HOME/Library}/Android/Sdk}"/platform-tools/adb* 2>/dev/null | head -1)}
APK=androidApp/build/outputs/apk/debug/androidApp-debug.apk
FILES=/data/data/app.glaud/files
failures=0

phone() { "$ADB" -s "$SERIAL" shell "$@" | tr -d '\r'; }
pass() { echo "  ok    $1"; }
fail() { echo "  FAIL  $1"; failures=$((failures + 1)); }
app() { phone pidof app.glaud; }
start() { phone am start -n app.glaud/.StartRecordingActivity >/dev/null; }
send() { phone am startservice -n app.glaud/.GlaudService -a "$1" >/dev/null; }
id() { phone cat $FILES/active 2>/dev/null; }
size() { phone stat -c %s "$FILES/recordings/$ID/audio.opus"; }
alerts() { phone dumpsys notification --noredact | awk '/NotificationRecord\(/{ours=index($0,"app.glaud")>0} ours&&/android.title=/'; }

# grows <what> <seconds>: passes once the audio file is growing again
grows() {
    local before now
    before=$(size)
    for _ in $(seq "$2"); do
        sleep 1
        now=$(size)
        if [ "${now:-0}" -gt $((${before:-0} + 400)) ]; then pass "$1"; return; fi # two seconds, even of silence
    done
    fail "$1 (stuck at ${now:-nothing} bytes)"
}
# soon <seconds> <command>: whether it succeeds within that time, because a busy computer is slow
soon() {
    for _ in $(seq "$1"); do
        "${@:2}" && return
        sleep 1
    done
    return 1
}
finished() { info=$(phone cat "$FILES/recordings/$ID/recording.json" | tr -d '\n ') && [[ $info == *'"durationMs"'* ]]; }
copied() { [ "$(phone stat -c %s "/sdcard/Recordings/Glaud/$ID.ogg")" = "$(size)" ]; }
alerted() {
    for _ in $(seq "$2"); do
        if alerts | grep -q "$1"; then pass "warned: $1"; return; fi
        sleep 1
    done
    fail "no warning: $1"
}

case "$SERIAL" in emulator-*) ;; *) echo "Only for emulators"; exit 2 ;; esac
[ -n "$(phone getprop ro.boot.qemu)$(phone getprop ro.kernel.qemu)" ] || { echo "$SERIAL is not an emulator"; exit 2; }
"$ADB" -s "$SERIAL" root >/dev/null; sleep 2; "$ADB" -s "$SERIAL" wait-for-device
[ "$(phone id -u)" = 0 ] || { echo "This emulator has no root. Use an image without Google Play."; exit 2; }

echo "Preparing"
phone am force-stop app.glaud
"$ADB" -s "$SERIAL" install -r -t "$APK" >/dev/null || exit 2
phone pm clear app.glaud >/dev/null
for permission in RECORD_AUDIO POST_NOTIFICATIONS; do phone pm grant app.glaud android.permission.$permission; done
phone input keyevent KEYCODE_WAKEUP; phone wm dismiss-keyguard
start
recording() { ID=$(id); [ -n "$ID" ]; }
soon 30 recording || { echo "Recording did not start"; exit 1; }
grows "recording" 5

echo "Screen off, app killed"
phone input keyevent KEYCODE_HOME; phone input keyevent KEYCODE_SLEEP
phone kill -9 "$(app)"
grows "comes back by itself" 15

echo "Two crashes in a row"
before=$(app)
phone am crash app.glaud; sleep 1; phone am crash app.glaud
grows "goes on" 10
[ "$(app)" = "$before" ] && pass "without a gap" || fail "the app had to restart"

echo "Microphone switched off, then on"
phone cmd sensor_privacy enable 0 microphone
alerted "Check your recording" 40 # an emulator on a busy computer only gets half of its sound
phone cmd sensor_privacy disable 0 microphone
grows "records again" 5

echo "Storage full"
# As an ordinary user, because root may use space that apps cannot.
phone "su 2000 sh -c 'free=\$(df /data | tail -1 | tr -s \" \" | cut -d\" \" -f4); fallocate -l \$((free - 3000))K /data/local/tmp/fill; dd if=/dev/zero of=/data/local/tmp/fill2 bs=4k'" >/dev/null 2>&1
grows "goes on using the reserve" 15
phone rm -f /data/local/tmp/fill /data/local/tmp/fill2

echo "App force-stopped, then opened"
phone am force-stop app.glaud
phone input keyevent KEYCODE_WAKEUP; phone wm dismiss-keyguard
phone am start -n app.glaud/.MainActivity >/dev/null
grows "carries on" 10

echo "Power lost, then on again"
saved=$(size); sleep 6 # every 5 seconds, everything has to arrive on the storage
timeout 3 "$ADB" -s "$SERIAL" shell 'echo b > /proc/sysrq-trigger' # starts again at once, without writing anything first
sleep 8
for _ in $(seq 90); do [ "$(phone getprop sys.boot_completed 2>/dev/null)" = 1 ] && break; sleep 1; done
"$ADB" -s "$SERIAL" root >/dev/null; sleep 2; "$ADB" -s "$SERIAL" wait-for-device
alerted "Tap to continue" 40
[ "$(size)" -ge "$saved" ] && pass "at most the last seconds are gone" || fail "$(size) bytes are left, and there were $saved"
phone dumpsys alarm | grep -q "app.glaud/.RecoveryReceiver" && pass "asks again if nobody taps" || fail "asks only once"
phone input keyevent KEYCODE_WAKEUP; phone wm dismiss-keyguard
phone am start -n app.glaud/.StartRecordingActivity -a fix --es continue "$ID" >/dev/null # what tapping it does
grows "carries on after the tap" 10

echo "Stopped"
send stop
soon 40 finished && pass "saved as one recording" || fail "not completed: $info"
[ "$(phone ls $FILES/recordings | wc -l)" -eq 1 ] && pass "nothing left behind" || fail "extra recordings"
soon 10 copied && pass "safety copy is complete" || fail "safety copy differs"
echo "$info" | grep -o '"gaps":.*\]' | sed 's/^/  /'

[ $failures -eq 0 ] && echo "All good" || { echo "$failures failed"; exit 1; }
