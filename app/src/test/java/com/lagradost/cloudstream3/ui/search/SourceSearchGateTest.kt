package com.lagradost.cloudstream3.ui.search

import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test

class SourceSearchGateTest {
    @Test fun twentySourcesUseAtMostFourConcurrentRequests() = runBlocking {
        val gate = SourceSearchGate()
        val active = AtomicInteger()
        val peak = AtomicInteger()
        val results = (0 until 20).map { source -> async(Dispatchers.Default) {
            gate.run {
                val count = active.incrementAndGet()
                peak.updateAndGet { maxOf(it, count) }
                try { delay(25); source } finally { active.decrementAndGet() }
            }
        } }.awaitAll()
        assertEquals((0 until 20).toList(), results)
        assertTrue(peak.get() in 2..4)
        assertEquals(0, active.get())
    }

    @Test fun cancellationReleasesPermitAndWaitingRequestDoesNotStart() = runBlocking {
        val gate = SourceSearchGate(1)
        val entered = CompletableDeferred<Unit>()
        val hold = CompletableDeferred<Unit>()
        val active = launch { gate.run { entered.complete(Unit); hold.await() } }
        entered.await()
        var ran = false
        val queued = launch { gate.run { ran = true } }
        delay(10)
        queued.cancelAndJoin()
        assertFalse(ran)
        active.cancelAndJoin()
        assertEquals("next query", withTimeout(1000) { gate.run { "next query" } })
    }
}
