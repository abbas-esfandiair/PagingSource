package ir.ahe.abbas.windowpaging.testing

import ir.ahe.abbas.windowpaging.core.model.ItemAdapter
import ir.ahe.abbas.windowpaging.core.model.OrderedCursor
import ir.ahe.abbas.windowpaging.core.model.PagingDirection
import ir.ahe.abbas.windowpaging.core.model.SyncSegment
import ir.ahe.abbas.windowpaging.core.port.LocalWindowStore
import ir.ahe.abbas.windowpaging.core.port.WindowQuery
import ir.ahe.abbas.windowpaging.core.segment.WindowQuerySlicer
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Thread-safe in-memory Single Source of Truth (SSOT) implementing [LocalWindowStore] using
 * [WindowQuerySlicer] for fast, gap-safe keyset queries.
 */
class InMemoryWindowStore<Item, K : Comparable<K>, O : Comparable<O>>(
    private val adapter: ItemAdapter<Item, K, O>,
) : LocalWindowStore<Item, K, O> {

    private data class StoreState<Item, K : Comparable<K>, O : Comparable<O>>(
        val byKey: Map<K, Item> = emptyMap(),
        val sortedItems: List<Item> = emptyList(),
        val segments: List<SyncSegment<K, O>> = emptyList(),
    )

    private val mutex = Mutex()
    private val stateFlow = MutableStateFlow(StoreState<Item, K, O>())

    override fun observeWindow(query: WindowQuery<K, O>): Flow<List<Item>> =
        stateFlow
            .map { state -> WindowQuerySlicer.slice(state.sortedItems, query, adapter) }
            .distinctUntilChanged()

    override suspend fun findItem(key: K): Item? = stateFlow.value.byKey[key]

    override suspend fun countBeyond(
        segment: SyncSegment<K, O>,
        cursor: OrderedCursor<K, O>,
        direction: PagingDirection,
    ): Int = WindowQuerySlicer.countBeyond(
        sortedAscendingItems = stateFlow.value.sortedItems,
        minCursor = segment.minCursor,
        maxCursor = segment.maxCursor,
        cursor = cursor,
        countBefore = direction == PagingDirection.PREVIOUS,
        adapter = adapter,
    )

    override fun observeSegments(): Flow<List<SyncSegment<K, O>>> =
        stateFlow.map { it.segments }.distinctUntilChanged()

    override suspend fun getSegments(): List<SyncSegment<K, O>> = stateFlow.value.segments

    override fun observeCountAfter(afterCursor: OrderedCursor<K, O>?): Flow<Int> =
        stateFlow
            .map { state ->
                if (afterCursor == null || state.sortedItems.isEmpty()) 0
                else {
                    val pos = WindowQuerySlicer.upperBound(state.sortedItems, afterCursor, adapter)
                    (state.sortedItems.size - pos).coerceAtLeast(0)
                }
            }
            .distinctUntilChanged()

    override suspend fun upsertItemsAndSegments(
        items: List<Item>,
        segments: List<SyncSegment<K, O>>,
    ) {
        mutex.withLock {
            val current = stateFlow.value
            val updatedMap = current.byKey.toMutableMap()
            for (item in items) {
                updatedMap[adapter.keyOf(item)] = item
            }
            val sorted = updatedMap.values.sortedWith(compareBy(adapter::cursorOf))
            stateFlow.value = StoreState(
                byKey = updatedMap,
                sortedItems = sorted,
                segments = segments,
            )
        }
    }

    override suspend fun saveSegments(segments: List<SyncSegment<K, O>>) {
        mutex.withLock {
            stateFlow.value = stateFlow.value.copy(segments = segments)
        }
    }

    override suspend fun replaceItem(
        oldKey: K,
        newItem: Item,
        segments: List<SyncSegment<K, O>>?,
    ) {
        mutex.withLock {
            val current = stateFlow.value
            val updatedMap = current.byKey.toMutableMap()
            updatedMap.remove(oldKey)
            updatedMap[adapter.keyOf(newItem)] = newItem
            val sorted = updatedMap.values.sortedWith(compareBy(adapter::cursorOf))
            stateFlow.value = StoreState(
                byKey = updatedMap,
                sortedItems = sorted,
                segments = segments ?: current.segments,
            )
        }
    }

    override suspend fun removeItems(keys: Set<K>) {
        if (keys.isEmpty()) return
        mutex.withLock {
            val current = stateFlow.value
            val updatedMap = current.byKey.toMutableMap()
            for (key in keys) updatedMap.remove(key)
            val sorted = updatedMap.values.sortedWith(compareBy(adapter::cursorOf))
            stateFlow.value = current.copy(byKey = updatedMap, sortedItems = sorted)
        }
    }

    override suspend fun clearAll() {
        mutex.withLock {
            stateFlow.value = StoreState()
        }
    }

    /** Convenience test helper returning total item count currently stored in local SSOT. */
    fun totalCachedCount(): Int = stateFlow.value.sortedItems.size

    /** Convenience test helper updating an existing item in-place without changing segments. */
    suspend fun updateItemInPlace(item: Item) {
        mutex.withLock {
            val current = stateFlow.value
            val updatedMap = current.byKey.toMutableMap()
            updatedMap[adapter.keyOf(item)] = item
            val sorted = updatedMap.values.sortedWith(compareBy(adapter::cursorOf))
            stateFlow.value = current.copy(byKey = updatedMap, sortedItems = sorted)
        }
    }
}
