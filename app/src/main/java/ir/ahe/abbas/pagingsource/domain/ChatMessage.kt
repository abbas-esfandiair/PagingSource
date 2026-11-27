package ir.ahe.abbas.pagingsource.domain

import androidx.compose.runtime.Immutable
import ir.ahe.abbas.windowpaging.core.model.ItemAdapter

@Immutable
data class ChatMessage(
    val id: String,
    val conversationId: String,
    val sequence: Long,
    val senderName: String,
    val isMine: Boolean,
    val text: String,
    val timestampMillis: Long,
    val replyToId: String? = null,
    val replyPreview: String? = null,
    val deliveryStatus: DeliveryStatus = DeliveryStatus.SENT,
)

enum class DeliveryStatus {
    SENDING,
    SENT,
    READ,
}

object ChatMessageAdapter : ItemAdapter<ChatMessage, String, Long> {
    override fun keyOf(item: ChatMessage): String = item.id
    override fun orderOf(item: ChatMessage): Long = item.sequence
}
