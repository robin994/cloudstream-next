package com.lagradost.cloudstream4.core

import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

class SourceSearchTest {
    private fun source(id: String, action: suspend (String) -> List<SourceMatch>) = object : SearchSource {
        override val name = id
        override suspend fun search(query: String) = action(query)
    }

    @Test fun trimsAndDeduplicates() = runTest {
        val match = SourceMatch("Film", "https://example.org/film", "good")
        val engine = SourceSearch({ listOf(source("good") { assertEquals("Film", it); listOf(match, match) }) })
        assertEquals(listOf(match), engine.search(" Film ").single().matches)
    }

    @Test fun isolatesErrorsAndTimeouts() = runTest {
        val engine = SourceSearch({ listOf(source("broken") { error("unavailable") }, source("slow") { delay(20_000); emptyList() }, source("good") { emptyList() }) })
        val results = engine.search("Film")
        assertNotNull(results[0].error)
        assertEquals("Timed out", results[1].error)
        assertEquals(null, results[2].error)
    }

    @Test fun ignoresBlankQueries() = runTest {
        assertEquals(emptyList(), SourceSearch({ error("must not load sources") }).search("  "))
    }
}
