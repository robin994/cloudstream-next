package com.lagradost.cloudstream3.ui.settings

import androidx.appcompat.app.AlertDialog
import androidx.compose.material3.Switch
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import com.lagradost.cloudstream3.CommonActivity.activity
import com.lagradost.cloudstream3.MainActivity
import com.lagradost.cloudstream3.R
import com.lagradost.cloudstream3.tracking.PlaybackSync
import com.lagradost.cloudstream3.tracking.PlaybackSyncProvider
import com.lagradost.cloudstream3.tracking.TrackingRegistry
import com.lagradost.cloudstream3.utils.BaseComposeFragment
import com.lagradost.cloudstream3.utils.DataStoreHelper
import com.mihon.presentation.settings.Preference
import com.mihon.presentation.settings.SearchableSettings
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toPersistentList

class SettingsTracking : BaseComposeFragment(), SearchableSettings by SettingsTrackingScreen

/** All tracker configuration is profile-specific. Only connected providers may become the default. */
object SettingsTrackingScreen : SearchableSettings {
    @Composable
    override fun getTitleRes(): String = stringResource(R.string.next_tracking_services)

    @Composable
    override fun getPreferences(): List<Preference> {
        val revision by TrackingRegistry.providers.revision.collectAsState()
        val profileRevision by DataStoreHelper.selectedAccountNumberFlow.collectAsState()
        val profile = remember(profileRevision) { DataStoreHelper.currentAccount }
        val providers = remember(profile, revision) { TrackingRegistry.providers.list() }
        val connected = remember(profile, revision) { TrackingRegistry.connected(profile) }
        val active = remember(profile, revision) { TrackingRegistry.active(profile) }
        val sync = active as? PlaybackSyncProvider
        val syncEnabled = remember(profile, revision, sync) { sync?.let { PlaybackSync.enabled(profile, it) } ?: false }
        val defaultLabel = active?.name ?: stringResource(R.string.next_tracking_disabled)
        val syncDescription = if (sync != null) stringResource(R.string.next_tracking_playback_sync_description)
            else stringResource(R.string.next_tracking_sync_unavailable)
        val connectedLabel = stringResource(R.string.next_tracking_connected)
        val disconnectedLabel = stringResource(R.string.next_tracking_not_connected)
        val defaultTag = stringResource(R.string.next_tracking_default_badge)
        return persistentListOf(
            Preference.PreferenceGroup(
                title = stringResource(R.string.next_tracking_preferences),
                preferenceItems = persistentListOf(
                    Preference.PreferenceItem.TextPreference(
                        title = stringResource(R.string.next_tracking_default),
                        subtitle = "$defaultLabel\n${stringResource(R.string.next_tracking_default_description)}",
                        icon = painterResource(R.drawable.ic_baseline_people_24),
                        onClick = { chooseDefault(profile) },
                    ),
                    Preference.PreferenceItem.TextPreference(
                        title = stringResource(R.string.next_tracking_playback_sync),
                        subtitle = syncDescription,
                        widget = if (sync != null) { { Switch(checked = syncEnabled, onCheckedChange = null) } } else null,
                        onClick = if (sync != null) { {
                            if (DataStoreHelper.currentAccount == profile && TrackingRegistry.active(profile) === sync) {
                                PlaybackSync.enable(profile, sync, !PlaybackSync.enabled(profile, sync))
                            }
                        } } else null,
                    ),
                ),
            ),
            Preference.PreferenceGroup(
                title = stringResource(R.string.next_tracking_services),
                preferenceItems = (providers.map { provider ->
                    Preference.PreferenceItem.TextPreference(
                        title = provider.name,
                        subtitle = when {
                            active === provider -> "$connectedLabel · $defaultTag"
                            provider in connected -> connectedLabel
                            else -> disconnectedLabel
                        },
                        onClick = { if (DataStoreHelper.currentAccount == profile) (activity as? MainActivity)?.manageTrackingProvider(provider) },
                    )
                } + Preference.PreferenceItem.TextPreference(
                    title = stringResource(R.string.next_tracking_import),
                    icon = painterResource(R.drawable.extension_24px),
                    onClick = { (activity as? MainActivity)?.importTrackingProvider() },
                )).toPersistentList(),
            ),
        )
    }

    private fun chooseDefault(profile: String) {
        val host = activity as? MainActivity ?: return
        if (DataStoreHelper.currentAccount != profile) return
        val connected = TrackingRegistry.connected(profile)
        val choices = listOf(null) + connected
        val labels = choices.map { it?.name ?: host.getString(R.string.next_tracking_disabled) }
        val selected = TrackingRegistry.active(profile)
        AlertDialog.Builder(host).setTitle(R.string.next_tracking_default)
            .setSingleChoiceItems(labels.toTypedArray(), choices.indexOf(selected)) { dialog, index ->
                val choice = choices[index]
                if (DataStoreHelper.currentAccount == profile && (choice == null || choice in TrackingRegistry.connected(profile))) {
                    TrackingRegistry.select(profile, choice?.id)
                    PlaybackSync.request(profile)
                }
                dialog.dismiss()
            }.setNegativeButton(android.R.string.cancel, null).show()
    }
}
