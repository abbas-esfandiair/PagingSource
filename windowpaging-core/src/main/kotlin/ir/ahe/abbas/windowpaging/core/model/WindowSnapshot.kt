package ir.ahe.abbas.windowpaging.core.model

/**
 * Immutable snapshot emitted reactively by [ir.ahe.abbas.windowpaging.core.engine.WindowPagingEngine].
 *
 * Contains plain domain [items] (no PagingData black box), directional [loadStates], segment gap
 * visibility flags, and live-tail metadata.
 */
data class WindowSnapshot<Item, K : Comparable<K>, O : Comparable<O>>(
    val items: List<Item>,
    val canonicalCursors: List<OrderedCursor<K, O>>,
    val windowState: WindowState<K, O>,
    val activeSegment: SyncSegment<K, O>?,
    val loadStates: LoadStates = LoadStates(),
    val isAtLiveTail: Boolean = false,
    val unreadTailCount: Int = 0,
    val epoch: Long = 0L,
) {
    val isEmpty: Boolean get() = items.isEmpty()

    /** True if the active window currently sits on a bounded segment that still has unsynced or unloaded history before it. */
    val hasMorePrevious: Boolean
        get() = when {
            activeSegment == null -> true
            canonicalCursors.isEmpty() -> activeSegment.hasMoreBefore
            else -> activeSegment.hasMoreBefore || canonicalCursors.first() > activeSegment.minCursor
        }

    /** True if the active window currently has newer items in the segment or remote server after it. */
    val hasMoreNext: Boolean
        get() = when {
            activeSegment == null -> false
            canonicalCursors.isEmpty() -> activeSegment.hasMoreAfter
            else -> activeSegment.hasMoreAfter || canonicalCursors.last() < activeSegment.maxCursor
        }

    /** True when the window is capped at `maxWindow` and actively sliding. */
    val isSliding: Boolean get() = windowState.isSliding(canonicalCursors.size)
}
