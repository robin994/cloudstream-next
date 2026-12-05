package com.lagradost.cloudstream3.ui.catalog

import com.lagradost.cloudstream3.tracking.TrackingKind
import com.lagradost.cloudstream3.tracking.TrackingTitle
import kotlin.random.Random
import org.junit.Assert.*
import org.junit.Test

class CatalogIdentityIndexTest {
    private fun title(name: String, kind: TrackingKind = TrackingKind.MOVIE, year: Int? = 2025,
                      ids: Map<String, String> = emptyMap()) = TrackingTitle(name, kind, year, ids)

    @Test fun indexPreservesFirstMatchAndConflictingIds() {
        val index = CatalogIdentityIndex<Int>()
        index.add(title("Same", ids = mapOf("trakt" to "1", "imdb" to "tt1")), 1)
        index.add(title("Same", ids = mapOf("trakt" to "2", "imdb" to "tt2")), 2)
        assertEquals(2, index.find(title("Same", ids = mapOf("trakt" to "2"))))
        assertEquals(1, index.find(title("Renamed", ids = mapOf("imdb" to "tt1"))))
        assertNull(index.find(title("Same", ids = mapOf("trakt" to "1", "imdb" to "tt2"))))
        assertEquals(1, index.find(title("Same")))
        assertNull(index.find(title("Same", year = 2024)))
        assertNull(index.find(title("Same", kind = TrackingKind.SHOW)))
        index.add(title("Animation", TrackingKind.ANIME, null), 3)
        assertEquals(3, index.find(title("Animation", TrackingKind.SHOW, null)))
    }

    @Test fun matchesNaiveDeduplicationAcrossMixedMetadata() {
        val random = Random(42)
        val items = List(750) {
            title("Title ${random.nextInt(60)}", TrackingKind.entries[random.nextInt(3)],
                listOf(null, 2024, 2025)[random.nextInt(3)],
                listOf("trakt", "imdb", "tmdb").filter { random.nextBoolean() }
                    .associateWith { if (random.nextInt(8) == 0) "" else random.nextInt(80).toString() })
        }
        val index = CatalogIdentityIndex<Int>()
        val accepted = mutableListOf<Int>()
        items.forEachIndexed { i, item ->
            val expected = accepted.firstOrNull { CatalogIdentity.same(items[it], item) }
            assertEquals(expected, index.find(item))
            if (expected == null) { accepted.add(i); index.add(item, i) }
        }
    }

    @Test fun benchmarkDistinctTitles() {
        val items = List(1000) { title("Fixture title $it", ids = mapOf("trakt" to it.toString())) }
        fun naive(): List<TrackingTitle> {
            val result = mutableListOf<TrackingTitle>()
            for (item in items) if (result.none { CatalogIdentity.same(it, item) }) result.add(item)
            return result
        }
        fun indexed(): List<TrackingTitle> {
            val index = CatalogIdentityIndex<Unit>()
            val result = mutableListOf<TrackingTitle>()
            for (item in items) if (index.find(item) == null) { index.add(item, Unit); result.add(item) }
            return result
        }
        assertEquals(naive(), indexed()) // warm both paths and verify the result
        fun measure(work: () -> List<TrackingTitle>) = List(5) {
            val start = System.nanoTime()
            assertEquals(items, work())
            (System.nanoTime() - start) / 1_000_000.0
        }.sorted()[2]
        println("Catalog index synthetic 1000-title median: naive=${measure(::naive)} ms, indexed=${measure(::indexed)} ms")
    }
}
