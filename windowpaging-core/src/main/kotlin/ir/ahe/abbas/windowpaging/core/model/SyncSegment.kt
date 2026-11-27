package ir.ahe.abbas.windowpaging.core.model

/**
 * Represents a contiguous, gap-free synchronized interval in the local Single Source of Truth (SSOT).
 *
 * Tracking explicit [SyncSegment]s prevents disconnected cached islands (for instance, a recent
 * chat tail and an old jumped-to message slice) from silently merging in SQL queries and hiding
 * unsynchronized gaps between them.
 */
data class SyncSegment<K : Comparable<K>, O : Comparable<O>>(
    val segmentId: String,
    val minCursor: OrderedCursor<K, O>,
    val maxCursor: OrderedCursor<K, O>,
    val hasMoreBefore: Boolean,
    val hasMoreAfter: Boolean,
    val prevToken: String? = null,
    val nextToken: String? = null,
    val isLiveTail: Boolean = false,
) {
    init {
        require(minCursor <= maxCursor) {
            "SyncSegment($segmentId): minCursor ($minCursor) must be <= maxCursor ($maxCursor)"
        }
    }

    /** Returns true if [cursor] lies within this contiguous interval (inclusive). */
    fun contains(cursor: OrderedCursor<K, O>): Boolean = cursor >= minCursor && cursor <= maxCursor

    /** Returns true if this interval overlaps or touches [other]. */
    fun overlapsOrTouches(other: SyncSegment<K, O>): Boolean =
        !(maxCursor < other.minCursor || other.maxCursor < minCursor)
}
