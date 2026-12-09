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
        (a.media.kind == TrackingKind.MOVIE || a.episode != null && a.episode == b.episode && a.season == b.season)
    fun newer(remote: PlaybackCheckpoint,local: PlaybackCheckpoint): Boolean = remote.updatedAtMs > local.updatedAtMs + 2_000L &&
        (!sameEpisode(remote,local) || abs(remote.percent-local.percent) >= .3)
    /** A history-derived next episode cannot overwrite an actual paused position for that episode. */
    fun mergeRemote(paused: List<PlaybackCheckpoint>, next: List<PlaybackCheckpoint>): List<PlaybackCheckpoint> {
        val result=paused.sortedByDescending { it.updatedAtMs }.toMutableList()
        for (point in next.sortedByDescending { it.updatedAtMs }) {
            if (point.media.kind == TrackingKind.MOVIE || point.season == null || point.episode == null || point.percent != 0.0 || point.remoteId != null) continue
            val matching=result.filter { sameMedia(it.media,point.media) }
            if (matching.any { sameEpisode(it,point) && (it.percent>0.0 || it.remoteId!=null) }) continue
            if (matching.any { it.updatedAtMs >= point.updatedAtMs }) continue
            result.removeAll { sameMedia(it.media,point.media) }
            result.add(point)
        }
        return result.sortedByDescending { it.updatedAtMs }
    }
    fun position(percent: Double,duration: Long): Long? = if (percent.isFinite() && percent in 0.0..<100.0 && duration >= 30_000L) (duration.toDouble()*percent/100).roundToLong().coerceIn(0,duration) else null
    fun checkpointPercent(position: Long,duration: Long): Double =
        (position.toDouble()/duration*100).coerceIn(0.0,100.0).let { if (it < 1.0) 0.0 else it }
}

/** A queue belongs to the exact local profile AND the current authorization session, not a provider name alone.
 * Nothing is uploaded until the user enables progress sync. Only playback after opt-in enters the queue. */
