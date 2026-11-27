package ir.ahe.abbas.pagingsource.presentation

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import ir.ahe.abbas.pagingsource.domain.ChatMessage
import ir.ahe.abbas.windowpaging.compose.WindowPagingUiState
import ir.ahe.abbas.windowpaging.core.model.PagingDirection

@Immutable
data class DiagnosticsSummary(
    val cacheHits: Int = 0,
    val remoteCalls: Int = 0,
    val lastJumpTier: String = "—",
    val cachedCount: Int = 0,
    val segmentDescriptions: List<String> = emptyList(),
)

@Stable
data class ChatScreenState(
    val paging: WindowPagingUiState<ChatMessage, String> = WindowPagingUiState(),
    val composerText: String = "",
    val jumpInput: String = "",
    val isOfflineSimulated: Boolean = false,
    val isInspectorExpanded: Boolean = true,
    val statusBanner: String? = null,
    val diagnostics: DiagnosticsSummary = DiagnosticsSummary(),
)

sealed interface ChatAction {
    data class OnLoadMore(val direction: PagingDirection) : ChatAction
    data class OnRetry(val direction: PagingDirection? = null) : ChatAction
    data class OnJumpToMessage(val messageId: String) : ChatAction
    data object OnJumpToLatest : ChatAction
    data class OnComposerTextChange(val text: String) : ChatAction
    data object OnSendMessage : ChatAction
    data object OnSimulateIncomingMessage : ChatAction
    data class OnToggleOffline(val offline: Boolean) : ChatAction
    data object OnToggleInspector : ChatAction
    data class OnJumpInputChange(val text: String) : ChatAction
    data object OnSubmitJumpInput : ChatAction
    data object OnClearCacheAndRefresh : ChatAction
    data class OnToggleMessageRead(val messageId: String) : ChatAction
    data object OnDismissStatusBanner : ChatAction
}
