package ir.ahe.abbas.pagingsource.data.local

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import ir.ahe.abbas.pagingsource.domain.ChatMessage
import ir.ahe.abbas.pagingsource.domain.DeliveryStatus

@Entity(
    tableName = "chat_messages",
    indices = [
        Index(value = ["conversationId", "sequence", "id"]),
    ],
)
data class ChatMessageEntity(
    @PrimaryKey val id: String,
    val conversationId: String,
    val sequence: Long,
    val senderName: String,
    val isMine: Boolean,
    val text: String,
    val timestampMillis: Long,
    val replyToId: String?,
    val replyPreview: String?,
    val deliveryStatus: String,
) {
    fun toDomain(): ChatMessage = ChatMessage(
        id = id,
        conversationId = conversationId,
        sequence = sequence,
        senderName = senderName,
        isMine = isMine,
        text = text,
        timestampMillis = timestampMillis,
        replyToId = replyToId,
        replyPreview = replyPreview,
        deliveryStatus = runCatching { DeliveryStatus.valueOf(deliveryStatus) }
            .getOrDefault(DeliveryStatus.SENT),
    )

    companion object {
        fun fromDomain(msg: ChatMessage): ChatMessageEntity = ChatMessageEntity(
            id = msg.id,
            conversationId = msg.conversationId,
            sequence = msg.sequence,
            senderName = msg.senderName,
            isMine = msg.isMine,
            text = msg.text,
            timestampMillis = msg.timestampMillis,
            replyToId = msg.replyToId,
            replyPreview = msg.replyPreview,
            deliveryStatus = msg.deliveryStatus.name,
        )
    }
}
