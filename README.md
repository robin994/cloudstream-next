# CloudStream Next

[![Download APK](https://img.shields.io/badge/Download-Android%20APK-007F73?logo=android&logoColor=white)](https://github.com/robin994/cloudstream-next/releases/download/next-latest/CloudstreamNext.apk)
[![Release channel](https://img.shields.io/badge/Release-Alpha-orange)](https://github.com/robin994/cloudstream-next/releases/tag/next-latest)
[![License: GPL-3.0](https://img.shields.io/badge/License-GPL--3.0-blue)](LICENSE)

**A modern, TV-first experience built on CloudStream.**

CloudStream Next is an independent, open-source experimental fork of [CloudStream](https://github.com/recloudstream/cloudstream). It reimagines the interface for phones, tablets and televisions while retaining the original Android player and extension-based architecture.

Next is currently in **alpha**. Expect occasional bugs and incomplete features. It is not an official release of the original CloudStream project.

**Quick install:** [Download APK](https://github.com/robin994/cloudstream-next/releases/download/next-latest/CloudstreamNext.apk) · Downloader code: **[`3832890`](https://go.aftvnews.com/3832890)**

## Screenshots

Actual screenshots from the Android TV alpha, with the Italian interface and optional Trakt integration enabled. Artwork, recommendations and guide data depend on the configured services and extensions.

### For You — personalized home

![CloudStream Next personalized home with Trakt recommendations](docs/screenshots/home-trakt.jpg)

| Live TV programme guide | Integrated search |
| --- | --- |
| [![Electronic programme guide with channel numbers and programme timeline](docs/screenshots/tv-guide.jpg)](docs/screenshots/tv-guide.jpg) | [![Search with Trakt catalogue results](docs/screenshots/search.jpg)](docs/screenshots/search.jpg) |
| **Title details and trailer** | **Localized episodes and season navigation** |
| [![Redesigned title details with trailer and playback actions](docs/screenshots/title-details.jpg)](docs/screenshots/title-details.jpg) | [![Episode titles, artwork, episode ranges and numeric jump controls](docs/screenshots/episodes.jpg)](docs/screenshots/episodes.jpg) |

### Personal library

![Personal library with watch progress and library filters](docs/screenshots/library.jpg)

## Installation

### Android phones and tablets

1. [Download the latest APK](https://github.com/robin994/cloudstream-next/releases/download/next-latest/CloudstreamNext.apk).
2. Open the APK and allow installation from the downloading application if Android requests permission.
3. Launch CloudStream Next and create a local profile. Configure trusted extensions and optional tracking services as needed.

The Android build requires Android 6.0 (API 23) or later. It has a separate package ID from the official stable CloudStream application.

### Android TV / Fire TV (Downloader)

1. Install Downloader by AFTVnews on your device.
2. Open Downloader, enter the numeric code below and select **Go**.

   **Downloader code: [`3832890`](https://go.aftvnews.com/3832890)**

3. Download and install the APK. Allow installation from Downloader if prompted.

The code points to the permanent APK URL, which you can also enter directly:

   ```text
   https://github.com/robin994/cloudstream-next/releases/download/next-latest/CloudstreamNext.apk
   ```

The same code and download URL can be reused for future releases.

### Updating Next

Next checks for new Android builds at startup when update notifications are enabled. You can also use **Settings > Updates** to check manually. Android may require confirmation to install the downloaded APK.

Only the latest downloadable build is kept on GitHub. The permanent download URL stays the same, and the updater checks the Android version code and APK SHA-256 digest. If upgrading from a build older than 0.10 Alpha, install the current APK manually once.

See the [latest release notes](https://github.com/robin994/cloudstream-next/releases/tag/next-latest).

## What's new in Next?

### Redesigned interface

- Streaming-style home screen with a cinematic trending carousel and personalized shelves.
- Top navigation designed for TV remotes, with adaptive layouts for touch devices.
- Separate For You, Sources, Discover, Search and Library experiences.
- Modern title details, artwork, trailers where available, and quick playback actions.
- Named local profiles with individual preferences, avatars, watch history and tracking accounts.

### Discovery and playback

- Search across installed sources and the selected metadata catalog, with catalog results clearly distinguished from playable source results.
- Source-specific categories and media filters, including anime audio variants when supported.
- Configurable preferred playback source and fallback order, with conservative title and episode matching.
- Separate More from [title] and You might also like shelves on movie, series and anime details: explicitly linked franchise works from Wikidata are ordered by release date (oldest first), while Trakt recommendations keep their own order. Empty shelves are hidden.
- Unified My List and Continue Watching shelves, with artwork and progress bars; empty personal shelves are hidden.
- Release reminders and local Like/Dislike feedback for compatible catalog services.

### Better series and anime navigation

- Episode ranges and a remote-friendly numeric jump dialog for long-running series.
- Previous and next arrows navigate across season boundaries without returning to the season selector.
- Localized episode titles and available artwork from catalog services, AniZip and TVmaze.
- Regional episode-number matching, including mapped editions of Detective Conan, and improved filler classification when reliable identity data is available.
- Conversion between supported tracker and source episode coordinates without renumbering the source's native episodes.

### Live TV and programme guide

- Dedicated TV tab with an electronic programme guide (EPG), channel numbers, programme details and remote-friendly scrolling.
- Select a preferred compatible live TV extension in TV settings; the TV tab is hidden when no compatible source is selected.
- Automatic guide selection based on channel country, with a fallback country and optional custom HTTPS XMLTV guide.
- Numeric channel search and one-click channel selection. Guide coverage depends on the selected extension and available EPG data.

### Optional Trakt integration

- Trakt is included in the Android app; no separate tracking-extension download is required.
- Personalized recommendations, trending titles, watchlist display, watch history and rating feedback with a connected account.
- Experimental, opt-in cross-device playback checkpoints for recognized movies and episodes.
- Replaceable tracking and catalog extension interfaces: Next is not tied to a single metadata service.

Local history remains available without a tracking account. Cross-device playback sync is experimental, especially for regional episode-number mappings; it does not synchronize all settings, extensions or credentials. Metadata and translations depend on provider coverage and availability.

## Extensions and content

CloudStream Next is a media player and does not include video sources, IPTV subscriptions, movies or television programmes. Compatible extensions are installed separately. Only install extensions you trust and use sources and media you are authorized to access.

The original Android extension SDK and plugin architecture are retained. Individual extension compatibility may vary. See the upstream [extension development documentation](https://recloudstream.github.io/csdocs/devs/gettingstarted/) and the [Next tracking extension documentation](docs/tracking-extensions.md).

## Platforms and roadmap

| Platform | Status |
| --- | --- |
| Android phone / tablet | Public alpha |
| Android TV | Public alpha; remote-control navigation |
| Fire TV | Android APK; device compatibility may vary |
| macOS | Experimental local development host, not a complete player |
| Windows / Linux | Planned desktop support |

The project is progressively separating shared application logic from platform-specific UI and playback. Full desktop extension compatibility, native desktop playback, additional platform support and more complete cross-device synchronization remain future work.

## Development and feedback

Contributions and reproducible bug reports are welcome. Use the [CloudStream Next issue tracker](https://github.com/robin994/cloudstream-next/issues) for Next-specific feedback; please include the Next version, device model, Android version, steps to reproduce and expected/actual behaviour. Remove private account details and tokens from logs before sharing.

- [Android build instructions](docs/android-build.md)
- [Desktop development host](docs/desktop-build.md)
- [Tracking and catalog extension API](docs/tracking-extensions.md)
- [Manual release policy](docs/releases.md)
- [Upstream CloudStream documentation](https://recloudstream.github.io/csdocs/)

## Credits and license

CloudStream Next builds on the work of the [reCloudStream team and contributors](https://github.com/recloudstream/cloudstream/graphs/contributors). Thanks to the original project for its player, extension ecosystem and open-source foundation.

Next is independently maintained and is not affiliated with or endorsed by the upstream project or metadata services. Episode and programme metadata is provided by the configured services and available public metadata catalogs, including AniZip and [TVmaze](https://www.tvmaze.com/) (CC BY-SA). Third-party services and extensions are subject to their own terms and licenses.

Distributed under the [GNU General Public License v3.0](LICENSE), with upstream notices retained.
