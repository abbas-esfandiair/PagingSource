package ir.ahe.abbas.windowpaging.core

import ir.ahe.abbas.windowpaging.core.model.AnchorMode
import ir.ahe.abbas.windowpaging.core.model.OrderedCursor
import ir.ahe.abbas.windowpaging.core.model.PagingDirection
import ir.ahe.abbas.windowpaging.core.model.WindowConfig
import ir.ahe.abbas.windowpaging.core.model.WindowState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WindowStateTest {

    private fun cursors(range: IntRange): List<OrderedCursor<String, Long>> =
        range.map { OrderedCursor(it.toLong(), "id-$it") }

    @Test
    fun `incremental expansion from live tail keeps TAIL anchor until maxWindow`() {
        val config = WindowConfig(
            initialSize = 30,
            stepSize = 30,
            maxWindow = 90,
            defaultAnchorMode = AnchorMode.TAIL,
        )
        var state = WindowState.initial<String, Long>(config, segmentId = "tail")
        assertEquals(AnchorMode.TAIL, state.anchorMode)
        assertEquals(30, state.limit)

        state = state.calculateNextState(cursors(71..100), PagingDirection.PREVIOUS, hasMoreInDirection = true)
        assertEquals(AnchorMode.TAIL, state.anchorMode)
        assertEquals(60, state.limit)
        assertFalse(state.isSliding(60))

        state = state.calculateNextState(cursors(41..100), PagingDirection.PREVIOUS, hasMoreInDirection = true)
        assertEquals(AnchorMode.TAIL, state.anchorMode)
        assertEquals(90, state.limit)
        assertFalse(state.isSliding(60))
        assertTrue(state.isSliding(90))
    }

    @Test
    fun `sliding backward at maxWindow detaches from TAIL and shifts anchor by stepSize`() {
        val config = WindowConfig(
            initialSize = 30,
            stepSize = 30,
            maxWindow = 90,
            defaultAnchorMode = AnchorMode.TAIL,
        )
        val fullTail = WindowState.initial<String, Long>(config, "tail").copy(limit = 90)
        val currentCursors = cursors(911..1000) // 90 items

        val slid = fullTail.calculateNextState(currentCursors, PagingDirection.PREVIOUS, hasMoreInDirection = true)

        assertEquals(AnchorMode.FROM_END, slid.anchorMode)
        assertEquals(90, slid.limit)
        // 89 - 30 = 59 -> cursor 911 + 59 = 970
        assertEquals(970L, slid.anchorCursor?.order)
    }

    @Test
    fun `AROUND jump state expands symmetrically in either direction`() {
        val config = WindowConfig(
            initialSize = 20,
            stepSize = 20,
            maxWindow = 100,
            jumpHalfWindow = 15,
        )
        val anchor = OrderedCursor(500L, "id-500")
        val jumpState = WindowState.centeredAround(anchor, config, "seg-1")
        val windowCursors = cursors(485..515) // 31 items

        val expandNext = jumpState.calculateNextState(windowCursors, PagingDirection.NEXT, hasMoreInDirection = true)
        assertEquals(AnchorMode.FROM_START, expandNext.anchorMode)
        assertEquals(485L, expandNext.anchorCursor?.order)
        assertEquals(51, expandNext.limit)

        val expandPrev = jumpState.calculateNextState(windowCursors, PagingDirection.PREVIOUS, hasMoreInDirection = true)
        assertEquals(AnchorMode.FROM_END, expandPrev.anchorMode)
        assertEquals(515L, expandPrev.anchorCursor?.order)
        assertEquals(51, expandPrev.limit)
    }

    @Test
    fun `promoting back to live tail clears anchorCursor and sets TAIL mode`() {
        val state = WindowState<String, Long>(
            limit = 90,
            anchorCursor = OrderedCursor(970L, "id-970"),
            anchorMode = AnchorMode.FROM_END,
            stepSize = 30,
            maxWindow = 90,
            direction = PagingDirection.PREVIOUS,
            activeSegmentId = "tail",
        )

        val promoted = state.calculateNextState(
            orderedCursors = cursors(881..970),
            targetDirection = PagingDirection.NEXT,
            hasMoreInDirection = true,
            promoteToLiveTail = true,
        )

        assertEquals(AnchorMode.TAIL, promoted.anchorMode)
        assertNull(promoted.anchorCursor)
        assertEquals(90, promoted.limit)
    }
}
