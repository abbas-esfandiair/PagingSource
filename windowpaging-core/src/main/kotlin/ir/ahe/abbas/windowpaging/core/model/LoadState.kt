package ir.ahe.abbas.windowpaging.core.model

/**
 * Represents the loading status of a specific paging operation or direction.
 */
sealed interface LoadState {
    /** No active work and no error. */
    data object Idle : LoadState

    /** A local/remote paging fetch is currently in flight. */
    data object Loading : LoadState

    /** The dataset boundary in this direction has been reached (no further remote items). */
    data object EndReached : LoadState

    /** An error occurred during loading. */
    data class Error(
        val cause: Throwable,
        val retryable: Boolean = true,
    ) : LoadState
}

/**
 * Aggregated loading states across initial refresh, directional pagination, and item jumps.
 */
data class LoadStates(
    val refresh: LoadState = LoadState.Idle,
    val previous: LoadState = LoadState.Idle,
    val next: LoadState = LoadState.Idle,
    val jump: LoadState = LoadState.Idle,
) {
    fun forDirection(direction: PagingDirection): LoadState = when (direction) {
        PagingDirection.PREVIOUS -> previous
        PagingDirection.NEXT -> next
    }

    fun withDirection(direction: PagingDirection, state: LoadState): LoadStates = when (direction) {
        PagingDirection.PREVIOUS -> copy(previous = state)
        PagingDirection.NEXT -> copy(next = state)
    }
}
