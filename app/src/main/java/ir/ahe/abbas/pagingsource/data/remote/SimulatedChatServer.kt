package ir.ahe.abbas.pagingsource.data.remote

import ir.ahe.abbas.pagingsource.domain.ChatMessage
import ir.ahe.abbas.pagingsource.domain.ChatMessageAdapter
import ir.ahe.abbas.pagingsource.domain.DeliveryStatus
import ir.ahe.abbas.windowpaging.core.model.AnchorMode
import ir.ahe.abbas.windowpaging.core.port.RemoteFetchRequest
import ir.ahe.abbas.windowpaging.core.port.RemoteFetchResult
import ir.ahe.abbas.windowpaging.core.port.RemoteWindowFetcher
import ir.ahe.abbas.windowpaging.core.segment.WindowQuerySlicer
import kotlinx.coroutines.delay
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Simulated backend chat server hosting 10,000 messages, supporting cursor-based `Initial`,
 * `Before`, `After`, and centered `Around` queries for missing-item jumps.
 */
class SimulatedChatServer(
    private val conversationId: String = DEFAULT_CONVERSATION_ID,
    initialCount: Int = 10_000,
) : RemoteWindowFetcher<ChatMessage, String, Long> {

    private val offlineFlag = AtomicBoolean(false)
    private val nextSequence = AtomicLong(initialCount.toLong())
    private val lock = Any()
    private val serverMessages: MutableList<ChatMessage> = buildInitialMessages(initialCount)

    var simulatedLatencyMs: Long = 240L

    fun setOffline(offline: Boolean) {
        offlineFlag.set(offline)
    }

    fun isOffline(): Boolean = offlineFlag.get()

    fun appendRemoteMessage(
        senderName: String,
        text: String,
        isMine: Boolean,
        replyToId: String? = null,
        replyPreview: String? = null,
    ): ChatMessage = synchronized(lock) {
        val seq = nextSequence.incrementAndGet()
        val msg = ChatMessage(
            id = formatMessageId(seq),
            conversationId = conversationId,
            sequence = seq,
            senderName = senderName,
            isMine = isMine,
            text = text,
            timestampMillis = BASE_TIME_MS + seq * 60_000L,
            replyToId = replyToId,
            replyPreview = replyPreview,
            deliveryStatus = DeliveryStatus.SENT,
        )
        serverMessages += msg
        msg
    }

    override suspend fun fetch(
        request: RemoteFetchRequest<String, Long>,
    ): RemoteFetchResult<ChatMessage> {
        delay(simulatedLatencyMs)
        if (offlineFlag.get()) {
            throw IOException("Simulated offline mode enabled")
        }

        val snapshot = synchronized(lock) { serverMessages.toList() }
        if (snapshot.isEmpty()) {
            return RemoteFetchResult(emptyList(), hasMoreBefore = false, hasMoreAfter = false, isLiveTail = true)
        }

        return when (request) {
            is RemoteFetchRequest.Initial -> {
                if (request.anchorMode == AnchorMode.TAIL) {
                    val start = (snapshot.size - request.count).coerceAtLeast(0)
                    RemoteFetchResult(
                        items = snapshot.subList(start, snapshot.size).toList(),
                        hasMoreBefore = start > 0,
                        hasMoreAfter = false,
                        isLiveTail = true,
                    )
                } else {
                    val end = request.count.coerceAtMost(snapshot.size)
                    RemoteFetchResult(
                        items = snapshot.subList(0, end).toList(),
                        hasMoreBefore = false,
                        hasMoreAfter = end < snapshot.size,
                        isLiveTail = end == snapshot.size,
                    )
                }
            }

            is RemoteFetchRequest.Before -> {
                val boundaryPos = WindowQuerySlicer.lowerBound(snapshot, request.boundaryCursor, ChatMessageAdapter)
                val start = (boundaryPos - request.count).coerceAtLeast(0)
                val slice = if (start < boundaryPos) snapshot.subList(start, boundaryPos).toList() else emptyList()
                RemoteFetchResult(
                    items = slice,
                    hasMoreBefore = start > 0,
                    hasMoreAfter = boundaryPos < snapshot.size,
                    isLiveTail = false,
                )
            }

            is RemoteFetchRequest.After -> {
                val boundaryPos = WindowQuerySlicer.upperBound(snapshot, request.boundaryCursor, ChatMessageAdapter)
                val end = (boundaryPos + request.count).coerceAtMost(snapshot.size)
                val slice = if (boundaryPos < end) snapshot.subList(boundaryPos, end).toList() else emptyList()
                RemoteFetchResult(
                    items = slice,
                    hasMoreBefore = boundaryPos > 0,
                    hasMoreAfter = end < snapshot.size,
                    isLiveTail = end == snapshot.size,
                )
            }

            is RemoteFetchRequest.Around -> {
                val idx = snapshot.indexOfFirst { it.id == request.targetKey }
                if (idx == -1) {
                    throw NoSuchElementException("Message '${request.targetKey}' not found on server")
                }
                val start = (idx - request.beforeCount).coerceAtLeast(0)
                val end = (idx + 1 + request.afterCount).coerceAtMost(snapshot.size)
                RemoteFetchResult(
                    items = snapshot.subList(start, end).toList(),
                    hasMoreBefore = start > 0,
                    hasMoreAfter = end < snapshot.size,
                    isLiveTail = end == snapshot.size,
                )
            }
        }
    }

    private fun buildInitialMessages(count: Int): MutableList<ChatMessage> {
        val authors = listOf("Ali", "Sara", "You", "Reza", "Neda")
        return MutableList(count) { index ->
            val seq = (index + 1).toLong()
            val id = formatMessageId(seq)
            val author = authors[index % authors.size]
            val isMine = author == "You"

            val (replyId, replyPreview, body) = when (seq) {
                42L -> Triple(null, null, "Architecture decision #42: Let's use Window Paging + SyncSegments instead of Paging3!")
                1500L -> Triple(null, null, "Milestone #1500: Keyset SQL queries keep scrolling at 120fps with zero OFFSET cost.")
                5000L -> Triple(null, null, "Halfway mark #5000: Compose LazyColumn stays rock-solid with stable keys.")
                9988L -> Triple(formatMessageId(5000L), "#5000: Halfway mark — Compose LazyColumn...", "Tap this reply to jump straight back to message #5,000!")
                9993L -> Triple(formatMessageId(1500L), "#1500: Keyset SQL queries keep scrolling...", "Check benchmark notes from #1,500 (not cached locally until jumped!).")
                9997L -> Triple(formatMessageId(42L), "#42: Architecture decision — Window Paging...", "Re-reading decision #42 (9,955 messages back). Tap to jump!")
                else -> Triple(
                    null,
                    null,
                    "Message #$seq from $author — offline-first SSOT keeps history bounded and flicker-free.",
                )
            }

            ChatMessage(
                id = id,
                conversationId = conversationId,
                sequence = seq,
                senderName = author,
                isMine = isMine,
                text = body,
                timestampMillis = BASE_TIME_MS + seq * 60_000L,
                replyToId = replyId,
                replyPreview = replyPreview,
                deliveryStatus = if (seq > count - 5) DeliveryStatus.SENT else DeliveryStatus.READ,
            )
        }
    }

    companion object {
        const val DEFAULT_CONVERSATION_ID = "conv-window-paging-demo"
        private const val BASE_TIME_MS = 1_700_000_000_000L

        fun formatMessageId(sequence: Long): String =
            "msg-${sequence.toString().padStart(5, '0')}"
    }
}
