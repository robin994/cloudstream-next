package com.lagradost.cloudstream3.ui.settings

/** Version metadata travels with the APK asset, rather than the mutable release title/tag. */
internal data class NextUpdateMetadata(val versionName: String, val versionCode: Int) {
    companion object {
        const val APK_NAME = "CloudstreamNext.apk"
        const val APK_URL = "https://github.com/robin994/cloudstream-next/releases/download/next-latest/CloudstreamNext.apk"
        private val labelPattern = Regex("CloudStream Next ([0-9]+\\.[0-9]+\\.[0-9]+(?:-[A-Za-z0-9.]+)?) \\(versionCode=([0-9]+)\\)")
        private val digestPattern = Regex("sha256:[0-9a-fA-F]{64}")

        fun parse(label: String?, digest: String?, url: String): NextUpdateMetadata? {
            if (url != APK_URL || digest == null || !digestPattern.matches(digest)) return null
            val match = label?.let(labelPattern::matchEntire) ?: return null
            val code = match.groupValues[2].toIntOrNull()?.takeIf { it > 0 } ?: return null
            return NextUpdateMetadata(match.groupValues[1], code)
        }
    }
}
