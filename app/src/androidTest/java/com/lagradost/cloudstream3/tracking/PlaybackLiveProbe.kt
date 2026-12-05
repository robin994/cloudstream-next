package com.lagradost.cloudstream3.tracking

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.lagradost.cloudstream3.utils.DataStoreHelper
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Opt-in read-only diagnostic; never uploads, logs tokens or changes tracking preferences. */
@RunWith(AndroidJUnit4::class)
class PlaybackLiveProbe {
    @Test fun readConnectedPlayback() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("livePlaybackProbe") == "true")
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        BundledTracking.ensureLoaded(context)
        val profile = DataStoreHelper.currentAccount
        val session = checkNotNull(PlaybackSync.active(profile)) { "Playback sync is not active" }
        val remote = session.provider.playback(session.identity, session.binding, 250)
        println("NEXT_PLAYBACK_PROBE remoteCount=${remote.size}")
        // Inspect only aggregate counts at the transport boundary; never print payloads or credentials.
        val provider = session.provider
        val type = provider.javaClass
        val api = type.getDeclaredField("api").apply { isAccessible = true }.get(provider)!!
        val credentials = type.getDeclaredField("session").apply { isAccessible = true }.get(provider)!!
        val client = credentials.javaClass.getDeclaredMethod("client", String::class.java)
            .apply { isAccessible = true }.invoke(credentials, session.identity) as String
        val token = type.getDeclaredMethod("boundAccess", String::class.java, String::class.java)
            .apply { isAccessible = true }.invoke(provider, session.identity, session.binding) as String
        val request = api.javaClass.getDeclaredMethod("api", String::class.java, String::class.java,
            String::class.java, JSONObject::class.java).apply { isAccessible = true }
        for (path in listOf("/sync/playback", "/sync/playback/movies", "/sync/playback/episodes")) {
            val reply = request.invoke(api, "$path?extended=full&limit=50&page=1", client, token, null)!!
            val rows = reply.javaClass.getDeclaredMethod("array").apply { isAccessible = true }.invoke(reply) as JSONArray
            println("NEXT_PLAYBACK_PROBE endpoint=$path rawCount=${rows.length()}")
        }
        val resolver = session.provider as? PlaybackCoordinateProvider ?: return
        for (parent in DataStoreHelper.getAllResumeStateIds().orEmpty()) {
            val saved = DataStoreHelper.getLastWatched(parent) ?: continue
            val media = TrackingJournal.media(profile,parent) ?: continue
            val episode = saved.episode ?: continue
            if (media.kind == TrackingKind.MOVIE || saved.season != null) continue
            val point = PlaybackCheckpoint(media,null,episode,0.0,saved.updateTime)
            val resolved = resolver.resolvePlayback(session.identity,session.binding,point,null,null)
            println("NEXT_PLAYBACK_PROBE sourceEpisode=$episode resolvedSeason=${resolved?.season} resolvedEpisode=${resolved?.episode}")
        }
    }
}
