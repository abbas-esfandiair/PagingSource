package ir.ahe.abbas.windowpaging.core.port

import ir.ahe.abbas.windowpaging.core.model.PagingDirection
import ir.ahe.abbas.windowpaging.core.model.SyncSegment
import ir.ahe.abbas.windowpaging.core.model.WindowState

/**
 * Classification of how a jump-to-item request was resolved.
 */
enum class JumpResolutionTier {
    /** Item was already rendered in the active window (0 DB, 0 network). */
    IN_ACTIVE_WINDOW,

    /** Item existed in local SSOT (another window position or another segment; 0 network). */
    LOCAL_SSOT,

    /** Item was absent locally and had to be fetched from remote around the target. */
    REMOTE_FETCH,

    /** Jump resolution failed. */
    FAILED,
}

/**
 * Open/Closed observability hook for telemetry, benchmarking, and visual debugging.
 */
interface WindowDiagnostics<K : Comparable<K>, O : Comparable<O>> {
    fun onLocalCacheHit(direction: PagingDirection, localAvailable: Int, required: Int) {}
    fun onRemoteFetchStarted(request: RemoteFetchRequest<K, O>) {}
    fun onRemoteFetchCompleted(request: RemoteFetchRequest<K, O>, fetchedCount: Int, durationMs: Long) {}
    fun onRemoteFetchFailed(request: RemoteFetchRequest<K, O>, cause: Throwable) {}
    fun onWindowStateChanged(previous: WindowState<K, O>, next: WindowState<K, O>, isSliding: Boolean) {}
    fun onSegmentsUpdated(segments: List<SyncSegment<K, O>>, activeSegment: SyncSegment<K, O>?) {}
    fun onJumpResolved(targetKey: K, tier: JumpResolutionTier, durationMs: Long) {}

    companion object {
        fun <K : Comparable<K>, O : Comparable<O>> noOp(): WindowDiagnostics<K, O> =
            object : WindowDiagnostics<K, O> {}
    }
}
