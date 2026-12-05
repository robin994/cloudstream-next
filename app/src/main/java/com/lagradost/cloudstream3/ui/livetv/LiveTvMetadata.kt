package com.lagradost.cloudstream3.ui.livetv

import com.lagradost.cloudstream3.MainAPI
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.util.Locale

@Serializable
internal data class LiveChannelMetadata(
    val url: String = "",
    val epgId: String? = null,
    val epgName: String? = null,
    val country: String? = null,
    val number: Int? = null,
    val guideUrls: List<String> = emptyList(),
)

@Serializable
private data class MetadataEnvelope(val version: Int, val channels: List<LiveChannelMetadata>)

/** Optional plugin capability, compatible with extensions built against the upstream SDK. */
internal object LiveTvMetadataBridge {
    private val json = Json { ignoreUnknownKeys = true }
    fun attach(api: MainAPI, channels: List<LiveChannel>): List<LiveChannel> {
        if (channels.isEmpty()) return channels
        val metadata = try {
            val method = api.javaClass.getMethod("nextLiveTvMetadata", List::class.java)
            channels.chunked(600).flatMap { batch ->
                val body = method.invoke(api, batch.map { it.result.url }) as? String ?: return@flatMap emptyList()
                if (body.length > 2_000_000) return@flatMap emptyList()
                val envelope = json.decodeFromString<MetadataEnvelope>(body)
                if (envelope.version == 1) envelope.channels.take(600) else emptyList()
            }.associateBy { it.url }
        } catch (_: Exception) { return channels }
        catch (_: LinkageError) { return channels }
        return channels.map { channel ->
            val item = metadata[channel.result.url] ?: return@map channel
            channel.copy(metadata = item.copy(
                epgId = item.epgId?.trim()?.take(256)?.takeIf(String::isNotBlank),
                epgName = item.epgName?.trim()?.take(256)?.takeIf(String::isNotBlank),
                country = CountryGuides.country(item.country),
                number = item.number?.takeIf { it > 0 },
                guideUrls = item.guideUrls.mapNotNull(CountryGuides::validUrl).distinct().take(4),
            ))
        }
    }
}

/** Country-scoped metadata feeds; no stream playlists or playback URLs are downloaded here. */
internal object CountryGuides {
    private val iso = Locale.getISOCountries().toSet() + "XK"
    private val feedNames = (
        "AL1 AR1 AT1 AU1 BA1 BE2 BG1 BR1 CA1 CH1 CL1 CO1 CR1 CY1 CZ1 DE1 DK1 DO1 EC1 EG1 ES1 FI1 FR1 GR1 HK1 HR1 HU1 ID1 IE1 IL1 IN1 IN4 IT1 JM1 JP1 JP2 KE1 KR1 LT1 LV1 MT1 MX1 MY1 NG1 NL1 NO1 NZ1 PA1 PE1 PH1 PH2 PK1 PL1 PT1 RO1 RO2 RS1 SA1 SA2 SE1 SG1 SK1 SV1 TR1 TR3 UK1 US1 UY1 VN1 ZA1"
    ).split(' ').groupBy { it.take(2).let { code -> if (code == "UK") "GB" else code } }

    fun country(value: String?): String? = value?.trim()?.uppercase(Locale.ROOT)
        ?.let { if (it == "UK") "GB" else it }?.takeIf { it in iso }

    fun validUrl(value: String): String? = value.trim().takeIf { it.length <= 2048 }
        ?.toHttpUrlOrNull()?.takeIf { it.isHttps && it.username.isEmpty() && it.password.isEmpty() && it.fragment == null }
        ?.toString()

    fun fallback(region: String?): List<String> = feedNames[country(region)].orEmpty().map {
        "https://epgshare01.online/epgshare01/epg_ripper_$it.xml.gz"
    }

    fun candidates(channel: LiveChannel, defaultCountry: String?, custom: String): List<String> =
        (listOfNotNull(validUrl(custom)) + channel.metadata?.guideUrls.orEmpty() +
            fallback(channel.metadata?.country ?: defaultCountry)).distinct()
}
