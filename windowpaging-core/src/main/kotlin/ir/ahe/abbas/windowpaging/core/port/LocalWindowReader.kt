package ir.ahe.abbas.windowpaging.core.port

import ir.ahe.abbas.windowpaging.core.model.OrderedCursor
import ir.ahe.abbas.windowpaging.core.model.PagingDirection
import ir.ahe.abbas.windowpaging.core.model.SyncSegment
import ir.ahe.abbas.windowpaging.core.model.WindowState
import kotlinx.coroutines.flow.Flow

/**
 * Immutable query specification pairing the active [windowState] with its bounding [segment].
 *
 * Implementations MUST restrict results to `[segment.minCursor, segment.maxCursor]` when [segment]
 * is non-null so disconnected cached islands never bleed into one another.
 */
data class WindowQuery<K : Comparable<K>, O : Comparable<O>>(
    val windowState: WindowState<K, O>,
    val segment: SyncSegment<K, O>?,
)

/**
 * Read-only Single Source of Truth (SSOT) contract (Interface Segregation Principle).
 *
 * All returned item collections MUST be ordered in canonical ascending [OrderedCursor] order
 * (`[earliest .. latest]`). Presentation inversion (e.g. `DESCENDING` for `reverseLayout = true`)
 * is handled consistently by [ir.ahe.abbas.windowpaging.core.engine.WindowPagingEngine].
 */
interface LocalWindowReader<Item, K : Comparable<K>, O : Comparable<O>> {

    /** Reactively observes the slice described by [query], emitting in ascending cursor order. */
    fun observeWindow(query: WindowQuery<K, O>): Flow<List<Item>>

    /** Looks up a single item by its unique [key] anywhere in local storage, regardless of active window. */
    suspend fun findItem(key: K): Item?

    /**
     * Counts how many items exist in local storage within [segment] strictly beyond [cursor]
     * in [direction] (excluding [cursor] itself).
     *
     * Used by Intelligent Call Control to decide whether local SSOT can fulfill expansion/sliding
     * without hitting the network.
     */
    suspend fun countBeyond(
        segment: SyncSegment<K, O>,
        cursor: OrderedCursor<K, O>,
        direction: PagingDirection,
    ): Int

    /** Reactively observes all known [SyncSegment] intervals for this scope. */
    fun observeSegments(): Flow<List<SyncSegment<K, O>>>

    /** Returns the current [SyncSegment] snapshot. */
    suspend fun getSegments(): List<SyncSegment<K, O>>

    /**
     * Reactively observes the count of items in local storage strictly newer than [afterCursor].
     * Used to compute unread/tail badges when the user has scrolled or jumped away from live tail.
     */
    fun observeCountAfter(afterCursor: OrderedCursor<K, O>?): Flow<Int>
}
