package ir.ahe.abbas.windowpaging.compose

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import ir.ahe.abbas.windowpaging.core.engine.WindowPagingEngine
import ir.ahe.abbas.windowpaging.core.model.AnchorMode
import ir.ahe.abbas.windowpaging.core.model.DisplayOrder
import ir.ahe.abbas.windowpaging.core.model.JumpEffect
import ir.ahe.abbas.windowpaging.core.model.LoadState
import ir.ahe.abbas.windowpaging.core.model.PagingDirection
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Coordinates Jetpack Compose [LazyListState] with [WindowPagingEngine]:
 * - Bidirectional scroll prefetch via [snapshotFlow] (aware of [DisplayOrder], custom headers, and dividers)
 * - Live-tail bottom pinning when new messages arrive while user is at index 0
 * - Prepend pixel-offset stabilization when items are added before the first visible item
 * - Jump-to-item scrolling (`requestScrollToItem` / `animateScrollToItem`) and timed highlight state
 */
@Stable
class WindowPagingListState<Item, K : Comparable<K>> internal constructor(
    val lazyListState: LazyListState,
    private val displayOrder: DisplayOrder,
    private val prefetchDistance: Int,
) {
    /** Key of the item currently highlighted after a jump-to-item navigation, or `null`. */
    var highlightedKey: K? by mutableStateOf(null)
        internal set

    /** True when the user has scrolled away from the edge (e.g. away from bottom in chat). */
    var isUserScrolledAwayFromTail: Boolean by mutableStateOf(false)
        internal set

    internal var currentItems: List<Item> = emptyList()
    internal var currentKeyExtractor: ((Item) -> K)? = null
    internal var currentLazyIndexMapper: ((K, List<Item>) -> Int?) = { key, list ->
        val extract = currentKeyExtractor
        if (extract == null) null else list.indexOfFirst { extract(it) == key }.takeIf { it >= 0 }
    }
}

/**
 * Lightweight preview/stub helper for creating a [WindowPagingListState] inside `@Preview`
 * composables without instantiating a [WindowPagingEngine].
 */
@Composable
fun <Item, K : Comparable<K>> rememberPreviewWindowPagingListState(
    lazyListState: LazyListState = rememberLazyListState(),
    displayOrder: DisplayOrder = DisplayOrder.ASCENDING,
    prefetchDistance: Int = 8,
    highlightedKey: K? = null,
): WindowPagingListState<Item, K> = remember(lazyListState, displayOrder, prefetchDistance, highlightedKey) {
    WindowPagingListState<Item, K>(
        lazyListState = lazyListState,
        displayOrder = displayOrder,
        prefetchDistance = prefetchDistance,
    ).apply {
        this.highlightedKey = highlightedKey
    }
}

/**
 * Creates and remembers a [WindowPagingListState] bound to [engine].
 *
 * @param engine The active [WindowPagingEngine].
 * @param keyExtractor Stable key extractor matching the `key = { ... }` passed to `LazyColumn.items`.
 * @param lazyIndexOfKey Optional mapper converting a target item key [K] to its actual index inside
 * `LazyColumn` when headers, date separators, or footers offset item indices. Defaults to direct index lookup.
 * @param reverseLayout Whether the host `LazyColumn` uses `reverseLayout = true` (typical for chat).
 * @param highlightDurationMillis How long a jumped-to item stays highlighted.
 * @param jumpViewportOffset Fraction of viewport height (or fixed pixels) used to position jumped items away from edges.
 */
