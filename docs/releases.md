# Manual release policy

CloudStream Next keeps exactly one downloadable GitHub release, using the
permanent `next-latest` tag and `CloudstreamNext.apk` asset name. Automated
GitHub Actions builds remain disabled. Source history and version tags are
separate from release artifacts and are preserved. The Downloader URL must
never change:

https://github.com/robin994/cloudstream-next/releases/download/next-latest/CloudstreamNext.apk

1. Build and test the new version without private API credentials or signing
   secrets embedded in the application. Review the APK and release notes.
2. Keep the version tag for reproducibility. Use the existing `next-latest`
   release rather than publishing a new release. Upload and verify the replacement
   APK before removing the previous asset; keep its final name unchanged.
   Increase Android `versionCode` in `gradle/libs.versions.toml` on every published
   update and set the APK asset label to `CloudStream Next VERSION (versionCode=CODE)`
   (for example `CloudStream Next 0.10.0-alpha (versionCode=69)`). GitHub's SHA-256
   asset digest must be present. The in-app updater reads this label and digest
   from the `next-latest` release and compares the version code, not the fixed tag.
   Maintain the same application ID and signing certificate for in-place updates.
3. Update `next-latest` to the corresponding tested source commit, using an
   explicit tag ref and checking the previous remote value. Update the release
   title and notes to identify the new version.
4. Verify the download URL and the single-release policy:
   `sh scripts/keep-one-release.sh next-latest`
   If obsolete release records exist, prune them only after verification:
   `sh scripts/keep-one-release.sh next-latest --apply`

The helper refuses to prune if the retained release is a draft or has no
uploaded assets. It deletes release records and assets, not source tags.
Never delete the current build before a working replacement is available.
