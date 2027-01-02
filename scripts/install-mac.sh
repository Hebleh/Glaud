#!/bin/bash
# Builds Glaud, signs it with a certificate that only this Mac has, and puts it into Applications.
#
# macOS remembers who may use the microphone by the app's signature. Without a certificate, every build counts as a new app
# that has to ask again. With this one the answers last, so use this script for every update on your own Mac.
#
# It never touches recordings, and refuses while Glaud is open. For a test, give it another folder than /Applications.
set -euo pipefail
cd "$(dirname "$0")/.."
apps=${1:-/Applications}
app=$apps/Glaud.app
built=$PWD/desktopApp/build/compose/binaries.noindex/main/app/Glaud.app
keys=${GLAUD_SIGNING:-$HOME/.glaud-signing} # whoever has this folder can make an app that macOS takes for Glaud
keychain=$keys/glaud.keychain-db

fail() { echo "$1" >&2; exit 1; }
stop_if_open() { if pgrep -qf "^($app|$built)/Contents/MacOS/Glaud"; then fail "Glaud is open. Quit it when it is not recording, then run this again."; fi; }
signer() { codesign -d -r- "$1" 2>/dev/null; }

make_certificate() {
    [ ! -e "$keys" ] || fail "$keys is not complete. Move it away, then run this again."
    mkdir -m 700 "$keys"
    /usr/bin/openssl rand -hex 24 > "$keys/password"
    local password work
    password=$(cat "$keys/password")
    work=$(mktemp -d)
    cat > "$work/request" <<'END'
[req]
prompt = no
distinguished_name = name
x509_extensions = usage
[name]
CN = Glaud Local Signing
[usage]
basicConstraints = critical, CA:false
keyUsage = critical, digitalSignature
extendedKeyUsage = critical, codeSigning
END
    /usr/bin/openssl req -x509 -newkey rsa:2048 -nodes -days 3650 -config "$work/request" -keyout "$work/key.pem" -out "$work/cert.pem" 2>/dev/null
    /usr/bin/openssl pkcs12 -export -inkey "$work/key.pem" -in "$work/cert.pem" -out "$work/both.p12" -passout "pass:$password"
    security create-keychain -p "$password" "$keychain"
    security set-keychain-settings "$keychain" # never locks by itself
    security import "$work/both.p12" -k "$keychain" -P "$password" -T /usr/bin/codesign > /dev/null
    security set-key-partition-list -S apple-tool:,apple:,codesign: -s -k "$password" "$keychain" > /dev/null
    mv "$work/cert.pem" "$keys/cert.pem" # last, because it shows that the rest worked
    rm -rf "$work"
}

sign() {
    local certificate
    certificate=$(/usr/bin/openssl x509 -in "$keys/cert.pem" -noout -fingerprint -sha1 | sed 's/.*=//; s/://g')
    security unlock-keychain -p "$(cat "$keys/password")" "$keychain"
    # codesign only looks into the keychains that macOS searches, so ours is one of them for a moment.
    searched=()
    while IFS= read -r line; do line=${line#*\"}; searched+=("${line%\"*}"); done < <(security list-keychains -d user)
    trap 'security list-keychains -d user -s "${searched[@]}"' EXIT
    security list-keychains -d user -s "${searched[@]}" "$keychain"
    codesign --force --options runtime --timestamp=none --entitlements desktopApp/mac.entitlements --sign "$certificate" "$1"
    codesign --verify --strict "$1"
}

[ "$(uname)" = Darwin ] || fail "This is for a Mac."
stop_if_open
# Homebrew keeps Java where macOS does not look.
if [ -z "${JAVA_HOME:-}" ] && ! /usr/libexec/java_home > /dev/null 2>&1; then
    for home in /opt/homebrew/opt/openjdk*/libexec/openjdk.jdk/Contents/Home; do [ ! -d "$home" ] || export JAVA_HOME=$home; done
fi
./gradlew --quiet :desktopApp:createDistributable
[ -f "$keys/cert.pem" ] || make_certificate
sign "$built"

stop_if_open # the build takes a while
old=$(mktemp -d)/Glaud.app
[ ! -d "$app" ] || mv "$app" "$old"
if ! mv "$built" "$app" || ! codesign --verify --strict "$app"; then # not a copy, or people find two Glauds and open the wrong one
    rm -rf "$app"
    [ ! -d "$old" ] || mv "$old" "$app"
    fail "Could not install the new version. Everything is as it was."
fi
# What was allowed to a differently signed Glaud still looks switched on, but does nothing.
if [ "$apps" = /Applications ] && [ -d "$old" ] && [ "$(signer "$old")" != "$(signer "$app")" ]; then
    for permission in Microphone AudioCapture; do tccutil reset "$permission" app.glaud > /dev/null || true; done
    echo "macOS will ask for the microphone once more, and then never again."
fi
rm -rf "$old"
echo "Glaud is in $apps."
