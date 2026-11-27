package ir.ahe.abbas.windowpaging.core

import ir.ahe.abbas.windowpaging.core.engine.WindowPagingEngine
import ir.ahe.abbas.windowpaging.core.engine.WindowPagingEngineFactory
import ir.ahe.abbas.windowpaging.core.model.AnchorMode
import ir.ahe.abbas.windowpaging.core.model.DisplayOrder
import ir.ahe.abbas.windowpaging.core.model.ItemAdapter
import ir.ahe.abbas.windowpaging.core.model.JumpEffect
import ir.ahe.abbas.windowpaging.core.model.LoadState
import ir.ahe.abbas.windowpaging.core.model.PagingDirection
import ir.ahe.abbas.windowpaging.core.model.WindowConfig
import ir.ahe.abbas.windowpaging.core.port.JumpResolutionTier
import ir.ahe.abbas.windowpaging.testing.FakeRemoteWindowFetcher
import ir.ahe.abbas.windowpaging.testing.InMemoryWindowStore
import ir.ahe.abbas.windowpaging.testing.RecordingDiagnostics
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
class WindowPagingEngineTest {

    data class TestMessage(
        val id: String,
        val seq: Long,
        val text: String,
        val status: String = "SENT",
    )

    private val adapter = object : ItemAdapter<TestMessage, String, Long> {
        override fun keyOf(item: TestMessage): String = item.id
        override fun orderOf(item: TestMessage): Long = item.seq
    }

    private fun buildDataset(count: Int = 1000): List<TestMessage> =
        (1..count).map { TestMessage(id = "msg-$it", seq = it.toLong(), text = "Message #$it") }

    private fun TestScope.createEngine(
        dataset: List<TestMessage> = buildDataset(1000),
        config: WindowConfig = WindowConfig(
            initialSize = 30,
            stepSize = 30,
            maxWindow = 90,
            prefetchDistance = 10,
            jumpHalfWindow = 20,
            displayOrder = DisplayOrder.DESCENDING,
            defaultAnchorMode = AnchorMode.TAIL,
        ),
    ): Triple<WindowPagingEngine<TestMessage, String, Long>, InMemoryWindowStore<TestMessage, String, Long>, FakeRemoteWindowFetcher<TestMessage, String, Long>> {
        val store = InMemoryWindowStore(adapter)
        val remote = FakeRemoteWindowFetcher(dataset, adapter)
        val dispatcher = StandardTestDispatcher(testScheduler)
        val engine = WindowPagingEngineFactory.create(
            scope = backgroundScope,
            config = config,
            adapter = adapter,
            localStore = store,
            remoteFetcher = remote,
            ioDispatcher = dispatcher,
        )
        return Triple(engine, store, remote)
    }

    private fun TestScope.settle() {
        testScheduler.runCurrent()
        testScheduler.advanceUntilIdle()
    }

    @Test
    fun `initial load in TAIL mode loads latest items in DESCENDING order`() = runTest {
        val (engine, store, remote) = createEngine()

        engine.start()
        settle()

        val snap = engine.snapshot.value
        assertEquals(30, snap.items.size)
        assertEquals("msg-1000", snap.items.first().id)
        assertEquals("msg-971", snap.items.last().id)
        assertTrue(snap.isAtLiveTail)
        assertEquals(0, snap.unreadTailCount)
        assertEquals(30, store.totalCachedCount())
        assertEquals(1, remote.recordedRequests.size)
    }

    @Test
    fun `window expands to maxWindow then slides while keeping bounded memory`() = runTest {
        val (engine, store, _) = createEngine()
        engine.start()
        settle()

        // 30 -> 60
        engine.loadMore(PagingDirection.PREVIOUS)
        settle()
        assertEquals(60, engine.snapshot.value.items.size)
        assertEquals("msg-1000", engine.snapshot.value.items.first().id)
        assertEquals("msg-941", engine.snapshot.value.items.last().id)

        // 60 -> 90 (maxWindow)
        engine.loadMore(PagingDirection.PREVIOUS)
        settle()
        assertEquals(90, engine.snapshot.value.items.size)
        assertTrue(engine.snapshot.value.isSliding)
        assertEquals("msg-1000", engine.snapshot.value.items.first().id)
        assertEquals("msg-911", engine.snapshot.value.items.last().id)

        // Slide backward: [881..970], memory stays capped at 90!
        engine.loadMore(PagingDirection.PREVIOUS)
        settle()
        val slidSnap = engine.snapshot.value
        assertEquals(90, slidSnap.items.size)
        assertEquals("msg-970", slidSnap.items.first().id)
        assertEquals("msg-881", slidSnap.items.last().id)
        assertFalse(slidSnap.isAtLiveTail)
        assertEquals(30, slidSnap.unreadTailCount)
        assertEquals(120, store.totalCachedCount())
    }

