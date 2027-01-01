#!/usr/bin/env bash
# Checks what can be checked about Glaud on a Mac without anyone speaking, clicking or joining a call.
#
#   scripts/check-mac.sh
#
# Runs the tests, builds the app, and has it record while it is killed, asked to quit and opened twice. It records
# silence into a folder of its own, so it touches neither the microphone nor your recordings. Quit Glaud first. macOS may
# ask whether your terminal may record this Mac's sound and control Glaud. Allow both.
set -u
cd "$(dirname "$0")/.."

APP=$PWD/desktopApp/build/compose/binaries/main/app/Glaud.app
TEMP=$(mktemp -d) || exit 1
WORK=$TEMP/glaud # a disk of its own, see survives_a_power_cut
ID=20260101-120000-test
AUDIO=$WORK/recordings/$ID/audio.opus
OPTIONS="-Dglaud.home=$WORK -Dglaud.fakeMicrophone=1 -Dglaud.keepNotifications=1"
failures=0

pass() { echo "  ok    $1"; }
fail() { echo "  FAIL  $1"; failures=$((failures + 1)); }
# check <what> <command...>
check() {
    local what=$1
    shift
    if "$@" >"$TEMP/output" 2>&1; then pass "$what"; else
        fail "$what"
        tail -5 "$TEMP/output" | sed 's/^/        /'
        return 1
    fi
}
# macOS refuses the microphone, without asking, to an app that was signed without this.
may_use_microphone() { codesign -d --entitlements - "$APP" 2>&1 | grep com.apple.security.device.audio-input; }
app() { pgrep -f "$APP/Contents/MacOS/Glaud"; }
size() { wc -c <"$AUDIO" | tr -d ' '; }

# grows <seconds>: whether two more seconds are saved within that time
grows() {
    local before
    before=$(size)
    for _ in $(seq "$1"); do
        sleep 1
        if [ "$(size)" -gt $((before + 400)) ]; then return 0; fi
    done
    echo "stuck at $(size) bytes"
    return 1
}
# A copy of a disk only has what has really arrived on it. Without more than Java's sync, that is missing up to 25 seconds.
survives_a_power_cut() {
    local before saved
    before=$(size)
    sleep 6
    cp "$TEMP/disk.dmg" "$TEMP/cut.dmg"
    hdiutil attach -quiet -nobrowse -mountpoint "$TEMP/cut" "$TEMP/cut.dmg" || return 1
    saved=$(wc -c <"$TEMP/cut/recordings/$ID/audio.opus")
    hdiutil detach -quiet -force "$TEMP/cut"
    echo "Six seconds ago it had $before bytes. Only $saved of them are on the disk."
    [ "$saved" -ge "$before" ]
}
# -128 means that Glaud said no. Without macOS's permission to ask it, there is another number, and Glaud never knew.
refused() { echo "$answer"; [[ $answer == *-128* ]]; }
same_app() { [ -n "$pid" ] && [ "$(app)" = "$pid" ]; }
hears() { sleep 5 | "$1" system | head -c 12 | grep GLAUD; }
closes() {
    for _ in $(seq 15); do
        if [ -z "$(app)" ]; then return 0; fi
        sleep 1
    done
    return 1
}
is_finished() { [ ! -e "$WORK/active" ] && grep -Eq '"durationMs": *[1-9]' "$WORK/recordings/$ID/recording.json"; }

[ "$(uname -sm)" = "Darwin arm64" ] || { echo "This needs a Mac with an Apple chip"; exit 2; }
if pgrep -x Glaud >/dev/null; then echo "Quit Glaud first"; exit 2; fi

old_options=$(launchctl getenv JAVA_TOOL_OPTIONS)
clean_up() {
    rm -f "$WORK/active" # or else Glaud starts again
    app | xargs kill -9 2>/dev/null
    if [ -n "$old_options" ]; then launchctl setenv JAVA_TOOL_OPTIONS "$old_options"; else launchctl unsetenv JAVA_TOOL_OPTIONS; fi
    hdiutil detach -quiet -force "$WORK" 2>/dev/null
    rm -rf "$TEMP"
}
trap clean_up EXIT

