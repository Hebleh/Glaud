#!/usr/bin/env bash
# Everything that has to pass before a push, in about two minutes. On Windows, run it in Git Bash.
cd "$(dirname "$0")/.." || exit 1
gradle=${GRADLE:-./gradlew} # or another way to start it
bad=0
check() {
    echo "== $1"
    shift
    "$@" || bad=1
}

phone=:androidApp:compileReleaseKotlin
if [ -z "${ANDROID_HOME:-}" ] && [ ! -f local.properties ]; then phone='' && echo "Without the Android SDK, this leaves out the phone app."; fi
check "The whole app" $gradle jvmTest :desktopApp:test $phone --parallel --continue --quiet
check "The base app without local models" $gradle jvmTest :desktopApp:test $phone --parallel --continue --quiet -PlocalModels=false
if command -v node > /dev/null; then check "The relay" node --test relay/test/*.test.mjs; else echo "Without Node, this leaves out the relay."; fi

if [ $bad = 0 ]; then echo "All good."; else echo "Something is broken, see above."; fi
exit $bad
