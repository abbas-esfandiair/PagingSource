package ir.ahe.abbas.windowpaging.core.engine

import ir.ahe.abbas.windowpaging.core.model.AnchorMode
import ir.ahe.abbas.windowpaging.core.model.DisplayOrder
import ir.ahe.abbas.windowpaging.core.model.ItemAdapter
import ir.ahe.abbas.windowpaging.core.model.JumpEffect
import ir.ahe.abbas.windowpaging.core.model.LoadState
import ir.ahe.abbas.windowpaging.core.model.LoadStates
import ir.ahe.abbas.windowpaging.core.model.OrderedCursor
import ir.ahe.abbas.windowpaging.core.model.PagingDirection
import ir.ahe.abbas.windowpaging.core.model.SyncSegment
import ir.ahe.abbas.windowpaging.core.model.WindowConfig
import ir.ahe.abbas.windowpaging.core.model.WindowSnapshot
import ir.ahe.abbas.windowpaging.core.model.WindowState
import ir.ahe.abbas.windowpaging.core.port.JumpResolutionTier
import ir.ahe.abbas.windowpaging.core.port.LocalWindowReader
import ir.ahe.abbas.windowpaging.core.port.LocalWindowWriter
import ir.ahe.abbas.windowpaging.core.port.RemoteFetchRequest
import ir.ahe.abbas.windowpaging.core.port.RemoteFetchResult
import ir.ahe.abbas.windowpaging.core.port.RemoteWindowFetcher
import ir.ahe.abbas.windowpaging.core.port.WindowDiagnostics
import ir.ahe.abbas.windowpaging.core.port.WindowQuery
import ir.ahe.abbas.windowpaging.core.segment.SegmentMerger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.UUID