    @Test
    fun `intelligent call control skips remote fetch when local SSOT already holds window`() = runTest {
        val store = InMemoryWindowStore(adapter)
        val remote = FakeRemoteWindowFetcher(buildDataset(1000), adapter)
        val diagnostics = RecordingDiagnostics<String, Long>()
        val dispatcher = StandardTestDispatcher(testScheduler)
        val engine = WindowPagingEngineFactory.create(
            scope = backgroundScope,
            config = WindowConfig(
                initialSize = 30,
                stepSize = 30,
                maxWindow = 90,
                prefetchDistance = 10,
                jumpHalfWindow = 20,
                displayOrder = DisplayOrder.DESCENDING,
                defaultAnchorMode = AnchorMode.TAIL,
            ),
            adapter = adapter,
            localStore = store,
            remoteFetcher = remote,
            diagnostics = diagnostics,
            ioDispatcher = dispatcher,
        )

        engine.start()
        settle()
        repeat(3) {
            engine.loadMore(PagingDirection.PREVIOUS)
            settle()
        }
        // Now at [881..970], cached locally [881..1000]
        val fetchesBeforeScrollBack = remote.recordedRequests.size

        // Scroll NEXT back toward 1000 — 30 items [971..1000] are already cached locally in tail segment!
        engine.loadMore(PagingDirection.NEXT)
        settle()

        assertEquals(fetchesBeforeScrollBack, remote.recordedRequests.size)
        assertTrue(diagnostics.localCacheHits >= 1)
        assertEquals("msg-1000", engine.snapshot.value.items.first().id)
        assertEquals("msg-911", engine.snapshot.value.items.last().id)
        assertTrue(engine.snapshot.value.isAtLiveTail)
    }

    @Test
    fun `jumpTo missing item fetches centered window, isolates gaps, and resolves across all 3 tiers`() = runTest {
        val store = InMemoryWindowStore(adapter)
        val remote = FakeRemoteWindowFetcher(buildDataset(1000), adapter)
        val diagnostics = RecordingDiagnostics<String, Long>()
        val dispatcher = StandardTestDispatcher(testScheduler)
        val engine = WindowPagingEngineFactory.create(
            scope = backgroundScope,
            config = WindowConfig(
                initialSize = 30,
                stepSize = 30,
                maxWindow = 90,
                prefetchDistance = 10,
                jumpHalfWindow = 20,
                displayOrder = DisplayOrder.DESCENDING,
                defaultAnchorMode = AnchorMode.TAIL,
            ),
            adapter = adapter,
            localStore = store,
            remoteFetcher = remote,
            diagnostics = diagnostics,
            ioDispatcher = dispatcher,
        )

        engine.start()
        settle()

        // Tier 3: Jump to msg-42 (not in local DB at all!)
        val effectDeferred = async(start = CoroutineStart.UNDISPATCHED) { engine.jumpEffects.first() }
        engine.jumpTo("msg-42")
        settle()

        val effect = effectDeferred.await()
        assertTrue(effect is JumpEffect.ScrollToTarget)
        assertEquals("msg-42", effect.targetKey)

        val snapAfterJump = engine.snapshot.value
        assertEquals(41, snapAfterJump.items.size) // [22..62]
        assertEquals("msg-62", snapAfterJump.items.first().id)
        assertEquals("msg-22", snapAfterJump.items.last().id)
        // Gap isolation check: msg-971 from tail segment MUST NOT bleed into [22..62]!
        assertFalse(snapAfterJump.items.any { it.id == "msg-971" })
        assertEquals(2, store.getSegments().size)
        assertEquals(JumpResolutionTier.REMOTE_FETCH, diagnostics.jumpHistory.last().second)

        // Tier 1: Jump to msg-50 (already in active window) -> 0 network calls
        val fetchesBeforeTier1 = remote.recordedRequests.size
        val tier1Deferred = async(start = CoroutineStart.UNDISPATCHED) { engine.jumpEffects.first() }
        engine.jumpTo("msg-50")
        settle()
        assertEquals("msg-50", tier1Deferred.await().targetKey)
        assertEquals(fetchesBeforeTier1, remote.recordedRequests.size)
        assertEquals(JumpResolutionTier.IN_ACTIVE_WINDOW, diagnostics.jumpHistory.last().second)

        // Tier 2: Jump to msg-985 (in tail segment locally, not in active window) -> 0 network calls!
        val fetchesBeforeTier2 = remote.recordedRequests.size
        val tier2Deferred = async(start = CoroutineStart.UNDISPATCHED) { engine.jumpEffects.first() }
        engine.jumpTo("msg-985")
        settle()
        assertEquals("msg-985", tier2Deferred.await().targetKey)
        assertEquals(fetchesBeforeTier2, remote.recordedRequests.size)
        assertTrue(engine.snapshot.value.items.any { it.id == "msg-985" })
        assertEquals(JumpResolutionTier.LOCAL_SSOT, diagnostics.jumpHistory.last().second)
    }

