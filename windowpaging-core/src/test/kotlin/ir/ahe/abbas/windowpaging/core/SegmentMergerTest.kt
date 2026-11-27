package ir.ahe.abbas.windowpaging.core

import ir.ahe.abbas.windowpaging.core.model.OrderedCursor
import ir.ahe.abbas.windowpaging.core.model.SyncSegment
import ir.ahe.abbas.windowpaging.core.segment.SegmentMerger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SegmentMergerTest {

    private fun seg(
        id: String,
        min: Long,
        max: Long,
        hasMoreBefore: Boolean = true,
        hasMoreAfter: Boolean = true,
        isLiveTail: Boolean = false,
    ) = SyncSegment(
        segmentId = id,
        minCursor = OrderedCursor(min, "m-$min"),
        maxCursor = OrderedCursor(max, "m-$max"),
        hasMoreBefore = hasMoreBefore,
        hasMoreAfter = hasMoreAfter,
        isLiveTail = isLiveTail,
    )

    @Test
    fun `disjoint segments remain separate and sorted`() {
        val tail = seg("tail", 900, 1000, hasMoreBefore = true, hasMoreAfter = false, isLiveTail = true)
        val jumped = seg("jump", 20, 60, hasMoreBefore = true, hasMoreAfter = true, isLiveTail = false)

        val result = SegmentMerger.merge(listOf(tail), jumped)

        assertEquals(2, result.segments.size)
        assertEquals("jump", result.segments[0].segmentId)
        assertEquals("tail", result.segments[1].segmentId)
        assertFalse(result.segments[0].isLiveTail)
        assertTrue(result.segments[1].isLiveTail)
    }

    @Test
    fun `overlapping segments collapse into one and preserve live tail`() {
        val tail = seg("tail", 900, 1000, hasMoreBefore = true, hasMoreAfter = false, isLiveTail = true)
        val bridge = seg("bridge", 850, 910, hasMoreBefore = true, hasMoreAfter = true, isLiveTail = false)

        val result = SegmentMerger.merge(listOf(tail), bridge)

        assertEquals(1, result.segments.size)
        val merged = result.segments.single()
        assertEquals("tail", merged.segmentId)
        assertEquals(850L, merged.minCursor.order)
        assertEquals(1000L, merged.maxCursor.order)
        assertTrue(merged.hasMoreBefore)
        assertFalse(merged.hasMoreAfter)
        assertTrue(merged.isLiveTail)
    }

    @Test
    fun `touching boundary cursor merges seamlessly`() {
        val left = seg("left", 100, 150, hasMoreBefore = false, hasMoreAfter = true)
        val right = seg("right", 150, 200, hasMoreBefore = true, hasMoreAfter = false, isLiveTail = true)

        val result = SegmentMerger.merge(listOf(left), right)

        assertEquals(1, result.segments.size)
        val merged = result.segments.single()
        assertEquals(100L, merged.minCursor.order)
        assertEquals(200L, merged.maxCursor.order)
        assertFalse(merged.hasMoreBefore)
        assertFalse(merged.hasMoreAfter)
        assertTrue(merged.isLiveTail)
    }

    @Test
    fun `newer disjoint live tail demotes stale live tail and marks gap after`() {
        val staleTail = seg("old-tail", 900, 1000, hasMoreBefore = true, hasMoreAfter = false, isLiveTail = true)
        val freshTail = seg("new-tail", 1050, 1080, hasMoreBefore = true, hasMoreAfter = false, isLiveTail = true)

        val result = SegmentMerger.merge(listOf(staleTail), freshTail)

        assertEquals(2, result.segments.size)
        val old = result.segments[0]
        val fresh = result.segments[1]
        assertFalse(old.isLiveTail)
        assertTrue(old.hasMoreAfter)
        assertTrue(fresh.isLiveTail)
        assertFalse(fresh.hasMoreAfter)
        assertEquals("new-tail", SegmentMerger.findLiveTail(result.segments)?.segmentId)
    }
}
