package com.lagradost.cloudstream3.ui.catalog

import com.lagradost.cloudstream3.APIHolder
import com.lagradost.cloudstream3.AnimeLoadResponse
import com.lagradost.cloudstream3.LoadResponse
import com.lagradost.cloudstream3.LoadResponse.Companion.getMalId
import com.lagradost.cloudstream3.LoadResponse.Companion.getAniListId
import com.lagradost.cloudstream3.syncproviders.providers.Kitsu
import com.lagradost.cloudstream3.utils.FillerEpisodeCheck
import kotlinx.coroutines.CancellationException
import java.text.Normalizer
import java.util.Locale

/** Source episode coordinates are immutable; the canonical MAL/Kitsu number is metadata only. */
internal class AnimeEpisodeIdentity(private val mapping: Map<Pair<Int, Int>, Int>) {
    private val counts = mapping.values.groupingBy { it }.eachCount()
    fun canonical(season: Int?, number: Int): Int? = mapping[(season ?: 1) to number]
    // A long special can be split into multiple local episodes. Its title and
    // image are not necessarily appropriate for each separate part.
    fun uniqueCanonical(season: Int?, number: Int): Int? = canonical(season,number)?.takeIf { counts[it] == 1 }
    fun filler(season: Int?, number: Int, canonicalFillers: Set<Int>): Boolean = canonical(season,number)?.let { it in canonicalFillers } == true
    fun fillerCoordinates(canonicalFillers: Set<Int>): Set<Pair<Int,Int>> = mapping.filterValues { it in canonicalFillers }.keys

    companion object {
        private val marker = Regex("(?i)^\\s*\\[FILLER]\\s*")
        private val audioMarker = Regex("(?i)^\\s*\\[(?:SUB|DUB)]\\s*(?:-\\s*)?")
        private val generic = Regex("(?i)^(?:episode|episodio|puntata|ep\\.?)?\\s*#?\\s*\\d+(?:\\.\\d+)?$")
        fun sourceFiller(name: String?): Boolean = name?.let { marker.containsMatchIn(audioMarker.replaceFirst(it,"")) } == true
        fun displayName(name: String?): String? = name?.let { original ->
            val audio = audioMarker.find(original)?.value.orEmpty()
            val rest = original.removePrefix(audio)
            (audio + marker.replaceFirst(rest,"")).let { marker.replaceFirst(it,"").trim().takeIf(String::isNotBlank) }
        }
        private fun titleKey(name: String?): String? {
            val title = displayName(name)?.let { audioMarker.replaceFirst(it,"") }?.trim() ?: return null
            if (generic.matches(title)) return null
            val key = Normalizer.normalize(title,Normalizer.Form.NFKC).lowercase(Locale.ROOT).filter(Char::isLetterOrDigit)
            return key.takeIf { it.length >= 5 }
        }

        /** Optional extension capability, without changing upstream MainAPI/Episode ABI. */
        fun explicit(page: LoadResponse): AnimeEpisodeIdentity? {
            if (page !is AnimeLoadResponse) return null
            val api = APIHolder.getApiFromNameNull(page.apiName) ?: return null
            val mal = page.getMalId()?.takeIf { it.toIntOrNull()?.let { n -> n > 0 } == true } ?: return null
            val raw = try {
                api.javaClass.getMethod("nextCanonicalAnimeEpisodes",String::class.java,String::class.java)
                    .invoke(api,page.url,mal) as? Map<*,*> ?: return null
            } catch (_: Exception) { return null } catch (_: LinkageError) { return null }
            if (raw.size > 20_000) return null
            val mapping = raw.entries.mapNotNull { (key,value) ->
                val parts = (key as? String)?.split(':',limit=2) ?: return@mapNotNull null
                val season = parts.getOrNull(0)?.toIntOrNull()?.takeIf { it >= 0 } ?: return@mapNotNull null
                val number = parts.getOrNull(1)?.toIntOrNull()?.takeIf { it > 0 } ?: return@mapNotNull null
                val canonical = (value as? Int)?.takeIf { it > 0 } ?: return@mapNotNull null
                (season to number) to canonical
            }.toMap()
            return AnimeEpisodeIdentity(mapping)
        }

        /** For providers without an order map, only uniquely matching real titles establish identity. */
        fun matchTitles(source: Map<Pair<Int,Int>, List<String?>>, canonical: Map<Int,String?>): AnimeEpisodeIdentity {
            val canonicalIndex = canonical.entries.mapNotNull { (number,name) -> titleKey(name)?.let { it to number } }
                .groupBy({ it.first },{ it.second }).mapValues { (_,numbers) -> numbers.distinct().singleOrNull() }
            val candidates = source.mapNotNull { (coordinate,names) ->
                val matches = names.mapNotNull(::titleKey).distinct().map { canonicalIndex[it] }
                // Conflicting or unmapped non-generic names must not silently win.
                val number = matches.filterNotNull().distinct().singleOrNull()?.takeIf { matches.isNotEmpty() && matches.all { n -> n == it } }
                    ?: return@mapNotNull null
                coordinate to number
            }
            val counts = candidates.groupingBy { it.second }.eachCount()
            return AnimeEpisodeIdentity(candidates.filter { counts[it.second] == 1 }.toMap())
        }

        fun fromTitles(page: AnimeLoadResponse, canonical: Map<Int,String?>): AnimeEpisodeIdentity {
            val source = page.episodes.values.flatten().mapNotNull { episode ->
                val number = episode.episode ?: return@mapNotNull null
                ((episode.season ?: 1) to number) to episode.name
            }.groupBy({ it.first },{ it.second })
            return matchTitles(source,canonical)
        }

        suspend fun fillers(page: LoadResponse, allowNetwork: Boolean = true, resolved: AnimeEpisodeIdentity? = null): Set<Pair<Int,Int>> {
            if (page !is AnimeLoadResponse) return emptySet()
            val explicit = resolved ?: explicit(page)
            val identity = explicit ?: if (allowNetwork && page.episodes.values.any { list -> list.any { titleKey(it.name) != null } }) {
                val titles = try { Kitsu.getEpisodesDetails(page.getMalId(),page.getAniListId(),isResponseRequired=false) }
                    catch (e: CancellationException) { throw e } catch (_: Exception) { null }
                fromTitles(page,titles.orEmpty().mapValues { it.value.titles?.canonical })
            } else return emptySet()
            val canonicalFillers = try {
                val ids = buildMap {
                    page.getMalId()?.takeIf { it.toIntOrNull()?.let { n -> n > 0 } == true }?.let { put("mal",it) }
                    page.getAniListId()?.takeIf { it.toIntOrNull()?.let { n -> n > 0 } == true }?.let { put("anilist",it) }
                }
                if (ids.isNotEmpty()) FillerEpisodeCheck.canonicalMedia(ids)?.fillers.orEmpty()
                else FillerEpisodeCheck.getFillerEpisodes(page).orEmpty()
            }
                catch (e: CancellationException) { throw e } catch (_: Exception) { emptySet() }
            return identity.fillerCoordinates(canonicalFillers)
        }
    }
}
