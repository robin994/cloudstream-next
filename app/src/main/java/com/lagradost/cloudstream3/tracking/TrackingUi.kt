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
    fun importProvider() {
        AlertDialog.Builder(activity).setTitle(R.string.next_tracking_import).setMessage(R.string.next_tracking_import_warning)
            .setPositiveButton(android.R.string.ok) { _, _ -> importExtension() }.setNegativeButton(android.R.string.cancel, null).show()
    }
    fun manageProvider(provider: TrackingProvider) {
        val profile = DataStoreHelper.currentAccount
        if (TrackingRegistry.providers.get(provider.id) !== provider) return
        val identity = TrackingRegistry.identity(profile)
        val connected = runCatching { provider.isConnected(identity) }.getOrDefault(false)
        val entries = mutableListOf(text(R.string.next_tracking_configure))
        if (connected) entries.addAll(listOf(text(R.string.next_tracking_sync), text(R.string.next_tracking_history)))
        if (connected && provider is TrackingTasteProvider && TrackingRegistry.active(profile) === provider) entries.add(text(R.string.next_tracking_sync_taste))
        AlertDialog.Builder(activity).setTitle(provider.name).setItems(entries.toTypedArray()) { _, index ->
            if (DataStoreHelper.currentAccount != profile || TrackingRegistry.providers.get(provider.id) !== provider) return@setItems
            when (index) {
                0 -> {
                    val configure: () -> Unit = {
                        if (DataStoreHelper.currentAccount == profile && TrackingRegistry.providers.get(provider.id) === provider) {
                            runCatching {
                                provider.configure(activity, identity, Runnable {
                                    if (!connected && DataStoreHelper.currentAccount == profile &&
                                        TrackingRegistry.providers.get(provider.id) === provider &&
                                        TrackingRegistry.selection(profile) == null &&
                                        runCatching { provider.isConnected(identity) }.getOrDefault(false)) {
                                        TrackingRegistry.select(profile, provider.id)
                                    } else TrackingRegistry.providers.changed()
                                })
                            }.onFailure { message(provider.name, text(R.string.next_tracking_error)) }
                        }
                    }
                    if (!connected && provider is PlaybackSyncProvider) AlertDialog.Builder(activity)
                        .setTitle(R.string.next_tracking_configure).setMessage(R.string.next_tracking_default_sync_notice)
                        .setPositiveButton(android.R.string.ok) { _, _ -> configure() }
                        .setNegativeButton(android.R.string.cancel, null).show()
                    else configure()
                }
                1 -> confirmSync(profile, provider)
                3 -> if (provider is TrackingTasteProvider && TrackingRegistry.active(profile) === provider) activity.lifecycleScope.launch {
                    val result = withContext(Dispatchers.IO) { TasteJournal.sync(profile, provider, identity) }
                    if (DataStoreHelper.currentAccount == profile) message(provider.name, activity.getString(R.string.next_tracking_sync_result, result.first, result.second))
                }
                2 -> runWithProvider(profile, provider, { provider.history(identity, 30) }) { history ->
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