@Composable
fun <Item, K : Comparable<K>, O : Comparable<O>> rememberWindowPagingListState(
    engine: WindowPagingEngine<Item, K, O>,
    keyExtractor: (Item) -> K,
    lazyListState: LazyListState = rememberLazyListState(),
    reverseLayout: Boolean = engine.config.displayOrder == DisplayOrder.DESCENDING,
    highlightDurationMillis: Long = 1800L,
    lazyIndexOfKey: (key: K, items: List<Item>) -> Int? = { key, items ->
        items.indexOfFirst { keyExtractor(it) == key }.takeIf { it >= 0 }
    },
): WindowPagingListState<Item, K> {
    val config = engine.config
    val state = remember(engine, lazyListState, config.displayOrder, config.prefetchDistance) {
        WindowPagingListState<Item, K>(
            lazyListState = lazyListState,
            displayOrder = config.displayOrder,
            prefetchDistance = config.prefetchDistance,
        )
    }

    val currentKeyExtractor by rememberUpdatedState(keyExtractor)
    val currentLazyIndexOfKey by rememberUpdatedState(lazyIndexOfKey)

    var latestItems by remember(engine) { mutableStateOf<List<Item>>(emptyList()) }
    var latestIsAtLiveTail by remember(engine) { mutableStateOf(false) }
    var isSettlingJump by remember(engine) { mutableStateOf(false) }
    var lastObservedEpoch by remember(engine) { mutableStateOf(0L) }

    LaunchedEffect(engine) {
        engine.snapshot.collect { snap ->
            val previousItems = latestItems
            val newItems = snap.items

            if (snap.loadStates.jump is LoadState.Loading ||
                (snap.epoch > lastObservedEpoch && snap.windowState.anchorMode == AnchorMode.AROUND)
            ) {
                isSettlingJump = true
            }
            lastObservedEpoch = snap.epoch

            // Live-tail pinning: if user was looking right at the live edge (index 0) in reverse chat
            // and new items prepended at index 0, snap cleanly back to index 0 without pushing the tail down.
            if (previousItems.isNotEmpty() && newItems.isNotEmpty()) {
                val prevFirstKey = currentKeyExtractor(previousItems.first())
                val newFirstKey = currentKeyExtractor(newItems.first())
                if (prevFirstKey != newFirstKey) {
                    val wasAtIndexZero = lazyListState.firstVisibleItemIndex == 0 &&
                        lazyListState.firstVisibleItemScrollOffset == 0
                    if (snap.isAtLiveTail && config.displayOrder == DisplayOrder.DESCENDING && wasAtIndexZero) {
                        lazyListState.requestScrollToItem(0, 0)
                    } else if (!snap.isAtLiveTail && !reverseLayout && wasAtIndexZero) {
                        val shiftedIndex = newItems.indexOfFirst { currentKeyExtractor(it) == prevFirstKey }
                        if (shiftedIndex > 0) {
                            lazyListState.requestScrollToItem(shiftedIndex, 0)
                        }
                    }
                }
            }

            latestItems = newItems
            latestIsAtLiveTail = snap.isAtLiveTail
            state.currentItems = newItems
            state.currentKeyExtractor = currentKeyExtractor
            state.currentLazyIndexMapper = currentLazyIndexOfKey
        }
    }

    // Track whether user scrolled away from the leading/live-tail edge
    LaunchedEffect(lazyListState, latestIsAtLiveTail) {
        snapshotFlow {
            val atEdgeZero = lazyListState.firstVisibleItemIndex == 0 &&
                lazyListState.firstVisibleItemScrollOffset < 48
            !latestIsAtLiveTail || !atEdgeZero
        }
            .distinctUntilChanged()
            .collect { scrolledAway ->
                state.isUserScrolledAwayFromTail = scrolledAway
            }
    }

    // Bidirectional prefetch observation via snapshotFlow (zero Composition-phase reads).
    // Suppressed while a jump-to-item navigation is settling so pre-jump scroll positions never
    // trigger spurious fetches or shift indices mid-scroll.
    LaunchedEffect(engine, lazyListState, config.displayOrder, config.prefetchDistance) {
        snapshotFlow {
            if (isSettlingJump) return@snapshotFlow null
            val items = latestItems
            if (items.isEmpty()) return@snapshotFlow null
            val layoutInfo = lazyListState.layoutInfo
            val visible = layoutInfo.visibleItemsInfo
            if (visible.isEmpty()) return@snapshotFlow null

            val keySetToIndex = HashMap<Any, Int>(items.size)
            items.forEachIndexed { idx, item -> keySetToIndex[currentKeyExtractor(item)] = idx }

            var minItemIdx = Int.MAX_VALUE
            var maxItemIdx = Int.MIN_VALUE
            for (info in visible) {
                val mappedIdx = keySetToIndex[info.key]
                if (mappedIdx != null) {
                    if (mappedIdx < minItemIdx) minItemIdx = mappedIdx
                    if (mappedIdx > maxItemIdx) maxItemIdx = mappedIdx
                }
            }
            if (minItemIdx == Int.MAX_VALUE) return@snapshotFlow null

            val nearStart = minItemIdx <= config.prefetchDistance
            val nearEnd = maxItemIdx >= (items.lastIndex - config.prefetchDistance).coerceAtLeast(0)

            val needPrevious = when (config.displayOrder) {
                DisplayOrder.ASCENDING -> nearStart
                DisplayOrder.DESCENDING -> nearEnd
            }
            val needNext = when (config.displayOrder) {
                DisplayOrder.ASCENDING -> nearEnd
                DisplayOrder.DESCENDING -> nearStart
            }
            PrefetchTrigger(needPrevious = needPrevious, needNext = needNext, totalCount = items.size)
        }
            .filterNotNull()
            .distinctUntilChanged()
            .collect { trigger ->
                if (trigger.needPrevious) {
                    launch { engine.loadMore(PagingDirection.PREVIOUS) }
                }
                if (trigger.needNext) {
                    launch { engine.loadMore(PagingDirection.NEXT) }
                }
            }
    }

    // Handle one-shot JumpEffect events: wait for target key + layout commit, lock onto target key, highlight
    LaunchedEffect(engine, lazyListState) {
        engine.jumpEffects.collect { effect ->
            when (effect) {
                is JumpEffect.JumpFailed -> {
                    isSettlingJump = false
                }

                is JumpEffect.ScrollToTarget -> {
                    isSettlingJump = true
                    try {
                        val itemsNow = if (latestItems.any { currentKeyExtractor(it) == effect.targetKey }) {
                            latestItems
                        } else {
                            snapshotFlow { latestItems }
                                .first { list -> list.any { currentKeyExtractor(it) == effect.targetKey } }
                        }

                        // Let LazyColumn commit the new item list into layoutInfo before scrolling
                        val itemKeysNow = itemsNow.mapTo(HashSet(itemsNow.size), currentKeyExtractor)
                        withFrameNanos {}
                        withTimeoutOrNull(250L) {
                            snapshotFlow {
                                val layout = lazyListState.layoutInfo
                                layout.totalItemsCount >= itemsNow.size &&
                                    layout.visibleItemsInfo.any { it.key in itemKeysNow }
                            }.first { it }
                        }

                        val targetLazyIndex = currentLazyIndexOfKey(effect.targetKey, latestItems)
                            ?: return@collect

                        if (effect.inActiveWindow && effect.animate) {
                            lazyListState.animateScrollToItem(targetLazyIndex, 0)
                        } else {
                            val visibleCount = lazyListState.layoutInfo.visibleItemsInfo.size
                            val lastIdx = (lazyListState.layoutInfo.totalItemsCount - 1).coerceAtLeast(0)
                            val nearEdge = targetLazyIndex <= 1 || targetLazyIndex >= lastIdx - 1
                            val desiredIndex = if (!nearEdge && visibleCount > 2) {
                                (targetLazyIndex - visibleCount / 2).coerceAtLeast(0)
                            } else {
                                targetLazyIndex
                            }
                            lazyListState.scrollToItem(desiredIndex, 0)
                            withFrameNanos {}
                            val isVisible = lazyListState.layoutInfo.visibleItemsInfo.any { it.key == effect.targetKey }
                            if (!isVisible) {
                                lazyListState.scrollToItem(targetLazyIndex, 0)
                            }
                        }

                        // Verify target key did not shift during scroll (e.g. from live-tail arrival)
                        withFrameNanos {}
                        val verifiedIndex = currentLazyIndexOfKey(effect.targetKey, latestItems)
                        if (verifiedIndex != null &&
                            lazyListState.layoutInfo.visibleItemsInfo.none { it.key == effect.targetKey }
                        ) {
                            lazyListState.scrollToItem(verifiedIndex, 0)
                            withFrameNanos {}
                        }

                        if (effect.highlight) {
                            state.highlightedKey = effect.targetKey
                            launch {
                                delay(highlightDurationMillis)
                                if (state.highlightedKey == effect.targetKey) {
                                    state.highlightedKey = null
                                }
                            }
                        }
                    } catch (ce: CancellationException) {
                        throw ce
                    } finally {
                        isSettlingJump = false
                    }
                }
            }
        }
    }

    return state
}

private data class PrefetchTrigger(
    val needPrevious: Boolean,
    val needNext: Boolean,
    val totalCount: Int,
)
