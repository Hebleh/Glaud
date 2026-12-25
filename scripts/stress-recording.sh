#!/usr/bin/env bash
# Records while the phone is used for other things, and checks that nothing is missing.
#
#   scripts/stress-recording.sh [serial] [minutes in use] [minutes with the screen off]
#
# Made for real phones: it needs no root, installs and deletes nothing, and puts every setting back. Install Glaud and
# allow it to use the microphone first, then unlock the phone and leave it alone until this is done. It opens public
# pages in the browser, with the sound off, and leaves a tab and a recording behind. On an emulator it also gets a call.
# For a class with the phone in a pocket: 0 minutes in use and 75 with the screen off, which also works on a locked phone.
set -u
export MSYS_NO_PATHCONV=1 # stops Git Bash from rewriting Android paths

SERIAL=${1:-emulator-5554}
MINUTES=${2:-5}
OFF=${3:-1}
ADB=${ADB:-$(command -v adb || ls "${ANDROID_HOME:-${LOCALAPPDATA:-$HOME/Library}/Android/Sdk}"/platform-tools/adb* 2>/dev/null | head -1)}
TILE=app.glaud/.RecordTile
failures=0

phone() { "$ADB" -s "$SERIAL" shell "$@" | tr -d '\r'; }
pass() { echo "  ok    $1"; }
fail() { echo "  FAIL  $1"; failures=$((failures + 1)); }
app() { phone pidof app.glaud; }
notifications() { phone dumpsys notification --noredact | awk '/NotificationRecord\(/{ours=index($0,"app.glaud")>0} ours&&/android.title=/' | sed 's/.*(\(.*\))/\1/'; }
copies() { phone "content query --uri content://media/external/audio/media --projection _display_name:duration --where \"relative_path='Recordings/Glaud/'\"" | grep -o '_display_name=.*' | sort; }
microphone() { phone dumpsys audio | grep 'pack:app.glaud' | grep -E 'rec (start|update|stop)'; }
tile() { phone "cmd statusbar expand-settings; sleep 1.5; cmd statusbar click-tile $TILE; sleep 1; cmd statusbar collapse"; }

# The browser shows all pages that name the same sender in one tab, so that this does not leave dozens behind.
page() { phone "am start -a android.intent.action.VIEW -d '$1' --es com.android.browser.application_id app.glaud.test >/dev/null 2>&1"; sleep "${2:-5}"; }
scroll() { for _ in 1 2 3 4; do phone input swipe $((width / 2)) $((height * 7 / 10)) $((width / 2)) $((height * 3 / 10)) 220; sleep 0.6; done; }

reading() { for site in en.wikipedia.org/wiki/Glycolysis www.nasa.gov developer.mozilla.org/en-US/docs/Web www.gutenberg.org; do page "https://$site"; scroll; done; }
video() { page 'https://www.youtube.com/watch?v=aqz-KE-bpKQ' 25; }
map() { page 'geo:42.3601,-71.0942?z=15' 8; scroll; }
switching() {
    phone input keyevent KEYCODE_APP_SWITCH; sleep 2; phone input keyevent KEYCODE_HOME; sleep 1
    phone cmd statusbar expand-notifications; sleep 2; phone cmd statusbar collapse; sleep 1
}
looks() { # rotating, dark mode, bigger text
    phone settings put system accelerometer_rotation 0
    for side in 1 0 3 0; do phone settings put system user_rotation $side; sleep 2; done
    for mode in yes no; do phone cmd uimode night $mode >/dev/null; sleep 2; done
    for size in 1.3 1.0; do phone settings put system font_scale $size; sleep 2; done
}
saver() { phone "cmd battery unplug; settings put global low_power 1"; reading; phone "settings put global low_power 0; cmd battery reset"; }
offline() {
    case "$SERIAL" in *:* | *_adb-tls*) return ;; esac # would cut the connection to this phone
    phone cmd connectivity airplane-mode enable; sleep 6; phone cmd connectivity airplane-mode disable; sleep 4
}
call() {
    case "$SERIAL" in emulator-*) ;; *) return ;; esac
    "$ADB" -s "$SERIAL" emu gsm call 5551234567 >/dev/null; sleep 8; "$ADB" -s "$SERIAL" emu gsm cancel 5551234567 >/dev/null; sleep 2
}
swiping() { # Glaud itself, out of the list of recent apps
    phone am start -n app.glaud/.MainActivity >/dev/null; sleep 2; phone input keyevent KEYCODE_APP_SWITCH; sleep 2
    phone input swipe $((width / 2)) $((height / 2)) $((width / 2)) $((height / 14)) 150; sleep 2; phone input keyevent KEYCODE_HOME; sleep 5
}

