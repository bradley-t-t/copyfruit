#!/bin/sh
# Installs or updates Copyfruit on a Mac. Each release carries a copy of this file with its own
# version filled in, and the setup guide has the line that runs it.
set -eu

# Nothing runs until the last line, so a download that is cut short does nothing.
install_copyfruit() {
    version=VERSION
    downloads=${COPYFRUIT_DOWNLOADS:-https://github.com/bradley-t-t/copyfruit/releases/download/v$version}

    [ "$(uname -s)" = Darwin ] || fail "This installs Copyfruit on a Mac. On Windows, use the installer."
    [ "$(sw_vers -productVersion | cut -d. -f1)" -ge 14 ] || fail "Copyfruit needs macOS 14 or later."
    if [ "$(sysctl -n hw.optional.arm64 2>/dev/null)" = 1 ]; then
        archive=Copyfruit-mac-apple-silicon.zip
    else
        archive=Copyfruit-mac-intel.zip
    fi

    work=$(mktemp -d)
    trap 'rm -rf "$work"' EXIT
    echo "Downloading Copyfruit $version..."
    curl -fsSL -o "$work/$archive" "$downloads/$archive" || fail "The download failed. Check your connection and try again."
    curl -fsSL -o "$work/sums" "$downloads/SHA256SUMS.txt" || fail "The download failed. Check your connection and try again."
    (cd "$work" && grep "  $archive\$" sums | shasum -a 256 -c - >/dev/null) || fail "The download is damaged. Try again."
    ditto -x -k "$work/$archive" "$work"

    folder=/Applications
    if [ -d "$HOME/Applications/Copyfruit.app" ] || [ ! -w /Applications ]; then folder=$HOME/Applications; fi
    mkdir -p "$folder"
    program=/Copyfruit.app/Contents/MacOS/Copyfruit
    launchctl bootout "gui/$(id -u)/io.github.bradley-t-t.copyfruit" 2>/dev/null || true
    pkill -f "$program" || true
    # macOS opens nothing when it still counts the old copy as running.
    for _ in 1 2 3 4 5 6 7 8 9 10; do
        pgrep -f "$program" >/dev/null || break
        sleep 1
    done
    rm -rf "$folder/Copyfruit.app"
    mv "$work/Copyfruit.app" "$folder/"

    for _ in 1 2 3 4 5; do
        open "$folder/Copyfruit.app" || true
        sleep 2
        pgrep -f "$program" >/dev/null && break
    done
    pgrep -f "$program" >/dev/null || fail "Copyfruit is installed. Open it from the Applications folder."
    echo "Copyfruit is installed and open."
}

fail() {
    echo "$1" >&2
    exit 1
}

install_copyfruit
