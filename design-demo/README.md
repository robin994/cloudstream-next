# CloudStream Next - visual milestone

**Historical UI prototype only.** The functional milestone uses the original Android application (`:app:assembleStableDebug`) with the Next restyle and all upstream functionality. Do not distribute this separate prototype as the functional app. See [local Android build](../docs/android-build.md).

Standalone Android design preview for touchscreens and Android TV. It uses only native Android widgets, procedural artwork and a local fictional catalogue. No Internet permissions, streaming providers, TMDB, Jellyfin, cloud sync or desktop runtime. It is not the CloudStream streaming app; it can be installed alongside it.

## Build and install

Requires an Android SDK (platform 36 and build-tools 36.1.0 by default), JDK 17+ and zip. Run `./design-demo/build.sh` from the repository root. Override `ANDROID_HOME`, `ANDROID_PLATFORM`, `ANDROID_BUILD_TOOLS` and `JAVA_HOME` if needed. The output is `design-demo/build/cloudstream-next-design.apk`; a local demonstration signing key is generated under the ignored build directory. Never use that key for a production release.

Install on an attached Android device: `adb install -r design-demo/build/cloudstream-next-design.apk`. It appears as CloudStream Next - Design and is registered for the Android TV launcher too. Settings > Preview TV layout switches a phone to the landscape TV preview. A physical remote or D-pad-capable controller is recommended for testing.

## What to evaluate

- Home: cinematic hero, horizontal shelves, sample continue-watching progress.
- Search: local title filter with IME search and accessible labels.
- Details: title, metadata, summary and add/remove from local watchlist.
- Library: watchlist persists after process restart.
- Sources and Settings: honest preview states, no fake network connections.
- TV: explicit directional focus between rail, hero, search controls and shelves; bright focus outline, modest focused-card scale; Back returns to the previous screen and attempts to restore the previous title focus.
- Phone: compact bottom navigation and vertically scrolling content.

## Acceptance checks

1. On a physical TV or emulator, launch from the Leanback launcher. Confirm an initial focus indicator appears; navigate every screen with Up/Down/Left/Right/OK without touch.
2. Traverse the entire home shelf horizontally; confirm the focused card scrolls into view. Move vertically between shelves and left to the navigation rail.
3. Open a card and press Back; confirm the previous title receives focus. Save a title, inspect Library, close and reopen the app, and verify persistence.
4. Search for `signal`, open the result, return to Search, and check the query and focus. Search a missing title and verify an empty state.
5. On phone, repeat the same workflow using touch, rotate and switch the TV preview mode. Verify clipping and text readability across screen sizes.

Build/signature/manifest checks are automated by `build.sh`. Runtime and physical remote checks need an Android device or emulator and must be completed before claiming the design is accepted.

## Main app integration

The existing Android app receives the first palette, navigation-label, focus-outline, TV hero typography, shelf and card spacing refinements without changing provider logic, IDs or navigation routes. The isolated demo explores the larger layout change before migrating existing screens. The earlier desktop prototype remains in the repository but is not part of this milestone. Real playback, extensions and accounts remain the responsibility of the existing application; this preview does not exercise them.