/**
 * High-performance offline-first Window Paging orchestrator replacing Paging3 (`PagingSource` +
 * `RemoteMediator`).
 *
 * Implements:
 * 1. **Single Source of Truth (SSOT)**: All remote/live items pass atomically through
 *    [LocalWindowWriter] and [SyncSegment] tracking before reaching UI via reactive [Flow].
 * 2. **Window Engine**: [WindowState] models active anchor, limit, direction, incremental expansion,
 *    and memory-bounded sliding (`maxWindow`).
 * 3. **Orchestration**: `flatMapLatest` stream replacement + [IntelligentFetchDecider] to skip
 *    redundant network calls whenever contiguous local data suffices + generation epochs to keep
 *    arbitrary bidirectional `jumpTo` operations race-free.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class WindowPagingEngine<Item, K : Comparable<K>, O : Comparable<O>>(
    private val scope: CoroutineScope,
    val config: WindowConfig,
    private val adapter: ItemAdapter<Item, K, O>,
    private val localReader: LocalWindowReader<Item, K, O>,
    private val localWriter: LocalWindowWriter<Item, K, O>,
    private val remoteFetcher: RemoteWindowFetcher<Item, K, O>,
    private val diagnostics: WindowDiagnostics<K, O> = WindowDiagnostics.noOp(),
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private val gate = SingleFlightGate()
    private val segmentWriteMutex = Mutex()

    private val windowStateFlow = MutableStateFlow<WindowState<K, O>?>(null)
    private val loadStatesFlow = MutableStateFlow(LoadStates())
    private val epochFlow = MutableStateFlow(0L)

    private val _jumpEffects = MutableSharedFlow<JumpEffect<K>>(extraBufferCapacity = 16)
    val jumpEffects: SharedFlow<JumpEffect<K>> = _jumpEffects.asSharedFlow()

    private val initialEmptyState = WindowState.initial<K, O>(config)

    private data class QueryTrigger<K : Comparable<K>, O : Comparable<O>>(
        val windowState: WindowState<K, O>?,
        val segments: List<SyncSegment<K, O>>,
        val epoch: Long,
    )

    private data class DataEmission<Item, K : Comparable<K>, O : Comparable<O>>(
        val items: List<Item>,
        val canonicalCursors: List<OrderedCursor<K, O>>,
        val windowState: WindowState<K, O>,
        val activeSegment: SyncSegment<K, O>?,
        val isAtLiveTail: Boolean,
        val unreadTailCount: Int,
        val epoch: Long,
    )

    /**
     * Reactive window snapshot observed by ViewModel / Compose UI.
     *
     * Note: [loadStatesFlow] is combined *downstream* of [LocalWindowReader.observeWindow] so
     * loading-spinner transitions never cancel or re-execute local database queries.
     */
    val snapshot: StateFlow<WindowSnapshot<Item, K, O>> =
        combine(
            windowStateFlow,
            localReader.observeSegments(),
            epochFlow,
        ) { ws, segments, epoch ->
            if (ws == null) QueryTrigger(null, emptyList(), epoch)
            else QueryTrigger(ws, segments, epoch)
        }
            .distinctUntilChanged()
            .flatMapLatest { trigger ->
                val ws = trigger.windowState
                if (ws == null) {
                    flowOf(
                        DataEmission(
                            items = emptyList(),
                            canonicalCursors = emptyList(),
                            windowState = initialEmptyState,
                            activeSegment = null,
                            isAtLiveTail = false,
                            unreadTailCount = 0,
                            epoch = trigger.epoch,
                        )
                    )
                } else {
                    val activeSegment = resolveActiveSegment(trigger.segments, ws)
                    val tailSegment = SegmentMerger.findLiveTail(trigger.segments)
                    val query = WindowQuery(windowState = ws, segment = activeSegment)

                    localReader.observeWindow(query).flatMapLatest { ascendingItems ->
                        val cursors = ascendingItems.map(adapter::cursorOf)
                        val displayItems = when (config.displayOrder) {
                            DisplayOrder.ASCENDING -> ascendingItems
                            DisplayOrder.DESCENDING -> ascendingItems.reversed()
                        }

                        val lastVisibleCursor = cursors.lastOrNull()
                        val atTailEnd = tailSegment != null &&
                            activeSegment?.segmentId == tailSegment.segmentId &&
                            !tailSegment.hasMoreAfter &&
                            (ws.anchorMode == AnchorMode.TAIL ||
                                (lastVisibleCursor != null && lastVisibleCursor >= tailSegment.maxCursor))

                        val unreadFlow: Flow<Int> = when {
                            atTailEnd || tailSegment == null -> flowOf(0)
                            lastVisibleCursor == null -> flowOf(0)
                            lastVisibleCursor >= tailSegment.maxCursor -> flowOf(0)
                            else -> localReader.observeCountAfter(lastVisibleCursor)
                        }

                        unreadFlow.map { unread ->
                            DataEmission(
                                items = displayItems,
                                canonicalCursors = cursors,
                                windowState = ws,
                                activeSegment = activeSegment,
                                isAtLiveTail = atTailEnd,
                                unreadTailCount = unread,
                                epoch = trigger.epoch,
                            )
                        }
                    }
                }
            }
            .combine(loadStatesFlow) { data, loadStates ->
                WindowSnapshot(
                    items = data.items,
                    canonicalCursors = data.canonicalCursors,
                    windowState = data.windowState,
                    activeSegment = data.activeSegment,
                    loadStates = loadStates,
                    isAtLiveTail = data.isAtLiveTail,
                    unreadTailCount = data.unreadTailCount,
                    epoch = data.epoch,
                )
            }
            .stateIn(
                scope = scope,
                started = SharingStarted.Eagerly,
                initialValue = WindowSnapshot(
                    items = emptyList(),
                    canonicalCursors = emptyList(),
                    windowState = initialEmptyState,
                    activeSegment = null,
                ),
            )

    /**
     * Initializes the engine offline-first.
     *
     * If local SSOT already contains cached [SyncSegment]s, mounts the initial window immediately
     * (0ms local display) and optionally synchronizes the remote head/tail in the background
     * without erasing cached segments or falsely hiding gaps.
     */
    suspend fun start(syncWithRemoteIfCached: Boolean = true) {
        gate.runExclusive {
            val existingSegments = withContext(ioDispatcher) { localReader.getSegments() }
            if (existingSegments.isNotEmpty()) {
                val targetSegment = selectInitialSegment(existingSegments)
                val nextWs = WindowState.initial<K, O>(config, segmentId = targetSegment.segmentId)
                updateWindowState(nextWs)
                syncBoundaryLoadStates(targetSegment)
                if (!syncWithRemoteIfCached) return@runExclusive
                syncInitialInBackground(currentSegment = targetSegment)
            } else {
                performColdInitialLoad()
            }
        }
    }

    /**
     * Refreshes the initial anchor (`TAIL` or `HEAD`).
     *
     * @param clearLocalCache When true, clears local SSOT before fetching; when false (default),
     * performs a gap-safe merge with existing segments.
     */
    suspend fun refresh(clearLocalCache: Boolean = false) {
        gate.runExclusive {
            val newEpoch = invalidateEpoch()
            if (clearLocalCache) {
                withContext(ioDispatcher) { localWriter.clearAll() }
            }
            performColdInitialLoad(expectedEpoch = newEpoch)
        }
    }

    /**
     * Requests expansion or sliding in [direction].
     *
     * Applies [IntelligentFetchDecider] so local SSOT hits avoid network calls completely,
     * partial caches prefetch proactively, and segment boundaries fetch before sliding.
     */
    suspend fun loadMore(
        direction: PagingDirection,
        isUserRetry: Boolean = false,
    ) {
        val currentLoadStates = loadStatesFlow.value
        if (currentLoadStates.jump is LoadState.Loading && !isUserRetry) return
        val currentLoadState = currentLoadStates.forDirection(direction)
        if (currentLoadState is LoadState.Error && !isUserRetry) return

        gate.runDirectional(direction) {
            val startEpoch = epochFlow.value
            val currentSnapshot = snapshot.value
            val ws = currentSnapshot.windowState
            val segment = currentSnapshot.activeSegment ?: return@runDirectional
            val cursors = currentSnapshot.canonicalCursors
            if (cursors.isEmpty()) return@runDirectional

            val edgeCursor = when (direction) {
                PagingDirection.PREVIOUS -> cursors.first()
                PagingDirection.NEXT -> cursors.last()
            }
            val segmentHasMore = when (direction) {
                PagingDirection.PREVIOUS -> segment.hasMoreBefore
                PagingDirection.NEXT -> segment.hasMoreAfter
            }

            val localBeyond = withContext(ioDispatcher) {
                localReader.countBeyond(segment, edgeCursor, direction)
            }

            if (epochFlow.value != startEpoch) return@runDirectional

            when (
                val decision = IntelligentFetchDecider.decide(
                    localAvailableBeyondEdge = localBeyond,
                    stepSize = config.stepSize,
                    prefetchDistance = config.prefetchDistance,
                    segmentHasMoreInDirection = segmentHasMore,
                )
            ) {
                is IntelligentFetchDecider.Decision.BoundaryReached -> {
                    loadStatesFlow.update { it.withDirection(direction, LoadState.EndReached) }
                }

                is IntelligentFetchDecider.Decision.AdvanceWindowOnly -> {
                    diagnostics.onLocalCacheHit(direction, decision.localAvailable, decision.required)
                    val promoteToTail = direction == PagingDirection.NEXT &&
                        segment.isLiveTail &&
                        !segment.hasMoreAfter &&
                        localBeyond <= config.stepSize
                    val nextWs = ws.calculateNextState(
                        orderedCursors = cursors,
                        targetDirection = direction,
                        hasMoreInDirection = true,
                        promoteToLiveTail = promoteToTail,
                    )
                    updateWindowState(nextWs)
                    loadStatesFlow.update {
                        it.withDirection(
                            direction,
                            if (segmentHasMore) LoadState.Idle else LoadState.EndReached,
                        )
                    }
                }

                is IntelligentFetchDecider.Decision.AdvanceAndPrefetch -> {
                    diagnostics.onLocalCacheHit(direction, decision.localAvailable, decision.required)
                    val nextWs = ws.calculateNextState(
                        orderedCursors = cursors,
                        targetDirection = direction,
                        hasMoreInDirection = true,
                        promoteToLiveTail = false,
                    )
                    updateWindowState(nextWs)
                    fetchAndMergeDirectional(
                        direction = direction,
                        segment = segment,
                        startEpoch = startEpoch,
                        advanceAfterFetch = false,
                    )
                }

                is IntelligentFetchDecider.Decision.FetchRemoteThenAdvance -> {
                    fetchAndMergeDirectional(
                        direction = direction,
                        segment = segment,
                        startEpoch = startEpoch,
                        advanceAfterFetch = true,
                    )
                }
            }
        }
    }

    /** Retries a failed load in [direction] or initial refresh. */
    suspend fun retry(direction: PagingDirection? = null) {
        when (direction) {
            null -> {
                if (loadStatesFlow.value.refresh is LoadState.Error) {
                    refresh(clearLocalCache = false)
                } else {
                    if (loadStatesFlow.value.previous is LoadState.Error) {
                        loadMore(PagingDirection.PREVIOUS, isUserRetry = true)
                    }
                    if (loadStatesFlow.value.next is LoadState.Error) {
                        loadMore(PagingDirection.NEXT, isUserRetry = true)
                    }
                }
            }
            else -> loadMore(direction, isUserRetry = true)
        }
    }

    /**
     * Jumps directly to [targetKey] across all 3 resolution tiers:
     * 1. Already inside active window -> immediate scroll + highlight.
     * 2. Present in local SSOT (another window or segment) -> 0ms re-anchor + scroll.
     * 3. Missing locally -> remote centered `Around` fetch -> atomic upsert + segment merge -> scroll.
     */
    suspend fun jumpTo(
        targetKey: K,
        animate: Boolean = true,
        highlight: Boolean = true,
    ) {
        val jumpStartNanos = System.nanoTime()
        val jumpEpoch = invalidateEpoch()
        loadStatesFlow.update {
            it.copy(
                jump = LoadState.Loading,
                previous = LoadState.Idle,
                next = LoadState.Idle,
            )
        }

        try {
            val currentSnapshot = snapshot.value
            // Tier 1: Already rendered in active window
            if (currentSnapshot.canonicalCursors.any { it.key == targetKey }) {
                loadStatesFlow.update { it.copy(jump = LoadState.Idle) }
                syncBoundaryLoadStates(currentSnapshot.activeSegment)
                diagnostics.onJumpResolved(targetKey, JumpResolutionTier.IN_ACTIVE_WINDOW, elapsedMs(jumpStartNanos))
                _jumpEffects.emit(
                    JumpEffect.ScrollToTarget(
                        targetKey = targetKey,
                        epoch = jumpEpoch,
                        animate = animate,
                        highlight = highlight,
                        inActiveWindow = true,
                    )
                )
                return
            }

            // Tier 2: Check Local SSOT (inside a containing SyncSegment)
            val localItem = withContext(ioDispatcher) { localReader.findItem(targetKey) }
            if (localItem != null) {
                val targetCursor = adapter.cursorOf(localItem)
                val segments = withContext(ioDispatcher) { localReader.getSegments() }
                val containingSegment = SegmentMerger.findContaining(segments, targetCursor)
                if (containingSegment != null) {
                    if (epochFlow.value != jumpEpoch) return
                    val centeredWs = WindowState.centeredAround(targetCursor, config, containingSegment.segmentId)
                    updateWindowState(centeredWs)
                    syncBoundaryLoadStates(containingSegment)
                    loadStatesFlow.update { it.copy(jump = LoadState.Idle) }
                    awaitWindowContainsKey(targetKey, jumpEpoch)
                    diagnostics.onJumpResolved(targetKey, JumpResolutionTier.LOCAL_SSOT, elapsedMs(jumpStartNanos))
                    _jumpEffects.emit(
                        JumpEffect.ScrollToTarget(
                            targetKey = targetKey,
                            epoch = jumpEpoch,
                            animate = animate,
                            highlight = highlight,
                            inActiveWindow = false,
                        )
                    )
                    return
                }
            }

            // Tier 3: Fetch centered slice around targetKey from Remote
            val request = RemoteFetchRequest.Around<K, O>(
                targetKey = targetKey,
                beforeCount = config.jumpHalfWindow,
                afterCount = config.jumpHalfWindow,
            )
            val result = executeRemoteFetch(request)
            if (epochFlow.value != jumpEpoch) return

            val sorted = result.items.sortedWith(compareBy(adapter::cursorOf))
            val targetItem = sorted.firstOrNull { adapter.keyOf(it) == targetKey }
                ?: throw NoSuchElementException("Target key '$targetKey' was not returned by RemoteFetchRequest.Around")

            val targetCursor = adapter.cursorOf(targetItem)
            val newSegment = SyncSegment(
                segmentId = nextSegmentId(),
                minCursor = adapter.cursorOf(sorted.first()),
                maxCursor = adapter.cursorOf(sorted.last()),
                hasMoreBefore = result.hasMoreBefore,
                hasMoreAfter = result.hasMoreAfter,
                prevToken = result.prevToken,
                nextToken = result.nextToken,
                isLiveTail = result.isLiveTail,
            )

            val merged = commitItemsAndSegment(sorted, newSegment)
            if (epochFlow.value != jumpEpoch) return

            val centeredWs = WindowState.centeredAround(targetCursor, config, merged.resultingSegment.segmentId)
            updateWindowState(centeredWs)
            syncBoundaryLoadStates(merged.resultingSegment)
            loadStatesFlow.update { it.copy(jump = LoadState.Idle) }

            awaitWindowContainsKey(targetKey, jumpEpoch)
            diagnostics.onJumpResolved(targetKey, JumpResolutionTier.REMOTE_FETCH, elapsedMs(jumpStartNanos))
            _jumpEffects.emit(
                JumpEffect.ScrollToTarget(
                    targetKey = targetKey,
                    epoch = jumpEpoch,
                    animate = animate,
                    highlight = highlight,
                    inActiveWindow = false,
                )
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            if (epochFlow.value == jumpEpoch) {
                loadStatesFlow.update { it.copy(jump = LoadState.Error(t)) }
                diagnostics.onJumpResolved(targetKey, JumpResolutionTier.FAILED, elapsedMs(jumpStartNanos))
                _jumpEffects.emit(JumpEffect.JumpFailed(targetKey, jumpEpoch, t))
            }
        }
    }

    /**
     * Returns immediately to the live trailing end of the dataset (or fetches it if missing locally).
     */
    suspend fun jumpToLatest(animate: Boolean = true) {
        val jumpEpoch = invalidateEpoch()
        loadStatesFlow.update { it.copy(jump = LoadState.Loading) }
        try {
            val segments = withContext(ioDispatcher) { localReader.getSegments() }
            val liveTail = SegmentMerger.findLiveTail(segments)

            if (liveTail != null) {
                val tailWs = WindowState<K, O>(
                    limit = config.initialSize,
                    anchorCursor = null,
                    anchorMode = AnchorMode.TAIL,
                    stepSize = config.stepSize,
                    maxWindow = config.maxWindow,
                    direction = PagingDirection.PREVIOUS,
                    activeSegmentId = liveTail.segmentId,
                    enableSliding = config.enableSliding,
                )
                updateWindowState(tailWs)
                syncBoundaryLoadStates(liveTail)
                loadStatesFlow.update { it.copy(jump = LoadState.Idle) }
                awaitWindowContainsKey(liveTail.maxCursor.key, jumpEpoch)
                _jumpEffects.emit(
                    JumpEffect.ScrollToTarget(
                        targetKey = liveTail.maxCursor.key,
                        epoch = jumpEpoch,
                        animate = animate,
                        highlight = false,
                    )
                )
            } else {
                val result = executeRemoteFetch(
                    RemoteFetchRequest.Initial(
                        count = config.initialSize,
                        anchorMode = AnchorMode.TAIL,
                    )
                )
                if (epochFlow.value != jumpEpoch) return
                if (result.items.isEmpty()) {
                    loadStatesFlow.update { it.copy(jump = LoadState.Idle) }
                    return
                }
                val sorted = result.items.sortedWith(compareBy(adapter::cursorOf))
                val newTail = SyncSegment(
                    segmentId = nextSegmentId(),
                    minCursor = adapter.cursorOf(sorted.first()),
                    maxCursor = adapter.cursorOf(sorted.last()),
                    hasMoreBefore = result.hasMoreBefore,
                    hasMoreAfter = false,
                    prevToken = result.prevToken,
                    nextToken = result.nextToken,
                    isLiveTail = true,
                )
                val merged = commitItemsAndSegment(sorted, newTail)
                val tailWs = WindowState<K, O>(
                    limit = config.initialSize,
                    anchorCursor = null,
                    anchorMode = AnchorMode.TAIL,
                    stepSize = config.stepSize,
                    maxWindow = config.maxWindow,
                    direction = PagingDirection.PREVIOUS,
                    activeSegmentId = merged.resultingSegment.segmentId,
                    enableSliding = config.enableSliding,
                )
                updateWindowState(tailWs)
                syncBoundaryLoadStates(merged.resultingSegment)
                loadStatesFlow.update { it.copy(jump = LoadState.Idle) }
                val latestKey = merged.resultingSegment.maxCursor.key
                awaitWindowContainsKey(latestKey, jumpEpoch)
                _jumpEffects.emit(
                    JumpEffect.ScrollToTarget(
                        targetKey = latestKey,
                        epoch = jumpEpoch,
                        animate = animate,
                        highlight = false,
                    )
                )
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            if (epochFlow.value == jumpEpoch) {
                loadStatesFlow.update { it.copy(jump = LoadState.Error(t)) }
            }
        }
    }

    /**
     * Upserts real-time incoming or optimistic local items into the live-tail segment without
     * invalidating historical windows.
     */
    suspend fun upsertLiveItems(items: List<Item>) {
        if (items.isEmpty()) return
        val sorted = items.sortedWith(compareBy(adapter::cursorOf))
        val firstCursor = adapter.cursorOf(sorted.first())
        val lastCursor = adapter.cursorOf(sorted.last())

        val resultingSegment = segmentWriteMutex.withLock {
            val existing = withContext(ioDispatcher) { localReader.getSegments() }
            val existingTail = SegmentMerger.findLiveTail(existing)
            val candidate = if (existingTail != null) {
                existingTail.copy(
                    minCursor = minOf(existingTail.minCursor, firstCursor),
                    maxCursor = maxOf(existingTail.maxCursor, lastCursor),
                    isLiveTail = true,
                )
            } else {
                SyncSegment(
                    segmentId = nextSegmentId(),
                    minCursor = firstCursor,
                    maxCursor = lastCursor,
                    hasMoreBefore = true,
                    hasMoreAfter = false,
                    isLiveTail = true,
                )
            }
            val mergeResult = SegmentMerger.merge(existing, candidate)
            withContext(ioDispatcher) {
                localWriter.upsertItemsAndSegments(sorted, mergeResult.segments)
            }
            diagnostics.onSegmentsUpdated(mergeResult.segments, mergeResult.resultingSegment)
            mergeResult.resultingSegment
        }

        if (windowStateFlow.value == null) {
            updateWindowState(WindowState.initial(config, segmentId = resultingSegment.segmentId))
        }
    }

    /**
     * Atomically replaces an optimistic local item (identified by [oldKey]) with its confirmed
     * server representation [newItem].
     */
    suspend fun replaceOptimisticItem(oldKey: K, newItem: Item) {
        val newCursor = adapter.cursorOf(newItem)
        segmentWriteMutex.withLock {
            val existing = withContext(ioDispatcher) { localReader.getSegments() }
            val existingTail = SegmentMerger.findLiveTail(existing)
            val updatedSegments = if (existingTail != null) {
                val candidate = existingTail.copy(
                    minCursor = minOf(existingTail.minCursor, newCursor),
                    maxCursor = maxOf(existingTail.maxCursor, newCursor),
                )
                SegmentMerger.merge(existing, candidate).segments
            } else {
                null
            }
            withContext(ioDispatcher) {
                localWriter.replaceItem(oldKey, newItem, updatedSegments)
            }
        }
    }

    private suspend fun performColdInitialLoad(expectedEpoch: Long = epochFlow.value) {
        loadStatesFlow.update { it.copy(refresh = LoadState.Loading) }
        try {
            val result = executeRemoteFetch(
                RemoteFetchRequest.Initial(
                    count = config.initialSize,
                    anchorMode = config.defaultAnchorMode,
                )
            )
            if (epochFlow.value != expectedEpoch) return

            if (result.items.isEmpty()) {
                updateWindowState(WindowState.initial(config, segmentId = null))
                loadStatesFlow.update {
                    LoadStates(
                        refresh = LoadState.Idle,
                        previous = LoadState.EndReached,
                        next = LoadState.EndReached,
                    )
                }
                return
            }

            val sorted = result.items.sortedWith(compareBy(adapter::cursorOf))
            val isTail = result.isLiveTail || config.defaultAnchorMode == AnchorMode.TAIL
            val initialSeg = SyncSegment(
                segmentId = nextSegmentId(),
                minCursor = adapter.cursorOf(sorted.first()),
                maxCursor = adapter.cursorOf(sorted.last()),
                hasMoreBefore = result.hasMoreBefore,
                hasMoreAfter = if (isTail) false else result.hasMoreAfter,
                prevToken = result.prevToken,
                nextToken = result.nextToken,
                isLiveTail = isTail,
            )

            val merged = commitItemsAndSegment(sorted, initialSeg)
            if (epochFlow.value != expectedEpoch) return

            updateWindowState(WindowState.initial(config, segmentId = merged.resultingSegment.segmentId))
            loadStatesFlow.update { it.copy(refresh = LoadState.Idle) }
            syncBoundaryLoadStates(merged.resultingSegment)
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            if (epochFlow.value == expectedEpoch) {
                loadStatesFlow.update { it.copy(refresh = LoadState.Error(t)) }
            }
        }
    }

    private suspend fun syncInitialInBackground(currentSegment: SyncSegment<K, O>) {
        val startEpoch = epochFlow.value
        try {
            val result = executeRemoteFetch(
                RemoteFetchRequest.Initial(
                    count = config.initialSize,
                    anchorMode = config.defaultAnchorMode,
                )
            )
            if (epochFlow.value != startEpoch || result.items.isEmpty()) return

            val sorted = result.items.sortedWith(compareBy(adapter::cursorOf))
            val isTail = result.isLiveTail || config.defaultAnchorMode == AnchorMode.TAIL
            val incomingSeg = SyncSegment(
                segmentId = nextSegmentId(),
                minCursor = adapter.cursorOf(sorted.first()),
                maxCursor = adapter.cursorOf(sorted.last()),
                hasMoreBefore = result.hasMoreBefore,
                hasMoreAfter = if (isTail) false else result.hasMoreAfter,
                prevToken = result.prevToken,
                nextToken = result.nextToken,
                isLiveTail = isTail,
            )
            val merged = commitItemsAndSegment(sorted, incomingSeg)
            if (epochFlow.value != startEpoch) return

            val currentWs = windowStateFlow.value
            if (currentWs != null && currentWs.activeSegmentId == currentSegment.segmentId) {
                updateWindowState(currentWs.copy(activeSegmentId = merged.resultingSegment.segmentId))
                syncBoundaryLoadStates(merged.resultingSegment)
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            // Keep cached offline-first window active silently on background sync failure.
        }
    }

    private suspend fun fetchAndMergeDirectional(
        direction: PagingDirection,
        segment: SyncSegment<K, O>,
        startEpoch: Long,
        advanceAfterFetch: Boolean,
    ) {
        loadStatesFlow.update { it.withDirection(direction, LoadState.Loading) }
        try {
            val request: RemoteFetchRequest<K, O> = when (direction) {
                PagingDirection.PREVIOUS -> RemoteFetchRequest.Before(
                    boundaryCursor = segment.minCursor,
                    cursorToken = segment.prevToken,
                    count = config.stepSize,
                )
                PagingDirection.NEXT -> RemoteFetchRequest.After(
                    boundaryCursor = segment.maxCursor,
                    cursorToken = segment.nextToken,
                    count = config.stepSize,
                )
            }

            val result = executeRemoteFetch(request)
            if (epochFlow.value != startEpoch) return

            if (result.items.isEmpty()) {
                val updatedSeg = segmentWriteMutex.withLock {
                    val existing = withContext(ioDispatcher) { localReader.getSegments() }
                    val latest = existing.firstOrNull { it.segmentId == segment.segmentId } ?: segment
                    val closedSeg = when (direction) {
                        PagingDirection.PREVIOUS -> latest.copy(hasMoreBefore = false, prevToken = null)
                        PagingDirection.NEXT -> latest.copy(hasMoreAfter = false, nextToken = null)
                    }
                    val merged = SegmentMerger.merge(existing, closedSeg)
                    withContext(ioDispatcher) { localWriter.saveSegments(merged.segments) }
                    diagnostics.onSegmentsUpdated(merged.segments, merged.resultingSegment)
                    merged.resultingSegment
                }
                syncBoundaryLoadStates(updatedSeg)
                return
            }

            val sorted = result.items.sortedWith(compareBy(adapter::cursorOf))
            val fetchedMin = adapter.cursorOf(sorted.first())
            val fetchedMax = adapter.cursorOf(sorted.last())

            val merged = segmentWriteMutex.withLock {
                val existing = withContext(ioDispatcher) { localReader.getSegments() }
                val latest = existing.firstOrNull { it.segmentId == segment.segmentId } ?: segment
                val extendedSeg = when (direction) {
                    PagingDirection.PREVIOUS -> latest.copy(
                        minCursor = minOf(latest.minCursor, fetchedMin),
                        maxCursor = maxOf(latest.maxCursor, fetchedMax),
                        hasMoreBefore = result.hasMoreBefore,
                        prevToken = result.prevToken,
                        isLiveTail = latest.isLiveTail || result.isLiveTail,
                    )
                    PagingDirection.NEXT -> latest.copy(
                        minCursor = minOf(latest.minCursor, fetchedMin),
                        maxCursor = maxOf(latest.maxCursor, fetchedMax),
                        hasMoreAfter = result.hasMoreAfter,
                        nextToken = result.nextToken,
                        isLiveTail = latest.isLiveTail || result.isLiveTail,
                    )
                }
                val mergeResult = SegmentMerger.merge(
                    existing = existing,
                    incoming = extendedSeg,
                    bridgedSegmentIds = setOf(latest.segmentId),
                )
                withContext(ioDispatcher) {
                    localWriter.upsertItemsAndSegments(sorted, mergeResult.segments)
                }
                diagnostics.onSegmentsUpdated(mergeResult.segments, mergeResult.resultingSegment)
                mergeResult
            }

            if (epochFlow.value != startEpoch) return

            val updatedSegment = merged.resultingSegment
            if (advanceAfterFetch) {
                val latestSnapshot = snapshot.value
                val baseWs = latestSnapshot.windowState
                val baseCursors = latestSnapshot.canonicalCursors
                val promoteToTail = direction == PagingDirection.NEXT &&
                    updatedSegment.isLiveTail &&
                    !updatedSegment.hasMoreAfter
                val nextWs = baseWs.calculateNextState(
                    orderedCursors = baseCursors,
                    targetDirection = direction,
                    hasMoreInDirection = true,
                    promoteToLiveTail = promoteToTail,
                ).copy(activeSegmentId = updatedSegment.segmentId)
                updateWindowState(nextWs)
            } else {
                windowStateFlow.update { it?.copy(activeSegmentId = updatedSegment.segmentId) }
            }

            syncBoundaryLoadStates(updatedSegment)
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            if (epochFlow.value == startEpoch) {
                loadStatesFlow.update { it.withDirection(direction, LoadState.Error(t)) }
            }
        }
    }

    private suspend fun commitItemsAndSegment(
        sortedItems: List<Item>,
        incomingSegment: SyncSegment<K, O>,
    ): SegmentMerger.MergeResult<K, O> = segmentWriteMutex.withLock {
        val existing = withContext(ioDispatcher) { localReader.getSegments() }
        val mergeResult = SegmentMerger.merge(existing, incomingSegment)
        withContext(ioDispatcher) {
            localWriter.upsertItemsAndSegments(sortedItems, mergeResult.segments)
        }
        diagnostics.onSegmentsUpdated(mergeResult.segments, mergeResult.resultingSegment)
        mergeResult
    }

    private suspend fun executeRemoteFetch(
        request: RemoteFetchRequest<K, O>,
    ): RemoteFetchResult<Item> {
        diagnostics.onRemoteFetchStarted(request)
        val startNanos = System.nanoTime()
        return try {
            val result = withContext(ioDispatcher) { remoteFetcher.fetch(request) }
            diagnostics.onRemoteFetchCompleted(request, result.items.size, elapsedMs(startNanos))
            result
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            diagnostics.onRemoteFetchFailed(request, t)
            throw t
        }
    }

    private suspend fun awaitWindowContainsKey(targetKey: K, expectedEpoch: Long) {
        snapshot.first { snap ->
            snap.epoch >= expectedEpoch &&
                (snap.epoch > expectedEpoch || snap.canonicalCursors.any { it.key == targetKey })
        }
    }

    private fun updateWindowState(next: WindowState<K, O>) {
        val prev = windowStateFlow.value ?: initialEmptyState
        windowStateFlow.value = next
        diagnostics.onWindowStateChanged(prev, next, next.isSliding())
    }

    private fun syncBoundaryLoadStates(segment: SyncSegment<K, O>?) {
        loadStatesFlow.update { current ->
            if (segment == null) current
            else current.copy(
                previous = if (segment.hasMoreBefore) LoadState.Idle else LoadState.EndReached,
                next = if (segment.hasMoreAfter) LoadState.Idle else LoadState.EndReached,
            )
        }
    }

    private fun selectInitialSegment(segments: List<SyncSegment<K, O>>): SyncSegment<K, O> =
        when (config.defaultAnchorMode) {
            AnchorMode.TAIL, AnchorMode.FROM_END ->
                SegmentMerger.findLiveTail(segments) ?: segments.last()
            AnchorMode.HEAD, AnchorMode.FROM_START, AnchorMode.AROUND ->
                segments.first()
        }

    private fun resolveActiveSegment(
        segments: List<SyncSegment<K, O>>,
        ws: WindowState<K, O>,
    ): SyncSegment<K, O>? {
        val byId = ws.activeSegmentId?.let { id -> segments.firstOrNull { it.segmentId == id } }
        if (byId != null) return byId
        val byAnchor = ws.anchorCursor?.let { cursor -> SegmentMerger.findContaining(segments, cursor) }
        if (byAnchor != null) return byAnchor
        return if (ws.anchorMode == AnchorMode.TAIL) {
            SegmentMerger.findLiveTail(segments) ?: segments.lastOrNull()
        } else {
            segments.firstOrNull()
        }
    }

    private fun invalidateEpoch(): Long {
        gate.cancelDirectional()
        return epochFlow.updateAndGet { it + 1L }
    }

    private fun nextSegmentId(): String = "seg-${UUID.randomUUID()}"

    private fun elapsedMs(startNanos: Long): Long = (System.nanoTime() - startNanos) / 1_000_000L
}
