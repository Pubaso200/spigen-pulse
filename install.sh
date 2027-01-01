#!/usr/bin/env bash
# Universal Linux user installer for Spigen Pulse.
# Supports Arch, Debian/Ubuntu/Mint/Pop!_OS, Fedora/Nobara/Bazzite, openSUSE,
# Void, Alpine, Gentoo, and NixOS.
set -euo pipefail

SRC_DIR="$(cd -P "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
PREFIX="${HOME}/.local"
INSTALL_DEPS=0
DEV_LINK=0
RUN_CHECK_ONLY=0

while [ $# -gt 0 ]; do
    case "$1" in
        --install-deps) INSTALL_DEPS=1 ;;
        --dev)          DEV_LINK=1 ;;
        --check)        RUN_CHECK_ONLY=1 ;;
        --prefix)
            shift
            PREFIX="${1:?--prefix requires a path}"
            ;;
        -h|--help)
            cat <<EOF
Usage: ./install.sh [options]

Options:
  --install-deps   Automatically install system dependencies using your distro's package manager
  --dev            Symlink app files from this folder instead of copying
  --check          Only check dependencies and exit
  --prefix PATH    Install prefix (default: ~/.local)
EOF
            exit 0
            ;;
        *)
            echo "Unknown option: $1" >&2
            exit 1
            ;;
    esac
    shift
done

detect_install_cmd() {
    local id="" like=""
    if [ -r /etc/os-release ]; then
        # shellcheck disable=SC1091
        . /etc/os-release
        id="${ID:-}"
        like="${ID_LIKE:-}"
    fi
    local tokens=" ${id,,} ${like,,} "
    case "$tokens" in
        *" arch "*|*" manjaro "*|*" endeavouros "*|*" cachyos "*|*" garuda "*|*" artix "*|*" steamos "*)
            echo "sudo pacman -S --needed python python-gobject python-cairo python-dbus gtk4 libadwaita bluez bluez-utils libpulse playerctl" ;;
        *" debian "*|*" ubuntu "*|*" linuxmint "*|*" pop "*|*" elementary "*|*" zorin "*|*" kali "*|*" mx "*)
            echo "sudo apt update && sudo apt install -y python3 python3-gi python3-gi-cairo python3-cairo python3-dbus gir1.2-gtk-4.0 gir1.2-adw-1 bluez pulseaudio-utils playerctl" ;;
        *" fedora "*|*" nobara "*|*" bazzite "*|*" rhel "*|*" centos "*|*" rocky "*|*" almalinux "*)
            echo "sudo dnf install -y python3 python3-gobject python3-cairo python3-dbus gtk4 libadwaita bluez pulseaudio-utils playerctl" ;;
        *" opensuse"*|*" suse "*|*" sles "*)
            echo "sudo zypper install -y python3 python3-gobject python3-gobject-cairo python3-cairo python3-dbus-python gtk4 typelib-1_0-Gtk-4_0 libadwaita typelib-1_0-Adw-1 bluez pulseaudio-utils playerctl" ;;
        *" void "*)
            echo "sudo xbps-install -Sy python3 python3-gobject python3-cairo python3-dbus gtk4 libadwaita bluez pulseaudio-utils playerctl" ;;
        *" alpine "*)
            echo "sudo apk add python3 py3-gobject3 py3-cairo py3-dbus gtk4.0 libadwaita bluez pulseaudio-utils playerctl" ;;
        *" gentoo "*)
            echo "sudo emerge --ask dev-python/pygobject dev-python/pycairo dev-python/dbus-python gui-libs/gtk gui-libs/libadwaita net-wireless/bluez media-libs/libpulse media-sound/playerctl" ;;
        *" nixos "*)
            echo "nix-shell -p python3Packages.pygobject3 python3Packages.pycairo python3Packages.dbus-python gtk4 libadwaita bluez pulseaudio playerctl gobject-introspection" ;;
        *)
            echo "" ;;
    esac
}

if [ "$INSTALL_DEPS" -eq 1 ]; then
    CMD="$(detect_install_cmd)"
    if [ -z "$CMD" ]; then
        echo "Could not detect package manager. Please install GTK4, Libadwaita, PyGObject, pycairo, dbus-python, BlueZ, and pactl manually." >&2
        exit 1
    fi
    echo "Installing dependencies via:"
    echo "  $CMD"
    eval "$CMD"
