package ir.ahe.abbas.pagingsource.data.local

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface ChatDao {

    @Query(
        """
        SELECT * FROM chat_messages
        WHERE conversationId = :convId
          AND (sequence > :minOrder OR (sequence = :minOrder AND id >= :minKey))
          AND (sequence < :maxOrder OR (sequence = :maxOrder AND id <= :maxKey))
        ORDER BY sequence ASC, id ASC
        LIMIT :limit
        """
    )
    fun observeHead(
        convId: String,
        minOrder: Long,
        minKey: String,
        maxOrder: Long,
        maxKey: String,
        limit: Int,
    ): Flow<List<ChatMessageEntity>>

    @Query(
        """
        SELECT * FROM chat_messages
        WHERE conversationId = :convId
          AND (sequence > :minOrder OR (sequence = :minOrder AND id >= :minKey))
          AND (sequence < :maxOrder OR (sequence = :maxOrder AND id <= :maxKey))
        ORDER BY sequence DESC, id DESC
        LIMIT :limit
        """
    )
    fun observeTailDesc(
        convId: String,
        minOrder: Long,
        minKey: String,
        maxOrder: Long,
        maxKey: String,
        limit: Int,
    ): Flow<List<ChatMessageEntity>>

    @Query(
        """
        SELECT * FROM chat_messages
        WHERE conversationId = :convId
          AND (sequence > :minOrder OR (sequence = :minOrder AND id >= :minKey))
          AND (sequence < :maxOrder OR (sequence = :maxOrder AND id <= :maxKey))
          AND (sequence > :anchorOrder OR (sequence = :anchorOrder AND id >= :anchorKey))
        ORDER BY sequence ASC, id ASC
        LIMIT :limit
        """
    )
    fun observeFromStart(
        convId: String,
        minOrder: Long,
        minKey: String,
        maxOrder: Long,
        maxKey: String,
        anchorOrder: Long,
        anchorKey: String,
        limit: Int,
    ): Flow<List<ChatMessageEntity>>

    @Query(
        """
        SELECT * FROM chat_messages
        WHERE conversationId = :convId
          AND (sequence > :minOrder OR (sequence = :minOrder AND id >= :minKey))
          AND (sequence < :maxOrder OR (sequence = :maxOrder AND id <= :maxKey))
          AND (sequence < :anchorOrder OR (sequence = :anchorOrder AND id <= :anchorKey))
        ORDER BY sequence DESC, id DESC
        LIMIT :limit
        """
    )
    fun observeFromEndDesc(
        convId: String,
        minOrder: Long,
        minKey: String,
        maxOrder: Long,
        maxKey: String,
        anchorOrder: Long,
        anchorKey: String,
        limit: Int,
    ): Flow<List<ChatMessageEntity>>

    @Query(
        """
        SELECT * FROM chat_messages
        WHERE conversationId = :convId
          AND (sequence > :minOrder OR (sequence = :minOrder AND id >= :minKey))
          AND (sequence < :maxOrder OR (sequence = :maxOrder AND id <= :maxKey))
          AND (sequence < :anchorOrder OR (sequence = :anchorOrder AND id < :anchorKey))
        ORDER BY sequence DESC, id DESC
        LIMIT :limit
        """
    )
    fun observeStrictlyBeforeDesc(
        convId: String,
        minOrder: Long,
        minKey: String,
        maxOrder: Long,
        maxKey: String,
        anchorOrder: Long,
        anchorKey: String,
        limit: Int,
    ): Flow<List<ChatMessageEntity>>

    @Query("SELECT * FROM chat_messages WHERE conversationId = :convId AND id = :id LIMIT 1")
    suspend fun findById(convId: String, id: String): ChatMessageEntity?

    @Query(
        """
        SELECT COUNT(*) FROM chat_messages
        WHERE conversationId = :convId
          AND (sequence > :minOrder OR (sequence = :minOrder AND id >= :minKey))
          AND (sequence < :cursorOrder OR (sequence = :cursorOrder AND id < :cursorKey))
        """
    )
    suspend fun countBefore(
        convId: String,
        minOrder: Long,
        minKey: String,
        cursorOrder: Long,
        cursorKey: String,
    ): Int

    @Query(
        """
        SELECT COUNT(*) FROM chat_messages
        WHERE conversationId = :convId
          AND (sequence < :maxOrder OR (sequence = :maxOrder AND id <= :maxKey))
          AND (sequence > :cursorOrder OR (sequence = :cursorOrder AND id > :cursorKey))
        """
    )
    suspend fun countAfterInSegment(
        convId: String,
        maxOrder: Long,
        maxKey: String,
        cursorOrder: Long,
        cursorKey: String,
    ): Int

    @Query(
        """
        SELECT COUNT(*) FROM chat_messages
        WHERE conversationId = :convId
          AND (sequence > :cursorOrder OR (sequence = :cursorOrder AND id > :cursorKey))
        """
    )
    fun observeCountAfter(convId: String, cursorOrder: Long, cursorKey: String): Flow<Int>

    @Query("SELECT COUNT(*) FROM chat_messages WHERE conversationId = :convId")
    fun observeTotalCachedCount(convId: String): Flow<Int>

    @Query("SELECT * FROM sync_segments WHERE conversationId = :convId ORDER BY minOrder ASC, minKey ASC")
    fun observeSegments(convId: String): Flow<List<SyncSegmentEntity>>

    @Query("SELECT * FROM sync_segments WHERE conversationId = :convId ORDER BY minOrder ASC, minKey ASC")
    suspend fun getSegments(convId: String): List<SyncSegmentEntity>

    @Upsert
    suspend fun upsertMessages(messages: List<ChatMessageEntity>)

    @Upsert
    suspend fun upsertSegments(segments: List<SyncSegmentEntity>)

    @Query("DELETE FROM sync_segments WHERE conversationId = :convId")
    suspend fun deleteSegmentsForConversation(convId: String)

    @Query("DELETE FROM chat_messages WHERE conversationId = :convId AND id IN (:ids)")
    suspend fun deleteMessagesByIds(convId: String, ids: List<String>)

    @Query("DELETE FROM chat_messages WHERE conversationId = :convId")
    suspend fun deleteMessagesForConversation(convId: String)

    @Query("UPDATE chat_messages SET deliveryStatus = :status WHERE conversationId = :convId AND id = :id")
    suspend fun updateDeliveryStatus(convId: String, id: String, status: String)

    @Transaction
    suspend fun upsertMessagesAndReplaceSegments(
        convId: String,
        messages: List<ChatMessageEntity>,
        segments: List<SyncSegmentEntity>,
    ) {
        if (messages.isNotEmpty()) {
            upsertMessages(messages)
        }
        deleteSegmentsForConversation(convId)
        if (segments.isNotEmpty()) {
            upsertSegments(segments)
        }
    }

    @Transaction
    suspend fun replaceSegments(
        convId: String,
        segments: List<SyncSegmentEntity>,
    ) {
        deleteSegmentsForConversation(convId)
        if (segments.isNotEmpty()) {
            upsertSegments(segments)
        }
    }

    @Transaction
    suspend fun replaceMessage(
        convId: String,
        oldId: String,
        newMessage: ChatMessageEntity,
        segments: List<SyncSegmentEntity>?,
    ) {
        deleteMessagesByIds(convId, listOf(oldId))
        upsertMessages(listOf(newMessage))
        if (segments != null) {
            deleteSegmentsForConversation(convId)
            if (segments.isNotEmpty()) {
                upsertSegments(segments)
            }
        }
    }

    @Transaction
    suspend fun clearConversation(convId: String) {
        deleteMessagesForConversation(convId)
        deleteSegmentsForConversation(convId)
    }
}

@Database(
    entities = [ChatMessageEntity::class, SyncSegmentEntity::class],
    version = 1,
    exportSchema = false,
)
abstract class ChatDatabase : RoomDatabase() {
    abstract fun chatDao(): ChatDao
}
