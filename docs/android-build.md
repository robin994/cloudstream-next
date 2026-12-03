# Android build requirements

The main app currently requires **Android SDK Platform 37** (compileSdk 37). Its targetSdk remains 36 and minSdk remains 23. The separate offline design demo can be built with SDK 36/36.1 and does not have the main app's dependencies.

## SDK 36.1 compatibility investigation

The installed Android 36.1 SDK was detected and accepted by Gradle 9.4.1 / AGP 9.1.1 using `compileSdk { version = release(36) { minorApiLevel = 1 } }` in app, library, shared and core. An offline build reached dependency resolution but failed because numerous dependencies had not yet been cached. Online resolution downloaded Android AAR artifacts whose `META-INF/com/android/build/gradle/aar-metadata.properties` explicitly declare `minCompileSdk=37`, including:

| Resolved Android artifact | Version | Minimum compile SDK |
| --- | --- | --- |
| androidx.compose.ui:ui-android | 1.12.0 | 37 |
| androidx.compose.foundation:foundation-android | 1.12.0 | 37 |
| androidx.compose.animation:animation-android | 1.12.0 | 37 |
| androidx.compose.material3:material3-android | 1.5.0-alpha22 | 37 |
| androidx.lifecycle:lifecycle-viewmodel-compose-android | 2.11.0 | 37 |
| androidx.lifecycle:lifecycle-runtime-compose-android | 2.11.0 | 37 |

These are components of the Compose and Lifecycle dependency stack used by the app and shared module, not a requirement for new visual resources. The experimental SDK downgrade was reverted: bypassing AAR metadata checks or downgrading the UI stack would risk regressions and is outside the visual milestone. The online build was stopped after confirming the incompatible metadata; a complete APK was not produced.

## Build the main Android app

Install Android SDK Platform 37 in SDK Manager. On the existing macOS development environment:

```sh
export JAVA_HOME=$(/usr/libexec/java_home -v 21)
export ANDROID_HOME="$HOME/Library/Android/sdk"
./gradlew :app:assembleStableDebug
```

Expected output: `app/build/outputs/apk/stable/debug/`. Do not consider an APK built until Gradle reports success. Emulator/device verification is still necessary.

The graphics-only regression checks can run without Platform 37:

```sh
python3 design-demo/tests/check_app_layouts.py --aapt2 "$ANDROID_HOME/build-tools/36.1.0/aapt2"
```
