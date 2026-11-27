package ir.ahe.abbas.windowpaging.core.port

import ir.ahe.abbas.windowpaging.core.model.SyncSegment

/**
 * Write-only Single Source of Truth (SSOT) contract (Interface Segregation Principle).
 */
interface LocalWindowWriter<Item, K : Comparable<K>, O : Comparable<O>> {

    /**
     * Atomically upserts [items] and replaces the entire normalized [segments] list in a single
     * storage transaction so reactive observers never observe partial writes.
     */
    suspend fun upsertItemsAndSegments(
        items: List<Item>,
        segments: List<SyncSegment<K, O>>,
    )

    /** Atomically updates the stored [segments] metadata (e.g. marking a remote boundary reached). */
    suspend fun saveSegments(segments: List<SyncSegment<K, O>>)

    /**
     * Atomically replaces an optimistic/temporary item identified by [oldKey] with [newItem],
     * optionally updating [segments] if the cursor bounds shifted.
     */
    suspend fun replaceItem(
        oldKey: K,
        newItem: Item,
        segments: List<SyncSegment<K, O>>? = null,
    )

    /** Removes items matching [keys] from local storage. */
    suspend fun removeItems(keys: Set<K>)

    /** Clears all items and segment metadata for this scope. */
    suspend fun clearAll()
}

/**
 * Convenience combined SSOT interface for adapters that implement both read and write ports.
 */
interface LocalWindowStore<Item, K : Comparable<K>, O : Comparable<O>> :
    LocalWindowReader<Item, K, O>,
    LocalWindowWriter<Item, K, O>
