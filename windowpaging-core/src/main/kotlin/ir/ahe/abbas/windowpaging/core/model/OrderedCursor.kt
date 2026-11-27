package ir.ahe.abbas.windowpaging.core.model

/**
 * Deterministic total-ordering cursor pairing a sort [order] value with a unique [key] tie-breaker.
 *
 * Using a composite cursor prevents non-deterministic ordering, skipped records, or duplicates
 * when multiple items share the same timestamp or primary sort value.
 */
data class OrderedCursor<K : Comparable<K>, O : Comparable<O>>(
    val order: O,
    val key: K,
) : Comparable<OrderedCursor<K, O>> {
    override fun compareTo(other: OrderedCursor<K, O>): Int {
        val orderCompare = order.compareTo(other.order)
        return if (orderCompare != 0) orderCompare else key.compareTo(other.key)
    }
}