internal object PlaybackSync {
    data class Session(val profile: String,val identity: String,val provider: PlaybackSyncProvider,val binding: String) {
        val path get() = "$profile/next_playback/${provider.id}/$binding"
    }
    private data class Queued(val checkpoint: PlaybackCheckpoint,val dirty: Boolean = true,val remove: Boolean = false,val eventId: String? = null,val eventTime: Long? = null,
                              val episodeTitle: String? = null,val firstAiredMs: Long? = null,val afterEventId: String? = null,val afterEventTime: Long? = null)
    private data class Snapshot(val items: List<PlaybackCheckpoint>,val fetchedAt: Long)
    private val cache = java.util.concurrent.ConcurrentHashMap<String,Snapshot>()
    private val nextCache = java.util.concurrent.ConcurrentHashMap<String,List<PlaybackCheckpoint>>()
    private val nextDue = java.util.concurrent.ConcurrentHashMap<String,Long>()
    private val mutex = Mutex()
    private val scope = CoroutineScope(SupervisorJob()+Dispatchers.IO)
    private val scheduled = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private fun session(profile: String,provider: PlaybackSyncProvider): Session? {
        val identity=TrackingRegistry.identity(profile)
        val binding=runCatching { provider.playbackAccountKey(identity) }.getOrNull()?.takeIf { it.matches(Regex("[A-Za-z0-9._-]{1,128}")) } ?: return null
        return Session(profile,identity,provider,binding)
    }
    private fun enabled(session: Session): Boolean = getKey<Boolean>("${session.path}/enabled") != false
    fun enabled(profile: String,provider: PlaybackSyncProvider): Boolean = session(profile,provider)?.let(::enabled) == true
    fun enable(profile: String,provider: PlaybackSyncProvider,value: Boolean) {
        val session=session(profile,provider) ?: return
        setKey("${session.path}/enabled",value)
        if (!value) { setKey("${session.path}/queue",emptyArray<Queued>()); cache.remove(session.path); nextCache.remove(session.path); nextDue.remove(session.path) }
        PersonalLibraryChanges.notifyChanged()
        TrackingRegistry.providers.changed()
        if (value) request(session)
    }
    fun active(profile: String): Session? {
        val provider=TrackingRegistry.active(profile) as? PlaybackSyncProvider ?: return null
        return session(profile,provider)?.takeIf(::enabled)
    }
    private fun valid(s: Session) = DataStoreHelper.currentAccount == s.profile && TrackingRegistry.active(s.profile) === s.provider &&
        TrackingRegistry.identity(s.profile) == s.identity && runCatching { s.provider.playbackAccountKey(s.identity) }.getOrNull() == s.binding && enabled(s)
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
    fun capture(s: Session?,meta: ResultEpisode?,position: Long,duration: Long,force: Boolean,next: ResultEpisode? = null) {
        if (s == null || meta == null || !valid(s) || duration<30_000 || position<0) return
        val media=TrackingJournal.media(s.profile,meta.parentId) ?: return
        if (media.ids.keys.none { it in setOf("trakt","imdb","tmdb","tvdb") } && media.year == null) return
        val movie=media.kind==TrackingKind.MOVIE
        if (!movie && ((meta.season ?: 0) < 0 || meta.episode < 1)) return
        if (!movie && meta.season == null && s.provider !is PlaybackCoordinateProvider) return
        val percent=PlaybackMatch.checkpointPercent(position,duration)
        // A zero-position initialization callback is not evidence that the user started watching.
        if (position == 0L && !force) return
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
        put(s,Queued(checkpoint,eventId=event?.id,eventTime=event?.watchedAtMs,episodeTitle=meta.name,firstAiredMs=meta.airDate))
        // Completing a series episode advances the shared resume pointer, including across seasons.
        // The dependent checkpoint is not sent until the completed episode is acknowledged.
        if (complete && !movie && event != null && next != null && next.parentId == meta.parentId && next.id != meta.id &&
            next.episode > 0 && (next.season ?: 0) >= 0 && (next.season != null || s.provider is PlaybackCoordinateProvider)) {
            val nextPosition = DataStoreHelper.getViewPos(next.id)
            if (nextPosition == null || nextPosition.duration > 0 && PlaybackMatch.checkpointPercent(nextPosition.position,nextPosition.duration) == 0.0) {
                val upcoming = PlaybackCheckpoint(media,next.season,next.episode,0.0,now+1L,null)
                val alreadyStarted = queue(s).any { PlaybackMatch.sameEpisode(it.checkpoint,upcoming) && !it.remove && it.checkpoint.percent > 0.0 }
                if (!alreadyStarted) put(s,Queued(upcoming,episodeTitle=next.name,firstAiredMs=next.airDate,afterEventId=event.id,afterEventTime=event.watchedAtMs))
            }
        }
        request(s)
    }
    private fun hiddenNext(s: Session) = getKey<Array<PlaybackCheckpoint>>("${s.path}/hidden_next")?.toList().orEmpty()
    fun dismiss(profile: String,checkpoint: PlaybackCheckpoint) {
        val s=active(profile) ?: return
        if (checkpoint.remoteId == null && checkpoint.percent == 0.0) {
            // Up Next has no server-side playback record to delete. Hide this revision locally.
            synchronized(this) {
                val hidden=hiddenNext(s).filterNot { PlaybackMatch.sameEpisode(it,checkpoint) }
                setKey("${s.path}/hidden_next",(listOf(checkpoint.copy(updatedAtMs=System.currentTimeMillis()))+hidden).take(500).toTypedArray())
            }
            PersonalLibraryChanges.notifyChanged()
            return
        }
        put(s,Queued(checkpoint.copy(updatedAtMs=System.currentTimeMillis()),remove=true)); PersonalLibraryChanges.notifyChanged(); request(s)
    }
    fun snapshot(profile: String): List<PlaybackCheckpoint> {
        val s=active(profile) ?: return emptyList()
        val local=queue(s)
        val hidden=hiddenNext(s)
        val merged=PlaybackMatch.mergeRemote(cache[s.path]?.items.orEmpty(),nextCache[s.path].orEmpty())
        return merged.filter { remote ->
            hidden.none { remote.remoteId == null && PlaybackMatch.sameEpisode(it,remote) && it.updatedAtMs>=remote.updatedAtMs } &&
            local.none { it.remove && PlaybackMatch.sameEpisode(it.checkpoint,remote) && it.checkpoint.updatedAtMs>=remote.updatedAtMs ||
                it.checkpoint.percent>=NEXT_WATCH_EPISODE_PERCENTAGE && PlaybackMatch.sameEpisode(it.checkpoint,remote) && it.checkpoint.updatedAtMs>=remote.updatedAtMs }
        }
    }
    fun request(profile: String) { active(profile)?.let(::request) }
    private fun request(s: Session) {
        if (!scheduled.add(s.path)) return
        scope.launch {
            try { refresh(s); refreshNext(s) } finally { scheduled.remove(s.path) }
        }
    }
    private fun refreshNext(s: Session) {
        val provider=s.provider as? PlaybackNextEpisodeProvider ?: return
        if (!valid(s)) return
        val now=android.os.SystemClock.elapsedRealtime()
        if ((nextDue[s.path] ?: 0L)>now) return
        // Read independently of checkpoint writes. Retain the last valid list on API failure.
        nextDue[s.path]=now+60_000L
        try {
            val items=provider.nextEpisodes(s.identity,s.binding,250)
            if (!valid(s)) return
            val previous=nextCache.put(s.path,items)
            nextDue[s.path]=android.os.SystemClock.elapsedRealtime()+5*60_000L
            if (previous!=items) PersonalLibraryChanges.notifyChanged()
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { android.util.Log.w("NextPlaybackSync","Up Next refresh failed: ${e.javaClass.simpleName}") }
    }
    /** Pull before push so a stale offline checkpoint cannot overwrite a newer paused position. */
    private suspend fun refresh(s: Session) = mutex.withLock {
        if (!valid(s)) return@withLock
        try {
            var remote=s.provider.playback(s.identity,s.binding,250)
            if (!valid(s)) return@withLock
            val pulled = cache.put(s.path, Snapshot(remote, System.currentTimeMillis()))
            if (pulled?.items != remote) PersonalLibraryChanges.notifyChanged()
            var wrote=false
            for (record in queue(s).filter { it.dirty }.sortedBy { it.checkpoint.updatedAtMs }.take(30)) {
                if (!valid(s)) return@withLock
                if (record.afterEventId != null) {
                    val preceding = TrackingJournal.event(s.profile,record.afterEventId)
                    if (preceding == null || preceding.watchedAtMs != record.afterEventTime) { acknowledge(s,record); continue }
                    if (!TrackingJournal.isAcknowledged(s.profile,s.provider,preceding)) continue
                }
                val source = record.checkpoint
                val checkpoint = if (source.media.kind != TrackingKind.MOVIE && source.season == null) {
                    val resolver = s.provider as? PlaybackCoordinateProvider ?: continue
                    try { resolver.resolvePlayback(s.identity,s.binding,source,record.episodeTitle,record.firstAiredMs) }
                    catch (e: CancellationException) { throw e }
                    catch (e: Exception) { android.util.Log.w("NextPlaybackSync","Episode resolution failed: ${e.javaClass.simpleName}"); continue }
                    ?: continue
                } else source
                if (!valid(s)) return@withLock
                val matches=remote.filter { PlaybackMatch.sameEpisode(it,checkpoint) }
                val newest=matches.maxByOrNull { it.updatedAtMs }
                if (!record.remove && checkpoint.percent == 0.0 && matches.any { it.percent > 0.0 }) { acknowledge(s,record); continue }
                val newer = if (record.remove || checkpoint.percent >= NEXT_WATCH_EPISODE_PERCENTAGE) newest else remote.filter { PlaybackMatch.sameMedia(it.media,checkpoint.media) }.maxByOrNull { it.updatedAtMs }
                if (newer != null && newer.updatedAtMs > checkpoint.updatedAtMs + 2_000L) { acknowledge(s,record); continue }
                val completed=checkpoint.percent>=NEXT_WATCH_EPISODE_PERCENTAGE
                // A manual history sync may have already acknowledged the exact completion.
                val event=record.eventId?.let { TrackingJournal.event(s.profile,it) }?.takeIf { it.watchedAtMs==record.eventTime }
                val alreadyRecorded=completed && event!=null && TrackingJournal.isAcknowledged(s.profile,s.provider,event)
                val accepted=try { if(record.remove || alreadyRecorded) {
                    matches.all { it.remoteId?.let { id -> valid(s) && s.provider.removePlayback(s.identity,s.binding,id) } == true }
                } else s.provider.savePlayback(s.identity,s.binding,checkpoint) }
                catch (e: CancellationException) { throw e }
                catch (e: Exception) { android.util.Log.w("NextPlaybackSync","Checkpoint upload failed: ${e.javaClass.simpleName}"); false }
                if (!valid(s)) return@withLock
                if (accepted) {
                    if (completed && !record.remove) {
                        nextDue.remove(s.path)
                        if (event!=null) TrackingJournal.acknowledge(s.profile,s.provider,event)
                    }
                    acknowledge(s,record); wrote=true
                    if (record.remove || completed) remote=remote.filterNot { PlaybackMatch.sameEpisode(it,checkpoint) }
                } else android.util.Log.w("NextPlaybackSync","Checkpoint not accepted; kept for retry")
            }
            if (wrote && valid(s)) remote=s.provider.playback(s.identity,s.binding,250)
            if (valid(s)) {
                val previous = cache.put(s.path, Snapshot(remote, System.currentTimeMillis()))
                if (wrote || previous?.items != remote) PersonalLibraryChanges.notifyChanged()
            }
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { android.util.Log.w("NextPlaybackSync","Playback refresh failed: ${e.javaClass.simpleName}") }
    }
}