    @Test
    fun `scrolling across gap merges disconnected segments automatically`() = runTest {
        val (engine, store, _) = createEngine(
            config = WindowConfig(
                initialSize = 30,
                stepSize = 30,
                maxWindow = 120,
                prefetchDistance = 5,
                jumpHalfWindow = 15,
                displayOrder = DisplayOrder.DESCENDING,
                defaultAnchorMode = AnchorMode.TAIL,
            )
        )
        engine.start()
        settle() // tail segment [971..1000]

        // Jump to msg-950 -> creates [935..965] (disjoint from [971..1000])
        engine.jumpTo("msg-950")
        settle()
        assertEquals(2, store.getSegments().size)

        // Scroll NEXT -> fetches [966..995] which overlaps [971..1000] -> segments merge into ONE!
        engine.loadMore(PagingDirection.NEXT)
        settle()

        assertEquals(1, store.getSegments().size)
        val merged = store.getSegments().single()
        assertEquals(935L, merged.minCursor.order)
        assertEquals(1000L, merged.maxCursor.order)
        assertTrue(merged.isLiveTail)
    }

    @Test
    fun `live incoming items appear immediately when at live tail and count unread when away`() = runTest {
        val (engine, _, _) = createEngine()
        engine.start()
        settle()

        // User is at live tail -> live incoming message appears immediately at index 0
        engine.upsertLiveItems(listOf(TestMessage("msg-1001", 1001L, "Live msg 1")))
        settle()
        assertEquals("msg-1001", engine.snapshot.value.items.first().id)
        assertTrue(engine.snapshot.value.isAtLiveTail)
        assertEquals(0, engine.snapshot.value.unreadTailCount)

        // Jump away to msg-42 -> live message must NOT disrupt window, unread count increases
        engine.jumpTo("msg-42")
        settle()
        val countBeforeLive = engine.snapshot.value.unreadTailCount
        engine.upsertLiveItems(listOf(TestMessage("msg-1002", 1002L, "Live msg 2")))
        settle()

        assertEquals(41, engine.snapshot.value.items.size)
        assertFalse(engine.snapshot.value.isAtLiveTail)
        assertEquals(countBeforeLive + 1, engine.snapshot.value.unreadTailCount)

        // Jump to latest returns directly to live tail including msg-1002
        engine.jumpToLatest()
        settle()
        assertTrue(engine.snapshot.value.isAtLiveTail)
        assertEquals("msg-1002", engine.snapshot.value.items.first().id)
    }

    @Test
    fun `in-place SSOT update updates item without network fetch or window reset`() = runTest {
        val (engine, store, remote) = createEngine()
        engine.start()
        settle()
        val fetchesAfterStart = remote.recordedRequests.size

        store.updateItemInPlace(TestMessage("msg-999", 999L, "Edited text", status = "READ"))
        settle()

        assertEquals(fetchesAfterStart, remote.recordedRequests.size)
        val updated = engine.snapshot.value.items.first { it.id == "msg-999" }
        assertEquals("Edited text", updated.text)
        assertEquals("READ", updated.status)
    }

    @Test
    fun `remote failure preserves window without shrinking and recovers on retry`() = runTest {
        val (engine, _, remote) = createEngine()
        engine.start()
        settle()

        remote.nextError = IOException("Offline")
        engine.loadMore(PagingDirection.PREVIOUS)
        settle()

        // Window stays at 30 items; error state exposed
        assertEquals(30, engine.snapshot.value.items.size)
        assertTrue(engine.snapshot.value.loadStates.previous is LoadState.Error)

        // Auto-trigger while in Error does NOT hammer remote
        val requestsWhileErrored = remote.recordedRequests.size
        engine.loadMore(PagingDirection.PREVIOUS, isUserRetry = false)
        settle()
        assertEquals(requestsWhileErrored, remote.recordedRequests.size)

        // Explicit retry recovers cleanly
        engine.retry(PagingDirection.PREVIOUS)
        settle()
        assertEquals(60, engine.snapshot.value.items.size)
        assertTrue(engine.snapshot.value.loadStates.previous is LoadState.Idle)
    }

