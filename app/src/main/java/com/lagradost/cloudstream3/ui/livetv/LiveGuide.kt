package com.lagradost.cloudstream3.ui.livetv

import com.lagradost.cloudstream3.SearchResponse
import com.lagradost.cloudstream3.TvType
import org.xmlpull.v1.XmlPullParser
import android.util.Xml
import java.io.FilterInputStream
import java.io.InputStream
import java.text.Normalizer
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle
import java.util.Locale

internal data class LiveChannel(val result: SearchResponse, val source: String, val metadata: LiveChannelMetadata? = null) {
    val key = result.apiName to result.url
    val name get() = result.name
    val displayName get() = metadata?.number?.let { "$it - $name" } ?: name
}

internal fun liveChannels(items: Iterable<SearchResponse>, source: String): List<LiveChannel> = items
    .filter { it.type == TvType.Live && it.name.isNotBlank() && it.url.isNotBlank() && it.apiName == source }
    .distinctBy { it.apiName to it.url }.map { LiveChannel(it, source) }

internal data class TvProgramme(val start: Long, val end: Long, val title: String, val description: String = "")
internal data class GuideChannel(val id: String, val names: List<String>)
internal data class GuideWindow(val start: Long, val end: Long) {
    init { require(end > start) }
    fun position(time: Long) = ((time - start).toDouble() / (end - start)).coerceIn(0.0, 1.0).toFloat()
    fun contains(time: Long) = time >= start && time < end
    fun overlaps(programme: TvProgramme) = programme.start < end && programme.end > start
    companion object {
        const val HALF_HOUR = 30 * 60_000L
        const val DURATION = 4 * HALF_HOUR
        fun around(time: Long): GuideWindow {
            val start = Math.floorDiv(time, HALF_HOUR) * HALF_HOUR
            return GuideWindow(start, start + DURATION)
        }
    }
}

internal class LiveGuide(channels: List<GuideChannel>, programmes: Map<String, List<TvProgramme>>,
                         private val resolved: Map<Pair<String,String>, List<TvProgramme>>? = null) {
    private val matches = channels.flatMap { channel ->
        (channel.names + channel.id).map { normalize(it) to channel.id }
    }.filter { it.first.isNotBlank() }.groupBy({ it.first }, { it.second })
        .mapValues { (_, ids) -> ids.distinct().singleOrNull() }
    private val entries = programmes.mapValues { (_, value) -> value.distinct().sortedBy { it.start } }
    private val qualityMatches = channels.flatMap { channel ->
        channel.names.map { withoutQuality(it) to channel.id }
    }.filter { it.first.isNotBlank() }.groupBy({ it.first }, { it.second })
        .mapValues { (_, values) -> values.distinct().singleOrNull() }
    private val ids = channels.groupBy { it.id.lowercase(Locale.ROOT) }.mapValues { (_, values) -> values.map { it.id }.distinct().singleOrNull() }
    fun programmes(name: String): List<TvProgramme> = matches[normalize(name)]?.let { entries[it] }.orEmpty()
    fun programmes(channel: LiveChannel): List<TvProgramme> {
        resolved?.let { return it[channel.key].orEmpty() }
        // An explicitly recognized ID must win even if it has no schedule today.
        channel.metadata?.epgId?.let { id ->
            ids[id.lowercase(Locale.ROOT)]?.let { return entries[it].orEmpty() }
        }
        val names = listOfNotNull(channel.metadata?.epgName, channel.name)
        val candidates = names.mapNotNull { matches[normalize(it)] }.distinct()
        if (candidates.isNotEmpty()) return candidates.singleOrNull()?.let { entries[it] }.orEmpty()
        val qualityCandidates = names.mapNotNull { qualityMatches[withoutQuality(it)] }.distinct()
        return qualityCandidates.singleOrNull()?.let { entries[it] }.orEmpty()
    }
    companion object {
        fun normalize(name: String): String = Normalizer.normalize(name, Normalizer.Form.NFKC)
            .lowercase(Locale.ROOT).filter(Char::isLetterOrDigit)
        private fun withoutQuality(name: String): String = normalize(name.replace(Regex("[\\s._-]+(?:HD|SD|FHD|UHD|4K)$", RegexOption.IGNORE_CASE), ""))
        val EMPTY = LiveGuide(emptyList(), emptyMap())
        fun resolved(programmes: Map<Pair<String,String>, List<TvProgramme>>) = LiveGuide(emptyList(), emptyMap(), programmes)
    }
}

