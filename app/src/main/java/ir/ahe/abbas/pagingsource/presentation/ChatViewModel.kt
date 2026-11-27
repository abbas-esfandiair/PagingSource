package ir.ahe.abbas.pagingsource.presentation

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.room.Room
import ir.ahe.abbas.pagingsource.data.local.ChatDatabase
import ir.ahe.abbas.pagingsource.data.local.RoomChatWindowStore
import ir.ahe.abbas.pagingsource.data.remote.SimulatedChatServer
import ir.ahe.abbas.pagingsource.domain.ChatMessage
import ir.ahe.abbas.pagingsource.domain.ChatMessageAdapter
import ir.ahe.abbas.pagingsource.domain.DeliveryStatus
import ir.ahe.abbas.windowpaging.compose.toUiState
import ir.ahe.abbas.windowpaging.core.engine.WindowPagingEngine
import ir.ahe.abbas.windowpaging.core.engine.WindowPagingEngineFactory
import ir.ahe.abbas.windowpaging.core.model.AnchorMode
import ir.ahe.abbas.windowpaging.core.model.DisplayOrder
import ir.ahe.abbas.windowpaging.core.model.JumpEffect
import ir.ahe.abbas.windowpaging.core.model.PagingDirection
import ir.ahe.abbas.windowpaging.core.model.SyncSegment
import ir.ahe.abbas.windowpaging.core.model.WindowConfig
import ir.ahe.abbas.windowpaging.core.port.JumpResolutionTier
import ir.ahe.abbas.windowpaging.core.port.RemoteFetchRequest
import ir.ahe.abbas.windowpaging.core.port.WindowDiagnostics
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.UUID

class ChatViewModel(application: Application) : AndroidViewModel(application) {

    private val database: ChatDatabase = Room.databaseBuilder(
        application,
        ChatDatabase::class.java,
        "window_paging_chat.db",
    ).build()

    private val store = RoomChatWindowStore(
        conversationId = SimulatedChatServer.DEFAULT_CONVERSATION_ID,
        dao = database.chatDao(),
    )

    private val remoteServer = SimulatedChatServer()

    private val diagnosticsState = MutableStateFlow(DiagnosticsSummary())
    private val uiControlsState = MutableStateFlow(UiControls())

    private val diagnostics = object : WindowDiagnostics<String, Long> {
        override fun onLocalCacheHit(direction: PagingDirection, localAvailable: Int, required: Int) {
            diagnosticsState.update { it.copy(cacheHits = it.cacheHits + 1) }
        }

        override fun onRemoteFetchStarted(request: RemoteFetchRequest<String, Long>) {
            diagnosticsState.update { it.copy(remoteCalls = it.remoteCalls + 1) }
        }

        override fun onJumpResolved(targetKey: String, tier: JumpResolutionTier, durationMs: Long) {
            diagnosticsState.update { it.copy(lastJumpTier = "${tier.name} (${durationMs}ms)") }
        }

        override fun onSegmentsUpdated(
            segments: List<SyncSegment<String, Long>>,
            activeSegment: SyncSegment<String, Long>?,
        ) {
            diagnosticsState.update {
                it.copy(
                    segmentDescriptions = segments.map { seg ->
                        val tag = buildString {
                            if (seg.segmentId == activeSegment?.segmentId) append("*")
                            append("[${seg.minCursor.order}..${seg.maxCursor.order}]")
                            if (seg.isLiveTail) append(" TAIL")
                        }
                        tag
                    }
                )
            }
        }
    }

    val pagingEngine: WindowPagingEngine<ChatMessage, String, Long> = WindowPagingEngineFactory.create(
        scope = viewModelScope,
        config = WindowConfig(
            initialSize = 30,
            stepSize = 30,
            maxWindow = 120,
            prefetchDistance = 8,
            jumpHalfWindow = 25,
            displayOrder = DisplayOrder.DESCENDING,
            defaultAnchorMode = AnchorMode.TAIL,
        ),
        adapter = ChatMessageAdapter,
        localStore = store,
        remoteFetcher = remoteServer,
        diagnostics = diagnostics,
    )

