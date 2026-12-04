package com.lagradost.cloudstream3.ui.settings

import com.fasterxml.jackson.annotation.JsonProperty
import com.lagradost.cloudstream3.BuildConfig
import com.lagradost.cloudstream3.app
import com.lagradost.cloudstream4.viewmodels.GithubFile
import com.lagradost.cloudstream4.viewmodels.GithubRepository
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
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
        @JsonProperty("body") @SerialName("body") val body: String, // Description
        @JsonProperty("assets") @SerialName("assets") val assets: List<GithubAsset>,
        @JsonProperty("target_commitish") @SerialName("target_commitish") val targetCommitish: String, // Branch
        @JsonProperty("prerelease") @SerialName("prerelease") val prerelease: Boolean,
        @JsonProperty("node_id") @SerialName("node_id") val nodeId: String,
        @JsonProperty("created_at") @SerialName("created_at") val createdAt: String, // YYYY-MM-DDTHH:MM:SSZ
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

    private val defaultHeaders = mapOf("Accept" to "application/vnd.github.v3+json")

    @Throws
    override suspend fun getSha(
        userName: String,
        repository: String,
        tag: String,
    ): String {
        return app.get(
            url = "https://api.github.com/repos/$userName/$repository/git/ref/tags/$tag",
            headers = defaultHeaders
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

        val latestRelease = app.get(
            url = latestReleaseUrl,
            headers = defaultHeaders
        ).parsed<GithubRelease>()

        // Find the first correct asset, given that we might have other binaries we release in the same version
        require(latestRelease.tagName == APK_PRERELEASE)
        val foundAsset = latestRelease.assets.singleOrNull { asset ->
            asset.name == NextUpdateMetadata.APK_NAME && asset.contentType == contentType && asset.state == "uploaded"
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
            changeLog = latestRelease.body,
            tagName = latestRelease.tagName,
            nodeId = foundAsset.nodeId ?: requireNotNull(foundAsset.digest),
            versionCode = metadata.versionCode,
        )
    }
}
