package ir.ahe.abbas.windowpaging.core.model

/**
 * One-shot UI event emitted when a jump-to-item request completes and the target key is ready
 * to be scrolled into view.
 */
sealed interface JumpEffect<K : Comparable<K>> {
    val targetKey: K
    val epoch: Long

    /** Target item is present inside the active [WindowSnapshot] and ready for UI scroll + highlight. */
    data class ScrollToTarget<K : Comparable<K>>(
        override val targetKey: K,
        override val epoch: Long,
        val animate: Boolean,
        val highlight: Boolean,
        val inActiveWindow: Boolean = false,
    ) : JumpEffect<K>

    /** Jumping failed (e.g. target not found on server or network error). */
    data class JumpFailed<K : Comparable<K>>(
        override val targetKey: K,
        override val epoch: Long,
        val cause: Throwable,
    ) : JumpEffect<K>
}
