#!/usr/bin/env bash
# Build the reproducible Linux source/install tarball attached to GitHub Releases.
# Usage: packaging/build-linux-tarball.sh [output-dir]
set -euo pipefail

ROOT="$(cd -P "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
VERSION="$(python3 - "$ROOT/rcsp.py" <<'PY'
import re, pathlib, sys
m = re.search(r'^APP_VERSION\s*=\s*"([^"]+)"', pathlib.Path(sys.argv[1]).read_text(), re.M)
if not m:
    raise SystemExit("APP_VERSION not found in rcsp.py")
print(m.group(1))
PY
)"
OUT_DIR="${1:-$ROOT/dist}"
mkdir -p "$OUT_DIR"
OUT_DIR="$(cd -P "$OUT_DIR" && pwd)"

TOP="spigen-pulse-${VERSION}"
FILES=(
    app.py
    backend.py
    ble_ctrl.py
    ble_winrt.py
    deps.py
    hero.png
    icon.ico
    icon.png
    install.sh
    LICENSE
    rcsp.py
    README.md
    sony_ctrl.py
    sony_mdr.py
    spigen-pulse
    themes.py
    uninstall.sh
    win_app.py
    win_audio.py
)

DIRS=(
    heroes
    web_ui
)

STAGE="$(mktemp -d)"
trap 'rm -rf "$STAGE"' EXIT
mkdir -p "$STAGE/$TOP"
for f in "${FILES[@]}"; do
    cp "$ROOT/$f" "$STAGE/$TOP/$f"
done
for d in "${DIRS[@]}"; do
    cp -r "$ROOT/$d" "$STAGE/$TOP/$d"
done
chmod +x "$STAGE/$TOP/install.sh" "$STAGE/$TOP/uninstall.sh" "$STAGE/$TOP/spigen-pulse"

ARCHIVE="$OUT_DIR/spigen-pulse-v${VERSION}-linux.tar.gz"
tar --sort=name --mtime='UTC 1970-01-01' --owner=0 --group=0 --numeric-owner \
    --format=ustar -C "$STAGE" -cf - "$TOP" | gzip -n -9 > "$ARCHIVE"
echo "$ARCHIVE"
