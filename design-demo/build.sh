#!/bin/sh
set -eu
cd "$(dirname "$0")"
SDK=${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/Library/Android/sdk}}
PLATFORM=${ANDROID_PLATFORM:-android-36}
TOOLS=${ANDROID_BUILD_TOOLS:-36.1.0}
BT="$SDK/build-tools/$TOOLS"
JAR="$SDK/platforms/$PLATFORM/android.jar"
if [ -z "${JAVA_HOME:-}" ] && [ -x /usr/libexec/java_home ]; then JAVA_HOME=$(/usr/libexec/java_home -v 21); export JAVA_HOME; fi
: "${JAVA_HOME:?Set JAVA_HOME to JDK 17 or newer}"
PATH="$JAVA_HOME/bin:$PATH"; export PATH
test -f "$JAR"
mkdir -p build/classes build/dex
"$BT/aapt2" compile --dir res -o build/resources.zip
"$BT/aapt2" link -I "$JAR" --manifest AndroidManifest.xml -o build/base.apk build/resources.zip
"$JAVA_HOME/bin/javac" --release 8 -classpath "$JAR" -d build/classes src/dev/cloudstream/next/demo/DemoActivity.java
"$JAVA_HOME/bin/jar" cf build/classes.jar -C build/classes .
"$BT/d8" --lib "$JAR" --min-api 23 --output build/dex build/classes.jar
cp build/base.apk build/unsigned.apk
(cd build/dex && zip -q -j ../unsigned.apk classes.dex)
"$BT/zipalign" -f 4 build/unsigned.apk build/aligned.apk
KEY=build/demo.keystore
if [ ! -f "$KEY" ]; then "$JAVA_HOME/bin/keytool" -genkeypair -keystore "$KEY" -storepass android -keypass android -alias demo -keyalg RSA -keysize 2048 -validity 3650 -dname 'CN=CloudStream Next Design Demo' >/dev/null 2>&1; fi
"$BT/apksigner" sign --ks "$KEY" --ks-key-alias demo --ks-pass pass:android --key-pass pass:android --out build/cloudstream-next-design.apk build/aligned.apk
"$BT/apksigner" verify --verbose build/cloudstream-next-design.apk
"$BT/aapt2" dump badging build/cloudstream-next-design.apk | head -15
