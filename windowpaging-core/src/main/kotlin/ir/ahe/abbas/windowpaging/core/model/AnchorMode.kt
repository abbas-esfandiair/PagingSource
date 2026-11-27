package ir.ahe.abbas.windowpaging.core.model

/**
 * Defines how a window anchors itself inside an active [SyncSegment].
 */
enum class AnchorMode {
    /** Pinned to the live trailing end of the live-tail segment (latest `limit` items). */
    TAIL,

    /** Pinned to the leading start of the active segment (earliest `limit` items). */
    HEAD,

    /** Anchored inclusively at [WindowState.anchorCursor] expanding toward [PagingDirection.NEXT]. */
    FROM_START,

    /** Anchored inclusively at [WindowState.anchorCursor] expanding toward [PagingDirection.PREVIOUS]. */
    FROM_END,

    /** Centered around [WindowState.anchorCursor] with bidirectional before/after bounds. */
    AROUND,
}
