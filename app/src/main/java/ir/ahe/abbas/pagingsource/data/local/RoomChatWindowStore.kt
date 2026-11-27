package ir.ahe.abbas.pagingsource.data.local

import ir.ahe.abbas.pagingsource.domain.ChatMessage
import ir.ahe.abbas.pagingsource.domain.DeliveryStatus
import ir.ahe.abbas.windowpaging.core.model.AnchorMode
import ir.ahe.abbas.windowpaging.core.model.OrderedCursor
import ir.ahe.abbas.windowpaging.core.model.PagingDirection
import ir.ahe.abbas.windowpaging.core.model.SyncSegment
import ir.ahe.abbas.windowpaging.core.port.LocalWindowStore
import ir.ahe.abbas.windowpaging.core.port.WindowQuery
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

/**
 * Room-backed implementation of [LocalWindowStore] using $O(\log N)$ composite keyset queries
 * (no `OFFSET`) and strict [SyncSegment] interval isolation.
 */
class RoomChatWindowStore(
    private val conversationId: String,
    private val dao: ChatDao,
) : LocalWindowStore<ChatMessage, String, Long> {

    override fun observeWindow(query: WindowQuery<String, Long>): Flow<List<ChatMessage>> {
        val seg = query.segment ?: return flowOf(emptyList())
        val ws = query.windowState
        val minOrder = seg.minCursor.order
        val minKey = seg.minCursor.key
        val maxOrder = seg.maxCursor.order
        val maxKey = seg.maxCursor.key
        val limit = ws.limit.coerceAtLeast(1)

        val entityFlow: Flow<List<ChatMessageEntity>> = when (ws.anchorMode) {
            AnchorMode.HEAD -> dao.observeHead(
                convId = conversationId,
                minOrder = minOrder,
                minKey = minKey,
                maxOrder = maxOrder,
                maxKey = maxKey,
                limit = limit,
            )

            AnchorMode.TAIL -> dao.observeTailDesc(
                convId = conversationId,
                minOrder = minOrder,
                minKey = minKey,
                maxOrder = maxOrder,
                maxKey = maxKey,
                limit = limit,
            ).map { it.asReversed() }

            AnchorMode.FROM_START -> {
                val anchor = ws.anchorCursor
                if (anchor == null) {
                    dao.observeHead(conversationId, minOrder, minKey, maxOrder, maxKey, limit)
                } else {
                    dao.observeFromStart(
                        convId = conversationId,
                        minOrder = minOrder,
                        minKey = minKey,
                        maxOrder = maxOrder,
                        maxKey = maxKey,
                        anchorOrder = anchor.order,
                        anchorKey = anchor.key,
                        limit = limit,
                    )
                }
            }

            AnchorMode.FROM_END -> {
                val anchor = ws.anchorCursor
                if (anchor == null) {
                    dao.observeTailDesc(conversationId, minOrder, minKey, maxOrder, maxKey, limit)
                        .map { it.asReversed() }
                } else {
                    dao.observeFromEndDesc(
                        convId = conversationId,
                        minOrder = minOrder,
                        minKey = minKey,
                        maxOrder = maxOrder,
                        maxKey = maxKey,
                        anchorOrder = anchor.order,
                        anchorKey = anchor.key,
                        limit = limit,
                    ).map { it.asReversed() }
                }
            }

            AnchorMode.AROUND -> {
                val anchor = ws.anchorCursor
                if (anchor == null) {
                    dao.observeHead(conversationId, minOrder, minKey, maxOrder, maxKey, limit)
                } else {
                    val beforeFlow = dao.observeStrictlyBeforeDesc(
                        convId = conversationId,
                        minOrder = minOrder,
                        minKey = minKey,
                        maxOrder = maxOrder,
                        maxKey = maxKey,
                        anchorOrder = anchor.order,
                        anchorKey = anchor.key,
                        limit = ws.beforeLimit.coerceAtLeast(0),
                    ).map { it.asReversed() }

                    val atAndAfterFlow = dao.observeFromStart(
                        convId = conversationId,
                        minOrder = minOrder,
                        minKey = minKey,
                        maxOrder = maxOrder,
                        maxKey = maxKey,
                        anchorOrder = anchor.order,
                        anchorKey = anchor.key,
                        limit = (ws.afterLimit + 1).coerceAtLeast(1),
                    )

                    combine(beforeFlow, atAndAfterFlow) { before, after ->
                        before + after
                    }
                }
            }
        }

        return entityFlow
            .map { entities -> entities.map { it.toDomain() } }
            .distinctUntilChanged()
    }

    override suspend fun findItem(key: String): ChatMessage? =
        dao.findById(conversationId, key)?.toDomain()

    override suspend fun countBeyond(
        segment: SyncSegment<String, Long>,
        cursor: OrderedCursor<String, Long>,
        direction: PagingDirection,
    ): Int = when (direction) {
        PagingDirection.PREVIOUS -> dao.countBefore(
            convId = conversationId,
            minOrder = segment.minCursor.order,
            minKey = segment.minCursor.key,
            cursorOrder = cursor.order,
            cursorKey = cursor.key,
        )
        PagingDirection.NEXT -> dao.countAfterInSegment(
            convId = conversationId,
            maxOrder = segment.maxCursor.order,
            maxKey = segment.maxCursor.key,
            cursorOrder = cursor.order,
            cursorKey = cursor.key,
        )
    }

    override fun observeSegments(): Flow<List<SyncSegment<String, Long>>> =
        dao.observeSegments(conversationId)
            .map { list -> list.map { it.toDomain() } }
            .distinctUntilChanged()

    override suspend fun getSegments(): List<SyncSegment<String, Long>> =
        dao.getSegments(conversationId).map { it.toDomain() }

    override fun observeCountAfter(afterCursor: OrderedCursor<String, Long>?): Flow<Int> =
        if (afterCursor == null) flowOf(0)
        else dao.observeCountAfter(conversationId, afterCursor.order, afterCursor.key)

    override suspend fun upsertItemsAndSegments(
        items: List<ChatMessage>,
        segments: List<SyncSegment<String, Long>>,
    ) {
        dao.upsertMessagesAndReplaceSegments(
            convId = conversationId,
            messages = items.map(ChatMessageEntity::fromDomain),
            segments = segments.map { SyncSegmentEntity.fromDomain(conversationId, it) },
        )
    }

    override suspend fun saveSegments(segments: List<SyncSegment<String, Long>>) {
        dao.replaceSegments(
            convId = conversationId,
            segments = segments.map { SyncSegmentEntity.fromDomain(conversationId, it) },
        )
    }

    override suspend fun replaceItem(
        oldKey: String,
        newItem: ChatMessage,
        segments: List<SyncSegment<String, Long>>?,
    ) {
        dao.replaceMessage(
            convId = conversationId,
            oldId = oldKey,
            newMessage = ChatMessageEntity.fromDomain(newItem),
            segments = segments?.map { SyncSegmentEntity.fromDomain(conversationId, it) },
        )
    }

    override suspend fun removeItems(keys: Set<String>) {
        if (keys.isNotEmpty()) {
            dao.deleteMessagesByIds(conversationId, keys.toList())
        }
    }

    override suspend fun clearAll() {
        dao.clearConversation(conversationId)
    }

    fun observeTotalCachedCount(): Flow<Int> = dao.observeTotalCachedCount(conversationId)

    suspend fun markAsRead(messageId: String) {
        dao.updateDeliveryStatus(conversationId, messageId, DeliveryStatus.READ.name)
    }
}
