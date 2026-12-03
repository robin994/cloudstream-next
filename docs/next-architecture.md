# CloudStream Next

Private development fork of CloudStream (GPL-3.0). Retain upstream and existing Android plugin ABI.

## Boundaries
- `library`: existing extension SDK and provider registry; keep package names and binary compatibility.
- `core`: presentation-independent discovery and source search contracts, adapters, library and sync orchestration.
- `shared`: shared Compose UI; no extension loading logic.
- `app`: existing Android host and DEX loader; migrate screens incrementally.
- `desktopApp`: JVM host; existing Android `.cs3` DEX files cannot run directly on JVM. Evaluate JVM extension builds or a user-hosted Android-compatible bridge. iOS requires a separate feasibility review, including executable-code restrictions and native dependencies.

## Discovery and search
Use TMDB as the initial metadata provider (API key supplied by user, respect attribution and terms); IMDb IDs are external identifiers rather than a scraped catalogue. Keep metadata separate from playable sources. Resolve selected titles using normalized title, year, type and external IDs; show uncertain matches for confirmation. Search enabled providers concurrently with bounded concurrency, timeout, cancellation and individual errors. No bundled third-party source list.

## Sync
Local-first SQLite storage, then optional self-hosted HTTP service backed by SQLite/PostgreSQL. Alternative: Supabase free tier (subject to quotas and terms), or WebDAV snapshot sync for simple personal use. Never expose a raw database port to clients. Sync watch state, favorites, watchlist and settings with stable IDs, versioning, tombstones and per-device authentication. Store credentials in platform secure storage, not synced plaintext. Jellyfin adapter via its official API, user-provided server and credentials; verify existing extension compatibility before reusing one.

## UI
Dark graphite, warm off-white typography, teal accent; discovery home, search, library, sources and settings. Wide-screen sidebar and compact mobile navigation, responsive cards and keyboard navigation. No autoplay previews by default. Metadata browsing independent of source availability.

## First milestone
Shared search contracts, provider adapter, desktop shell. Existing Android UI remains intact. No claim of working desktop extension loading, playback, discovery or synchronization until implemented and tested. Keep GPL notices and review distribution obligations before release.

## Revised milestone 1: Android visual restyle only

The requested first milestone is Android phone and Android TV design; defer desktop, metadata service integration, Jellyfin and sync. Preserve the existing Android provider SDK and feature flows. The isolated `design-demo` APK provides a native, offline interaction preview with a local fictional catalogue; see its README for build instructions and device acceptance checks. The main app receives initial theme and existing layout refinements, but the complete screen migration and runtime verification remain separate work.

### Android visual integration, second pass

- TV rail has dedicated 96dp width and persistent navigation labels; MainActivity uses the same width for the content inset. Existing navigation destinations and focus infrastructure remain intact.
- Home hero uses a dedicated cinematic scrim, stronger titles and refined poster spacing. Search and library have localized headings, larger touch targets and a shared graphite search surface.
- Search result/suggestion lists share a weighted content container, so suggestions start below the actual header instead of a fixed offset. The query and filter chips point down to the visible TV content; an empty suggestions overlay is not focused while fetching. The search field has a dedicated focus indication.
- TV result actions are horizontally scrollable and use high-contrast focus colors. Existing ViewBinding IDs, view types, provider APIs and playback routes are unchanged.
- `python3 design-demo/tests/check_app_layouts.py --aapt2 "$ANDROID_HOME/build-tools/36.1.0/aapt2"` runs structural regressions and resource compilation without the missing platform 37. These checks do not replace Gradle resource linking, Kotlin compilation or on-device UI testing.
- Once Android SDK 37.0 is installed, build the actual app using `JAVA_HOME=$(/usr/libexec/java_home -v 21) ANDROID_HOME="$HOME/Library/Android/sdk" ./gradlew :app:assembleStableDebug`. Test TV focus through all five rail destinations, the search keyboard, suggestion dismissal, result action strip, episode selection, playback and back navigation, then verify touch layouts and alternate themes. Do not mark the milestone accepted before these checks.