/** XMLTV is metadata only. External entities are not processed; sizes and retained records are bounded. */
internal object XmlTvGuide {
    private val dateFormat = DateTimeFormatter.ofPattern("uuuuMMddHHmmss", Locale.ROOT).withResolverStyle(ResolverStyle.STRICT)
    private val datePattern = Regex("^(\\d{14})(?:\\s*([+-]\\d{4}|Z))?$")
    fun timestamp(value: String?): Long? {
        val match = datePattern.matchEntire(value?.trim().orEmpty()) ?: return null
        return runCatching {
            val offset = match.groupValues[2].ifBlank { "Z" }
            LocalDateTime.parse(match.groupValues[1], dateFormat)
                .toInstant(ZoneOffset.of(offset)).toEpochMilli()
        }.getOrNull()
    }

    private class LimitedInput(input: InputStream) : FilterInputStream(input) {
        private var remaining = 48L * 1024 * 1024
        override fun read(): Int {
            check(remaining > 0) { "XMLTV size limit" }
            return super.read().also { if (it >= 0) remaining-- }
        }
        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            if (length == 0) return 0
            check(remaining > 0) { "XMLTV size limit" }
            return super.read(buffer, offset, minOf(length.toLong(), remaining).toInt()).also { if (it > 0) remaining -= it }
        }
    }

    fun parse(input: InputStream, now: Long): LiveGuide {
        val parser = Xml.newPullParser().apply {
            setFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL, false)
            setInput(LimitedInput(input), null)
        }
        val channels = linkedMapOf<String, GuideChannel>()
        val programmes = HashMap<String, MutableList<TvProgramme>>()
        var channel: String? = null
        var names = mutableListOf<String>()
        var programmeChannel: String? = null
        var start: Long? = null
        var stop: Long? = null
        var title = ""
        var description = ""
        var programmeCount = 0
        var rootSeen = false
        while (parser.eventType != XmlPullParser.END_DOCUMENT) {
            check(parser.depth <= 32) { "XMLTV nesting limit" }
            when (parser.eventType) {
                XmlPullParser.START_TAG -> when {
                    parser.depth == 1 -> { require(parser.name == "tv"); rootSeen = true }
                    parser.depth == 2 && parser.name == "channel" -> {
                        channel = parser.getAttributeValue(null, "id")?.take(256); names = mutableListOf()
                    }
                    parser.depth == 3 && channel != null && parser.name == "display-name" -> {
                        val name = parser.nextText().trim().take(256)
                        if (name.isNotBlank() && names.size < 32) names.add(name)
                    }
                    parser.depth == 2 && parser.name == "programme" -> {
                        programmeChannel = parser.getAttributeValue(null, "channel")?.take(256)
                        start = timestamp(parser.getAttributeValue(null, "start"))
                        stop = timestamp(parser.getAttributeValue(null, "stop"))
                        title = ""; description = ""
                    }
                    parser.depth == 3 && programmeChannel != null && parser.name == "title" -> {
                        val text = parser.nextText().trim().take(512); if (title.isBlank()) title = text
                    }
                    parser.depth == 3 && programmeChannel != null && parser.name == "desc" -> {
                        val text = parser.nextText().trim().take(2000); if (description.isBlank()) description = text
                    }
                }
                XmlPullParser.END_TAG -> when {
                    parser.depth == 2 && parser.name == "channel" -> {
                        channel?.let { id -> if (channels.size < 10_000) channels[id] = GuideChannel(id, names.toList()) }; channel = null
                    }
                    parser.depth == 2 && parser.name == "programme" -> {
                        val from = start; val to = stop; val id = programmeChannel
                        if (id != null && from != null && to != null && from < to && title.isNotBlank() &&
                            to > now - 24 * 60 * 60_000L && from < now + 7 * 24 * 60 * 60_000L && programmeCount < 60_000) {
                            programmes.getOrPut(id) { mutableListOf() }.add(TvProgramme(from, to, title, description)); programmeCount++
                        }
                        programmeChannel = null
                    }
                }
            }
            parser.next()
        }
        require(rootSeen) { "Not an XMLTV document" }
        return LiveGuide(channels.values.toList(), programmes)
    }
}
