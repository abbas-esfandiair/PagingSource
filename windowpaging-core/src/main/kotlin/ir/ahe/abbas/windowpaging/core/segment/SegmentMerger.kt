package ir.ahe.abbas.windowpaging.core.segment

import ir.ahe.abbas.windowpaging.core.model.OrderedCursor
import ir.ahe.abbas.windowpaging.core.model.SyncSegment

/**
 * Pure, deterministic interval-merging utility for [SyncSegment]s.
 *
 * Ensures overlapping or explicitly connected segments collapse into a single contiguous
 * interval while preserving disconnected gaps safely.
 */
object SegmentMerger {

    /**
     * Inserts or updates [incoming] inside [existing] and merges any segments that overlap,
     * touch, or are explicitly marked as bridged via [bridgedSegmentIds].
     *
     * @return Normalized sorted list of disjoint [SyncSegment]s (ascending by [SyncSegment.minCursor]).
     */
    fun <K : Comparable<K>, O : Comparable<O>> merge(
        existing: List<SyncSegment<K, O>>,
        incoming: SyncSegment<K, O>,
        bridgedSegmentIds: Set<String> = emptySet(),
    ): MergeResult<K, O> {
        if (existing.isEmpty()) {
            return MergeResult(segments = listOf(incoming), resultingSegment = incoming)
        }

        val normalizedExisting = existing
            .filterNot { it.segmentId == incoming.segmentId }
            .map { seg ->
                if (incoming.isLiveTail && seg.isLiveTail && seg.maxCursor < incoming.minCursor) {
                    seg.copy(isLiveTail = false, hasMoreAfter = true)
                } else {
                    seg
                }
            }

        val candidates = normalizedExisting
            .plus(incoming)
            .sortedWith(compareBy<SyncSegment<K, O>> { it.minCursor }.thenBy { it.maxCursor })

        val merged = mutableListOf<SyncSegment<K, O>>()
        var trackingId = incoming.segmentId
        var current = candidates.first()

        for (i in 1 until candidates.size) {
            val next = candidates[i]
            val shouldBridge = current.overlapsOrTouches(next) ||
                (current.segmentId in bridgedSegmentIds && next.segmentId in bridgedSegmentIds) ||
                (current.segmentId == incoming.segmentId && next.segmentId in bridgedSegmentIds) ||
                (next.segmentId == incoming.segmentId && current.segmentId in bridgedSegmentIds)

            if (shouldBridge) {
                val combined = combine(current, next, preferredId = trackingId)
                if (current.segmentId == trackingId || next.segmentId == trackingId) {
                    trackingId = combined.segmentId
                }
                current = combined
            } else {
                merged += current
                current = next
            }
        }
        merged += current

        val resolved = merged.firstOrNull { it.segmentId == trackingId }
            ?: merged.first { it.contains(incoming.minCursor) || it.contains(incoming.maxCursor) }

        return MergeResult(segments = merged, resultingSegment = resolved)
    }

    /**
     * Finds the segment containing [cursor], if any.
     */
    fun <K : Comparable<K>, O : Comparable<O>> findContaining(
        segments: List<SyncSegment<K, O>>,
        cursor: OrderedCursor<K, O>,
    ): SyncSegment<K, O>? = segments.firstOrNull { it.contains(cursor) }

    /**
     * Returns the live-tail segment, or the highest-ordered segment if none is explicitly flagged.
     */
    fun <K : Comparable<K>, O : Comparable<O>> findLiveTail(
        segments: List<SyncSegment<K, O>>,
    ): SyncSegment<K, O>? = segments.lastOrNull { it.isLiveTail }

    private fun <K : Comparable<K>, O : Comparable<O>> combine(
        a: SyncSegment<K, O>,
        b: SyncSegment<K, O>,
        preferredId: String,
    ): SyncSegment<K, O> {
        val left = when {
            a.minCursor < b.minCursor -> a
            b.minCursor < a.minCursor -> b
            !a.hasMoreBefore -> a
            else -> b
        }
        val right = when {
            a.maxCursor > b.maxCursor -> a
            b.maxCursor > a.maxCursor -> b
            !a.hasMoreAfter -> a
            a.isLiveTail -> a
            else -> b
        }

        val chosenId = when {
            a.isLiveTail && !b.isLiveTail -> a.segmentId
            b.isLiveTail && !a.isLiveTail -> b.segmentId
            a.segmentId == preferredId || b.segmentId == preferredId -> preferredId
            else -> left.segmentId
        }

        return SyncSegment(
            segmentId = chosenId,
            minCursor = left.minCursor,
            maxCursor = right.maxCursor,
            hasMoreBefore = left.hasMoreBefore,
            hasMoreAfter = right.hasMoreAfter,
            prevToken = left.prevToken,
            nextToken = right.nextToken,
            isLiveTail = a.isLiveTail || b.isLiveTail,
        )
    }

    data class MergeResult<K : Comparable<K>, O : Comparable<O>>(
        val segments: List<SyncSegment<K, O>>,
        val resultingSegment: SyncSegment<K, O>,
    )
}
