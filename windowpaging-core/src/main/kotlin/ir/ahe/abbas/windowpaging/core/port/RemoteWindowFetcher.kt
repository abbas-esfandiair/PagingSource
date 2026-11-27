package ir.ahe.abbas.windowpaging.core.port

import ir.ahe.abbas.windowpaging.core.model.AnchorMode
import ir.ahe.abbas.windowpaging.core.model.OrderedCursor

/**
 * Describes a remote network request issued by the orchestration layer when local SSOT cannot
 * satisfy the requested window.
 */
sealed interface RemoteFetchRequest<K : Comparable<K>, O : Comparable<O>> {
    val count: Int

    /** Initial synchronization request (e.g. newest messages for [AnchorMode.TAIL] or top items for [AnchorMode.HEAD]). */
    data class Initial<K : Comparable<K>, O : Comparable<O>>(
        override val count: Int,
        val anchorMode: AnchorMode,
    ) : RemoteFetchRequest<K, O>

    /** Fetch items strictly older/earlier than [boundaryCursor]. */
    data class Before<K : Comparable<K>, O : Comparable<O>>(
        val boundaryCursor: OrderedCursor<K, O>,
        val cursorToken: String?,
        override val count: Int,
    ) : RemoteFetchRequest<K, O>

    /** Fetch items strictly newer/later than [boundaryCursor]. */
    data class After<K : Comparable<K>, O : Comparable<O>>(
        val boundaryCursor: OrderedCursor<K, O>,
        val cursorToken: String?,
        override val count: Int,
    ) : RemoteFetchRequest<K, O>

    /** Fetch a bidirectional slice centered around [targetKey] (even if absent locally). */
    data class Around<K : Comparable<K>, O : Comparable<O>>(
        val targetKey: K,
        val beforeCount: Int,
        val afterCount: Int,
    ) : RemoteFetchRequest<K, O> {
        override val count: Int get() = beforeCount + afterCount + 1
    }
}

/**
 * Result returned by [RemoteWindowFetcher.fetch].
 */
data class RemoteFetchResult<Item>(
    val items: List<Item>,
    val hasMoreBefore: Boolean,
    val hasMoreAfter: Boolean,
    val prevToken: String? = null,
    val nextToken: String? = null,
    val isLiveTail: Boolean = false,
)

/**
 * Remote data source port (Dependency Inversion Principle).
 */
fun interface RemoteWindowFetcher<Item, K : Comparable<K>, O : Comparable<O>> {
    suspend fun fetch(request: RemoteFetchRequest<K, O>): RemoteFetchResult<Item>
}