echo "Building. The first time takes a while."
check "tests pass" ./gradlew --quiet jvmTest :desktopApp:test
check "the app builds" ./gradlew --quiet :desktopApp:createDistributable || exit 1

echo "Looking inside the app"
for key in NSMicrophoneUsageDescription NSAudioCaptureUsageDescription NSLocalNetworkUsageDescription; do
    check "says why it needs $key" plutil -extract "$key" raw "$APP/Contents/Info.plist"
done
check "is signed for this Mac" codesign --verify --deep "$APP"
check "may ask for the microphone" may_use_microphone
check "the summary engine runs" "$(find "$APP" -name llama-server)" --version
check "this Mac's sound can be captured" hears "$(find "$APP" -name glaud-capture)"

echo "Recording silence"
hdiutil create -quiet -size 100m -fs APFS -layout NONE "$TEMP/disk.dmg" && hdiutil attach -quiet -nobrowse -mountpoint "$WORK" "$TEMP/disk.dmg" || { echo "Could not create a disk for it"; exit 1; }
mkdir -p "$(dirname "$AUDIO")"
base64 --decode >"$AUDIO" <<'END' # one second
T2dnUwACAAAAAAAAAAAs6raJAAAAAPjjzwUBE09wdXNIZWFkAQE4AYA+AAAAAABPZ2dTAAAAAAAAAAAAACzqtokBAAAAYoBsuQEVT3B1c1RhZ3MFAAAAR2
xhdWQAAAAAT2dnUwAAgLsAAAAAAAAs6raJAgAAALvZ+ZEyAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwO4//64
//64//64//64//64//64//64//64//64//64//64//64//64//64//64//64//64//64//64//64//64//64//64//64//64//64//64//64//64//64//
64//64//64//64//64//64//64//64//64//64//64//64//64//64//64//64//64//64//64//5PZ2dTAAS4vAAAAAAAACzqtokDAAAA33z4ogEDuP/+
END
echo "$ID" >"$WORK/active" # as if Glaud had died while recording it
launchctl setenv JAVA_TOOL_OPTIONS "$OPTIONS" # the only way to reach an app that something else opens
[ "$(launchctl getenv JAVA_TOOL_OPTIONS)" = "$OPTIONS" ] || { echo "Could not give Glaud a folder of its own"; exit 1; }

export JAVA_TOOL_OPTIONS=$OPTIONS # an app opened from a terminal also gets what is set there
open "$APP"
check "continues a recording that was cut off" grows 40 || { cat "$WORK/errors.txt" 2>/dev/null; exit 1; }
check "has everything on the disk after six seconds" survives_a_power_cut
pid=$(app)
kill -9 $pid
check "starts again after being killed, and goes on" grows 20
if same_app; then fail "it was not killed"; fi

pid=$(app)
answer=$(osascript -e "tell application \"$APP\" to quit" 2>&1)
sleep 3
check "refuses when it is asked to quit while recording" refused
check "and does not quit" same_app
check "and goes on recording" grows 10
open -n "$APP"
sleep 8
check "opening it twice leaves only one" same_app

kill $pid # which is what happens when the Mac shuts down
check "closes when it has to" closes
check "finishes the recording first" is_finished
sleep 5
check "and stays closed" test -z "$(app)"
check "leaves nothing running" test -z "$(pgrep -f "$APP")"
check "is not slowed down while hidden" test "$(defaults read app.glaud NSAppSleepDisabled)" = 1
check "had no errors" test ! -e "$WORK/errors.txt"

echo
if [ $failures = 0 ]; then echo "All good"; else echo "$failures failed"; exit 1; fi
