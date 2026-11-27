package ir.ahe.abbas.pagingsource.data.local

import androidx.room.Entity
import ir.ahe.abbas.windowpaging.core.model.OrderedCursor
import ir.ahe.abbas.windowpaging.core.model.SyncSegment

@Entity(
    tableName = "sync_segments",
    primaryKeys = ["conversationId", "segmentId"],
)
data class SyncSegmentEntity(
    val conversationId: String,
    val segmentId: String,
    val minOrder: Long,
    val minKey: String,
    val maxOrder: Long,
    val maxKey: String,
    val hasMoreBefore: Boolean,
    val hasMoreAfter: Boolean,
    val prevToken: String?,
    val nextToken: String?,
    val isLiveTail: Boolean,
) {
    fun toDomain(): SyncSegment<String, Long> = SyncSegment(
        segmentId = segmentId,
        minCursor = OrderedCursor(minOrder, minKey),
        maxCursor = OrderedCursor(maxOrder, maxKey),
        hasMoreBefore = hasMoreBefore,
        hasMoreAfter = hasMoreAfter,
        prevToken = prevToken,
        nextToken = nextToken,
        isLiveTail = isLiveTail,
    )

    companion object {
        fun fromDomain(
            conversationId: String,
            segment: SyncSegment<String, Long>,
        ): SyncSegmentEntity = SyncSegmentEntity(
            conversationId = conversationId,
            segmentId = segment.segmentId,
            minOrder = segment.minCursor.order,
            minKey = segment.minCursor.key,
            maxOrder = segment.maxCursor.order,
            maxKey = segment.maxCursor.key,
            hasMoreBefore = segment.hasMoreBefore,
            hasMoreAfter = segment.hasMoreAfter,
            prevToken = segment.prevToken,
            nextToken = segment.nextToken,
            isLiveTail = segment.isLiveTail,
        )
    }
}
