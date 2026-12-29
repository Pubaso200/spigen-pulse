#!/usr/bin/env bash
# Builds and signs SpigenPulse.apk (Android 7.0 API 24 -> Android 17 API 37).
# Zero Gradle daemon needed — pure aapt2 + javac + d8 + zipalign + apksigner!
# Developed by Asmit Upadhyay.
set -euo pipefail

DIR="$(cd -P "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ROOT="$(cd "$DIR/.." && pwd)"
SDK="${ANDROID_SDK_ROOT:-${ANDROID_HOME:-$HOME/.local/opt/android-sdk}}"
BUILD_TOOLS="${BUILD_TOOLS:-$SDK/build-tools/35.0.0}"
ANDROID_JAR="${ANDROID_JAR:-$SDK/platforms/android-35/android.jar}"
JAVA_HOME="${JAVA_HOME:-$HOME/.local/opt/jdk-25}"
export PATH="$JAVA_HOME/bin:$BUILD_TOOLS:$PATH"

[ -f "$ANDROID_JAR" ] || { echo "Missing $ANDROID_JAR (install Android SDK platform 35)" >&2; exit 1; }
[ -x "$BUILD_TOOLS/aapt2" ] || { echo "Missing aapt2 in $BUILD_TOOLS" >&2; exit 1; }

OUT="$DIR/build"
rm -rf "$OUT"
mkdir -p "$OUT/compiled" "$OUT/gen" "$OUT/classes" "$OUT/dex"

# Copy hero.png and generate crisp mipmap launcher icons from ../icon.png
mkdir -p "$DIR/res/drawable-nodpi"
cp -f "$ROOT/hero.png" "$DIR/res/drawable-nodpi/hero.png"

python3 - "$ROOT/icon.png" "$DIR/res" <<'PY'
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
python3 - "$OUT/unsigned.apk" "$OUT/dex/classes.dex" <<'PY'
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
