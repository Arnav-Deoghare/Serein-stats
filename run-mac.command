#!/bin/bash
# Builds Serein for this Mac, installs it and opens it. Run it again to update: the history in
# ~/Library/Application Support/Serein is never touched.
#   bash run-mac.command
cd "$(dirname "$0")" || exit 1

fail() { echo; echo "$1"; exit 1; }

# The Gradle in this project runs on JDK 17 to 20. A JDK without jpackage can't make an app.
usable() { [ -x "$1/bin/jpackage" ] && grep -qE '^JAVA_VERSION="(17|18|19|20)[."]' "$1/release" 2>/dev/null; }
JDK=""
for home in "$JAVA_HOME" /Library/Java/JavaVirtualMachines/*/Contents/Home "$HOME"/Library/Java/JavaVirtualMachines/*/Contents/Home \
    /opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home /usr/local/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home; do
    if [ -z "$JDK" ] && usable "$home"; then JDK="$home"; fi
done
[ -n "$JDK" ] || fail "Serein needs JDK 17 to build. Install it from https://adoptium.net (version 17, macOS, .pkg), then run this again."
export JAVA_HOME="$JDK"
echo "Using the JDK in $JDK"

echo "Building Serein ..."
bash ./gradlew -p desktop test createDistributable || fail "Build failed, see above. The installed Serein was left as it is."
BUILT="$HOME/Library/Caches/Serein-build/compose/binaries/main/app/Serein.app"
[ -d "$BUILT" ] || fail "The build didn't make $BUILT."

FOLDER="/Applications"
if [ ! -w "$FOLDER" ]; then FOLDER="$HOME/Applications"; mkdir -p "$FOLDER"; fi
APP="$FOLDER/Serein.app"
PROGRAM="$APP/Contents/MacOS/Serein"
if [ -x "$PROGRAM" ]; then
    echo "Closing the Serein that's running ..."
    "$PROGRAM" --quit
    for _ in 1 2 3 4 5 6 7 8 9 10; do pgrep -f "$PROGRAM" >/dev/null || break; sleep 1; done
    if pgrep -f "$PROGRAM" >/dev/null; then fail "Serein is still running. Quit it from its icon in the menu bar and run this again."; fi
fi

echo "Installing to $APP ..."
# Copied next to it first, so a failure leaves the old one in place.
rm -rf "$APP.new"
ditto "$BUILT" "$APP.new" || fail "Couldn't copy Serein to $FOLDER."
rm -rf "$APP"
mv "$APP.new" "$APP" || fail "Couldn't install Serein to $FOLDER."
open "$APP"
echo
echo "Done. Serein is open, and records from its icon in the menu bar. Closing its window doesn't stop it."
