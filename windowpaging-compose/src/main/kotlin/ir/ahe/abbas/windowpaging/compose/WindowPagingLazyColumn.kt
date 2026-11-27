package ir.ahe.abbas.windowpaging.compose

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/**
 * Convenience Jetpack Compose [LazyColumn] pre-wired with [WindowPagingListState] and stable keys.
 *
 * Consumers needing custom item groupings (e.g. date headers or mixed layouts) can use standard
 * [LazyColumn] directly with `listState.lazyListState` and `items(..., key = ...)` without any
 * lock-in.
 */
@Composable
fun <Item, K : Comparable<K>> WindowPagingLazyColumn(
    uiState: WindowPagingUiState<Item, K>,
    listState: WindowPagingListState<Item, K>,
    keyExtractor: (Item) -> K,
    modifier: Modifier = Modifier,
    reverseLayout: Boolean = false,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    verticalArrangement: Arrangement.Vertical =
        if (!reverseLayout) Arrangement.Top else Arrangement.Bottom,
    horizontalAlignment: Alignment.Horizontal = Alignment.Start,
    leadingHeader: (LazyListScope.() -> Unit)? = null,
    trailingFooter: (LazyListScope.() -> Unit)? = null,
    itemContent: @Composable LazyItemScope.(item: Item, isHighlighted: Boolean) -> Unit,
) {
    LazyColumn(
        state = listState.lazyListState,
        modifier = modifier,
        reverseLayout = reverseLayout,
        contentPadding = contentPadding,
        verticalArrangement = verticalArrangement,
        horizontalAlignment = horizontalAlignment,
    ) {
        leadingHeader?.invoke(this)

        items(
            items = uiState.items,
            key = { item -> keyExtractor(item) },
        ) { item ->
            val key = keyExtractor(item)
            val isHighlighted = listState.highlightedKey == key
            itemContent(item, isHighlighted)
        }

        trailingFooter?.invoke(this)
    }
}
