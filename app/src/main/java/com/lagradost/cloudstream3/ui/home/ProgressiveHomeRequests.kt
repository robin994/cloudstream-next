package com.lagradost.cloudstream3.ui.home

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/** Emit each finished section independently, while respecting provider sequencing and limiting IO. */
internal fun <T> progressiveHomeRequests(
    count: Int,
    sequential: Boolean,
    delayMs: Long,
    request: suspend (Int) -> T,
): Flow<Pair<Int,T>> = channelFlow {
    if (sequential) {
        launch(Dispatchers.IO) {
            repeat(count) { index ->
                if (index > 0) delay(delayMs)
                val result = request(index)
                currentCoroutineContext().ensureActive()
                send(index to result)
            }
        }
    } else {
        val permits = Semaphore(3)
        repeat(count) { index -> launch(Dispatchers.IO) {
            permits.withPermit {
                currentCoroutineContext().ensureActive()
                val result=request(index)
                currentCoroutineContext().ensureActive()
                send(index to result)
            }
        } }
    }
}
