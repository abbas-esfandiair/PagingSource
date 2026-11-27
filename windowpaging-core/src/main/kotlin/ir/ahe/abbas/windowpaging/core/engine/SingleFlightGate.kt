package ir.ahe.abbas.windowpaging.core.engine

import ir.ahe.abbas.windowpaging.core.model.PagingDirection
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Per-direction single-flight gate and cancellation coordinator.
 *
 * Guarantees that concurrent scroll triggers in the same [PagingDirection] do not issue
 * duplicate remote fetches, while `PREVIOUS` and `NEXT` can execute independently. Calling
 * [cancelAll] on an epoch transition (such as `jumpTo` or `refresh`) cancels in-flight jobs.
 */
internal class SingleFlightGate {
    private val previousMutex = Mutex()
    private val nextMutex = Mutex()
    private val refreshMutex = Mutex()

    private val activeJobsLock = Any()
    private var previousJob: Job? = null
    private var nextJob: Job? = null

    suspend fun runDirectional(
        direction: PagingDirection,
        block: suspend () -> Unit,
    ) {
        val mutex = when (direction) {
            PagingDirection.PREVIOUS -> previousMutex
            PagingDirection.NEXT -> nextMutex
        }
        if (mutex.isLocked) return

        mutex.withLock {
            coroutineScope {
                val job = coroutineContext[Job]
                synchronized(activeJobsLock) {
                    when (direction) {
                        PagingDirection.PREVIOUS -> previousJob = job
                        PagingDirection.NEXT -> nextJob = job
                    }
                }
                try {
                    block()
                } finally {
                    synchronized(activeJobsLock) {
                        when (direction) {
                            PagingDirection.PREVIOUS -> if (previousJob === job) previousJob = null
                            PagingDirection.NEXT -> if (nextJob === job) nextJob = null
                        }
                    }
                }
            }
        }
    }

    suspend fun <T> runExclusive(block: suspend () -> T): T =
        refreshMutex.withLock { block() }

    fun cancelDirectional() {
        synchronized(activeJobsLock) {
            previousJob?.cancel(CancellationException("Paging epoch invalidated"))
            nextJob?.cancel(CancellationException("Paging epoch invalidated"))
            previousJob = null
            nextJob = null
        }
    }
}
