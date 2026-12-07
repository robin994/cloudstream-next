package com.lagradost.cloudstream3.ui.catalog

import com.lagradost.cloudstream3.APIHolder
import com.lagradost.cloudstream3.AnimeLoadResponse
import com.lagradost.cloudstream3.LoadResponse.Companion.getAniListId
import com.lagradost.cloudstream3.LoadResponse.Companion.getMalId
import com.lagradost.cloudstream3.TrackerType
import com.lagradost.cloudstream3.metaproviders.TmdbProvider
import com.lagradost.cloudstream3.tracking.CatalogEpisodeMetadata
import com.lagradost.cloudstream3.tracking.TrackingTitle
import com.lagradost.cloudstream3.utils.FillerEpisodeCheck
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit

/** Metadata only. Never forwards playback URLs, account credentials or tracking state. */
internal object EpisodeTitleCatalog {
    data class Record(val absolute: Int?, val season: Int?, val number: Int?, val titles: Map<String,String>,
                      val aired: Long?, val overview: String? = null, val image: String? = null, val runtime: Int? = null) {
        fun localized(language: String): String? {
            val lang = language.lowercase(Locale.ROOT)
            return titles.entries.firstOrNull { it.key.equals(lang,true) }?.value
                ?: titles.entries.firstOrNull { it.key.equals(lang.substringBefore('-'),true) }?.value
        }
        fun metadata(coordinate: Pair<Int,Int>, language: String) = CatalogEpisodeMetadata(coordinate.first,coordinate.second,
            localized(language) ?: titles["en"] ?: titles["ja"] ?: titles["x-jat"] ?: titles["original"],
            overview,image,runtime,null,aired)
    }
    data class Match(val record: Record, val verifiedOrder: Boolean)
    data class AnimeResult(val matches: Map<Pair<Int,Int>,Match>, val identity: AnimeEpisodeIdentity?,
                           val records: List<Record> = emptyList(), val seriesIds: Map<String,String> = emptyMap())
    private data class AnimeSeries(val records: List<Record>, val ids: Map<String,String>)
    private const val DAY = 86_400_000L
    private val http = OkHttpClient.Builder().connectTimeout(7,TimeUnit.SECONDS).readTimeout(12,TimeUnit.SECONDS)
        .callTimeout(18,TimeUnit.SECONDS).followSslRedirects(false).build()
    private data class Cached(val records: List<Record>, val expires: Long)
    private val cache = object : LinkedHashMap<String,Cached>(12,.75f,true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String,Cached>?) = size > 12
    }
    private data class CachedAnime(val series: AnimeSeries, val expires: Long)
    private val animeCache = object : LinkedHashMap<String,CachedAnime>(8,.75f,true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String,CachedAnime>?) = size > 8
    }
    private val tmdb = TmdbProvider()
    private data class SeasonKey(val id: Int,val season: Int,val language: String)
    private data class SeasonCache(val rows: List<CatalogEpisodeMetadata>,val expires: Long)
    private val seasonCache = object : LinkedHashMap<SeasonKey,SeasonCache>(12,.75f,true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<SeasonKey,SeasonCache>?) = size > 8
    }
    private val seasonLocks = Array(8) { Mutex() }

    private suspend fun localizedSeason(media: TrackingTitle,season: Int,language: String): List<CatalogEpisodeMetadata> = withContext(Dispatchers.IO) {
        val id = CatalogLocalization.attempt { CatalogLocalization.tmdbId(media) } ?: return@withContext emptyList()
        val key = SeasonKey(id,season,language)
        fun cached() = synchronized(seasonCache) { seasonCache[key]?.takeIf { it.expires > System.currentTimeMillis() }?.rows }
        cached()?.let { return@withContext it }
        seasonLocks[(key.hashCode() and Int.MAX_VALUE) % seasonLocks.size].withLock {
            cached()?.let { return@withLock it }
            val rows = CatalogLocalization.attempt { tmdb.localizedSeason(id,season,language) }.orEmpty().mapNotNull { row ->
                val number = row.episodeNumber?.takeIf { it > 0 } ?: return@mapNotNull null
                if (row.seasonNumber != season) return@mapNotNull null
                CatalogEpisodeMetadata(season,number,row.name,row.overview,null,null,null,date(row.airDate))
            }
            synchronized(seasonCache) { seasonCache[key] = SeasonCache(rows,System.currentTimeMillis() + if (rows.isEmpty()) 120_000L else 6*60*60_000L) }
            rows
        }
    }

    /** Match by an independently verified air date, not the regional episode number. */
    internal fun localizedByAirDate(record: Record,rows: List<CatalogEpisodeMetadata>): CatalogEpisodeMetadata? {
        val aired = record.aired ?: return null
        val sameDay = rows.filter { it.firstAiredMs?.let { date -> date / DAY == aired / DAY } == true }
        return sameDay.singleOrNull()
    }

    internal fun localizedAnimeFromRows(order: AnimeResult,coordinates: Set<Pair<Int,Int>>,rows: List<CatalogEpisodeMetadata>): Map<Pair<Int,Int>,CatalogEpisodeMetadata> {
        val absolute = order.records.mapNotNull { row -> row.absolute?.let { it to row } }.toMap()
        val dayCounts = order.records.mapNotNull { it.aired?.div(DAY) }.groupingBy { it }.eachCount()
        return coordinates.mapNotNull { coordinate ->
            val record = order.matches[coordinate]?.record ?: order.identity?.canonical(coordinate.first,coordinate.second)?.let(absolute::get) ?: return@mapNotNull null
            if (record.aired?.let { dayCounts[it / DAY] } != 1) return@mapNotNull null
            val localized = localizedByAirDate(record,rows) ?: return@mapNotNull null
            // A special split into two local parts may share a synopsis but must retain each part's title.
            val split = order.identity?.canonical(coordinate.first,coordinate.second) != null && order.identity.uniqueCanonical(coordinate.first,coordinate.second) == null
            coordinate to localized.copy(season=coordinate.first,episode=coordinate.second,title=localized.title.takeUnless { split },firstAiredMs=null)
        }.toMap()
    }

    suspend fun localizedAnime(order: AnimeResult,media: TrackingTitle,coordinates: Set<Pair<Int,Int>>,language: String): Map<Pair<Int,Int>,CatalogEpisodeMetadata> {
        if (coordinates.isEmpty() || order.seriesIds.keys.intersect(media.ids.keys).any { order.seriesIds[it] != media.ids[it] }) return emptyMap()
        val target = media.copy(ids=order.seriesIds + media.ids)
        val absolute = order.records.mapNotNull { row -> row.absolute?.let { it to row } }.toMap()
        val seasons = coordinates.mapNotNull { key -> (order.matches[key]?.record ?: order.identity?.canonical(key.first,key.second)?.let(absolute::get))?.season }.distinct().take(6)
        val rows = seasons.flatMap { localizedSeason(target,it,language) }
        val mapped = localizedAnimeFromRows(order,coordinates,rows)
        // Some catalogs, including long-running anime, group all episodes into season one.
        if (1 in seasons || mapped.keys.containsAll(coordinates)) return mapped
        return mapped + localizedAnimeFromRows(order,coordinates - mapped.keys,localizedSeason(target,1,language))
    }

    suspend fun localizedTrackerEpisodes(media: TrackingTitle,season: Int,language: String,episodes: List<CatalogEpisodeMetadata>): List<CatalogEpisodeMetadata> {
        if (episodes.isEmpty()) return emptyList()
        val rows = localizedSeason(media,season,language)
        val index = rows.associateBy { it.episode }
        val byDate = rows.filter { it.firstAiredMs != null }.groupBy { it.firstAiredMs!! / DAY }
        return episodes.mapNotNull { episode ->
            val aired = episode.firstAiredMs
            val exact = if (aired != null) byDate[aired / DAY]?.singleOrNull() else null
            val direct = index[episode.episode]?.takeIf { row -> aired != null && row.firstAiredMs?.let { kotlin.math.abs(it-aired) < DAY } == true }
            val match = exact ?: direct ?: return@mapNotNull null
            match.copy(season=episode.season,episode=episode.episode,firstAiredMs=null)
        }
    }
    private fun JsonObject.string(key: String) = (get(key) as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotBlank() && it != "null" }
    private fun JsonObject.int(key: String) = (get(key) as? JsonPrimitive)?.intOrNull
    private fun date(value: String?): Long? = value?.takeIf { it.length >= 10 }?.let {
        runCatching { SimpleDateFormat("yyyy-MM-dd",Locale.ROOT).apply { timeZone = TimeZone.getTimeZone("UTC"); isLenient = false }.parse(it.take(10))?.time }.getOrNull()
    }
    private fun image(value: String?) = value?.takeIf { it.startsWith("https://") && it.length <= 2048 }
    private fun download(url: String): JsonElement? {
        return try {
        http.newCall(Request.Builder().url(url).header("Accept","application/json").header("User-Agent","CloudStream Next episode metadata").build()).execute().use { response ->
            if (!response.isSuccessful) return null
            val body = response.body ?: return null
            val source = body.source()
            // AniZip returns all episodes in a single document. Bound the inflated size.
            if (source.request(8L*1024*1024+1)) return null
            Json.parseToJsonElement(source.readUtf8())
        }
        } catch (_: Exception) { null }
    }
    private fun cached(key: String, load: () -> List<Record>): List<Record> {
        val now = System.currentTimeMillis()
        synchronized(cache) { cache[key]?.takeIf { it.expires > now }?.let { return it.records } }
        val data = load()
        synchronized(cache) { cache[key] = Cached(data,now + if (data.isEmpty()) 2*60_000L else 6*60*60_000L) }
        return data
    }

    internal fun parseAnime(root: JsonObject, ids: Map<String,String>): List<Record> {
        val mapping = root["mappings"] as? JsonObject ?: return emptyList()
        if (ids.isEmpty() || ids.any { (key,value) -> mapping.string(key) != value }) return emptyList()
        val rows = root["episodes"] as? JsonObject ?: return emptyList()
        return rows.entries.mapNotNull { (key,value) ->
            val absolute = key.toIntOrNull()?.takeIf { it in 1..20_000 } ?: return@mapNotNull null
            val row = value as? JsonObject ?: return@mapNotNull null
            // The top-level number is canonical. TVDB season/episode is a different namespace.
            if (row.string("episode")?.toIntOrNull() != absolute) return@mapNotNull null
            val titles = (row["title"] as? JsonObject).orEmpty().mapNotNull { (lang,title) ->
                (title as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { EpisodeMetadata.meaningful(it) }?.let { lang.lowercase(Locale.ROOT) to it.take(500) }
            }.toMap()
            Record(absolute,row.int("seasonNumber"),row.int("episodeNumber"),titles,date(row.string("airDate") ?: row.string("airdate")),
                row.string("overview")?.take(4000),image(row.string("image")),row.int("runtime")?.takeIf { it in 1..300 })
        }.sortedBy { it.absolute }
    }

    private fun crossIds(root: JsonObject): Map<String,String> {
        val mapping = root["mappings"] as? JsonObject ?: return emptyMap()
        return mapOf("mal" to "mal_id", "anilist" to "anilist_id", "tvdb" to "thetvdb_id",
            "tmdb" to "themoviedb_id", "imdb" to "imdb_id", "kitsu" to "kitsu_id").mapNotNull { (key,field) ->
            mapping.string(field)?.takeIf { it.matches(Regex(if (key == "imdb") "tt[0-9]+" else "[1-9][0-9]*")) }?.let { key to it }
        }.toMap()
    }

    private fun closeDate(a: Long?, b: Long?) = a == null || b == null || kotlin.math.abs(a-b) <= 2*DAY
    private fun key(title: String?) = EpisodeMetadata.cleanTitle(title)?.let { CatalogIdentity.normalizedTitle(it) }?.takeIf { it.length >= 5 }
    internal fun matchAnime(local: Collection<CatalogEpisodeMetadata>, records: List<Record>, explicit: AnimeEpisodeIdentity?, now: Long): Map<Pair<Int,Int>,Match> {
        val source = local.distinctBy { it.season to it.episode }
        val canon = records.filter { it.absolute != null }.associateBy { it.absolute!! }
        if (explicit != null) return source.mapNotNull { ep ->
            val row = explicit.uniqueCanonical(ep.season,ep.episode)?.let(canon::get) ?: return@mapNotNull null
            (ep.season to ep.episode) to Match(row,true)
        }.toMap()
        val byTitle = records.flatMap { row -> row.titles.values.mapNotNull { key(it)?.let { k -> k to row } } }
            .groupBy({ it.first },{ it.second }).mapValues { (_,rows) -> rows.distinctBy { it.absolute }.singleOrNull() }
        val result = linkedMapOf<Pair<Int,Int>,Match>()
        val last = source.maxOfOrNull { it.episode } ?: 0
        // Providers may omit a handful of unavailable audio episodes. Keep the
        // actual episode labels (not list indices), and accept a nearly complete
        // long range only when the canonical series covers that range as well.
        // Short or truncated editions still require explicit/title/date evidence.
        val tolerance = if (last >= 100) (last / 50).coerceIn(1,30) else 0
        val numbered = last in 1..20_000 && source.all { it.season == 1 && it.episode > 0 } &&
            source.minOfOrNull { it.episode } == 1 && last-source.size in 0..tolerance
        // Full matching ranges, including an upcoming/undated suffix, support display-only
        // enrichment. Only explicit order, title or date evidence is used for filler identity.
        val complete = numbered && (1..last).all(canon::containsKey) &&
            records.count { it.absolute != null && it.absolute > last && it.aired != null && it.aired <= now } <= tolerance
        val contradiction = source.any { ep ->
            val row = canon[ep.episode]
            val named = key(AnimeEpisodeIdentity.displayName(ep.title))?.let(byTitle::get)
            row != null && (!closeDate(ep.firstAiredMs,row.aired) || named != null && named.absolute != row.absolute)
        }
        val tvdb = records.filter { it.season != null && it.number != null }.groupBy { it.season!! to it.number!! }
            .mapValues { (_,rows) -> rows.singleOrNull() }
        val tvdbOrder = source.isNotEmpty() && source.any { it.season > 1 } && source.map { it.season to it.episode }.toSet() ==
            tvdb.filterValues { it != null && (it.aired == null || it.aired <= now) }.keys
        val tvdbConflict = source.any { ep ->
            val row = tvdb[ep.season to ep.episode] ?: return@any false
            val named = key(AnimeEpisodeIdentity.displayName(ep.title))?.let(byTitle::get)
            !closeDate(ep.firstAiredMs,row.aired) || named != null && named.absolute != row.absolute
        }
        for (ep in source) {
            val coordinate = ep.season to ep.episode
            val named = key(AnimeEpisodeIdentity.displayName(ep.title))?.let(byTitle::get)?.takeIf { closeDate(ep.firstAiredMs,it.aired) }
            val row = named ?: if (complete && !contradiction) canon[ep.episode] else if (tvdbOrder && !tvdbConflict) tvdb[coordinate] else null
            if (row != null) result[coordinate] = Match(row,named != null || ep.firstAiredMs != null && row.aired != null && closeDate(ep.firstAiredMs,row.aired))
        }
        // A single canonical episode must not overwrite both halves of a regional special.
        val counts = result.values.groupingBy { it.record.absolute }.eachCount()
        return result.filterValues { counts[it.record.absolute] == 1 }
    }

    /** Convert a tracker episode into the canonical record, then into a source's
     * native coordinate. Never treat a season-relative number as absolute. */
    internal fun trackerRecord(result: AnimeResult, target: TrackingTitle, coordinate: CatalogCoordinates, hint: CatalogEpisodeHint): Record? {
        val shared = target.ids.keys.intersect(result.seriesIds.keys)
        if (shared.isEmpty() || shared.any { target.ids[it] != result.seriesIds[it] }) return null
        val names = hint.titles.mapNotNull(::key).toSet()
        val named = result.records.filter { row -> row.titles.values.any { key(it) in names } && closeDate(hint.aired,row.aired) }
        if (named.size == 1) return named.single()
        if (named.size > 1) return null
        val dateMatches = hint.aired?.let { date -> result.records.filter { row -> row.aired != null && closeDate(date,row.aired) } }.orEmpty()
        // A shared TVDB series ID allows season coordinates from this catalog;
        // the date, when present, must still agree. Some trackers use the
        // absolute number within a season, rather than a reset counter.
        if ("tvdb" in shared) {
            val candidates = result.records.filter { row -> row.season == coordinate.season &&
                (row.number == coordinate.episode || row.absolute == coordinate.episode) && closeDate(hint.aired,row.aired) }
            val filtered = if (dateMatches.isEmpty()) candidates else candidates.filter { it in dateMatches }
            if (filtered.size == 1) return filtered.single()
        }
        // Dates are independent of numbering, but double broadcasts can be
        // ambiguous. Require a unique exact calendar day rather than nearest.
        if (hint.aired != null) return dateMatches.filter { it.aired!! / DAY == hint.aired / DAY }.singleOrNull()
        return null
    }

    internal fun sourceCoordinate(result: AnimeResult, record: Record, audio: com.lagradost.cloudstream3.DubStatus?): CatalogCoordinates? {
        val absolute = record.absolute ?: return null
        val matches = result.matches.filterValues { it.record.absolute == absolute }
        val pair = matches.keys.singleOrNull() ?: return null
        return CatalogCoordinates(pair.first,pair.second,audio)
    }

    internal fun localMetadata(page: AnimeLoadResponse): List<CatalogEpisodeMetadata> = page.episodes.values.flatten().mapNotNull { ep ->
        val number = ep.episode?.takeIf { it > 0 } ?: return@mapNotNull null
        CatalogEpisodeMetadata(ep.season ?: 1,number,ep.name,ep.description,ep.posterUrl,
            ep.runTime?.takeIf { it > 0 }?.let { ((it+59)/60).coerceAtLeast(1) },ep.score?.toDouble(),ep.date)
    }.groupBy { it.season to it.episode }.values.map { variants ->
        variants.firstOrNull { EpisodeMetadata.meaningful(it.title) } ?: variants.first()
    }

    suspend fun anime(page: AnimeLoadResponse, local: Collection<CatalogEpisodeMetadata>): AnimeResult = withContext(Dispatchers.IO) {
        val ids = linkedMapOf<String,String>()
        page.getMalId()?.takeIf { it.toIntOrNull()?.let { n -> n > 0 } == true }?.let { ids["mal_id"] = it }
        page.getAniListId()?.takeIf { it.toIntOrNull()?.let { n -> n > 0 } == true }?.let { ids["anilist_id"] = it }
        if (ids.isEmpty() && page.year != null) {
            val found = withTimeoutOrNull(8_000L) { APIHolder.getTracker(listOfNotNull(page.name,page.engName,page.japName).distinct(),TrackerType.getTypes(page.type),page.year) }
            found?.malId?.takeIf { it > 0 }?.let { ids["mal_id"] = it.toString() }
            found?.aniId?.takeIf { it.toIntOrNull()?.let { n -> n > 0 } == true }?.let { ids["anilist_id"] = it }
        }
        val explicit = AnimeEpisodeIdentity.explicit(page)
        if (ids.isEmpty()) return@withContext AnimeResult(emptyMap(),explicit)
        val series = animeSeries(ids)
        val matches = matchAnime(local,series.records,explicit,System.currentTimeMillis())
        val verified = matches.filterValues { it.verifiedOrder }.mapNotNull { (coordinate,match) -> match.record.absolute?.let { coordinate to it } }.toMap()
        AnimeResult(matches,explicit ?: AnimeEpisodeIdentity(verified),series.records,series.ids)
    }

    private fun animeSeries(ids: Map<String,String>): AnimeSeries {
        val first = ids.entries.firstOrNull() ?: return AnimeSeries(emptyList(),emptyMap())
        val cacheKey = "anizip:$ids"
        val now = System.currentTimeMillis()
        val series = synchronized(animeCache) { animeCache[cacheKey]?.takeIf { it.expires > now }?.series } ?: run {
            val url = "https://api.ani.zip/mappings".toHttpUrl().newBuilder().addQueryParameter(first.key,first.value).build()
            val root = download(url.toString()) as? JsonObject
            val records = root?.let { parseAnime(it,ids) }.orEmpty()
            val fresh = AnimeSeries(records,if (records.isNotEmpty() && root != null) crossIds(root) else emptyMap())
            synchronized(animeCache) { animeCache[cacheKey] = CachedAnime(fresh,now + if (records.isEmpty()) 30_000L else 6*60*60_000L) }
            fresh
        }
        return series
    }

    private fun canonicalIds(ids: Map<String,String>): Map<String,String> = buildMap {
        ids["mal"]?.takeIf { it.matches(Regex("[1-9][0-9]*")) }?.let { put("mal_id",it) }
        ids["anilist"]?.takeIf { it.matches(Regex("[1-9][0-9]*")) }?.let { put("anilist_id",it) }
    }

    /** Resolve public anime identifiers before querying a tracker-only detail page. */
    suspend fun crossReference(media: TrackingTitle): TrackingTitle = withContext(Dispatchers.IO) {
        val known = runCatching { FillerEpisodeCheck.canonicalMedia(media.ids)?.ids }.getOrNull().orEmpty()
        val lookup = canonicalIds(media.ids + known)
        val verified = if (lookup.isNotEmpty() && known.keys.none { it in setOf("imdb","tmdb","tvdb") }) animeSeries(lookup).ids else emptyMap()
        val ids = known + verified
        if (media.ids.keys.intersect(ids.keys).any { media.ids[it] != ids[it] }) media
        else media.copy(ids=ids + media.ids)
    }

    internal fun trackerFillers(result: AnimeResult, target: TrackingTitle, episodes: Collection<CatalogEpisodeMetadata>, canonicalFillers: Set<Int>): Set<Pair<Int,Int>> =
        episodes.mapNotNull { ep ->
            val coordinate = CatalogCoordinates(ep.season,ep.episode)
            val row = trackerRecord(result,target,coordinate,CatalogEpisodeHint(listOfNotNull(ep.title),ep.firstAiredMs))
            (ep.season to ep.episode).takeIf { row?.absolute?.let { it in canonicalFillers } == true }
        }.toSet()

    suspend fun trackerFillers(media: TrackingTitle, episodes: Collection<CatalogEpisodeMetadata>): Set<Pair<Int,Int>> = withContext(Dispatchers.IO) {
        val canonical = runCatching { FillerEpisodeCheck.canonicalMedia(media.ids) }.getOrNull() ?: return@withContext emptySet()
        if (canonical.fillers.isEmpty()) return@withContext emptySet()
        val series = animeSeries(canonicalIds(canonical.ids))
        if (series.records.isEmpty()) return@withContext emptySet()
        trackerFillers(AnimeResult(emptyMap(),null,series.records,series.ids),media,episodes,canonical.fillers)
    }

    /** Translate tracker season numbers back to the verified local edition. */
    internal fun localizedSourceEpisodes(order: AnimeResult, target: TrackingTitle, coordinates: Set<Pair<Int,Int>>,
                                         rows: List<CatalogEpisodeMetadata>): Map<Pair<Int,Int>,CatalogEpisodeMetadata> {
        val requested = order.matches.filterKeys { it in coordinates }.values.mapNotNull { it.record.absolute }.toSet()
        return rows.mapNotNull { ep ->
            if (ep.title.isNullOrBlank() && ep.overview.isNullOrBlank()) return@mapNotNull null
            val record = trackerRecord(order,target,CatalogCoordinates(ep.season,ep.episode),CatalogEpisodeHint(listOfNotNull(ep.title),ep.firstAiredMs))
                ?.takeIf { it.absolute in requested } ?: return@mapNotNull null
            val local = sourceCoordinate(order,record,null) ?: return@mapNotNull null
            val coordinate = local.season to local.episode
            if (coordinate !in coordinates) return@mapNotNull null
            coordinate to ep.copy(season=local.season,episode=local.episode)
        }.groupBy({ it.first },{ it.second }).mapNotNull { (key,values) -> values.singleOrNull()?.let { key to it } }.toMap()
    }

    internal fun parseTv(rows: JsonArray): List<Record> = rows.mapNotNull { value ->
        val row = value as? JsonObject ?: return@mapNotNull null
        val season = row.int("season")?.takeIf { it >= 0 } ?: return@mapNotNull null
        val number = row.int("number")?.takeIf { it > 0 } ?: return@mapNotNull null
        val title = row.string("name")?.takeIf(EpisodeMetadata::meaningful) ?: return@mapNotNull null
        Record(null,season,number,mapOf("original" to title),date(row.string("airdate")),image = image((row["image"] as? JsonObject)?.string("medium")),runtime = row.int("runtime")?.takeIf { it in 1..300 })
    }.distinctBy { it.season to it.number }

    /** TVmaze is a keyless, original-language fallback. ID matches are preferred; title-only lookups require year and uniqueness. */
    suspend fun television(media: TrackingTitle): List<Record> = withContext(Dispatchers.IO) {
        cached("tvmaze:${media.ids}:${media.title}:${media.year}") {
            val imdb = media.ids["imdb"]?.takeIf { it.matches(Regex("tt[0-9]+")) }
            val tvdb = media.ids["tvdb"]?.takeIf { it.matches(Regex("[0-9]+")) }
            val show = if (imdb != null || tvdb != null) {
                val url = "https://api.tvmaze.com/lookup/shows".toHttpUrl().newBuilder().addQueryParameter(if (imdb != null) "imdb" else "thetvdb",imdb ?: tvdb).build()
                (download(url.toString()) as? JsonObject)?.takeIf { row ->
                    val external = row["externals"] as? JsonObject
                    (imdb == null || external?.string("imdb") == imdb) && (tvdb == null || external?.string("thetvdb") == tvdb)
                }
            } else if (media.year != null) {
                val url = "https://api.tvmaze.com/search/shows".toHttpUrl().newBuilder().addQueryParameter("q",media.title).build()
                (download(url.toString()) as? JsonArray).orEmpty().mapNotNull { (it as? JsonObject)?.get("show") as? JsonObject }.filter {
                    it.string("premiered")?.take(4)?.toIntOrNull() == media.year && CatalogIdentity.matchesTitle(it.string("name").orEmpty(),listOf(media.title))
                }.distinctBy { it.int("id") }.singleOrNull()
            } else null
            val id = show?.int("id")?.takeIf { it > 0 } ?: return@cached emptyList()
            (download("https://api.tvmaze.com/shows/$id/episodes") as? JsonArray)?.let(::parseTv).orEmpty()
        }
    }
}
