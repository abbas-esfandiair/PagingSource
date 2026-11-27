package ir.ahe.abbas.windowpaging.compose

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import ir.ahe.abbas.windowpaging.core.model.AnchorMode
import ir.ahe.abbas.windowpaging.core.model.LoadState
import ir.ahe.abbas.windowpaging.core.model.WindowSnapshot

/**
 * Compose-stable load state representation.
 */
@Immutable
sealed interface UiLoadState {
    data object Idle : UiLoadState
    data object Loading : UiLoadState
    data object EndReached : UiLoadState
    data class Error(
        val message: String,
        val retryable: Boolean = true,
    ) : UiLoadState
}

@Immutable
data class UiLoadStates(
    val refresh: UiLoadState = UiLoadState.Idle,
    val previous: UiLoadState = UiLoadState.Idle,
    val next: UiLoadState = UiLoadState.Idle,
    val jump: UiLoadState = UiLoadState.Idle,
)

/**
 * Compose-stable UI projection of [WindowSnapshot].
 *
 * Marked `@Stable` because `items` is typed as `List<Item>`. Compose strong skipping skips
 * item composables whenever individual items and keys remain unchanged.
 */
@Stable
data class WindowPagingUiState<Item, K : Comparable<K>>(
    val items: List<Item> = emptyList(),
    val loadStates: UiLoadStates = UiLoadStates(),
    val hasMorePrevious: Boolean = false,
    val hasMoreNext: Boolean = false,
    val isAtLiveTail: Boolean = false,
    val isSliding: Boolean = false,
    val unreadTailCount: Int = 0,
    val anchorMode: AnchorMode = AnchorMode.HEAD,
    val activeLimit: Int = 0,
    val maxWindow: Int = 0,
    val activeSegmentId: String? = null,
    val epoch: Long = 0L,
) {
    val isEmpty: Boolean get() = items.isEmpty()
}

fun LoadState.toUiLoadState(): UiLoadState = when (this) {
    LoadState.Idle -> UiLoadState.Idle
    LoadState.Loading -> UiLoadState.Loading
    LoadState.EndReached -> UiLoadState.EndReached
    is LoadState.Error -> UiLoadState.Error(
        message = cause.message ?: cause::class.simpleName.orEmpty(),
        retryable = retryable,
    )
}

fun <Item, K : Comparable<K>, O : Comparable<O>> WindowSnapshot<Item, K, O>.toUiState(): WindowPagingUiState<Item, K> =
    WindowPagingUiState(
        items = items,
        loadStates = UiLoadStates(
            refresh = loadStates.refresh.toUiLoadState(),
            previous = loadStates.previous.toUiLoadState(),
            next = loadStates.next.toUiLoadState(),
            jump = loadStates.jump.toUiLoadState(),
        ),
        hasMorePrevious = hasMorePrevious,
        hasMoreNext = hasMoreNext,
        isAtLiveTail = isAtLiveTail,
        isSliding = isSliding,
        unreadTailCount = unreadTailCount,
        anchorMode = windowState.anchorMode,
        activeLimit = windowState.limit,
        maxWindow = windowState.maxWindow,
        activeSegmentId = activeSegment?.segmentId,
        epoch = epoch,
    )
