package ir.ahe.abbas.windowpaging.core.model

/**
 * Presentation ordering for items exposed in [WindowSnapshot.items].
 */
enum class DisplayOrder {
    /** Earliest cursor first (`index 0`), latest cursor last (`lastIndex`). */
    ASCENDING,

    /** Latest cursor first (`index 0`), earliest cursor last (`lastIndex`). Ideal for `reverseLayout = true` chat UIs. */
    DESCENDING,
}

/**
 * Pure domain contract for extracting stable identity keys and comparable ordering tokens from items.
 */
interface ItemAdapter<Item, K : Comparable<K>, O : Comparable<O>> {
    /** Returns the globally unique, stable key of [item]. */
    fun keyOf(item: Item): K

    /** Returns the primary sort token of [item] (e.g. sequence number or timestamp). */
    fun orderOf(item: Item): O

    /** Builds the deterministic [OrderedCursor] for [item]. */
    fun cursorOf(item: Item): OrderedCursor<K, O> = OrderedCursor(orderOf(item), keyOf(item))
}
