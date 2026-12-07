# Android TV performance audit — initial pass

Baseline: published 0.14.0-alpha (versionCode 76, `e7af37ea`), Android TV arm64 emulator. A physical Google TV is not connected; emulator figures must not be interpreted as physical-device FPS. UI changes must remain main-thread confined, while blocking storage/network access and expensive data transformations belong on bounded workers. Do not trade responsiveness for incorrect results or flood a tracking service with parallel API calls.

## First findings and changes

| Area | Finding | Initial mitigation |
| --- | --- | --- |
| Search | The fragment rebuilt, sorted and grouped the entire result grid on the UI thread after each provider/catalog/status event. | Move preference/snapshot reads to IO, grouping to Default, coalesce events for 24 ms, cancel obsolete requests and check the current query/profile before submitting rows. |
| Search identity | The grouping implementation normalized each title multiple times, compiled a whitespace regex per normalization and repeatedly checked provider ambiguity. | Reuse the regex, calculate each key once, check ambiguity once per group, skip grouping completely for separate-source mode. Preserve source order and conservative identity matching. |
| Personal library | Each catalog publication cancelled and restarted a full projection. Blocking storage/JSON operations can continue after cancellation, competing for CPU/I/O. | One conflated queue and one projection worker; only the newest matching profile/state reaches the UI. |
| Home hero | `CatalogPage.renderHero()` calls `CatalogStore.contains()` / reminder lookup on the UI thread. `contains` can scan all local bookmarks. | Next pass: compute membership/reminder state from an asynchronous snapshot and keep the hero button stable during loading. |
| Artwork | Image decoding is already asynchronous and TV crossfade disabled. TV memory cache is bounded at 24 MiB. | Measure image request sizes, eviction, GC and recycled card binds before tuning the cache. Avoid speculative memory increases on low-RAM TVs. |
| Package | The published APK uses the existing debug application ID and debug signing certificate. Debuggable builds can affect runtime optimization; there is no measured attributable impact yet. | Evaluate a non-debuggable distribution variant with the same package ID and signing certificate, then benchmark and verify in-place upgrades before switching the public channel. |

## Initial emulator smoke measurements

Three cold launches of the exported account-picker activity on the existing arm64 Android TV emulator, measured with `am start -W`: 2299, 1600 and 1425 ms (median 1600 ms). Gradle was running concurrently on the host. A `dumpsys gfxinfo` sample contained only 10 rendered frames (8 classified janky). This is a startup smoke sample, not a statistically useful frame-time benchmark or an estimate of browsing speed; repeat without a concurrent build and with a fixed navigation script. No physical Google TV result is available yet.

## Verification plan

1. Retain the published baseline APK and use identical profiles, catalogs, sources and network for both builds. Use a disposable fixture profile when injecting synthetic catalog data; do not write test records to a real tracking account.
2. Record cold and warm startup, D-pad focus latency, home/catalog scrolling, search with 1/5/20 sources, title details and EPG navigation. Run repeated trials with `dumpsys gfxinfo`, frame timeline/Perfetto, memory/PSS and CPU traces. Report p50/p95/p99 frame times and missed frames, not only average FPS.
3. Check repeated navigation, source switching, playback and profile switching for leaked jobs, stale snapshots, rebinds and image churn. Verify source filters, grouping, library contents and remote-control focus remain correct.
4. Repeat on an actual Google TV (model/Android version, refresh rate, RAM and network documented). For 60 Hz, aim for a 16.7 ms frame budget; prioritize main-thread stalls over increasing background concurrency.

The first changes are local follow-up work, not part of the published 0.14.0-alpha release. Further improvements require profiling on the affected device.

## First-pass validation

- Stable debug APK and instrumentation APK compiled successfully.
- 64 unit tests across search, catalog and tracking passed, including a new 2,000-result / 20-provider grouping fixture that checks ordering, duplicate suppression and ambiguous editions.
- 8 targeted Android TV emulator instrumentation tests passed (catalog search, shelf visibility and tracking availability).
- The optimized build was installed on the emulator. These are correctness checks, not a measured improvement in physical-TV frame times.
