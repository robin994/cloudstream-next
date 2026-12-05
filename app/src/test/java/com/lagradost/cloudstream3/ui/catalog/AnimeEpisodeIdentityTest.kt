package com.lagradost.cloudstream3.ui.catalog

import org.junit.Assert.*
import org.junit.Test

class AnimeEpisodeIdentityTest {
    @Test fun regionalSpecialsShareFillerClassificationButNotTitleIdentity() {
        val map = AnimeEpisodeIdentity(mapOf((1 to 53) to 52, (1 to 54) to 52,
            (1 to 198) to 184,(1 to 199) to 184,(1 to 500) to 460))
        assertEquals(52,map.canonical(null,53))
        assertEquals(52,map.canonical(1,54))
        assertNull(map.uniqueCanonical(1,53))
        assertEquals(460,map.uniqueCanonical(1,500))
        assertEquals(setOf(1 to 198,1 to 199),map.fillerCoordinates(setOf(184,53,54)))
        assertFalse(map.filler(1,53,setOf(53,54)))
        assertNull(map.canonical(1,1134))
    }

    @Test fun unrelatedNumberAndGenericOrAmbiguousTitleNeverEstablishIdentity() {
        val map = AnimeEpisodeIdentity.matchTitles(mapOf(
            (1 to 53) to listOf("A unique case"),
            (1 to 54) to listOf("Episode 54"),
            (1 to 55) to listOf("Identical title"),
            (1 to 56) to listOf("A different case","A contradicting case"),
        ),mapOf(52 to "A unique case",54 to "Episode 54",55 to "Identical title",56 to "Identical title",57 to "A different case"))
        assertEquals(52,map.canonical(1,53))
        assertNull(map.canonical(1,54))
        assertNull(map.canonical(1,55))
        assertNull(map.canonical(1,56))
    }

    @Test fun providerLabelsAreDisplayedSeparatelyFromEpisodeTitle() {
        assertTrue(AnimeEpisodeIdentity.sourceFiller("[FILLER] Titolo italiano"))
        assertTrue(AnimeEpisodeIdentity.sourceFiller("[SUB] - [FILLER] Titolo italiano"))
        assertEquals("Titolo italiano",AnimeEpisodeIdentity.displayName("[FILLER] Titolo italiano"))
        assertEquals("[SUB] - Titolo italiano",AnimeEpisodeIdentity.displayName("[SUB] - [FILLER] Titolo italiano"))
        assertFalse(AnimeEpisodeIdentity.sourceFiller("Titolo italiano"))
    }
}
