package ir.ahe.abbas.windowpaging.testing

import ir.ahe.abbas.windowpaging.core.model.PagingDirection
import ir.ahe.abbas.windowpaging.core.model.SyncSegment
import ir.ahe.abbas.windowpaging.core.model.WindowState
import ir.ahe.abbas.windowpaging.core.port.JumpResolutionTier
import ir.ahe.abbas.windowpaging.core.port.RemoteFetchRequest
import ir.ahe.abbas.windowpaging.core.port.WindowDiagnostics

/**
 * In-memory [WindowDiagnostics] implementation recording cache hits, remote calls, jumps, and
 * window transitions for assertions and benchmark inspection.
 */
class RecordingDiagnostics<K : Comparable<K>, O : Comparable<O>> : WindowDiagnostics<K, O> {
    var localCacheHits: Int = 0
        private set
    var remoteFetchesStarted: Int = 0
        private set
    var remoteFetchesCompleted: Int = 0
        private set
    var remoteFetchesFailed: Int = 0
        private set
    val jumpHistory = mutableListOf<Pair<K, JumpResolutionTier>>()
    val stateTransitions = mutableListOf<WindowState<K, O>>()
    val latestSegments = mutableListOf<List<SyncSegment<K, O>>>()

    override fun onLocalCacheHit(direction: PagingDirection, localAvailable: Int, required: Int) {
        localCacheHits++
    }

    override fun onRemoteFetchStarted(request: RemoteFetchRequest<K, O>) {
        remoteFetchesStarted++
    }

    override fun onRemoteFetchCompleted(request: RemoteFetchRequest<K, O>, fetchedCount: Int, durationMs: Long) {
        remoteFetchesCompleted++
    }

    override fun onRemoteFetchFailed(request: RemoteFetchRequest<K, O>, cause: Throwable) {
        remoteFetchesFailed++
    }

    override fun onWindowStateChanged(previous: WindowState<K, O>, next: WindowState<K, O>, isSliding: Boolean) {
        stateTransitions += next
    }

    override fun onSegmentsUpdated(segments: List<SyncSegment<K, O>>, activeSegment: SyncSegment<K, O>?) {
        latestSegments += segments
    }

    override fun onJumpResolved(targetKey: K, tier: JumpResolutionTier, durationMs: Long) {
        jumpHistory += targetKey to tier
    }
}
