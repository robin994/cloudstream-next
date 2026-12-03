package com.lagradost.cloudstream4.core

import com.lagradost.cloudstream3.APIHolder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull

data class SourceMatch(val title: String, val url: String, val source: String, val poster: String? = null)
data class SourceResult(val source: String, val matches: List<SourceMatch>, val error: String? = null)
interface SearchSource {
    val name: String
    suspend fun search(query: String): List<SourceMatch>
}

class SourceSearch(private val sources: () -> List<SearchSource>, private val parallelism: Int = 4) {
    init { require(parallelism > 0) }
    suspend fun search(query: String): List<SourceResult> = coroutineScope {
        val term = query.trim()
        if (term.isEmpty()) return@coroutineScope emptyList()
        val permits = Semaphore(parallelism)
        sources().map { source -> async {
            permits.withPermit {
                try {
                    withTimeoutOrNull(12_000) { SourceResult(source.name, source.search(term).distinctBy { it.url }) }
                        ?: SourceResult(source.name, emptyList(), "Timed out")
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    SourceResult(source.name, emptyList(), "Search failed")
                }
            }
        } }.awaitAll()
    }
}

@OptIn(com.lagradost.cloudstream3.InternalAPI::class, com.lagradost.cloudstream3.Prerelease::class)
fun registeredSources(): List<SearchSource> = APIHolder.allProviders.withLock {
    APIHolder.allProviders.toList()
}.map { provider ->
    object : SearchSource {
        override val name = provider.name
        override suspend fun search(query: String): List<SourceMatch> =
            provider.search(query).orEmpty().map { SourceMatch(it.name, it.url, provider.name, it.posterUrl) }
    }
}
