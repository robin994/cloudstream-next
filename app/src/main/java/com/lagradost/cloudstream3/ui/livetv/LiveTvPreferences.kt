package com.lagradost.cloudstream3.ui.livetv

import android.content.Context
import com.lagradost.cloudstream3.APIHolder
import com.lagradost.cloudstream3.CloudStreamApp.Companion.getKey
import com.lagradost.cloudstream3.CloudStreamApp.Companion.setKey
import com.lagradost.cloudstream3.MainAPI
import com.lagradost.cloudstream3.TvType
import com.lagradost.cloudstream3.plugins.PluginManager
import com.lagradost.cloudstream3.utils.AppContextUtils.getApiSettings
import java.util.Locale

internal data class LiveTvPreferences(val source: String?, val country: String, val guideUrl: String) {
    fun save(profile: String) {
        setKey("$profile/next_tv/source", source.orEmpty())
        setKey("$profile/next_tv/guide_country", country)
        setKey("$profile/next_tv/guide_url", guideUrl)
    }

    // No implicit selection or fallback to another extension when the chosen one disappears.
    fun selected(names: List<String>): String? = source?.takeIf { it in names }

    companion object {
        fun load(profile: String) = LiveTvPreferences(
            getKey<String>("$profile/next_tv/source")?.takeIf(String::isNotBlank),
            getKey<String>("$profile/next_tv/guide_country") ?: CountryGuides.country(Locale.getDefault().country).orEmpty(),
            getKey<String>("$profile/next_tv/guide_url").orEmpty(),
        )

        fun providers(context: Context): List<MainAPI> {
            if (PluginManager.isSafeMode()) return emptyList()
            val enabled = context.getApiSettings()
            return APIHolder.apis.withLock {
                APIHolder.apis.filter { TvType.Live in it.supportedTypes && it.name in enabled }
                    .distinctBy { it.name }.sortedBy { it.name.lowercase(Locale.ROOT) }
            }
        }
    }
}
