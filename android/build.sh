#!/usr/bin/env bash
# Build the Aeri Android APK without Gradle: aapt2 + javac + d8 + apksigner.
#
# Needs: a JDK 17 (JAVA_HOME or java on PATH) and Android SDK build-tools
# plus a platform android.jar. Point these at your SDK if the defaults
# don't find them:
#   ANDROID_HOME=/path/to/sdk ./build.sh
#   BUILD_TOOLS=/path/to/build-tools ANDROID_JAR=/path/to/android.jar ./build.sh
#
# Signing: set KEYSTORE / KEYSTORE_PASS / KEY_ALIAS to sign with your own
# key; otherwise a local debug keystore is generated (build/debug.keystore).
# Output: build/Aeri.apk
set -euo pipefail
cd "$(dirname "$0")"

JAVA_HOME="${JAVA_HOME:-}"
if [ -n "$JAVA_HOME" ]; then
  JAVAC="$JAVA_HOME/bin/javac"; JAVA="$JAVA_HOME/bin/java"; KEYTOOL="$JAVA_HOME/bin/keytool"
else
  JAVAC=javac; JAVA=java; KEYTOOL=keytool
fi

# Find build-tools (aapt2/d8/zipalign/apksigner) and android.jar.
if [ -z "${BUILD_TOOLS:-}" ]; then
  for base in "${ANDROID_HOME:-}" "${ANDROID_SDK_ROOT:-}" "$HOME/Android/Sdk" \
              /usr/lib/android-sdk /opt/android-sdk; do
    [ -n "$base" ] && [ -d "$base/build-tools" ] || continue
    BUILD_TOOLS="$(ls -d "$base"/build-tools/*/ | sort -V | tail -1)"
    [ -n "$BUILD_TOOLS" ] && break
  done
fi
if [ -z "${ANDROID_JAR:-}" ]; then
  for base in "${ANDROID_HOME:-}" "${ANDROID_SDK_ROOT:-}" "$HOME/Android/Sdk" \
              /usr/lib/android-sdk /opt/android-sdk; do
    [ -n "$base" ] && [ -d "$base/platforms" ] || continue
    ANDROID_JAR="$(ls "$base"/platforms/*/android.jar 2>/dev/null | sort -V | tail -1)"
    [ -n "$ANDROID_JAR" ] && break
  done
fi
: "${BUILD_TOOLS:?Android build-tools not found; set ANDROID_HOME or BUILD_TOOLS}"
: "${ANDROID_JAR:?android.jar not found; set ANDROID_HOME or ANDROID_JAR}"
export PATH="$(dirname "$JAVAC"):$PATH"

APP=app/src/main
BUILD=build
rm -rf "$BUILD/classes" "$BUILD/dex" "$BUILD/gen"
mkdir -p "$BUILD/classes" "$BUILD/dex" "$BUILD/gen"

"$BUILD_TOOLS/aapt2" compile --dir "$APP/res" -o "$BUILD/compiled.zip"
"$BUILD_TOOLS/aapt2" link -o "$BUILD/unsigned.apk" \
  -I "$ANDROID_JAR" --manifest "$APP/AndroidManifest.xml" \
  --java "$BUILD/gen" \
  --min-sdk-version 26 --target-sdk-version 35 \
  --version-code 4 --version-name 2.2 \
  "$BUILD/compiled.zip"

find "$APP/java" "$BUILD/gen" -name '*.java' > "$BUILD/sources.txt"
"$JAVAC" -encoding UTF-8 -source 8 -target 8 -bootclasspath "$ANDROID_JAR" \
  -d "$BUILD/classes" @"$BUILD/sources.txt"

find "$BUILD/classes" -name '*.class' > "$BUILD/classes.txt"
"$BUILD_TOOLS/d8" --lib "$ANDROID_JAR" --min-api 26 \
  --output "$BUILD/dex" @"$BUILD/classes.txt"
zip -q -j "$BUILD/unsigned.apk" "$BUILD/dex/classes.dex"

"$BUILD_TOOLS/zipalign" -f -p 4 "$BUILD/unsigned.apk" "$BUILD/aligned.apk"

KEYSTORE="${KEYSTORE:-$BUILD/debug.keystore}"
KEYSTORE_PASS="${KEYSTORE_PASS:-android}"
KEY_ALIAS="${KEY_ALIAS:-androiddebugkey}"
if [ ! -f "$KEYSTORE" ]; then
  "$KEYTOOL" -genkeypair -v -keystore "$KEYSTORE" -alias "$KEY_ALIAS" \
    -keyalg RSA -keysize 2048 -validity 10000 \
    -storepass "$KEYSTORE_PASS" -keypass "$KEYSTORE_PASS" \
    -dname "CN=Aeri Android Debug, O=RahadyanDev, C=ID"
fi
"$BUILD_TOOLS/apksigner" sign --ks "$KEYSTORE" --ks-key-alias "$KEY_ALIAS" \
  --ks-pass "pass:$KEYSTORE_PASS" --key-pass "pass:$KEYSTORE_PASS" \
  --out "$BUILD/Aeri.apk" "$BUILD/aligned.apk"
"$BUILD_TOOLS/apksigner" verify --verbose "$BUILD/Aeri.apk"
echo "Built $BUILD/Aeri.apk"
