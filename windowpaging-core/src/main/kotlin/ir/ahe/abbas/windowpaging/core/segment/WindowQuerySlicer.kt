package ir.ahe.abbas.windowpaging.core.segment

import ir.ahe.abbas.windowpaging.core.model.AnchorMode
import ir.ahe.abbas.windowpaging.core.model.ItemAdapter
import ir.ahe.abbas.windowpaging.core.model.OrderedCursor
import ir.ahe.abbas.windowpaging.core.port.WindowQuery

/**
 * Pure Kotlin keyset slicer implementing the exact [WindowQuery] semantics using binary search ($O(\log N)$).
 *
 * Useful both for in-memory stores and as the canonical reference specification for SQL/Room queries.
 */
object WindowQuerySlicer {

    /**
     * Slices [sortedAscendingItems] according to [query].
     *
     * @param sortedAscendingItems Items strictly sorted in ascending [OrderedCursor] order.
     */
    fun <Item, K : Comparable<K>, O : Comparable<O>> slice(
        sortedAscendingItems: List<Item>,
        query: WindowQuery<K, O>,
        adapter: ItemAdapter<Item, K, O>,
    ): List<Item> {
        if (sortedAscendingItems.isEmpty()) return emptyList()
        val segment = query.segment
        val ws = query.windowState

        // 1. Constrain slice strictly within the active SyncSegment bounds (gap safety)
        val segStart: Int
        val segEnd: Int
        if (segment != null) {
            segStart = lowerBound(sortedAscendingItems, segment.minCursor, adapter)
            segEnd = upperBound(sortedAscendingItems, segment.maxCursor, adapter) - 1
            if (segStart > segEnd) return emptyList()
        } else {
            segStart = 0
            segEnd = sortedAscendingItems.lastIndex
        }

        val limit = ws.limit.coerceAtLeast(1)

        return when (ws.anchorMode) {
            AnchorMode.HEAD -> {
                val endExclusive = (segStart + limit).coerceAtMost(segEnd + 1)
                sortedAscendingItems.subList(segStart, endExclusive).toList()
            }

            AnchorMode.TAIL -> {
                val startInclusive = (segEnd + 1 - limit).coerceAtLeast(segStart)
                sortedAscendingItems.subList(startInclusive, segEnd + 1).toList()
            }

            AnchorMode.FROM_START -> {
                val anchor = ws.anchorCursor
                    ?: return sortedAscendingItems.subList(segStart, (segStart + limit).coerceAtMost(segEnd + 1)).toList()
                val startInclusive = lowerBound(sortedAscendingItems, anchor, adapter, segStart, segEnd + 1)
                val endExclusive = (startInclusive + limit).coerceAtMost(segEnd + 1)
                if (startInclusive >= endExclusive) emptyList()
                else sortedAscendingItems.subList(startInclusive, endExclusive).toList()
            }

            AnchorMode.FROM_END -> {
                val anchor = ws.anchorCursor
                    ?: return sortedAscendingItems.subList((segEnd + 1 - limit).coerceAtLeast(segStart), segEnd + 1).toList()
                val endExclusive = upperBound(sortedAscendingItems, anchor, adapter, segStart, segEnd + 1)
                val startInclusive = (endExclusive - limit).coerceAtLeast(segStart)
                if (startInclusive >= endExclusive) emptyList()
                else sortedAscendingItems.subList(startInclusive, endExclusive).toList()
            }

            AnchorMode.AROUND -> {
                val anchor = ws.anchorCursor
                    ?: return sortedAscendingItems.subList(segStart, (segStart + limit).coerceAtMost(segEnd + 1)).toList()
                val anchorPos = lowerBound(sortedAscendingItems, anchor, adapter, segStart, segEnd + 1)
                val hasExactAnchor = anchorPos <= segEnd && adapter.cursorOf(sortedAscendingItems[anchorPos]) == anchor
                val beforeStart = (anchorPos - ws.beforeLimit).coerceAtLeast(segStart)
                val afterBase = if (hasExactAnchor) anchorPos + 1 else anchorPos
                val afterEnd = (afterBase + ws.afterLimit).coerceAtMost(segEnd + 1)
                if (beforeStart >= afterEnd) emptyList()
                else sortedAscendingItems.subList(beforeStart, afterEnd).toList()
            }
        }
    }

    /** Counts items within [segment] strictly before or after [cursor] via binary search. */
    fun <Item, K : Comparable<K>, O : Comparable<O>> countBeyond(
        sortedAscendingItems: List<Item>,
        minCursor: OrderedCursor<K, O>,
        maxCursor: OrderedCursor<K, O>,
        cursor: OrderedCursor<K, O>,
        countBefore: Boolean,
        adapter: ItemAdapter<Item, K, O>,
    ): Int {
        if (sortedAscendingItems.isEmpty()) return 0
        val segStart = lowerBound(sortedAscendingItems, minCursor, adapter)
        val segEndExclusive = upperBound(sortedAscendingItems, maxCursor, adapter)
        if (segStart >= segEndExclusive) return 0

        return if (countBefore) {
            val pos = lowerBound(sortedAscendingItems, cursor, adapter, segStart, segEndExclusive)
            (pos - segStart).coerceAtLeast(0)
        } else {
            val pos = upperBound(sortedAscendingItems, cursor, adapter, segStart, segEndExclusive)
            (segEndExclusive - pos).coerceAtLeast(0)
        }
    }

    fun <Item, K : Comparable<K>, O : Comparable<O>> lowerBound(
        items: List<Item>,
        target: OrderedCursor<K, O>,
        adapter: ItemAdapter<Item, K, O>,
        fromIndex: Int = 0,
        toIndex: Int = items.size,
    ): Int {
        var low = fromIndex
        var high = toIndex
        while (low < high) {
            val mid = (low + high) ushr 1
            if (adapter.cursorOf(items[mid]) < target) {
                low = mid + 1
            } else {
                high = mid
            }
        }
        return low
    }

    fun <Item, K : Comparable<K>, O : Comparable<O>> upperBound(
        items: List<Item>,
        target: OrderedCursor<K, O>,
        adapter: ItemAdapter<Item, K, O>,
        fromIndex: Int = 0,
        toIndex: Int = items.size,
    ): Int {
        var low = fromIndex
        var high = toIndex
        while (low < high) {
            val mid = (low + high) ushr 1
            if (adapter.cursorOf(items[mid]) <= target) {
                low = mid + 1
            } else {
                high = mid
            }
        }
        return low
    }
}
