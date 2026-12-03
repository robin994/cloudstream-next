# Local Android build

CloudStream Next is configured for **Android SDK Platform 36.1**, targetSdk 36 and minSdk 23. Build and test locally; GitHub Actions are disabled in the private fork and workflow definitions have been removed.

## SDK 36.1 compatibility

All four Android modules (`app`, `library`, `shared`, `core`) use the same compile SDK version from the catalog, with the minor API selected via AGP's `compileSdk { version = release(36) { minorApiLevel = 1 } }` DSL.

Upstream Compose 1.12.0, Material 3 1.12.0-alpha03 and Lifecycle Compose 2.11.0 resolve AARs declaring `minCompileSdk=37`. Use these compatible catalog versions instead:

| Catalog dependency | Version | Checked Android AAR metadata |
| --- | --- | --- |
| Compose Multiplatform | 1.11.1 | AndroidX UI and Foundation 1.11.2 require SDK 35 |
| Compose Material 3 | 1.11.0-alpha07 | AndroidX Material 3 1.5.0-alpha17 requires SDK 35 |
| Lifecycle ViewModel Compose | 2.10.0 | Lifecycle ViewModel Compose 2.10.0 requires SDK 35 |

These are intentional compatibility pins. Other dependencies are unchanged unless a concrete build incompatibility requires an adjustment. AAR metadata checks remain enabled. The complete app still needs a successful Gradle build and device validation; the individual AAR metadata checks alone do not prove all transitive dependencies or source APIs are compatible.

## Build the main Android app

On the existing macOS development environment:

```sh
export JAVA_HOME=$(/usr/libexec/java_home -v 21)
export ANDROID_HOME="$HOME/Library/Android/sdk"
./gradlew :app:assembleStableDebug
```

Expected output: `app/build/outputs/apk/stable/debug/`. Do not consider an APK built until Gradle reports success. Emulator/device verification is still necessary.

Graphics-only regression checks:

```sh
python3 design-demo/tests/check_app_layouts.py --aapt2 "$ANDROID_HOME/build-tools/36.1.0/aapt2"
```

## Milestone 1: the complete Android application

The deliverable is the APK built by `:app:assembleStableDebug`, **not** the offline `design-demo` prototype. The original CloudStream Android host, navigation graph, extension SDK, provider registry and playback stack remain in place. Apply the restyle to these real screens; do not replace them with a mock catalogue.

The debug build uses the existing `com.lagradost.cloudstream3.debug` application ID, separate from the official stable application. It has its own data and requires the normal extension/repository setup. The upstream in-app updater already suppresses updates for debug builds. No new catalog providers are bundled. Third-party account features still need their existing credentials/configuration, where applicable.

Run the static feature-surface guard as well as the layout tests:

```sh
python3 design-demo/tests/check_full_app_contract.py
python3 design-demo/tests/check_app_layouts.py --aapt2 "$ANDROID_HOME/build-tools/36.1.0/aapt2"
```

Before accepting a full preview, verify the debug APK signature and package, install on an Android phone and Android TV, and exercise the real startup/setup, repository installation, a user-authorized source, home, search, result details, source and subtitle selection, playback, watch history, profiles, downloads and settings. Repeat navigation and Back using a remote only on TV. Static source and resource checks do not prove these runtime workflows work.

### Integrated visual preview

The real Android debug build is branded CloudStream Next. The default theme now uses the graphite/teal palette in both XML and Compose; saved user-selected themes remain supported. Repository rows, settings cards, TV home hero, downloads and player focus indicators use the same visual treatment. The Android SDK 36.1 compatibility changes preserve profile editing and subtitle-style persistence without using APIs introduced in the SDK 37 Compose stack. The separate historical prototype is not the application to install.

### Top-navigation restyle (Next UI)

The functional Android app now uses a shared, responsive top navigation on phone and TV. The original navigation destination IDs, extension SDK and host remain intact; hidden legacy menu views retain upstream deep-link and navigation compatibility. The source selector uses the original provider and multi-source search dialogs. A persistent second strip exposes For you, Movies, TV Series, Anime and Live; Anime adds All audio, Dub and Sub. Explicit categories filter both the provider catalogue (including hero candidates and pages) and search results. Dub/Sub requires positive metadata from the provider, so titles with unknown audio are not shown in a specific audio filter. Selecting a category does not create an aggregated catalogue or fetch external metadata. Not all providers offer every category or all audio metadata; select a compatible source where necessary. Landscape artwork remains dependent on the original provider's available images.

The new neutral theme, home hero, cards, detail screens, search, download rows, extension and player surfaces are implemented in the original app. No desktop, Jellyfin, TMDB or cloud integration is included. Test the TV remote with the top bar, source picker, category strip, search and all original destinations, and verify playback/downloads with a user-authorized source before calling the visual milestone complete.