[ -n "$(phone pm path app.glaud)" ] || { echo "Install Glaud on $SERIAL first"; exit 2; }
phone dumpsys package app.glaud | grep -q 'RECORD_AUDIO: granted=true' || { echo "Open Glaud on the phone and allow the microphone first"; exit 2; }
case "$(notifications)" in *Recording* | *Paused*) echo "Glaud is busy recording"; exit 2 ;; esac
phone input keyevent KEYCODE_WAKEUP; phone wm dismiss-keyguard; sleep 1
[ "$MINUTES" -gt 0 ] && phone dumpsys window | grep -q 'mDreamingLockscreen=true' && { echo "Unlock the phone first"; exit 2; }
read -r width height < <(phone wm size | tail -1 | grep -o '[0-9]*x[0-9]*' | tr x ' ')

rotation=$(phone settings get system accelerometer_rotation); side=$(phone settings get system user_rotation)
text=$(phone settings get system font_scale); night=$(phone cmd uimode night | sed 's/.*: //')
volume=$(phone cmd media_session volume --stream 3 --get | grep -o 'volume is [0-9]*' | grep -o '[0-9]*')
timeout=$(phone settings get system screen_off_timeout); tiles=$(phone settings get secure sysui_qs_tiles)
restore() {
    phone "cmd battery reset" >/dev/null
    case "$tiles" in *"$TILE"*) ;; *) phone cmd statusbar remove-tile $TILE ;; esac
    [ "$MINUTES" -gt 0 ] || return # nothing else was changed
    phone "settings put system accelerometer_rotation $rotation; settings put system user_rotation $side; settings put system font_scale $text; settings put system screen_off_timeout $timeout"
    phone "cmd uimode night $night; settings put global low_power 0; cmd media_session volume --stream 3 --set ${volume:-0}" >/dev/null
}
trap restore EXIT
[ "$MINUTES" -gt 0 ] && phone "cmd media_session volume --stream 3 --set 0; settings put system screen_off_timeout 600000" >/dev/null
case "$tiles" in *"$TILE"*) ;; *) phone cmd statusbar add-tile $TILE; sleep 2 ;; esac

before=$(copies)
muted=$(microphone | grep -c '[^t] silenced')
tile
for _ in $(seq 10); do notifications | grep -qx Recording && break; sleep 0.5; done
notifications | grep -qx Recording || { echo "Recording did not start"; exit 1; }
started=$(phone date +%s)
process=$(app)
echo "Recording on $SERIAL for about $MINUTES minutes, and $OFF with the screen off"

while [ $(($(phone date +%s) - started)) -lt $((MINUTES * 60)) ]; do
    for scene in reading video map switching looks saver offline call swiping; do
        [ $(($(phone date +%s) - started)) -lt $((MINUTES * 60)) ] || break
        $scene
        if [ "$(app)" != "$process" ]; then fail "$scene: the app had to restart"; process=$(app); continue; fi
        title=$(notifications | grep -E 'Recording|Paused|No sound|Check' | head -1)
        [ "$title" = Recording ] && pass "$scene" || fail "$scene: the phone shows '$title'"
    done
done
# On a cable, a phone never saves power the way it does in a pocket. So it has to believe that there is none.
phone "input keyevent KEYCODE_HOME; cmd battery unplug; input keyevent KEYCODE_SLEEP"; sleep $((OFF * 60))
[ "$(app)" = "$process" ] && pass "$OFF min with the screen off, power saving: $(phone 'cmd deviceidle get light; cmd deviceidle get deep' | tr '\n' ' ')" || fail "the app had to restart with the screen off"
phone cmd battery reset

phone input keyevent KEYCODE_WAKEUP; sleep 1
lasted=$(($(phone date +%s) - started))
tile
for _ in $(seq 20); do notifications | grep -qx Recording || break; sleep 0.5; done
sleep 5
new=$(comm -13 <(echo "$before") <(copies))
length=$(echo "$new" | grep -o 'duration=[0-9]*' | grep -o '[0-9]*')
[ "$(echo "$new" | grep -c duration)" = 1 ] && pass "saved as one recording" || fail "expected one new recording, found: ${new:-none}"
[ "${length:-0}" -ge $(((lasted - 2) * 1000)) ] && pass "$lasted s went by, $((${length:-0} / 1000)) s are saved" || fail "$lasted s went by, but only $((${length:-0} / 1000)) s are saved"
[ "$(microphone | grep -c '[^t] silenced')" = "$muted" ] && pass "Android never muted the microphone" || fail "Android muted the microphone at some point"

[ $failures -eq 0 ] && echo "All good" || { echo "$failures failed"; exit 1; }
