#!/bin/sh
# Installs or updates Copyfruit on a Mac or a Linux computer. Each release carries a copy of this
# file with its own version filled in, and the setup guide has the line that runs it.
set -eu

# Nothing runs until the last line, so a download that is cut short does nothing.
install_copyfruit() {
    version=VERSION
    downloads=${COPYFRUIT_DOWNLOADS:-https://github.com/bradley-t-t/copyfruit/releases/download/v$version}
    work=$(mktemp -d)
    trap 'rm -rf "$work"' EXIT

    case $(uname -s) in
        Darwin) install_on_mac ;;
        Linux) install_on_linux ;;
        *) fail "This installs Copyfruit on a Mac or a Linux computer. On Windows, use the installer." ;;
    esac
}

install_on_mac() {
    [ "$(sw_vers -productVersion | cut -d. -f1)" -ge 14 ] || fail "Copyfruit needs macOS 14 or later."
    if [ "$(sysctl -n hw.optional.arm64 2>/dev/null)" = 1 ]; then
        archive=Copyfruit-mac-apple-silicon.zip
    else
        archive=Copyfruit-mac-intel.zip
    fi
    download "shasum -a 256"
    ditto -x -k "$work/$archive" "$work"

    folder=/Applications
    if [ -d "$HOME/Applications/Copyfruit.app" ] || [ ! -w /Applications ]; then folder=$HOME/Applications; fi
    mkdir -p "$folder"
    program=/Copyfruit.app/Contents/MacOS/Copyfruit
    launchctl bootout "gui/$(id -u)/io.github.bradley-t-t.copyfruit" 2>/dev/null || true
    pkill -f "$program" || true
    # macOS opens nothing when it still counts the old copy as running.
    await_end "$program"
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

install_on_linux() {
    case $(uname -m) in
        x86_64) archive=Copyfruit-linux-x64.tar.gz ;;
        aarch64) archive=Copyfruit-linux-arm64.tar.gz ;;
        *) fail "Copyfruit needs a 64-bit Intel, AMD or ARM computer." ;;
    esac
    download sha256sum
    tar -xzf "$work/$archive" -C "$work"
    missing=$(find "$work/Copyfruit/lib" -name '*.so' -exec ldd {} + 2>/dev/null | awk '/not found/ && $1 !~ /^lib(jvm|java|awt|jli|verify|net|nio|mlib_image|freetype|fontmanager|awt_xawt)\.so/ { print $1 }' | sort -u | tr '\n' ' ')
    [ -z "$missing" ] || fail "Copyfruit needs these libraries from your system first: $missing"

    share=$HOME/.local/share
    program=$share/copyfruit/app/bin/Copyfruit
    end_program TERM || true
    for _ in 1 2 3 4 5 6 7 8 9 10; do
        end_program 0 || break
        sleep 1
    done
    end_program KILL || true
    mkdir -p "$share/copyfruit" "$share/applications" "$share/icons/hicolor/scalable/apps" "$HOME/.local/bin"
    rm -rf "$share/copyfruit/app"
    mv "$work/Copyfruit" "$share/copyfruit/app"
    ln -sf "$program" "$HOME/.local/bin/copyfruit"
    cp "$share/copyfruit/app/lib/copyfruit.svg" "$share/icons/hicolor/scalable/apps/"
    cat > "$share/applications/copyfruit.desktop" <<ENTRY
[Desktop Entry]
Type=Application
Name=Copyfruit
Comment=Shares the clipboard with your other devices
Exec="$program"
Icon=copyfruit
Categories=Utility;
StartupWMClass=Copyfruit
ENTRY

    if [ -z "${DISPLAY:-}" ]; then
        echo "Copyfruit is installed. Open it from your applications."
        return
    fi
    setsid "$program" </dev/null >/dev/null 2>&1 &
    echo "Copyfruit is installed and open."
}

# Fetches the archive into the work folder and checks it with the given command.
download() {
    echo "Downloading Copyfruit $version..."
    curl -fsSL -o "$work/$archive" "$downloads/$archive" || fail "The download failed. Check your connection and try again."
    curl -fsSL -o "$work/sums" "$downloads/SHA256SUMS.txt" || fail "The download failed. Check your connection and try again."
    (cd "$work" && grep "  $archive\$" sums | $1 -c - >/dev/null) || fail "The download is damaged. Try again."
}

# Sends a signal to every running copy, and fails when there is none. A copy is found by the end of
# its file's path, because it runs under more than one name, the home folder may itself be a link,
# and Linux marks the file of a copy that was since replaced.
end_program() {
    found=1
    for process in /proc/[0-9]*; do
        case $(readlink "$process/exe" 2>/dev/null) in
            */.local/share/copyfruit/app/bin/Copyfruit | */.local/share/copyfruit/app/bin/Copyfruit" (deleted)")
                if kill -"$1" "${process#/proc/}" 2>/dev/null; then found=0; fi
                ;;
        esac
    done
    return $found
}

await_end() {
    for _ in 1 2 3 4 5 6 7 8 9 10; do
        pgrep -f "$1" >/dev/null || break
        sleep 1
    done
}

fail() {
    echo "$1" >&2
    exit 1
}

install_copyfruit
