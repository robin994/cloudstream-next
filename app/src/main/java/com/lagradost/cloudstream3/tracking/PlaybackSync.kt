package com.lagradost.cloudstream3.tracking

import com.lagradost.cloudstream3.CloudStreamApp.Companion.getKey
import com.lagradost.cloudstream3.CloudStreamApp.Companion.setKey
import com.lagradost.cloudstream3.ui.catalog.CatalogIdentity
import com.lagradost.cloudstream3.ui.catalog.PersonalLibraryChanges
import com.lagradost.cloudstream3.ui.player.NEXT_WATCH_EPISODE_PERCENTAGE
import com.lagradost.cloudstream3.ui.result.ResultEpisode
import com.lagradost.cloudstream3.utils.DataStoreHelper
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.math.abs
import kotlin.math.roundToLong

/** Do not match two unknown-year titles or conflicting external IDs. */
internal object PlaybackMatch {
    fun sameMedia(a: TrackingTitle,b: TrackingTitle): Boolean =
        CatalogIdentity.compatible(a.kind,b.kind) &&
            (a.ids.keys.intersect(b.ids.keys).any { it in setOf("trakt","imdb","tmdb","tvdb") && !a.ids[it].isNullOrBlank() && !b.ids[it].isNullOrBlank() } || (a.year != null && a.year == b.year)) && CatalogIdentity.same(a,b)
    fun sameEpisode(a: PlaybackCheckpoint,b: PlaybackCheckpoint): Boolean = sameMedia(a.media,b.media) &&
        (a.media.kind == TrackingKind.MOVIE || a.season != null && a.episode != null && a.season == b.season && a.episode == b.episode)
    fun newer(remote: PlaybackCheckpoint,local: PlaybackCheckpoint): Boolean = remote.updatedAtMs > local.updatedAtMs + 2_000L &&
        (!sameEpisode(remote,local) || abs(remote.percent-local.percent) >= .3)
    fun position(percent: Double,duration: Long): Long? = if (percent.isFinite() && percent in 1.0..<100.0 && duration >= 30_000L) (duration.toDouble()*percent/100).roundToLong().coerceIn(0,duration) else null
}

/** A queue belongs to the exact local profile AND the current authorization session, not a provider name alone.
 * Nothing is uploaded until the user enables progress sync. Only playback after opt-in enters the queue. */
