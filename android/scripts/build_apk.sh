#!/usr/bin/env bash
set -euo pipefail

# Portable build script: works from a cloned source tree when ANDROID_SDK_ROOT /
# JAVA_HOME are set, and also picks up the local toolchain layout used during authoring.
PROJ="$(cd "$(dirname "$0")/.." && pwd)"

if [ -n "${AGENT_OFFICE_TOOLCHAIN:-}" ]; then
  TOOLCHAIN="$AGENT_OFFICE_TOOLCHAIN"
elif [ -d "$PROJ/../../toolchain" ]; then
  TOOLCHAIN="$(cd "$PROJ/../../toolchain" && pwd)"
else
  TOOLCHAIN=""
fi

SDK="${ANDROID_SDK_ROOT:-${ANDROID_HOME:-}}"
if [ -z "$SDK" ] && [ -n "$TOOLCHAIN" ] && [ -d "$TOOLCHAIN/android-sdk" ]; then
  SDK="$TOOLCHAIN/android-sdk"
fi
if [ -z "$SDK" ] || [ ! -d "$SDK" ]; then
  echo "ANDROID_SDK_ROOT is required (Android SDK with platform 35 and build-tools 35.0.0)" >&2
  exit 1
fi

if [ -n "${AGENT_OFFICE_JAVA_HOME:-}" ]; then
  export JAVA_HOME="$AGENT_OFFICE_JAVA_HOME"
elif [ -z "${JAVA_HOME:-}" ] || [ ! -x "${JAVA_HOME:-}/bin/javac" ]; then
  if [ -n "$TOOLCHAIN" ] && [ -x "$TOOLCHAIN/jdk17/bin/javac" ]; then
    export JAVA_HOME="$TOOLCHAIN/jdk17"
  fi
fi
if [ -z "${JAVA_HOME:-}" ] || [ ! -x "$JAVA_HOME/bin/javac" ]; then
  echo "JAVA_HOME (JDK 17) is required" >&2
  exit 1
fi

BT="${BUILD_TOOLS_DIR:-$SDK/build-tools/35.0.0}"
ANDROID_JAR="${ANDROID_JAR:-$SDK/platforms/android-35/android.jar}"
JAVAC="$JAVA_HOME/bin/javac"
KEYTOOL="$JAVA_HOME/bin/keytool"
KS="${SIGNING_KEYSTORE:-$PROJ/scripts/office-release.keystore}"
KS_PASS="${SIGNING_STORE_PASS:-office-local-sign}"
KS_ALIAS="${SIGNING_KEY_ALIAS:-office}"

# Version is defined once in AppVersion.java; the manifest must stay in sync.
APP_VER_FILE="$PROJ/src/com/agentoffice/app/AppVersion.java"
VER_NAME="$(sed -n 's/.*VERSION_NAME *= *"\([^"]*\)".*/\1/p' "$APP_VER_FILE" | head -1)"
VER_CODE="$(sed -n 's/.*VERSION_CODE *= *\([0-9][0-9]*\).*/\1/p' "$APP_VER_FILE" | head -1)"
MAN_VER_NAME="$(sed -n 's/.*android:versionName="\([^"]*\)".*/\1/p' "$PROJ/AndroidManifest.xml" | head -1)"
MAN_VER_CODE="$(sed -n 's/.*android:versionCode="\([0-9][0-9]*\)".*/\1/p' "$PROJ/AndroidManifest.xml" | head -1)"
if [ -z "$VER_NAME" ] || [ -z "$VER_CODE" ]; then
  echo "Cannot read AppVersion.java VERSION_NAME/VERSION_CODE" >&2
  exit 1
fi
if [ "$VER_NAME" != "$MAN_VER_NAME" ] || [ "$VER_CODE" != "$MAN_VER_CODE" ]; then
  echo "Version mismatch: AppVersion.java=$VER_NAME($VER_CODE) vs AndroidManifest.xml=$MAN_VER_NAME($MAN_VER_CODE)" >&2
  exit 1
fi
echo "Version: $VER_NAME (code $VER_CODE)"

cd "$PROJ"
rm -rf build/res.zip build/base.apk build/gen build/classes build/dex build/unaligned.apk build/aligned.apk
mkdir -p build/gen build/classes build/dex

echo "[1/6] aapt2 compile"
"$BT/aapt2" compile --dir res -o build/res.zip

echo "[2/6] aapt2 link"
"$BT/aapt2" link -o build/base.apk \
  -I "$ANDROID_JAR" \
  --manifest AndroidManifest.xml \
  -R build/res.zip \
  -A assets \
  --java build/gen \
  --auto-add-overlay

echo "[3/6] javac"
find src build/gen -name '*.java' > build/sources.txt
"$JAVAC" --release 11 -encoding UTF-8 -Xlint:-options -classpath "$ANDROID_JAR" -d build/classes @build/sources.txt

echo "[4/6] d8"
find build/classes -name '*.class' > build/classes.txt
"$BT/d8" --release --lib "$ANDROID_JAR" --min-api 26 --output build/dex @build/classes.txt

echo "[5/6] package + zipalign"
cp build/base.apk build/unaligned.apk
python3 - <<'PY'
import zipfile
from pathlib import Path
apk = Path('build/unaligned.apk')
dex = Path('build/dex/classes.dex')
with zipfile.ZipFile(apk, 'a', zipfile.ZIP_DEFLATED) as z:
    z.write(dex, 'classes.dex')
print('classes.dex added:', dex.stat().st_size, 'bytes')
PY
"$BT/zipalign" -f -p 4 build/unaligned.apk build/aligned.apk

echo "[6/6] sign"
APK_OUT="build/office-android-${VER_NAME}.apk"
if [ ! -f "$KS" ]; then
  "$KEYTOOL" -genkeypair -keystore "$KS" -storepass "$KS_PASS" -keypass "$KS_PASS" \
    -alias "$KS_ALIAS" -keyalg RSA -keysize 2048 -validity 10000 \
    -dname "CN=Agent Office, OU=Personal, O=Personal, L=Local, ST=Local, C=CN" >/dev/null 2>&1
fi
"$BT/apksigner" sign --ks "$KS" --ks-key-alias "$KS_ALIAS" \
  --ks-pass "pass:$KS_PASS" --key-pass "pass:$KS_PASS" \
  --out "$APK_OUT" build/aligned.apk

echo "== verify =="
"$BT/apksigner" verify --verbose --print-certs "$APK_OUT" | sed -n '1,18p'
"$BT/aapt2" dump badging "$APK_OUT" | sed -n '1,12p'
ls -lh "$APK_OUT"
