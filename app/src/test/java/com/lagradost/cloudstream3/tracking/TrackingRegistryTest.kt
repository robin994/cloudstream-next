package com.lagradost.cloudstream3.tracking

import android.content.Context
import org.junit.Assert.*
import org.junit.Test

class TrackingRegistryTest {
    private class Fake(override val id: String, override val apiVersion: Int = 1) : TrackingProvider {
        override val name = id
        override fun isConnected(profileId: String) = false
        override fun configure(context: Context, profileId: String, onChanged: Runnable) = Unit
        override fun recommendations(profileId: String, limit: Int) = emptyList<TrackingTitle>()
        override fun history(profileId: String, limit: Int) = emptyList<TrackingEvent>()
        override fun record(profileId: String, event: TrackingEvent) = false
    }
    @Test fun independentlyLoadedProvidersCanBeReplaced() {
        val registry = TrackingProviderRegistry()
        val first = Fake("trakt")
        val other = Fake("alternative")
        registry.register("plugin-a.cs3", first)
        registry.register("plugin-b.cs3", other)
        assertSame(first, registry.get("trakt"))
        registry.unregister("plugin-a.cs3")
        assertNull(registry.get("trakt"))
        assertSame(other, registry.get("alternative"))
        val replacement = Fake("trakt")
        registry.register("plugin-c.cs3", replacement)
        assertSame(replacement, registry.get("trakt"))
        assertEquals(2, registry.list().size)
    }
    @Test fun bundledTraktWinsOverPreviouslyImportedVersion() {
        val registry = TrackingProviderRegistry()
        val imported = Fake("trakt")
        val bundled = Fake("trakt")
        val other = Fake("alternative")
        registry.register("legacy.cs3", imported)
        registry.register(TrackingProviderRegistry.BUNDLED_TRAKT_OWNER, bundled)
        registry.register("alternative.cs3", other)
        assertSame(bundled, registry.get("trakt"))
        assertEquals(setOf(bundled, other), registry.list().toSet())
        registry.unregister("legacy.cs3")
        assertSame(bundled, registry.get("trakt"))
    }
    @Test fun rejectsDuplicateIdentityAndUnknownApiVersion() {
        val registry = TrackingProviderRegistry()
        val first = Fake("trakt")
        registry.register("plugin-a", first)
        assertTrue(runCatching { registry.register("plugin-b", Fake("trakt")) }.isFailure)
        assertTrue(runCatching { registry.register("plugin-b", Fake("new", 2)) }.isFailure)
        assertSame(first, registry.get("trakt"))
        assertEquals(1, registry.list().size)
    }
}