fi

PYTHON="${SPIGEN_PYTHON:-/usr/bin/python3}"
[ -x "$PYTHON" ] || PYTHON="$(command -v python3)"

if [ "$RUN_CHECK_ONLY" -eq 1 ]; then
    exec "$PYTHON" "$SRC_DIR/deps.py"
fi

if ! "$PYTHON" "$SRC_DIR/deps.py"; then
    echo ""
    echo "Install missing dependencies first (or re-run with ./install.sh --install-deps)." >&2
    exit 1
fi

APP_DST="$PREFIX/share/spigen-pulse"
BIN_DST="$PREFIX/bin"
DESKTOP_DST="$PREFIX/share/applications"
ICON_ROOT="$PREFIX/share/icons/hicolor"

mkdir -p "$BIN_DST" "$DESKTOP_DST"

if [ "$DEV_LINK" -eq 1 ]; then
    mkdir -p "$(dirname "$APP_DST")"
    rm -rf "$APP_DST"
    ln -s "$SRC_DIR" "$APP_DST"
    chmod +x "$SRC_DIR/spigen-pulse" "$SRC_DIR/app.py"
    ln -sf "$SRC_DIR/spigen-pulse" "$BIN_DST/spigen-pulse"
else
    rm -rf "$APP_DST"
    mkdir -p "$APP_DST"
    cp -f "$SRC_DIR/app.py" "$SRC_DIR/backend.py" "$SRC_DIR/ble_ctrl.py" \
          "$SRC_DIR/ble_winrt.py" "$SRC_DIR/rcsp.py" "$SRC_DIR/sony_ctrl.py" \
          "$SRC_DIR/sony_mdr.py" "$SRC_DIR/themes.py" \
          "$SRC_DIR/deps.py" "$SRC_DIR/win_app.py" "$SRC_DIR/win_audio.py" \
          "$SRC_DIR/hero.png" "$SRC_DIR/icon.png" "$SRC_DIR/icon.ico" "$APP_DST/"
    rm -rf "$APP_DST/heroes"
    cp -r "$SRC_DIR/heroes" "$APP_DST/heroes"
    mkdir -p "$APP_DST/web_ui"
    cp -f "$SRC_DIR/web_ui/index.html" "$SRC_DIR/web_ui/style.css" "$SRC_DIR/web_ui/app.js" "$APP_DST/web_ui/"
    install -m 0755 "$SRC_DIR/spigen-pulse" "$BIN_DST/spigen-pulse"
fi

# Install the 512x512 app icon into the freedesktop hicolor theme.
install_icons() {
    local src_icon="$SRC_DIR/icon.png"
    [ -f "$src_icon" ] || return 0
    install -Dm644 "$src_icon" "$ICON_ROOT/512x512/apps/spigen-pulse.png"
}
install_icons

cat > "$DESKTOP_DST/spigen-pulse.desktop" <<EOF
[Desktop Entry]
Type=Application
Name=Sound Pulse
Comment=Companion app for Spigen SA-HP P10 and Sony MDR headphones
Exec=$BIN_DST/spigen-pulse
Icon=spigen-pulse
Terminal=false
Categories=AudioVideo;Audio;
Keywords=headphones;bluetooth;spigen;p10;anc;eq;
StartupWMClass=dev.ryoku.spigenpulse
EOF

if command -v desktop-file-validate >/dev/null 2>&1; then
    desktop-file-validate "$DESKTOP_DST/spigen-pulse.desktop" || true
fi
if command -v gtk-update-icon-cache >/dev/null 2>&1; then
    gtk-update-icon-cache -f -t "$ICON_ROOT" >/dev/null 2>&1 || true
fi
if command -v update-desktop-database >/dev/null 2>&1; then
    update-desktop-database "$DESKTOP_DST" >/dev/null 2>&1 || true
fi

echo ""
echo "Installed Sound Pulse to:"
echo "  App:     $APP_DST"
echo "  Command: $BIN_DST/spigen-pulse"
echo "  Desktop: $DESKTOP_DST/spigen-pulse.desktop"
echo ""
case ":$PATH:" in
    *":$BIN_DST:"*) ;;
    *) echo "Note: add $BIN_DST to your PATH to run 'spigen-pulse' from any shell." ;;
esac
