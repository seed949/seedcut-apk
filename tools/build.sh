#!/usr/bin/env bash
set -euo pipefail
# Build SeedCut APK without Gradle: aapt2 + javac + d8 + zipalign + apksigner.
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
SDK="${ANDROID_SDK_ROOT:-${ANDROID_HOME:-}}"
BT="$(ls -d "$SDK"/build-tools/* | sort -V | tail -1)"
PLATFORM="$(ls -d "$SDK"/platforms/android-* | sort -V | tail -1)"
OUT="$ROOT/build"
mkdir -p "$OUT/gen" "$OUT/classes" "$OUT/dex"
echo "build-tools: $BT platform: $PLATFORM"

"$BT/aapt2" compile --dir "$ROOT/app/src/main/res" -o "$OUT/res.zip"
"$BT/aapt2" link -o "$OUT/seedcut-unsigned.apk" \
  -I "$PLATFORM/android.jar" \
  --manifest "$ROOT/app/src/main/AndroidManifest.xml" \
  -A "$ROOT/app/src/main/assets" \
  --java "$OUT/gen" \
  --min-sdk-version 26 --target-sdk-version 34 \
  --version-code 1 --version-name "1.0" \
  "$OUT/res.zip"

javac -source 17 -target 17 -cp "$PLATFORM/android.jar" \
  -d "$OUT/classes" \
  $(find "$ROOT/app/src/main/java" "$OUT/gen" -name "*.java")

"$BT/d8" --lib "$PLATFORM/android.jar" --min-api 26 \
  --output "$OUT/dex" $(find "$OUT/classes" -name "*.class")

cd "$OUT/dex" && zip -q ../seedcut-unsigned.apk classes.dex && cd "$ROOT"
"$BT/zipalign" -f 4 "$OUT/seedcut-unsigned.apk" "$OUT/seedcut-aligned.apk"

if [ ! -f "$OUT/seedcut.keystore" ]; then
  keytool -genkeypair -keystore "$OUT/seedcut.keystore" -storepass seedcut123 \
    -keypass seedcut123 -alias seedcut -keyalg RSA -keysize 2048 -validity 10000 \
    -dname "CN=SeedCut, O=Seed, C=ID"
fi
"$BT/apksigner" sign --ks "$OUT/seedcut.keystore" --ks-pass pass:seedcut123 \
  --key-pass pass:seedcut123 --out "$OUT/SeedCut.apk" "$OUT/seedcut-aligned.apk"
"$BT/apksigner" verify --verbose "$OUT/SeedCut.apk"
"$BT/aapt2" dump badging "$OUT/SeedCut.apk" | head -5
ls -lh "$OUT/SeedCut.apk"
