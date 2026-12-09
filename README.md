# CloudStream Next

[![Download APK](https://img.shields.io/badge/Download-Android%20APK-007F73?logo=android&logoColor=white)](https://github.com/robin994/cloudstream-next/releases/download/next-latest/CloudstreamNext.apk)
[![Release channel](https://img.shields.io/badge/Release-Alpha-orange)](https://github.com/robin994/cloudstream-next/releases/tag/next-latest)
[![License: GPL-3.0](https://img.shields.io/badge/License-GPL--3.0-blue)](LICENSE)

**A modern, TV-first experience built on CloudStream.**

CloudStream Next is an independent, open-source experimental fork of [CloudStream](https://github.com/recloudstream/cloudstream). It is designed primarily for Android TV and Fire TV, with experimental phone and tablet layouts, while retaining the original Android player and extension-based architecture.

Next is currently in **alpha**. Expect occasional bugs and incomplete features. It is not an official release of the original CloudStream project.

**Quick install:** [Download APK](https://github.com/robin994/cloudstream-next/releases/download/next-latest/CloudstreamNext.apk) · Downloader code: **[`3832890`](https://go.aftvnews.com/3832890)**

## Screenshots

Actual screenshots from an earlier Android TV alpha, with the Italian interface and optional Trakt integration enabled. Artwork, recommendations and guide data depend on the configured services and extensions.

### Home — personalized catalog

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

## User guide

### 1. Set up your profile and sources

On TV, press the settings gear, then **Go to settings** to open the full settings page. In this guide, **Settings** refers to that page.

- Create a local profile on first launch. Switch profiles using the avatar in the top navigation bar; each profile has its own lists, history, source preferences and tracking connection.
- Open **Settings gear > Go to settings > Extensions** to add a trusted extension repository and install compatible sources. Next does not provide any streaming sources or subscriptions itself.
- On TV, open **Sources** directly from the top navigation. Press the settings gear to choose a source, filter its categories or open source actions. Results appear progressively as sections finish loading; the featured banner loads independently. Search and Library work without a tracking account. Mobile layouts may use the previous navigation.

### 2. Connect Trakt and enable Home

Trakt is bundled in Next. No extra tracking extension is needed. The service is optional; a Trakt account and an approved API application are required for its catalog and account features.

1. Open **Settings > Tracking services > Trakt > Connect or manage account**.
2. On TV, choose **Connect using phone (QR code)**. Connect the phone and TV to the same trusted local network, scan the QR code, and keep the setup dialog open on the TV.
3. Follow the four-step browser wizard: register or sign in on Trakt, create an authorized personal API app in the official [Trakt developer portal](https://developer.trakt.tv/apps), and paste its public **Client ID**. The wizard explains the required account verification and app configuration. If you already have an approved Client ID, skip directly to step 3. Never enter your password or Client Secret into the local wizard.
4. Generate the temporary activation code. Use **Copy code and open Trakt**, or copy it manually if your browser blocks clipboard access. Paste the code into the official Trakt activation page and authorize the connection. The TV detects successful authorization automatically.
5. In **Settings > Tracking services**, select the connected account as the **Default tracking service**. The first successfully connected service is selected automatically when appropriate. The personalized Home tab appears on TV only when a default service is connected; Discover also requires catalog support. You can change or disable the default later.

If QR setup is unavailable, choose manual entry on the TV. If the Trakt API rejects authorization, check your application approval and the official developer instructions. The wizard cannot grant API access or bypass service restrictions.

Catalog titles and descriptions follow the app language (or the device language by default). Next prefers Trakt translations and uses TMDB metadata as a fallback when a verified ID is available. If a translation does not exist, the original metadata remains available. Anime episode localization preserves the source edition's numbering and verified filler mapping instead of substituting tracker episode numbers.

### 3. Browse, discover and search

| Area | How to use it |
| --- | --- |
| Home | Personalized shelves, trending banner, upcoming releases, My List and Continue Watching from the connected default catalog and local profile. |
| Sources | Browse an installed video extension directly. Use the settings gear for source selection, categories, supported anime audio filters and source actions. |
| Discover | Browse trending, popular and upcoming catalog titles by media type. A catalog result is not a guarantee of playback availability. |
| Search | Enter a title and open the search filter to select media types and source extensions. Settings > UI > Group duplicate results combines matching titles; turn it off to see separate source sections. |
| Library | Access local watch history, favorites, My List and watch status categories, with supported remote collections when connected. |

Open a title to see its description, artwork, available trailers, related titles and playback options. Catalog entries are matched to available authorized video sources. For long-running series, use the episode range or numeric jump control; navigate between seasons with the previous and next controls. Episode artwork, localized titles and filler labels depend on reliable metadata.

### 4. Continue watching on another TV

Connect the same tracking account on both devices, select it as the default in each corresponding local profile, and leave **Playback synchronization** enabled in **Settings > Tracking services**. It is enabled by default for a compatible connected account; explicit opt-outs are retained. The player sends supported new playback checkpoints and completion progress. Existing local history is not automatically uploaded; use the explicit history synchronization action if needed. Cross-device playback is experimental and may skip titles that cannot be matched reliably. The local library remains usable offline.

With Trakt, Home and Library also include the next aired episodes from Up Next, derived from watched history, including externally imported history. These entries appear at 0% (Not started); an actual partial playback position for the same episode takes precedence. Up to 250 next episodes are loaded, with a five-minute cache refreshed on demand. Removing a history-derived entry hides that revision locally without deleting watched history. The Sources tab still uses local playback history.

### 5. Configure Live TV and the guide

1. Install a compatible authorized live TV extension.
2. Open **Settings > TV settings** and choose a preferred TV source. Choose None to hide the TV tab.
3. Leave the guide on **Automatic guide** for an extension-provided EPG or automatic country fallback. Select a fallback country, or enter an authorized HTTPS XMLTV/XMLTV.gz guide if required.
4. Open **TV** in the top navigation, move through the channel/programme guide with the remote, and press OK on a channel to play it. Use numeric channel selection to jump directly to a channel number.

The EPG only displays reliable channel matches. Use the back arrow in TV settings to return to the settings menu. Picture-in-Picture is disabled on TV devices and the explicit TV layout; compatible mobile devices retain the option.

### 6. Troubleshooting

- Missing personalized Home or Discover: check that a compatible tracking service is connected and selected as the default for this profile.
- Empty TV tab or missing programme information: check the preferred TV extension, country and guide configuration.
- QR page not reachable: check that both devices share a trusted local network without client isolation; otherwise use manual entry. Android emulators may require local port forwarding for development tests.
- Unexpected search results: review the selected media types and sources, and try disabling duplicate grouping. Some extensions supply incomplete or incorrect metadata.
- For performance or playback issues, include your device model, Android version, Next version and reproducible steps in a bug report. Next is TV-first and alpha; mobile layout and device-specific performance are still being improved.

## What's new in Next?

### Redesigned interface

- Full-bleed featured banners on Home and Sources, with localized titles, playback actions and carousel indicators. Banner text stays below the navigation bar.
- Contextual settings dropdown on TV, with source selection, category filters, source actions and a shortcut to the full settings page.
- Progressive source loading with bounded concurrent requests, independent carousel loading, and cancellation of obsolete requests. Sequential extensions retain their required request order.
- Top navigation designed for TV remotes, with adaptive layouts for touch devices.
- Separate Home, Sources, Discover, Search and Library experiences on TV, with a consistent minimal navigation bar.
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
- TV phone-assisted Trakt setup: scan the QR code and follow the browser wizard to register or sign in, create an authorized personal API app, paste its Client ID and activate on the official Trakt page. Existing Client IDs can skip straight to entry. Manual setup remains available.
- Personalized recommendations, trending titles, watchlist display, watch history and rating feedback with a connected account.
- Settings > Tracking services: connect an account, choose the default service per profile, and manage cross-device playback synchronization (on by default for compatible connected services, can be disabled).
- For You is shown only when the default tracking service is connected; Discover also requires catalog support. Otherwise Home opens Sources and the local Library remains available.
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
