#!/usr/bin/env bash
# Builds dist/MultiExpo.apk without Gradle, the same way Recipe Lab does (aapt + javac + d8 + v1 signing).
# The camera runs Android 2.3.7 (API 10): we compile against the API 10 android.jar so a newer
# API is a compile error, not a crash on the camera.
#
# Toolchain (override via environment): ANDROID_SDK, BUILD_TOOLS, JAVA_HOME
set -euo pipefail
cd "$(dirname "$0")"

: "${ANDROID_SDK:=${ANDROID_SDK_ROOT:-${ANDROID_HOME:-$HOME/Android/Sdk}}}"
: "${BUILD_TOOLS:=30.0.3}"
BT="$ANDROID_SDK/build-tools/$BUILD_TOOLS"
AJ="$ANDROID_SDK/platforms/android-10/android.jar"
STUBS=libs/sony-stubs.jar
if [ -n "${JAVA_HOME:-}" ]; then export PATH="$JAVA_HOME/bin:$PATH"; fi

for f in "$AJ" "$BT/aapt" "$BT/zipalign" "$BT/apksigner" "$BT/lib/d8.jar"; do
  [ -e "$f" ] || { echo "missing: $f" >&2; exit 1; }
done
[ -e "$STUBS" ] || ./tools/build-stubs.sh

rm -rf out/gen out/classes out/dex
mkdir -p out/gen out/classes out/dex dist

echo "[1/6] aapt R.java"
"$BT/aapt" package -f -m -J out/gen -M AndroidManifest.xml -S res -I "$AJ"

echo "[2/6] javac (Java 8 source, API 10 boot classpath)"
find src out/gen -name '*.java' > out/sources.txt
javac -encoding UTF-8 -source 8 -target 8 -Xlint:-options -bootclasspath "$AJ" -cp "$STUBS" \
  -d out/classes @out/sources.txt

echo "[3/6] d8 (min-api 10)"
find out/classes -name '*.class' > out/classes.txt
java -cp "$BT/lib/d8.jar" com.android.tools.r8.D8 --release --min-api 10 \
  --lib "$AJ" --classpath "$STUBS" --output out/dex @out/classes.txt

echo "[4/6] aapt package + dex"
"$BT/aapt" package -f -M AndroidManifest.xml -S res -I "$AJ" -F out/unaligned.apk
( cd out/dex && "$BT/aapt" add ../unaligned.apk classes.dex >/dev/null )

echo "[5/6] zipalign"
"$BT/zipalign" -f 4 out/unaligned.apk out/aligned.apk

echo "[6/6] sign (v1 only; the camera does not understand v2/v3)"
# Keep this keystore: an APK signed with a different key cannot be installed over the old one.
[ -e multiexpo.keystore ] || keytool -genkeypair -keystore multiexpo.keystore -alias multiexpo \
  -keyalg RSA -keysize 2048 -validity 10000 -storepass android -keypass android -dname "CN=MultiExpo"
"$BT/apksigner" sign --ks multiexpo.keystore --ks-pass pass:android --key-pass pass:android \
  --min-sdk-version 10 --v1-signing-enabled true --v2-signing-enabled false --v3-signing-enabled false \
  --out dist/MultiExpo.apk out/aligned.apk
"$BT/apksigner" verify --min-sdk-version 10 dist/MultiExpo.apk
echo "BUILD OK: $PWD/dist/MultiExpo.apk"
