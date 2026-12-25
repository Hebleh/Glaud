#!/usr/bin/env bash
# Shows how much of the processor Glaud uses on a phone, thread by thread. It only looks, so it is safe on a real one.
#
#   scripts/measure-load.sh [serial] [seconds] [app]
#
# A priority of 10 means that Android only gives that thread what other apps leave over. The group says which processor
# cores it may use. Measure in the middle of the work, or the pause after it counts too.
set -u
export MSYS_NO_PATHCONV=1 # stops Git Bash from rewriting Android paths

SERIAL=${1:-emulator-5554}
TIME=${2:-20}
APP=${3:-app.glaud}
ADB=${ADB:-$(command -v adb || ls "${ANDROID_HOME:-${LOCALAPPDATA:-$HOME/Library}/Android/Sdk}"/platform-tools/adb* 2>/dev/null | head -1)}

"$ADB" -s "$SERIAL" shell sh -s "$APP" "$TIME" <<'PHONE' | tr -d '\r' | awk -F '|' -v time="$TIME" -v app="$APP" '
    $1 == "again" { again = 1; next }
    $1 == "all" { if (again) whole = ($2 - before) / 100 / time; else before = $2; next }
    !again { used[$1] = $3; woken[$1] = $4; next }
    { share = ($3 - used[$1]) / 100 / time; wakes = ($4 - woken[$1]) / time; total += share; all += wakes; threads++ }
    share >= 0.001 || wakes >= 1 { printf "%8.3f %12.1f %9s  %-12s %s\n", share, wakes, $5, $6, $2 | "sort -rn" }
    END {
        if (!threads) { print app " is not running"; exit 1 }
        close("sort -rn")
        if (whole - total >= 0.005) printf "%8.3f %38s\n", whole - total, "threads that have ended"
        printf "%8.3f %12.1f  in all, over %d seconds\n", whole, all, time
    }
    BEGIN { print "   cores  wake-ups/s  priority  group        thread" }'
app=$1; time=$2
look() {
    read -r stat < /proc/$(pidof $app)/stat && { set -- ${stat##*\) }; echo "all|$((${12} + ${13}))"; }
    for task in /proc/$(pidof $app)/task/*; do
        read -r stat < $task/stat || continue
        name=${stat#*\(}; name=${name%\)*}
        wakes=0; while read -r key value; do [ "$key" = voluntary_ctxt_switches: ] && wakes=$value; done < $task/status
        read -r group < $task/cpuset
        set -- ${stat##*\) }
        echo "${task##*/}|$name|$((${12} + ${13}))|$wakes|${17}|$group"
    done 2>/dev/null
}
look; sleep $time; echo again; look
PHONE
