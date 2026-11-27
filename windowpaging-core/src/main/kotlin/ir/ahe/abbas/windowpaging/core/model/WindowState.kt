package ir.ahe.abbas.windowpaging.core.model

/**
 * Pure immutable state describing the active sliding window inside a [SyncSegment].
 *
 * Implements Principle 2 (Window Modeling, Incremental Expansion, Threshold Enforcement, and
 * Window Sliding) plus bidirectional centered jumps ([AnchorMode.AROUND]) and live-tail pinning
 * ([AnchorMode.TAIL]).
 */
data class WindowState<K : Comparable<K>, O : Comparable<O>>(
    val limit: Int,
    val anchorCursor: OrderedCursor<K, O>? = null,
    val anchorMode: AnchorMode = AnchorMode.HEAD,
    val beforeLimit: Int = 0,
    val afterLimit: Int = 0,
    val stepSize: Int = 30,
    val maxWindow: Int = 150,
    val direction: PagingDirection = PagingDirection.NEXT,
    val activeSegmentId: String? = null,
    val enableSliding: Boolean = true,
) {
    /** Returns true when the window has reached its [maxWindow] ceiling and slides rather than grows. */
    fun isSliding(currentItemCount: Int = limit): Boolean =
        enableSliding && currentItemCount >= maxWindow

    /**
     * Computes the next [WindowState] in response to user scroll demand in [targetDirection].
     *
     * @param orderedCursors Canonical ascending cursors currently rendered in the window (`[earliest .. latest]`).
     * @param targetDirection Logical direction of expansion/sliding.
     * @param hasMoreInDirection Whether more items exist locally inside the segment or remotely.
     * @param segmentEndReached Whether the active segment has reached the true end (no more newer items).
     */
    fun calculateNextState(
        orderedCursors: List<OrderedCursor<K, O>>,
        targetDirection: PagingDirection,
        hasMoreInDirection: Boolean,
        promoteToLiveTail: Boolean = false,
    ): WindowState<K, O> {
        if (orderedCursors.isEmpty() || !hasMoreInDirection) {
            return copy(direction = targetDirection)
        }

        val effectiveCount = orderedCursors.size
        val expanding = !enableSliding || effectiveCount < maxWindow
        val nextLimit = if (enableSliding) {
            (effectiveCount + stepSize).coerceAtMost(maxWindow)
        } else {
            effectiveCount + stepSize
        }

        if (promoteToLiveTail && targetDirection == PagingDirection.NEXT) {
            return copy(
                limit = nextLimit,
                anchorCursor = null,
                anchorMode = AnchorMode.TAIL,
                beforeLimit = 0,
                afterLimit = 0,
                direction = targetDirection,
            )
        }

        // Live-tail optimization: while expanding backward from live tail, stay pinned to TAIL
        // so real-time incoming messages keep flowing into the window until sliding begins.
        if (anchorMode == AnchorMode.TAIL && targetDirection == PagingDirection.PREVIOUS && expanding) {
            return copy(
                limit = nextLimit,
                direction = targetDirection,
            )
        }

        // Head-pinned optimization: while expanding forward from HEAD, stay pinned to HEAD.
        if (anchorMode == AnchorMode.HEAD && targetDirection == PagingDirection.NEXT && expanding) {
            return copy(
                limit = nextLimit,
                direction = targetDirection,
            )
        }

        val targetIndex = when (targetDirection) {
            PagingDirection.NEXT -> if (expanding) 0 else stepSize.coerceAtMost(orderedCursors.lastIndex)
            PagingDirection.PREVIOUS -> {
                if (expanding) {
                    orderedCursors.lastIndex
                } else {
                    (orderedCursors.lastIndex - stepSize).coerceAtLeast(0)
                }
            }
        }

        val nextAnchorMode = when (targetDirection) {
            PagingDirection.NEXT -> AnchorMode.FROM_START
            PagingDirection.PREVIOUS -> AnchorMode.FROM_END
        }

        val nextAnchor = orderedCursors.getOrNull(targetIndex) ?: anchorCursor

        return copy(
            limit = nextLimit,
            anchorCursor = nextAnchor,
            anchorMode = nextAnchorMode,
            beforeLimit = 0,
            afterLimit = 0,
            direction = targetDirection,
        )
    }

    companion object {
        fun <K : Comparable<K>, O : Comparable<O>> initial(
            config: WindowConfig,
            segmentId: String? = null,
        ): WindowState<K, O> = WindowState(
            limit = config.initialSize,
            anchorCursor = null,
            anchorMode = config.defaultAnchorMode,
            stepSize = config.stepSize,
            maxWindow = config.maxWindow,
            direction = when (config.defaultAnchorMode) {
                AnchorMode.TAIL, AnchorMode.FROM_END -> PagingDirection.PREVIOUS
                AnchorMode.HEAD, AnchorMode.FROM_START, AnchorMode.AROUND -> PagingDirection.NEXT
            },
            activeSegmentId = segmentId,
            enableSliding = config.enableSliding,
        )

        fun <K : Comparable<K>, O : Comparable<O>> centeredAround(
            anchorCursor: OrderedCursor<K, O>,
            config: WindowConfig,
            segmentId: String,
        ): WindowState<K, O> = WindowState(
            limit = (config.jumpHalfWindow * 2 + 1).coerceAtMost(config.maxWindow),
            anchorCursor = anchorCursor,
            anchorMode = AnchorMode.AROUND,
            beforeLimit = config.jumpHalfWindow,
            afterLimit = config.jumpHalfWindow,
            stepSize = config.stepSize,
            maxWindow = config.maxWindow,
            direction = PagingDirection.NEXT,
            activeSegmentId = segmentId,
            enableSliding = config.enableSliding,
        )
    }
}
