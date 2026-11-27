package ir.ahe.abbas.windowpaging.testing

import ir.ahe.abbas.windowpaging.core.model.AnchorMode
import ir.ahe.abbas.windowpaging.core.model.ItemAdapter
import ir.ahe.abbas.windowpaging.core.port.RemoteFetchRequest
import ir.ahe.abbas.windowpaging.core.port.RemoteFetchResult
import ir.ahe.abbas.windowpaging.core.port.RemoteWindowFetcher
import ir.ahe.abbas.windowpaging.core.segment.WindowQuerySlicer
import kotlinx.coroutines.delay

/**
 * Programmable fake remote server for testing and benchmarking [ir.ahe.abbas.windowpaging.core.engine.WindowPagingEngine].
 */
class FakeRemoteWindowFetcher<Item, K : Comparable<K>, O : Comparable<O>>(
    initialDataset: List<Item>,
    private val adapter: ItemAdapter<Item, K, O>,
) : RemoteWindowFetcher<Item, K, O> {

    private var sortedServerItems: List<Item> = initialDataset.sortedWith(compareBy(adapter::cursorOf))

    var simulatedDelayMs: Long = 0L
    var nextError: Throwable? = null
    val recordedRequests = mutableListOf<RemoteFetchRequest<K, O>>()

    fun appendServerItems(items: List<Item>) {
        sortedServerItems = (sortedServerItems + items)
            .associateBy(adapter::keyOf)
            .values
            .sortedWith(compareBy(adapter::cursorOf))
    }

    fun replaceServerDataset(items: List<Item>) {
        sortedServerItems = items.sortedWith(compareBy(adapter::cursorOf))
    }

    override suspend fun fetch(request: RemoteFetchRequest<K, O>): RemoteFetchResult<Item> {
        recordedRequests += request
        if (simulatedDelayMs > 0L) delay(simulatedDelayMs)
        nextError?.let { error ->
            nextError = null
            throw error
        }

        if (sortedServerItems.isEmpty()) {
            return RemoteFetchResult(
                items = emptyList(),
                hasMoreBefore = false,
                hasMoreAfter = false,
                isLiveTail = request is RemoteFetchRequest.Initial && request.anchorMode == AnchorMode.TAIL,
            )
        }

        return when (request) {
            is RemoteFetchRequest.Initial -> {
                if (request.anchorMode == AnchorMode.TAIL) {
                    val start = (sortedServerItems.size - request.count).coerceAtLeast(0)
                    val slice = sortedServerItems.subList(start, sortedServerItems.size).toList()
                    RemoteFetchResult(
                        items = slice,
                        hasMoreBefore = start > 0,
                        hasMoreAfter = false,
                        isLiveTail = true,
                    )
                } else {
                    val end = request.count.coerceAtMost(sortedServerItems.size)
                    val slice = sortedServerItems.subList(0, end).toList()
                    RemoteFetchResult(
                        items = slice,
                        hasMoreBefore = false,
                        hasMoreAfter = end < sortedServerItems.size,
                        isLiveTail = end == sortedServerItems.size,
                    )
                }
            }

            is RemoteFetchRequest.Before -> {
                val boundaryPos = WindowQuerySlicer.lowerBound(
                    sortedServerItems,
                    request.boundaryCursor,
                    adapter,
                )
                val start = (boundaryPos - request.count).coerceAtLeast(0)
                val slice = if (start < boundaryPos) {
                    sortedServerItems.subList(start, boundaryPos).toList()
                } else {
                    emptyList()
                }
                RemoteFetchResult(
                    items = slice,
                    hasMoreBefore = start > 0,
                    hasMoreAfter = boundaryPos < sortedServerItems.size,
                    isLiveTail = false,
                )
            }

            is RemoteFetchRequest.After -> {
                val boundaryPos = WindowQuerySlicer.upperBound(
                    sortedServerItems,
                    request.boundaryCursor,
                    adapter,
                )
                val end = (boundaryPos + request.count).coerceAtMost(sortedServerItems.size)
                val slice = if (boundaryPos < end) {
                    sortedServerItems.subList(boundaryPos, end).toList()
                } else {
                    emptyList()
                }
                RemoteFetchResult(
                    items = slice,
                    hasMoreBefore = boundaryPos > 0,
                    hasMoreAfter = end < sortedServerItems.size,
                    isLiveTail = end == sortedServerItems.size,
                )
            }

            is RemoteFetchRequest.Around -> {
                val idx = sortedServerItems.indexOfFirst { adapter.keyOf(it) == request.targetKey }
                if (idx == -1) {
                    throw NoSuchElementException("Remote item '${request.targetKey}' not found")
                }
                val start = (idx - request.beforeCount).coerceAtLeast(0)
                val end = (idx + 1 + request.afterCount).coerceAtMost(sortedServerItems.size)
                val slice = sortedServerItems.subList(start, end).toList()
                RemoteFetchResult(
                    items = slice,
                    hasMoreBefore = start > 0,
                    hasMoreAfter = end < sortedServerItems.size,
                    isLiveTail = end == sortedServerItems.size,
                )
            }
        }
    }
}
