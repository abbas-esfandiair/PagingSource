package ir.ahe.abbas.windowpaging.compose

import ir.ahe.abbas.windowpaging.core.model.AnchorMode
import ir.ahe.abbas.windowpaging.core.model.DisplayOrder
import ir.ahe.abbas.windowpaging.core.model.LoadState
import ir.ahe.abbas.windowpaging.core.model.LoadStates
import ir.ahe.abbas.windowpaging.core.model.OrderedCursor
import ir.ahe.abbas.windowpaging.core.model.SyncSegment
import ir.ahe.abbas.windowpaging.core.model.WindowConfig
import ir.ahe.abbas.windowpaging.core.model.WindowSnapshot
import ir.ahe.abbas.windowpaging.core.model.WindowState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WindowComposeStateTest {

    @Test
    fun `toUiState maps snapshot and error messages into stable Compose models`() {
        val seg = SyncSegment(
            segmentId = "seg-1",
            minCursor = OrderedCursor(1L, "k1"),
            maxCursor = OrderedCursor(10L, "k10"),
            hasMoreBefore = true,
            hasMoreAfter = false,
            isLiveTail = true,
        )
        val snap = WindowSnapshot(
            items = listOf("a", "b"),
            canonicalCursors = listOf(OrderedCursor(1L, "k1"), OrderedCursor(10L, "k10")),
            windowState = WindowState.initial<String, Long>(
                WindowConfig(displayOrder = DisplayOrder.DESCENDING, defaultAnchorMode = AnchorMode.TAIL),
                segmentId = "seg-1",
            ),
            activeSegment = seg,
            loadStates = LoadStates(
                previous = LoadState.Error(IllegalStateException("Timeout")),
                next = LoadState.EndReached,
            ),
            isAtLiveTail = true,
            unreadTailCount = 0,
            epoch = 3L,
        )

        val ui = snap.toUiState()

        assertEquals(listOf("a", "b"), ui.items)
        assertTrue(ui.loadStates.previous is UiLoadState.Error)
        assertEquals("Timeout", (ui.loadStates.previous as UiLoadState.Error).message)
        assertEquals(UiLoadState.EndReached, ui.loadStates.next)
        assertTrue(ui.isAtLiveTail)
        assertFalse(ui.isSliding)
        assertEquals("seg-1", ui.activeSegmentId)
        assertEquals(3L, ui.epoch)
    }
}
