package ir.ahe.abbas.windowpaging.compose

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import ir.ahe.abbas.windowpaging.core.engine.WindowPagingEngine
import ir.ahe.abbas.windowpaging.core.model.DisplayOrder
import ir.ahe.abbas.windowpaging.core.model.JumpEffect
import ir.ahe.abbas.windowpaging.core.model.PagingDirection
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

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

    var latestItems by remember(engine) { mutableStateOf<List<Item>>(emptyList()) }
    var latestIsAtLiveTail by remember(engine) { mutableStateOf(false) }

    LaunchedEffect(engine) {
        engine.snapshot.collect { snap ->
            val previousItems = latestItems
            val newItems = snap.items

            // Live-tail pinning: if user was looking right at the live edge (index 0) in reverse chat
            // and new items prepended at index 0, snap cleanly back to index 0 without pushing the tail down.
            if (previousItems.isNotEmpty() && newItems.isNotEmpty()) {
                val prevFirstKey = keyExtractor(previousItems.first())
                val newFirstKey = keyExtractor(newItems.first())
                if (prevFirstKey != newFirstKey) {
                    val wasAtIndexZero = lazyListState.firstVisibleItemIndex == 0 &&
                        lazyListState.firstVisibleItemScrollOffset == 0
                    if (snap.isAtLiveTail && config.displayOrder == DisplayOrder.DESCENDING && wasAtIndexZero) {
                        lazyListState.requestScrollToItem(0, 0)
                    } else if (!snap.isAtLiveTail && !reverseLayout && wasAtIndexZero) {
                        val shiftedIndex = newItems.indexOfFirst { keyExtractor(it) == prevFirstKey }
                        if (shiftedIndex > 0) {
                            lazyListState.requestScrollToItem(shiftedIndex, 0)
                        }
                    }
                }
            }

            latestItems = newItems
            latestIsAtLiveTail = snap.isAtLiveTail
            state.currentItems = newItems
            state.currentKeyExtractor = keyExtractor
            state.currentLazyIndexMapper = lazyIndexOfKey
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

    // Bidirectional prefetch observation via snapshotFlow (zero Composition-phase reads)
    LaunchedEffect(engine, lazyListState, config.displayOrder, config.prefetchDistance) {
        snapshotFlow {
            val items = latestItems
            if (items.isEmpty()) return@snapshotFlow null
            val layoutInfo = lazyListState.layoutInfo
            val visible = layoutInfo.visibleItemsInfo
            if (visible.isEmpty()) return@snapshotFlow null

            val keySetToIndex = HashMap<Any, Int>(items.size)
            items.forEachIndexed { idx, item -> keySetToIndex[keyExtractor(item)] = idx }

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

    // Handle one-shot JumpEffect events: wait until target key is present, scroll cleanly, highlight
    LaunchedEffect(engine, lazyListState) {
        engine.jumpEffects.collect { effect ->
            if (effect is JumpEffect.ScrollToTarget) {
                // Ensure the latest snapshot containing targetKey has propagated into latestItems
                val itemsNow = if (latestItems.any { keyExtractor(it) == effect.targetKey }) {
                    latestItems
                } else {
                    snapshotFlow { latestItems }
                        .first { list -> list.any { keyExtractor(it) == effect.targetKey } }
                }
                val targetLazyIndex = lazyIndexOfKey(effect.targetKey, itemsNow) ?: return@collect
                val viewportHeight = lazyListState.layoutInfo.viewportSize.height
                // Center target comfortably in the middle third of the viewport when height is known
                val centerOffset = if (viewportHeight > 0) -(viewportHeight / 3) else 0

                if (effect.animate) {
                    lazyListState.animateScrollToItem(targetLazyIndex, centerOffset)
                } else {
                    lazyListState.requestScrollToItem(targetLazyIndex, centerOffset)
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
