#!/usr/bin/env bash
set -euo pipefail

PREFIX="${HOME}/.local"
PURGE=0

while [ $# -gt 0 ]; do
    case "$1" in
        --purge) PURGE=1 ;;
        --prefix)
            shift
            PREFIX="${1:?--prefix requires a path}"
            ;;
        -h|--help)
            echo "Usage: ./uninstall.sh [--prefix PATH] [--purge]"
            exit 0
            ;;
        *)
            echo "Unknown option: $1" >&2
            exit 1
            ;;
    esac
    shift
done

rm -rf "$PREFIX/share/spigen-pulse"
rm -f "$PREFIX/bin/spigen-pulse"
rm -f "$PREFIX/share/applications/spigen-pulse.desktop"
for sz in 48 64 128 256 512; do
    rm -f "$PREFIX/share/icons/hicolor/${sz}x${sz}/apps/spigen-pulse.png"
done

if [ "$PURGE" -eq 1 ]; then
    rm -rf "${XDG_CONFIG_HOME:-$HOME/.config}/spigen-pulse"
fi

if command -v gtk-update-icon-cache >/dev/null 2>&1; then
    gtk-update-icon-cache -f -t "$PREFIX/share/icons/hicolor" >/dev/null 2>&1 || true
fi
if command -v update-desktop-database >/dev/null 2>&1; then
    update-desktop-database "$PREFIX/share/applications" >/dev/null 2>&1 || true
fi

echo "Spigen Pulse removed from $PREFIX."
