#!/usr/bin/env bash
# Gradle-free APK build: aapt2 + javac + d8 + zipalign + apksigner.
# Needs: JDK 17, Android SDK with build-tools and a platform (GitHub's ubuntu runners have both).
set -euo pipefail
cd "$(dirname "$0")"

SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-/usr/local/lib/android/sdk}}"
BT="$(ls -d "$SDK"/build-tools/* | sort -V | tail -1)"
PLAT="$(ls -d "$SDK"/platforms/android-* | sort -V | tail -1)"
JAR="$PLAT/android.jar"
echo "build-tools: $BT"
echo "platform   : $PLAT"

OUT=build
APK_OUT="${1:-PanelBox.apk}"
# Version from tag: v1.2.3 -> code 10203, name 1.2.3 (manifest stays the local default)
VER_ARGS=""
case "${GITHUB_REF_NAME:-}" in
  v[0-9]*.[0-9]*.[0-9]*)
    V="${GITHUB_REF_NAME#v}"; A="${V%%.*}"; R="${V#*.}"; B="${R%%.*}"; C="${R#*.}"
    CODE=$((A*10000 + B*100 + C))
    VER_ARGS="--version-code $CODE --version-name $V"
    echo "tag version: $V code $CODE" ;;
esac
rm -rf "$OUT"
mkdir -p "$OUT/gen" "$OUT/classes" "$OUT/dex"

"$BT/aapt2" compile --dir res -o "$OUT/res.zip"
"$BT/aapt2" link -o "$OUT/base.apk" -I "$JAR" --manifest AndroidManifest.xml \
  --min-sdk-version 24 --target-sdk-version 34 $VER_ARGS --java "$OUT/gen" "$OUT/res.zip"

javac -encoding UTF-8 --release 8 -Xlint:-options -classpath "$JAR" -d "$OUT/classes" \
  $(find "$OUT/gen" src -name '*.java')

"$BT/d8" --release --min-api 24 --lib "$JAR" --output "$OUT/dex" \
  $(find "$OUT/classes" -name '*.class')

cp "$OUT/base.apk" "$OUT/unsigned.apk"
(cd "$OUT/dex" && zip -q ../unsigned.apk classes.dex)
"$BT/zipalign" -f -p 4 "$OUT/unsigned.apk" "$OUT/aligned.apk"

# Signing: use PB_KEYSTORE (+ PB_KS_PASS, PB_KEY_ALIAS, PB_KEY_PASS) if set, else a throwaway debug key.
if [ -z "${PB_KEYSTORE:-}" ]; then
  PB_KEYSTORE="$OUT/debug.jks"; PB_KS_PASS=android; PB_KEY_ALIAS=panelbox; PB_KEY_PASS=android
  keytool -genkeypair -keystore "$PB_KEYSTORE" -storepass "$PB_KS_PASS" -keypass "$PB_KEY_PASS" \
    -alias "$PB_KEY_ALIAS" -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=PanelBox" >/dev/null 2>&1
fi
PB_KEY_PASS="${PB_KEY_PASS:-$PB_KS_PASS}"
"$BT/apksigner" sign --ks "$PB_KEYSTORE" --ks-pass "pass:$PB_KS_PASS" \
  --ks-key-alias "$PB_KEY_ALIAS" --key-pass "pass:$PB_KEY_PASS" --out "$APK_OUT" "$OUT/aligned.apk"

echo "Built $APK_OUT"
