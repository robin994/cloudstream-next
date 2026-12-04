package com.lagradost.cloudstream3.tracking

import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.lifecycleScope
import com.lagradost.cloudstream3.R
import com.lagradost.cloudstream3.utils.DataStoreHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Optional service UI. The host knows only the provider contract and local profile. */
class TrackingUi(private val activity: FragmentActivity, private val importExtension: () -> Unit, private val openTitle: (TrackingTitle) -> Unit) {
    private fun text(id: Int) = activity.getString(id)
    private fun message(title: String, message: String) {
        if (!activity.isFinishing && !activity.isDestroyed)
            AlertDialog.Builder(activity).setTitle(title).setMessage(message).setPositiveButton(android.R.string.ok, null).show()
    }
    fun manage() {
        BundledTracking.ensureLoaded(activity)
        val profile = DataStoreHelper.currentAccount
        val providers = TrackingRegistry.providers.list()
        val entries = listOf(text(R.string.next_tracking_disabled), text(R.string.next_tracking_import)) + providers.map { provider ->
            provider.name + if (TrackingRegistry.selection(profile) == provider.id) " ✓" else ""
        }
        AlertDialog.Builder(activity).setTitle(R.string.next_tracking_services).setItems(entries.toTypedArray()) { _, index ->
            if (DataStoreHelper.currentAccount != profile) return@setItems
            when (index) {
                0 -> TrackingRegistry.select(profile, null)
                1 -> AlertDialog.Builder(activity).setTitle(R.string.next_tracking_import).setMessage(R.string.next_tracking_import_warning)
                    .setPositiveButton(android.R.string.ok) { _, _ -> importExtension() }.setNegativeButton(android.R.string.cancel, null).show()
                else -> providerMenu(profile, providers[index - 2])
            }
        }.setNegativeButton(android.R.string.cancel, null).show()
    }
    private fun providerMenu(profile: String, provider: TrackingProvider) {
        if (TrackingRegistry.providers.get(provider.id) !== provider) return
        val identity = TrackingRegistry.identity(profile)
        val connected = runCatching { provider.isConnected(identity) }.getOrDefault(false)
        val entries = mutableListOf(text(R.string.next_tracking_configure))
        if (connected) entries.addAll(listOf(text(R.string.next_tracking_select), text(R.string.next_tracking_sync), text(R.string.next_tracking_history)))
        if (connected && provider is TrackingTasteProvider) entries.add(text(R.string.next_tracking_sync_taste))
        val playbackIndex = if (connected && provider is PlaybackSyncProvider) entries.size.also {
            entries.add(text(if (PlaybackSync.enabled(profile,provider)) R.string.next_cloud_disable else R.string.next_cloud_enable))
        } else -1
        AlertDialog.Builder(activity).setTitle(provider.name).setItems(entries.toTypedArray()) { _, index ->
            if (DataStoreHelper.currentAccount != profile || TrackingRegistry.providers.get(provider.id) !== provider) return@setItems
            if (index == playbackIndex && provider is PlaybackSyncProvider) {
                if (PlaybackSync.enabled(profile,provider)) PlaybackSync.enable(profile,provider,false)
                else AlertDialog.Builder(activity).setTitle(R.string.next_cloud_enable).setMessage(R.string.next_cloud_consent)
                    .setPositiveButton(android.R.string.ok) { _,_ ->
                        if (DataStoreHelper.currentAccount == profile && TrackingRegistry.providers.get(provider.id) === provider) {
                            TrackingRegistry.select(profile,provider.id)
                            PlaybackSync.enable(profile,provider,true)
                        }
                    }.setNegativeButton(android.R.string.cancel,null).show()
                return@setItems
            }
            when (index) {
                0 -> runCatching { provider.configure(activity, identity, Runnable { TrackingRegistry.providers.changed() }) }.onFailure { message(provider.name, text(R.string.next_tracking_error)) }
                1 -> TrackingRegistry.select(profile, provider.id)
                2 -> confirmSync(profile, provider)
                4 -> if (provider is TrackingTasteProvider && TrackingRegistry.active(profile) === provider) activity.lifecycleScope.launch {
                    val result = withContext(Dispatchers.IO) { TasteJournal.sync(profile, provider, identity) }
                    if (DataStoreHelper.currentAccount == profile) message(provider.name, activity.getString(R.string.next_tracking_sync_result, result.first, result.second))
                }
                3 -> runWithProvider(profile, provider, { provider.history(identity, 30) }) { history ->
                    message(provider.name, history.joinToString("\n") { it.media.title + (it.episode?.let { episode -> " · $episode" } ?: "") }.ifBlank { text(R.string.next_tracking_empty) })
                }
            }
        }.setNegativeButton(android.R.string.cancel, null).show()
    }
    private fun confirmSync(profile: String, provider: TrackingProvider) {
        // Explicit opt-in; a service switch never automatically sends data to another service.
        AlertDialog.Builder(activity).setTitle(R.string.next_tracking_sync).setMessage(activity.getString(R.string.next_tracking_sync_confirm, provider.name))
            .setNegativeButton(android.R.string.cancel, null).setPositiveButton(android.R.string.ok) { _, _ ->
                val identity = TrackingRegistry.identity(profile)
                runWithProvider(profile, provider, {
                    var synced = 0
                    var skipped = 0
                    for (event in TrackingJournal.pending(profile, provider).take(30)) {
                        if (TrackingRegistry.providers.get(provider.id) !== provider || DataStoreHelper.currentAccount != profile || !provider.isConnected(identity)) break
                        if (provider.record(identity, event)) { TrackingJournal.acknowledge(profile, provider, event); synced++ }
                        else skipped++
                    }
                    synced to skipped
                }) { (synced, skipped) -> message(provider.name, activity.getString(R.string.next_tracking_sync_result, synced, skipped)) }
            }.show()
    }
    fun recommendations() {
        val profile = DataStoreHelper.currentAccount
        val provider = TrackingRegistry.active(profile) ?: return
        val identity = TrackingRegistry.identity(profile)
        runWithProvider(profile, provider, { provider.recommendations(identity, 30) }) { titles ->
            if (TrackingRegistry.active(profile) !== provider) return@runWithProvider
            if (titles.isEmpty()) { message(provider.name, text(R.string.next_tracking_empty)); return@runWithProvider }
            AlertDialog.Builder(activity).setTitle(activity.getString(R.string.next_tracking_for_you) + " · " + provider.name)
                .setItems(titles.map { title -> title.title + (title.year?.let { " ($it)" } ?: "") }.toTypedArray()) { _, index ->
                    if (DataStoreHelper.currentAccount == profile && TrackingRegistry.active(profile) === provider) openTitle(titles[index])
                }.setNegativeButton(android.R.string.cancel, null).show()
        }
    }
    private fun <T> runWithProvider(profile: String, provider: TrackingProvider, work: () -> T, done: (T) -> Unit) {
        val progress = AlertDialog.Builder(activity).setTitle(provider.name).setMessage(R.string.next_tracking_loading).setCancelable(false).create()
        progress.show()
        activity.lifecycleScope.launch {
            try {
                val result = withContext(Dispatchers.IO) { runCatching(work) }
                if (!activity.isFinishing && !activity.isDestroyed && DataStoreHelper.currentAccount == profile && TrackingRegistry.providers.get(provider.id) === provider)
                    result.fold(done) { message(provider.name, text(R.string.next_tracking_error)) }
            } finally { progress.dismiss() }
        }
    }
}
