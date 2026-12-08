package com.lagradost.cloudstream3.ui.home

import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test

class ProgressiveHomeRequestsTest {
    @Test fun fastSectionIsPublishedWhileSlowSectionIsStillPending() = runBlocking {
        val slow = CompletableDeferred<Unit>()
        val first = CompletableDeferred<Pair<Int,String>>()
        val received = mutableListOf<Pair<Int,String>>()
        val job = launch {
            progressiveHomeRequests(2,false,0) { i ->
                if (i==0) slow.await()
                "section-$i"
            }.collect { result -> received.add(result); first.complete(result) }
        }
        try {
            assertEquals(1 to "section-1",withTimeout(3000) { first.await() })
            assertEquals(1,received.size)
            slow.complete(Unit)
            withTimeout(3000) { job.join() }
            assertEquals(listOf(1,0),received.map { it.first })
        } finally { job.cancelAndJoin() }
    }

    @Test fun parallelismIsBoundedAndEverySectionArrives() = runBlocking {
        val active=AtomicInteger(); val peak=AtomicInteger()
        val results=progressiveHomeRequests(18,false,0) { i ->
            val count=active.incrementAndGet()
            peak.updateAndGet { maxOf(it,count) }
            try { delay(25); i } finally { active.decrementAndGet() }
        }.toList()
        assertEquals((0 until 18).toSet(),results.map { it.second }.toSet())
        assertTrue(peak.get() in 1..3)
        assertEquals(0,active.get())
    }

    @Test fun sequentialProvidersStayOrderedAndCancellationStopsPublication() = runBlocking {
        val active=AtomicInteger(); val peak=AtomicInteger()
        val ordered=progressiveHomeRequests(5,true,5) { i ->
            peak.updateAndGet { maxOf(it,active.incrementAndGet()) }
            try { delay(5); i } finally { active.decrementAndGet() }
        }.toList()
        assertEquals((0 until 5).toList(),ordered.map { it.first })
        assertEquals(1,peak.get())
        val started=CompletableDeferred<Unit>()
        var emitted=false
        val job=launch { progressiveHomeRequests(1,false,0) { started.complete(Unit); CompletableDeferred<Unit>().await() }.collect { emitted=true } }
        withTimeout(3000) { started.await() }
        job.cancelAndJoin()
        assertFalse(emitted)
    }
}