    val state: StateFlow<ChatScreenState> = combine(
        pagingEngine.snapshot,
        uiControlsState,
        diagnosticsState,
        store.observeTotalCachedCount(),
        store.observeSegments(),
    ) { snapshot, controls, diag, cachedCount, segments ->
        val segDescriptions = segments.map { seg ->
            val isActive = seg.segmentId == snapshot.activeSegment?.segmentId
            buildString {
                if (isActive) append("● ")
                append("#${seg.minCursor.order}..#${seg.maxCursor.order}")
                if (seg.isLiveTail) append(" (Live)")
            }
        }
        ChatScreenState(
            paging = snapshot.toUiState(),
            composerText = controls.composerText,
            jumpInput = controls.jumpInput,
            isOfflineSimulated = controls.isOfflineSimulated,
            isInspectorExpanded = controls.isInspectorExpanded,
            statusBanner = controls.statusBanner,
            diagnostics = diag.copy(
                cachedCount = cachedCount,
                segmentDescriptions = segDescriptions,
            ),
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = ChatScreenState(),
    )

    init {
        viewModelScope.launch {
            pagingEngine.start(syncWithRemoteIfCached = true)
        }
        viewModelScope.launch {
            pagingEngine.jumpEffects.collect { effect ->
                if (effect is JumpEffect.JumpFailed) {
                    uiControlsState.update {
                        it.copy(statusBanner = "Jump failed: ${effect.cause.message ?: "Not found"}")
                    }
                }
            }
        }
    }

    fun onAction(action: ChatAction) {
        when (action) {
            is ChatAction.OnLoadMore -> viewModelScope.launch {
                pagingEngine.loadMore(action.direction)
            }

            is ChatAction.OnRetry -> viewModelScope.launch {
                pagingEngine.retry(action.direction)
            }

            is ChatAction.OnJumpToMessage -> viewModelScope.launch {
                uiControlsState.update { it.copy(statusBanner = null) }
                pagingEngine.jumpTo(action.messageId)
            }

            ChatAction.OnJumpToLatest -> viewModelScope.launch {
                uiControlsState.update { it.copy(statusBanner = null) }
                pagingEngine.jumpToLatest()
            }

            is ChatAction.OnComposerTextChange -> uiControlsState.update {
                it.copy(composerText = action.text)
            }

            ChatAction.OnSendMessage -> sendOptimisticMessage()

            ChatAction.OnSimulateIncomingMessage -> simulateIncomingMessage()

            is ChatAction.OnToggleOffline -> {
                remoteServer.setOffline(action.offline)
                uiControlsState.update {
                    it.copy(
                        isOfflineSimulated = action.offline,
                        statusBanner = if (action.offline) "Offline mode ON (SSOT cache still works)" else null,
                    )
                }
            }

            ChatAction.OnToggleInspector -> uiControlsState.update {
                it.copy(isInspectorExpanded = !it.isInspectorExpanded)
            }

            is ChatAction.OnJumpInputChange -> uiControlsState.update {
                it.copy(jumpInput = action.text.filter { ch -> ch.isDigit() })
            }

            ChatAction.OnSubmitJumpInput -> {
                val number = uiControlsState.value.jumpInput.toLongOrNull() ?: return
                val targetId = SimulatedChatServer.formatMessageId(number)
                uiControlsState.update { it.copy(jumpInput = "", statusBanner = null) }
                viewModelScope.launch { pagingEngine.jumpTo(targetId) }
            }

            ChatAction.OnClearCacheAndRefresh -> viewModelScope.launch {
                diagnosticsState.value = DiagnosticsSummary()
                pagingEngine.refresh(clearLocalCache = true)
            }

            is ChatAction.OnToggleMessageRead -> viewModelScope.launch {
                // Demonstrates zero-flicker in-place SSOT mutation without PagingSource invalidation
                store.markAsRead(action.messageId)
            }

            ChatAction.OnDismissStatusBanner -> uiControlsState.update {
                it.copy(statusBanner = null)
            }
        }
    }

    private fun sendOptimisticMessage() {
        val text = uiControlsState.value.composerText.trim()
        if (text.isEmpty()) return
        uiControlsState.update { it.copy(composerText = "") }

        viewModelScope.launch {
            val latestOrder = pagingEngine.snapshot.value.activeSegment?.maxCursor?.order ?: 10_000L
            val tempId = "local-${UUID.randomUUID()}"
            val optimistic = ChatMessage(
                id = tempId,
                conversationId = SimulatedChatServer.DEFAULT_CONVERSATION_ID,
                sequence = latestOrder + 1L,
                senderName = "You",
                isMine = true,
                text = text,
                timestampMillis = System.currentTimeMillis(),
                deliveryStatus = DeliveryStatus.SENDING,
            )
            pagingEngine.upsertLiveItems(listOf(optimistic))

            if (!remoteServer.isOffline()) {
                kotlinx.coroutines.delay(350L)
                val acked = remoteServer.appendRemoteMessage(
                    senderName = "You",
                    text = text,
                    isMine = true,
                )
                pagingEngine.replaceOptimisticItem(tempId, acked)
            }
        }
    }

    private fun simulateIncomingMessage() {
        viewModelScope.launch {
            val incoming = remoteServer.appendRemoteMessage(
                senderName = "Sara",
                text = "Live WebSocket message! Notice SSOT updates without flicker.",
                isMine = false,
            )
            pagingEngine.upsertLiveItems(listOf(incoming))
        }
    }

    override fun onCleared() {
        super.onCleared()
        database.close()
    }

    private data class UiControls(
        val composerText: String = "",
        val jumpInput: String = "",
        val isOfflineSimulated: Boolean = false,
        val isInspectorExpanded: Boolean = true,
        val statusBanner: String? = null,
    )
}