internal object PlaybackSync {
    data class Session(val profile: String,val identity: String,val provider: PlaybackSyncProvider,val binding: String) {
        val path get() = "$profile/next_playback/${provider.id}/$binding"
    }
    private data class Queued(val checkpoint: PlaybackCheckpoint,val dirty: Boolean = true,val remove: Boolean = false,val eventId: String? = null,val eventTime: Long? = null)
    private data class Snapshot(val items: List<PlaybackCheckpoint>,val fetchedAt: Long)
    private val cache = java.util.concurrent.ConcurrentHashMap<String,Snapshot>()
    private val mutex = Mutex()
    private val scope = CoroutineScope(SupervisorJob()+Dispatchers.IO)
    private val scheduled = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private fun session(profile: String,provider: PlaybackSyncProvider): Session? {
        val identity=TrackingRegistry.identity(profile)
        val binding=runCatching { provider.playbackAccountKey(identity) }.getOrNull()?.takeIf { it.matches(Regex("[A-Za-z0-9._-]{1,128}")) } ?: return null
        return Session(profile,identity,provider,binding)
    }
    fun enabled(profile: String,provider: PlaybackSyncProvider): Boolean = session(profile,provider)?.let { getKey<Boolean>("${it.path}/enabled") == true } == true
    fun enable(profile: String,provider: PlaybackSyncProvider,value: Boolean) {
        val session=session(profile,provider) ?: return
        setKey("${session.path}/enabled",value)
        if (!value) { setKey("${session.path}/queue",emptyArray<Queued>()); cache.remove(session.path) }
        PersonalLibraryChanges.notifyChanged()
        if (value) request(session)
    }
    fun active(profile: String): Session? {
        val provider=TrackingRegistry.active(profile) as? PlaybackSyncProvider ?: return null
        return session(profile,provider)?.takeIf { getKey<Boolean>("${it.path}/enabled") == true }
    }
    private fun valid(s: Session) = DataStoreHelper.currentAccount == s.profile && TrackingRegistry.active(s.profile) === s.provider &&
        TrackingRegistry.identity(s.profile) == s.identity && runCatching { s.provider.playbackAccountKey(s.identity) }.getOrNull() == s.binding && getKey<Boolean>("${s.path}/enabled") == true
    private fun queue(s: Session) = getKey<Array<Queued>>("${s.path}/queue")?.toList().orEmpty()
    @Synchronized private fun put(s: Session,value: Queued) {
        if (!valid(s)) return
        val old=queue(s)
        val prior=old.firstOrNull { PlaybackMatch.sameEpisode(it.checkpoint,value.checkpoint) }
        if (prior != null && prior.checkpoint.updatedAtMs > value.checkpoint.updatedAtMs) return
        setKey("${s.path}/queue",(listOf(value)+old.filterNot { PlaybackMatch.sameEpisode(it.checkpoint,value.checkpoint) }).sortedByDescending { it.checkpoint.updatedAtMs }.take(100).toTypedArray())
    }
    @Synchronized private fun acknowledge(s: Session,value: Queued) {
        if (!valid(s)) return
        setKey("${s.path}/queue",queue(s).map { if (it == value) it.copy(dirty=false) else it }.toTypedArray())
    }
    /** Current playback only: no old history is exported as part of enabling the feature. */
    fun capture(s: Session?,meta: ResultEpisode?,position: Long,duration: Long,force: Boolean) {
        if (s == null || meta == null || !valid(s) || duration<30_000 || position<0) return
        val media=TrackingJournal.media(s.profile,meta.parentId) ?: return
        if (media.ids.keys.none { it in setOf("trakt","imdb","tmdb","tvdb") } && media.year == null) return
        val movie=media.kind==TrackingKind.MOVIE
        if (!movie && (meta.season == null || meta.season < 0 || meta.episode < 1)) return
        val percent=(position.toDouble()/duration*100).coerceIn(0.0,100.0)
        if (percent<1) return
        val now=System.currentTimeMillis()
        val checkpoint=PlaybackCheckpoint(media,if(movie)null else meta.season,if(movie)null else meta.episode,percent,now,duration)
        val old=queue(s).firstOrNull { PlaybackMatch.sameEpisode(it.checkpoint,checkpoint) }
        val complete=percent>=NEXT_WATCH_EPISODE_PERCENTAGE
        // The user may rewind, so choose the last revision, not the greatest percentage.
        if (old!=null && !old.remove) {
            if (complete && old.checkpoint.percent>=NEXT_WATCH_EPISODE_PERCENTAGE) return
            if (!complete && !force && now-old.checkpoint.updatedAtMs<60_000L) return
            if (!complete && force && abs(old.checkpoint.percent-percent)<.05 && now-old.checkpoint.updatedAtMs<10_000L) return
        }
        val event=if(complete) TrackingJournal.event(s.profile,meta.id.toString()) else null
        if (complete && event == null) return // wait for the real local completion event, never duplicate history on a status callback
        put(s,Queued(checkpoint,eventId=event?.id,eventTime=event?.watchedAtMs))
        request(s)
    }
    fun dismiss(profile: String,checkpoint: PlaybackCheckpoint) {
        val s=active(profile) ?: return
        put(s,Queued(checkpoint.copy(updatedAtMs=System.currentTimeMillis()),remove=true)); PersonalLibraryChanges.notifyChanged(); request(s)
    }
    fun snapshot(profile: String): List<PlaybackCheckpoint> {
        val s=active(profile) ?: return emptyList()
        val local=queue(s)
        return cache[s.path]?.items.orEmpty().filter { remote ->
            local.none { it.remove && PlaybackMatch.sameEpisode(it.checkpoint,remote) && it.checkpoint.updatedAtMs>=remote.updatedAtMs ||
                it.checkpoint.percent>=NEXT_WATCH_EPISODE_PERCENTAGE && PlaybackMatch.sameEpisode(it.checkpoint,remote) && it.checkpoint.updatedAtMs>=remote.updatedAtMs }
        }
    }
    fun request(profile: String) { active(profile)?.let(::request) }
    private fun request(s: Session) {
        if (!scheduled.add(s.path)) return
        scope.launch {
            try { refresh(s) } finally { scheduled.remove(s.path) }
        }
    }
    /** Pull before push so a stale offline checkpoint cannot overwrite a newer paused position. */
    private suspend fun refresh(s: Session) = mutex.withLock {
        if (!valid(s)) return@withLock
        try {
            var remote=s.provider.playback(s.identity,s.binding,250)
            if (!valid(s)) return@withLock
            var wrote=false
            for (record in queue(s).filter { it.dirty }.sortedBy { it.checkpoint.updatedAtMs }.take(30)) {
                if (!valid(s)) return@withLock
                val checkpoint=record.checkpoint
                val matches=remote.filter { PlaybackMatch.sameEpisode(it,checkpoint) }
                val newest=matches.maxByOrNull { it.updatedAtMs }
                val newer = if (record.remove || checkpoint.percent >= NEXT_WATCH_EPISODE_PERCENTAGE) newest else remote.filter { PlaybackMatch.sameMedia(it.media,checkpoint.media) }.maxByOrNull { it.updatedAtMs }
                if (newer != null && newer.updatedAtMs > checkpoint.updatedAtMs + 2_000L) { acknowledge(s,record); continue }
                val completed=checkpoint.percent>=NEXT_WATCH_EPISODE_PERCENTAGE
                // A manual history sync may have already acknowledged the exact completion.
                val event=record.eventId?.let { TrackingJournal.event(s.profile,it) }?.takeIf { it.watchedAtMs==record.eventTime }
                val alreadyRecorded=completed && event!=null && TrackingJournal.isAcknowledged(s.profile,s.provider,event)
                val accepted=if(record.remove || alreadyRecorded) {
                    matches.all { it.remoteId?.let { id -> valid(s) && s.provider.removePlayback(s.identity,s.binding,id) } == true }
                } else s.provider.savePlayback(s.identity,s.binding,checkpoint)
                if (!valid(s)) return@withLock
                if (accepted) {
                    if (completed && !record.remove && event!=null) TrackingJournal.acknowledge(s.profile,s.provider,event)
                    acknowledge(s,record); wrote=true
                    if (record.remove || completed) remote=remote.filterNot { PlaybackMatch.sameEpisode(it,checkpoint) }
                }
            }
            if (wrote && valid(s)) remote=s.provider.playback(s.identity,s.binding,250)
            if (valid(s)) {
                val previous = cache.put(s.path, Snapshot(remote, System.currentTimeMillis()))
                if (wrote || previous?.items != remote) PersonalLibraryChanges.notifyChanged()
            }
        } catch (_: Exception) { /* Network errors retain local data and queue; retry on foreground refresh. */ }
    }
}
