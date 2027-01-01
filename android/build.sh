#!/usr/bin/env bash
# Builds and signs SpigenPulse.apk (Android 7.0 API 24 -> Android 17 API 37).
# Zero Gradle daemon needed — pure aapt2 + javac + d8 + zipalign + apksigner!
# Developed by Asmit Upadhyay.
set -euo pipefail

DIR="$(cd -P "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ROOT="$(cd "$DIR/.." && pwd)"
PYTHON="${SPIGEN_PYTHON:-python3}"

SDK="${ANDROID_SDK_ROOT:-${ANDROID_HOME:-}}"
if [ -z "$SDK" ] || [ ! -d "$SDK" ]; then
    for cand in "$HOME/Android/Sdk" "$HOME/.local/opt/android-sdk" "/usr/local/lib/android/sdk"; do
        if [ -d "$cand" ]; then
            SDK="$cand"
            break
        fi
    done
fi
[ -n "$SDK" ] && [ -d "$SDK" ] || { echo "Missing Android SDK (set ANDROID_SDK_ROOT or install platform 35 + build-tools 35.0.0)" >&2; exit 1; }

if [ -z "${BUILD_TOOLS:-}" ]; then
    if [ -d "$SDK/build-tools/35.0.0" ]; then
        BUILD_TOOLS="$SDK/build-tools/35.0.0"
    else
        BUILD_TOOLS="$(find "$SDK/build-tools" -mindepth 1 -maxdepth 1 -type d 2>/dev/null | sort -V | tail -1 || true)"
    fi
fi
if [ -z "${ANDROID_JAR:-}" ]; then
    if [ -f "$SDK/platforms/android-35/android.jar" ]; then
        ANDROID_JAR="$SDK/platforms/android-35/android.jar"
    else
        ANDROID_JAR="$(find "$SDK/platforms" -maxdepth 2 -path '*/android-*/android.jar' 2>/dev/null | sort -V | tail -1 || true)"
    fi
fi
JAVA_HOME="${JAVA_HOME:-$HOME/.local/opt/jdk-25}"
export PATH="$JAVA_HOME/bin:$BUILD_TOOLS:$PATH"

[ -n "$BUILD_TOOLS" ] && [ -x "$BUILD_TOOLS/aapt2" ] || { echo "Missing aapt2 in ${BUILD_TOOLS:-Android build-tools}" >&2; exit 1; }
[ -n "$ANDROID_JAR" ] && [ -f "$ANDROID_JAR" ] || { echo "Missing Android platform android.jar (install Android SDK platform 35)" >&2; exit 1; }
[ -x "$JAVA_HOME/bin/javac" ] || { echo "Missing javac in JAVA_HOME=$JAVA_HOME" >&2; exit 1; }
command -v "$PYTHON" >/dev/null 2>&1 || { echo "Missing Python interpreter: $PYTHON" >&2; exit 1; }

OUT="$DIR/build"
rm -rf "$OUT"
mkdir -p "$OUT/compiled" "$OUT/gen" "$OUT/classes" "$OUT/dex"

