#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")"
TOOLS="${ANDROID_TOOLS:-$HOME/workspace/tools-cache/android}"
export JAVA_HOME="$TOOLS/jdk"
export PATH="$JAVA_HOME/bin:$PATH"
BT="$TOOLS/build-tools/android-14"
ANDROID_JAR="$TOOLS/platform/android-6.0/android.jar"

rm -rf build && mkdir -p build/classes build/dex
"$BT/aapt2" link -o build/base.apk -I "$ANDROID_JAR" --manifest AndroidManifest.xml
find src -name '*.java' > build/sources.txt
javac -encoding UTF-8 -source 8 -target 8 -bootclasspath "$ANDROID_JAR" -d build/classes @build/sources.txt
"$BT/d8" --lib "$ANDROID_JAR" --output build/dex $(find build/classes -name '*.class')
cd build && zip -q base.apk -j dex/classes.dex && cd ..
"$BT/zipalign" -f 4 build/base.apk build/aligned.apk
if [ ! -f ../counter-app/debug.keystore ]; then
  keytool -genkeypair -keystore ../counter-app/debug.keystore -storepass android -keypass android \
    -alias debug -keyalg RSA -keysize 2048 -validity 10000 \
    -dname "CN=Counter Debug" >/dev/null 2>&1
fi
"$BT/apksigner" sign --ks ../counter-app/debug.keystore --ks-pass pass:android \
  --out firetv-watch.apk build/aligned.apk
"$BT/apksigner" verify firetv-watch.apk
ls -lh firetv-watch.apk
