package com.lagradost.cloudstream3.tracking

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import com.lagradost.cloudstream3.CloudStreamApp.Companion.getKey
import com.lagradost.cloudstream3.CloudStreamApp.Companion.setKey

/** Keeps provider instances owned by the extension loader, never by the frontend. */
class TrackingProviderRegistry {
    private data class Entry(val owner: String, val provider: TrackingProvider)
    private val entries = linkedMapOf<String, Entry>()
    private val bundledEntries = linkedMapOf<String, Entry>()
    private val _revision = MutableStateFlow(0L)
    val revision: StateFlow<Long> = _revision.asStateFlow()
    private var version = 0L

    @Synchronized fun register(owner: String, provider: TrackingProvider) {
        require(owner.isNotBlank())
        require(provider.apiVersion == 1) { "Unsupported tracking API version" }
        require(provider.id.matches(Regex("[a-z][a-z0-9._-]{1,63}"))) { "Invalid tracking provider ID" }
        val target = if (owner == BUNDLED_TRAKT_OWNER) bundledEntries else entries
        require(target[provider.id]?.owner.let { it == null || it == owner }) { "Tracking provider ID is already registered" }
        target[provider.id] = Entry(owner, provider)
        changed()
    }
    @Synchronized fun unregister(owner: String) {
        val removed = entries.entries.removeAll { it.value.owner == owner }
        val removedBundled = bundledEntries.entries.removeAll { it.value.owner == owner }
        if (removed || removedBundled) changed()
    }
    // The APK's tested provider wins over an older imported copy of the same extension.
    @Synchronized fun list(): List<TrackingProvider> = (entries + bundledEntries).values.map { it.provider }
    @Synchronized fun get(id: String?): TrackingProvider? = bundledEntries[id]?.provider ?: entries[id]?.provider
    @Synchronized fun changed() { _revision.value = ++version }

    internal companion object {
        const val BUNDLED_TRAKT_OWNER = "builtin:trakt"
    }
}

object TrackingRegistry {
    val providers = TrackingProviderRegistry()
    private const val KEY = "next_tracking_provider"
    // Use a UUID rather than the numeric profile index, which may be reused after deletion.
    @Synchronized fun identity(profile: String): String {
        val key = "$profile/next_tracking_identity"
        return getKey<String>(key) ?: java.util.UUID.randomUUID().toString().also { setKey(key, it) }
    }
    fun selection(profile: String): String? = getKey<String>("$profile/$KEY")?.takeIf { it.isNotBlank() }
    fun connected(profile: String): List<TrackingProvider> {
        val identity = identity(profile)
        return providers.list().filter { runCatching { it.isConnected(identity) }.getOrDefault(false) }
    }
    /** Choose the first connected service only when the user has not configured a default. */
    fun selectInitial(profile: String) {
        if (getKey<String>("$profile/$KEY") == null) connected(profile).firstOrNull()?.let { select(profile, it.id) }
    }
    fun select(profile: String, id: String?) {
        require(id == null || providers.get(id) != null)
        setKey("$profile/$KEY", id.orEmpty())
        providers.changed()
    }
    fun active(profile: String): TrackingProvider? = providers.get(selection(profile))?.takeIf {
        runCatching { it.isConnected(identity(profile)) }.getOrDefault(false)
    }
}