# Copy hero.png and all 2D model hero PNGs, and generate crisp mipmap launcher icons from ../icon.png
mkdir -p "$DIR/res/drawable-nodpi"
cp -f "$ROOT/hero.png" "$DIR/res/drawable-nodpi/hero.png"
if [ -d "$ROOT/heroes" ]; then
    for hf in "$ROOT/heroes"/*.png; do
        [ -f "$hf" ] || continue
        base="$(basename "$hf")"
        cp -f "$hf" "$DIR/res/drawable-nodpi/hero_${base}"
    done
fi

"$PYTHON" - "$ROOT/icon.png" "$DIR/res" <<'PY'
import sys, pathlib, gi
gi.require_version("GdkPixbuf", "2.0")
from gi.repository import GdkPixbuf
src, res = sys.argv[1], pathlib.Path(sys.argv[2])
for folder, sz in (
    ("mipmap-mdpi", 48),
    ("mipmap-hdpi", 72),
    ("mipmap-xhdpi", 96),
    ("mipmap-xxhdpi", 144),
    ("mipmap-xxxhdpi", 192),
):
    out = res / folder
    out.mkdir(parents=True, exist_ok=True)
    pb = GdkPixbuf.Pixbuf.new_from_file_at_scale(src, sz, sz, True)
    pb.savev(str(out / "ic_launcher.png"), "png", [], [])
PY

# 1. Compile resources
"$BUILD_TOOLS/aapt2" compile --dir "$DIR/res" -o "$OUT/compiled/res.zip"

# 2. Link resources & generate R.java
"$BUILD_TOOLS/aapt2" link \
    -o "$OUT/unsigned.apk" \
    -I "$ANDROID_JAR" \
    --manifest "$DIR/AndroidManifest.xml" \
    --java "$OUT/gen" \
    "$OUT/compiled/res.zip" \
    --auto-add-overlay

# 3. Compile Java sources (target Java 11 bytecode for universal d8 compatibility)
find "$DIR/src" "$OUT/gen" -name "*.java" > "$OUT/sources.txt"
"$JAVA_HOME/bin/javac" \
    --release 11 \
    -cp "$ANDROID_JAR" \
    -d "$OUT/classes" \
    @"$OUT/sources.txt"

# 4. DEX bytecode (min-api 24 = Android 7.0 Nougat)
find "$OUT/classes" -name "*.class" > "$OUT/classes.txt"
"$BUILD_TOOLS/d8" \
    --min-api 24 \
    --lib "$ANDROID_JAR" \
    --output "$OUT/dex" \
    $(cat "$OUT/classes.txt")

# 5. Add classes.dex to APK (uses Python stdlib zipfile so 'zip' CLI isn't required)
"$PYTHON" - "$OUT/unsigned.apk" "$OUT/dex/classes.dex" <<'PY'
import sys, zipfile
with zipfile.ZipFile(sys.argv[1], "a", compression=zipfile.ZIP_DEFLATED) as zf:
    zf.write(sys.argv[2], "classes.dex")
PY

# 6. Zipalign
"$BUILD_TOOLS/zipalign" -f 4 "$OUT/unsigned.apk" "$OUT/aligned.apk"

# 7. Sign APK (local debug keystore in ~/.android/debug.keystore if absent)
KEYSTORE="${SPIGEN_KEYSTORE:-$HOME/.android/spigen-pulse-dev.jks}"
KEY_ALIAS="${SPIGEN_KEY_ALIAS:-spigenpulse}"
KEY_PASS="${SPIGEN_KEY_PASS:-spigenpulse}"
if [ ! -f "$KEYSTORE" ]; then
    if [ -n "${SPIGEN_KEYSTORE:-}" ]; then
        echo "Configured keystore not found: $KEYSTORE" >&2
        exit 1
    fi
    mkdir -p "$(dirname "$KEYSTORE")"
    "$JAVA_HOME/bin/keytool" -genkeypair -v \
        -keystore "$KEYSTORE" \
        -alias "$KEY_ALIAS" \
        -keyalg RSA -keysize 2048 -validity 10000 \
        -storepass "$KEY_PASS" -keypass "$KEY_PASS" \
        -dname "CN=Asmit Upadhyay, O=Spigen Pulse, C=IN" >/dev/null 2>&1
fi

"$BUILD_TOOLS/apksigner" sign \
    --ks "$KEYSTORE" \
    --ks-key-alias "$KEY_ALIAS" \
    --ks-pass "pass:$KEY_PASS" \
    --key-pass "pass:$KEY_PASS" \
    --v1-signing-enabled true \
    --v2-signing-enabled true \
    --v3-signing-enabled true \
    --out "$DIR/SpigenPulse.apk" \
    "$OUT/aligned.apk"

"$BUILD_TOOLS/apksigner" verify "$DIR/SpigenPulse.apk"
ls -lh "$DIR/SpigenPulse.apk"
echo "Built & signed: $DIR/SpigenPulse.apk"