    @Test
    fun `jumpTo invalidates epoch and discards slow in-flight directional fetch`() = runTest {
        val (engine, _, remote) = createEngine()
        engine.start()
        settle()

        remote.simulatedDelayMs = 500L
        val loadJob = launch { engine.loadMore(PagingDirection.PREVIOUS) }
        advanceTimeBy(100L) // Previous fetch is now mid-flight
        testScheduler.runCurrent()

        remote.simulatedDelayMs = 0L
        engine.jumpTo("msg-42")
        settle()
        loadJob.join()

        // Active window MUST remain centered on msg-42, unaffected by pre-jump fetch
        assertTrue(engine.snapshot.value.items.any { it.id == "msg-42" })
        assertEquals("msg-62", engine.snapshot.value.items.first().id)
        assertEquals("msg-22", engine.snapshot.value.items.last().id)
    }

    @Test
    fun `warm restart renders cached SSOT offline then syncs overnight gap cleanly`() = runTest {
        val store = InMemoryWindowStore(adapter)
        val remote = FakeRemoteWindowFetcher(buildDataset(1000), adapter)
        val dispatcher = StandardTestDispatcher(testScheduler)
        val config = WindowConfig(
            initialSize = 30,
            stepSize = 30,
            maxWindow = 90,
            prefetchDistance = 10,
            jumpHalfWindow = 20,
            displayOrder = DisplayOrder.DESCENDING,
            defaultAnchorMode = AnchorMode.TAIL,
        )

        // Session 1: caches [971..1000]
        val engine1 = WindowPagingEngineFactory.create(
            scope = backgroundScope,
            config = config,
            adapter = adapter,
            localStore = store,
            remoteFetcher = remote,
            ioDispatcher = dispatcher,
        )
        engine1.start()
        settle()
        assertEquals("msg-1000", engine1.snapshot.value.items.first().id)

        // Overnight, 50 new messages arrive on server [1001..1050]
        remote.appendServerItems((1001..1050).map { TestMessage("msg-$it", it.toLong(), "Overnight #$it") })

        // Session 2: offline-first start without remote sync displays [971..1000] in 0ms
        val fetchesBeforeWarmOffline = remote.recordedRequests.size
        val engine2Offline = WindowPagingEngineFactory.create(
            scope = backgroundScope,
            config = config,
            adapter = adapter,
            localStore = store,
            remoteFetcher = remote,
            ioDispatcher = dispatcher,
        )
        engine2Offline.start(syncWithRemoteIfCached = false)
        settle()
        assertEquals(fetchesBeforeWarmOffline, remote.recordedRequests.size)
        assertEquals("msg-1000", engine2Offline.snapshot.value.items.first().id)

        // Session 3: online warm start renders cache and syncs [1021..1050] as new disjoint live tail
        val engine3Online = WindowPagingEngineFactory.create(
            scope = backgroundScope,
            config = config,
            adapter = adapter,
            localStore = store,
            remoteFetcher = remote,
            ioDispatcher = dispatcher,
        )
        engine3Online.start(syncWithRemoteIfCached = true)
        settle()
        assertEquals("msg-1050", engine3Online.snapshot.value.items.first().id)
        assertEquals(2, store.getSegments().size)

        // Scrolling backward past 1021 fetches [991..1020] and bridges overnight gap automatically!
        engine3Online.loadMore(PagingDirection.PREVIOUS)
        settle()
        assertEquals(1, store.getSegments().size)
        assertEquals(971L, store.getSegments().single().minCursor.order)
        assertEquals(1050L, store.getSegments().single().maxCursor.order)
    }

    @Test
    fun `jumpTo boundary item 1 emits cross-window effect and keeps boundary anchored`() = runTest {
        val (engine, _, _) = createEngine(
            config = WindowConfig(
                initialSize = 30,
                stepSize = 30,
                maxWindow = 120,
                prefetchDistance = 8,
                jumpHalfWindow = 25,
                displayOrder = DisplayOrder.DESCENDING,
                defaultAnchorMode = AnchorMode.TAIL,
            )
        )
        engine.start()
        settle()

        val effectDeferred = async(start = CoroutineStart.UNDISPATCHED) { engine.jumpEffects.first() }
        engine.jumpTo("msg-1")
        settle()

        val effect = effectDeferred.await() as JumpEffect.ScrollToTarget
        assertEquals("msg-1", effect.targetKey)
        assertFalse(effect.inActiveWindow)

        val snap = engine.snapshot.value
        assertEquals(26, snap.items.size) // [#26 .. #1]
        assertEquals("msg-26", snap.items.first().id)
        assertEquals("msg-1", snap.items.last().id)
        assertFalse(snap.hasMorePrevious)
        assertTrue(snap.hasMoreNext)
    }
}
