#!/bin/sh
set -eu
ROOT=$(CDPATH= cd -- "$(dirname "$0")/../.." && pwd)
HERE="$ROOT/tracking-extensions/trakt"
SDK="${ANDROID_HOME:-$HOME/Library/Android/sdk}"
: "${JAVA_HOME:?Set JAVA_HOME to JDK 17+}"
export PATH="$JAVA_HOME/bin:$PATH"
HOST="$ROOT/app/build/intermediates/compile_app_classes_jar/stableDebug/bundleStableDebugClassesToCompileJar/classes.jar"
LIB=$(find "$ROOT/library/build" -name '*.jar' -path '*android*' | grep -E 'api|classes|library' | head -1)
# Select the actual SDK jar containing BasePlugin, not a sources jar.
for jarfile in $(find "$ROOT/library/build" -name '*.jar'); do
    if jar tf "$jarfile" 2>/dev/null | grep -q '^com/lagradost/cloudstream3/plugins/BasePlugin.class$'; then LIB="$jarfile"; break; fi
done
CORE="$ROOT/core/build/intermediates/compile_library_classes_jar/androidMain/bundleAndroidMainClassesToCompileJar/classes.jar"
KOTLIN=$(find "$HOME/.gradle/caches/modules-2/files-2.1/org.jetbrains.kotlin/kotlin-stdlib" -name 'kotlin-stdlib-*.jar' | grep -vE 'sources|javadoc' | head -1)
ANDROID="$SDK/platforms/android-36.1/android.jar"
[ -f "$CORE" ] && [ -f "$HOST" ] && [ -f "$LIB" ] && [ -f "$KOTLIN" ] && [ -f "$ANDROID" ] || { echo 'Build the host with SDK 36.1 first.'; exit 1; }
mkdir -p "$HERE/build/classes" "$HERE/build/dex"
find "$HERE/src" -name '*.java' > "$HERE/build/sources.txt"
printf '%s\n' "$ROOT/desktopApp/src/jvmMain/java/dev/cloudstream/next/trakt/TraktApi.java" >> "$HERE/build/sources.txt"
javac -source 8 -target 8 -cp "$ANDROID:$HOST:$LIB:$CORE:$KOTLIN" -d "$HERE/build/classes" @"$HERE/build/sources.txt"
jar cf "$HERE/build/extension.jar" -C "$HERE/build/classes" .
"$SDK/build-tools/36.1.0/d8" --min-api 23 --lib "$ANDROID" --classpath "$HOST" --classpath "$CORE" --classpath "$LIB" --classpath "$KOTLIN" --output "$HERE/build/dex" "$HERE/build/extension.jar"
(cd "$HERE/build/dex" && cp "$HERE/manifest.json" . && zip -q -j "$HERE/build/trakt-tracking.cs3" classes.dex manifest.json)
echo "$HERE/build/trakt-tracking.cs3"
