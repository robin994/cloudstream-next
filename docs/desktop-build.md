# macOS development host

The existing Kotlin/Compose Multiplatform desktop host is now packageable on Apple Silicon. It shares the provider SDK and source-search core, but is not yet a replacement for the Android application: Android DEX extensions, the Android-only Trakt extension and player, account screen and full product/catalog flows still need desktop adapters. No fake catalog or bundled source list is supplied.

Use a full JDK 21, not Android Studio's JBR, for packaging:

```sh
export JAVA_HOME=$(/usr/libexec/java_home -v 21)
export NEXT_DESKTOP_JAVA_HOME="$JAVA_HOME"
export ANDROID_HOME="$HOME/Library/Android/sdk"
./gradlew :desktopApp:createDistributable
open "desktopApp/build/compose/binaries/main/app/CloudStream Next.app"
```

The packaged runtime is bundled, and the shared JVM target matches the library's Java 11 bytecode target. The Mac bundle version begins with 1 to meet jpackage's macOS version rule. Use `:desktopApp:packageDmg` to create a disk image once the desktop milestone is ready. This is a local development build, not a signed/notarized public macOS release.

Next implementation: move neutral catalog/profile contracts into the common core while preserving Android binary ABI; desktop JVM extension host for compatible provider builds, platform-secure tracking credentials, native desktop player and shared Compose screens. Do not treat Android `.cs3` DEX files as JVM jars.
