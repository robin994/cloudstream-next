package com.lagradost.cloudstream3.ui.settings

import com.fasterxml.jackson.annotation.JsonProperty
import com.lagradost.cloudstream3.BuildConfig
import com.lagradost.cloudstream3.app
import com.lagradost.cloudstream4.viewmodels.GithubFile
import com.lagradost.cloudstream4.viewmodels.GithubRepository
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.FileNotFoundException

object GithubReleases : GithubRepository {
    @Serializable
    private data class GithubAsset(
        @JsonProperty("name") @SerialName("name") val name: String,
        @JsonProperty("size") @SerialName("size") val size: Int, // Size in bytes
        @JsonProperty("browser_download_url") @SerialName("browser_download_url") val browserDownloadUrl: String,
        @JsonProperty("content_type") @SerialName("content_type") val contentType: String, // application/vnd.android.package-archive
        @JsonProperty("digest") @SerialName("digest") val digest: String? = null, // sha256:..., may be null
        @JsonProperty("label") @SerialName("label") val label: String? = null,
        @JsonProperty("state") @SerialName("state") val state: String? = null,
        @JsonProperty("node_id") @SerialName("node_id") val nodeId: String? = null,
    )

    @Serializable
    private data class GithubRelease(
        @JsonProperty("tag_name") @SerialName("tag_name") val tagName: String, // Version code
        @JsonProperty("body") @SerialName("body") val body: String? = null,
        @JsonProperty("assets") @SerialName("assets") val assets: List<GithubAsset>,
        @JsonProperty("draft") @SerialName("draft") val draft: Boolean = false,
    )

    @Serializable
    private data class GithubObject(
        @JsonProperty("sha") @SerialName("sha") val sha: String, // SHA-256 hash
        //@JsonProperty("type") @SerialName("type") val type: String,
        ///@JsonProperty("url") @SerialName("url") val url: String,
    )

    @Serializable
    private data class GithubTag(
        //@JsonProperty("node_id") @SerialName("node_id") val nodeId: String,
        @JsonProperty("object") @SerialName("object") val githubObject: GithubObject,
    )

    const val APK_USERNAME = "robin994"
    const val APK_REPOSITORY = "cloudstream-next"
    const val APK_PRERELEASE = "next-latest"
    const val APK_CONTENT_TYPE = "application/vnd.android.package-archive"
    val isDistributionBuild: Boolean get() = BuildConfig.APPLICATION_ID == "com.lagradost.cloudstream3.debug"

    private val defaultHeaders = mapOf(
        "Accept" to "application/vnd.github+json",
        "Cache-Control" to "no-cache, no-store, max-age=0",
        "Pragma" to "no-cache",
    )
    private val releaseJson = Json { ignoreUnknownKeys = true }

    @Throws
    override suspend fun getSha(
        userName: String,
        repository: String,
        tag: String,
    ): String {
        return app.get(
            url = "https://api.github.com/repos/$userName/$repository/git/ref/tags/$tag",
            headers = defaultHeaders,
            cacheTime = 0,
            timeout = 15,
        ).parsed<GithubTag>().githubObject.sha
    }

    @Throws
    override suspend fun getRelease(
        userName: String,
        repository: String,
        prerelease: Boolean,
        prereleaseTag: String,
        contentType: String,
    ): GithubFile {
        require(isDistributionBuild) { "This build does not use the CloudStream Next update channel" }
        require(userName == APK_USERNAME && repository == APK_REPOSITORY && prereleaseTag == APK_PRERELEASE)
        val latestReleaseUrl = "https://api.github.com/repos/$APK_USERNAME/$APK_REPOSITORY/releases/tags/$APK_PRERELEASE"

        val response = app.get(
            url = latestReleaseUrl,
            headers = defaultHeaders,
            cacheTime = 0,
            timeout = 15,
        )
        check(response.isSuccessful) { "GitHub update check failed (HTTP ${response.code})" }
        return parseRelease(response.text, contentType)
    }

    internal fun parseRelease(body: String, contentType: String = APK_CONTENT_TYPE): GithubFile {
        val latestRelease = releaseJson.decodeFromString<GithubRelease>(body)
        require(latestRelease.tagName == APK_PRERELEASE && !latestRelease.draft) { "Invalid update release" }
        val foundAsset = latestRelease.assets.singleOrNull { asset ->
            asset.name == NextUpdateMetadata.APK_NAME && asset.size > 0 &&
                asset.contentType in setOf(contentType, "application/octet-stream") && asset.state == "uploaded"
        }

        if (foundAsset == null) {
            throw FileNotFoundException()
        }

        val metadata = NextUpdateMetadata.parse(foundAsset.label, foundAsset.digest, foundAsset.browserDownloadUrl)
            ?: throw IllegalStateException("Missing or invalid CloudStream Next update metadata")
        return GithubFile(
            digest = foundAsset.digest,
            downloadUrl = foundAsset.browserDownloadUrl,
            displayName = metadata.versionName,
            changeLog = latestRelease.body.orEmpty(),
            tagName = latestRelease.tagName,
            nodeId = foundAsset.nodeId ?: requireNotNull(foundAsset.digest),
            versionCode = metadata.versionCode,
        )
    }
}
