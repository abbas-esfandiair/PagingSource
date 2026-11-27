package ir.ahe.abbas.pagingsource.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.CloudQueue
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.MarkChatUnread
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ir.ahe.abbas.pagingsource.R
import ir.ahe.abbas.pagingsource.domain.ChatMessage
import ir.ahe.abbas.pagingsource.domain.DeliveryStatus
import ir.ahe.abbas.pagingsource.presentation.ChatAction
import ir.ahe.abbas.pagingsource.presentation.ChatScreenState
import ir.ahe.abbas.pagingsource.presentation.ChatViewModel
import ir.ahe.abbas.pagingsource.presentation.DiagnosticsSummary
import ir.ahe.abbas.pagingsource.ui.theme.ChatDemoTheme
import ir.ahe.abbas.windowpaging.compose.UiLoadState
import ir.ahe.abbas.windowpaging.compose.WindowPagingListState
import ir.ahe.abbas.windowpaging.compose.WindowPagingUiState
import ir.ahe.abbas.windowpaging.compose.rememberJumpHighlightAlpha
import ir.ahe.abbas.windowpaging.compose.rememberPreviewWindowPagingListState
import ir.ahe.abbas.windowpaging.compose.rememberWindowPagingListState
import ir.ahe.abbas.windowpaging.compose.windowJumpHighlight
import ir.ahe.abbas.windowpaging.core.model.AnchorMode
import ir.ahe.abbas.windowpaging.core.model.PagingDirection

@Composable
fun ChatRoute(
    viewModel: ChatViewModel,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val hasBottomSlot = state.paging.loadStates.next is UiLoadState.Loading ||
        state.paging.loadStates.next is UiLoadState.Error

    val listState = rememberWindowPagingListState(
        engine = viewModel.pagingEngine,
        keyExtractor = { it.id },
        reverseLayout = true,
        lazyIndexOfKey = { key, items ->
            val raw = items.indexOfFirst { it.id == key }
            if (raw < 0) null else raw + if (hasBottomSlot) 1 else 0
        },
    )

    ChatScreen(
        state = state,
        listState = listState,
        onAction = viewModel::onAction,
        modifier = modifier,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatScreen(
    state: ChatScreenState,
    listState: WindowPagingListState<ChatMessage, String>,
    onAction: (ChatAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    val paging = state.paging
    val showBottomIndicator = paging.loadStates.next is UiLoadState.Loading ||
        paging.loadStates.next is UiLoadState.Error
    val showTopIndicator = paging.loadStates.previous is UiLoadState.Loading ||
        paging.loadStates.previous is UiLoadState.Error ||
        (!paging.hasMorePrevious && !paging.isEmpty)

    Scaffold(
        modifier = modifier
            .fillMaxSize()
            .imePadding(),
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = stringResource(R.string.chat_title),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = "Window: ${paging.items.size}/${paging.maxWindow} • Cached: ${state.diagnostics.cachedCount}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                actions = {
                    IconButton(onClick = { onAction(ChatAction.OnSimulateIncomingMessage) }) {
                        Icon(
                            imageVector = Icons.Default.MarkChatUnread,
                            contentDescription = stringResource(R.string.cd_simulate_incoming),
                        )
                    }
                    IconButton(onClick = { onAction(ChatAction.OnToggleOffline(!state.isOfflineSimulated)) }) {
                        Icon(
                            imageVector = if (state.isOfflineSimulated) Icons.Default.CloudOff else Icons.Default.CloudQueue,
                            contentDescription = stringResource(R.string.cd_toggle_offline),
                            tint = if (state.isOfflineSimulated) {
                                MaterialTheme.colorScheme.error
                            } else {
                                MaterialTheme.colorScheme.onSurface
                            },
                        )
                    }
                    IconButton(onClick = { onAction(ChatAction.OnToggleInspector) }) {
                        Icon(
                            imageVector = Icons.Default.BugReport,
                            contentDescription = stringResource(R.string.cd_toggle_inspector),
                        )
                    }
                    IconButton(onClick = { onAction(ChatAction.OnClearCacheAndRefresh) }) {
                        Icon(
                            imageVector = Icons.Default.DeleteSweep,
                            contentDescription = stringResource(R.string.cd_clear_cache),
                        )
                    }
                },
            )
        },
        bottomBar = {
            MessageComposerBar(
                text = state.composerText,
                onTextChange = { onAction(ChatAction.OnComposerTextChange(it)) },
                onSend = { onAction(ChatAction.OnSendMessage) },
            )
        },
        floatingActionButton = {
            if (!paging.isAtLiveTail || listState.isUserScrolledAwayFromTail || paging.unreadTailCount > 0) {
                FloatingActionButton(
                    onClick = { onAction(ChatAction.OnJumpToLatest) },
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                ) {
                    BadgedBox(
                        badge = {
                            if (paging.unreadTailCount > 0) {
                                Badge {
                                    Text(text = paging.unreadTailCount.toString())
                                }
                            }
                        },
                    ) {
                        Icon(
                            imageVector = Icons.Default.ArrowDownward,
                            contentDescription = stringResource(R.string.cd_jump_to_latest),
                        )
                    }
                }
            }
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            JumpControlBar(
                jumpInput = state.jumpInput,
                onJumpInputChange = { onAction(ChatAction.OnJumpInputChange(it)) },
                onSubmitJump = { onAction(ChatAction.OnSubmitJumpInput) },
                onQuickJump = { msgId -> onAction(ChatAction.OnJumpToMessage(msgId)) },
            )

            AnimatedVisibility(visible = state.isInspectorExpanded) {
                EngineInspectorCard(
                    paging = paging,
                    diagnostics = state.diagnostics,
                )
            }

            state.statusBanner?.let { banner ->
                StatusBanner(
                    message = banner,
                    onDismiss = { onAction(ChatAction.OnDismissStatusBanner) },
                )
            }

            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                when {
                    paging.loadStates.refresh is UiLoadState.Loading && paging.isEmpty -> {
                        CircularProgressIndicator(modifier = Modifier.align(Alignment.Center))
                    }

                    paging.loadStates.refresh is UiLoadState.Error && paging.isEmpty -> {
                        val err = paging.loadStates.refresh as UiLoadState.Error
                        ErrorRetryBanner(
                            message = err.message,
                            onRetry = { onAction(ChatAction.OnRetry(null)) },
                            modifier = Modifier
                                .align(Alignment.Center)
                                .padding(16.dp),
                        )
                    }

                    else -> {
                        LazyColumn(
                            state = listState.lazyListState,
                            reverseLayout = true,
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            if (showBottomIndicator) {
                                item(key = "slot_next_state") {
                                    DirectionalLoadRow(
                                        loadState = paging.loadStates.next,
                                        endText = null,
                                        onRetry = { onAction(ChatAction.OnRetry(PagingDirection.NEXT)) },
                                    )
                                }
                            }

                            items(
                                items = paging.items,
                                key = { it.id },
                            ) { message ->
                                ChatMessageBubble(
                                    message = message,
                                    isHighlighted = listState.highlightedKey == message.id,
                                    onReplyClick = { replyId ->
                                        onAction(ChatAction.OnJumpToMessage(replyId))
                                    },
                                    onToggleRead = {
                                        onAction(ChatAction.OnToggleMessageRead(message.id))
                                    },
                                )
                            }

                            if (showTopIndicator) {
                                item(key = "slot_previous_state") {
                                    DirectionalLoadRow(
                                        loadState = paging.loadStates.previous,
                                        endText = stringResource(R.string.beginning_of_history),
                                        onRetry = { onAction(ChatAction.OnRetry(PagingDirection.PREVIOUS)) },
                                    )
                                }
                            }
                        }
                    }
                }

                if (paging.loadStates.jump is UiLoadState.Loading) {
                    Surface(
                        tonalElevation = 4.dp,
                        shape = RoundedCornerShape(20.dp),
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .padding(top = 12.dp),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = stringResource(R.string.jumping_to_message),
                                style = MaterialTheme.typography.labelMedium,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun JumpControlBar(
    jumpInput: String,
    onJumpInputChange: (String) -> Unit,
    onSubmitJump: () -> Unit,
    onQuickJump: (String) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
            .padding(horizontal = 12.dp, vertical = 6.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedTextField(
                value = jumpInput,
                onValueChange = onJumpInputChange,
                placeholder = { Text(text = stringResource(R.string.jump_placeholder)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Number,
                    imeAction = ImeAction.Go,
                ),
                keyboardActions = KeyboardActions(onGo = { onSubmitJump() }),
                modifier = Modifier.weight(1f),
            )
            Spacer(modifier = Modifier.width(8.dp))
            FilledIconButton(onClick = onSubmitJump) {
                Icon(
                    imageVector = Icons.Default.Search,
                    contentDescription = stringResource(R.string.cd_jump_go),
                )
            }
        }
        Spacer(modifier = Modifier.height(6.dp))
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            listOf(42L, 1500L, 5000L, 9988L).forEach { seq ->
                AssistChip(
                    onClick = { onQuickJump("msg-${seq.toString().padStart(5, '0')}") },
                    label = { Text(text = "Jump #$seq") },
                )
            }
        }
    }
}

@Composable
private fun EngineInspectorCard(
    paging: WindowPagingUiState<ChatMessage, String>,
    diagnostics: DiagnosticsSummary,
) {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant,
        ),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 6.dp),
    ) {
        Column(modifier = Modifier.padding(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "Anchor: ${paging.anchorMode} | Sliding: ${paging.isSliding}",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace,
                )
                Text(
                    text = "Hits ${diagnostics.cacheHits} / Net ${diagnostics.remoteCalls}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                    fontFamily = FontFamily.Monospace,
                )
            }
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "Last Jump: ${diagnostics.lastJumpTier}",
                style = MaterialTheme.typography.labelSmall,
                fontFamily = FontFamily.Monospace,
            )
            Text(
                text = "Segments: ${diagnostics.segmentDescriptions.ifEmpty { listOf("none") }.joinToString("  |  ")}",
                style = MaterialTheme.typography.labelSmall,
                fontFamily = FontFamily.Monospace,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun ChatMessageBubble(
    message: ChatMessage,
    isHighlighted: Boolean,
    onReplyClick: (String) -> Unit,
    onToggleRead: () -> Unit,
) {
    val highlightAlpha = rememberJumpHighlightAlpha(isHighlighted = isHighlighted)
    val bubbleColor = if (message.isMine) {
        MaterialTheme.colorScheme.primaryContainer
    } else {
        MaterialTheme.colorScheme.surfaceVariant
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .windowJumpHighlight(
                color = MaterialTheme.colorScheme.secondary,
                cornerRadius = 14.dp,
                alphaProvider = highlightAlpha,
            )
            .padding(vertical = 2.dp),
        horizontalArrangement = if (message.isMine) Arrangement.End else Arrangement.Start,
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 310.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(bubbleColor)
                .clickable(onClick = onToggleRead)
                .padding(horizontal = 12.dp, vertical = 8.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = "#${message.sequence} • ${message.senderName}",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary,
                )
                Text(
                    text = message.deliveryStatus.name,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            if (message.replyToId != null && message.replyPreview != null) {
                Spacer(modifier = Modifier.height(4.dp))
                Surface(
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.7f),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onReplyClick(message.replyToId) },
                ) {
                    Text(
                        text = "↩ ${message.replyPreview}",
                        style = MaterialTheme.typography.labelSmall,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                    )
                }
            }

            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = message.text,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

@Composable
private fun DirectionalLoadRow(
    loadState: UiLoadState,
    endText: String?,
    onRetry: () -> Unit,
) {
    when (loadState) {
        UiLoadState.Loading -> {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(12.dp),
                contentAlignment = Alignment.Center,
            ) {
                CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp)
            }
        }

        is UiLoadState.Error -> {
            ErrorRetryBanner(
                message = loadState.message,
                onRetry = onRetry,
                modifier = Modifier.fillMaxWidth(),
            )
        }

        UiLoadState.EndReached -> {
            if (endText != null) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(10.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = endText,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        UiLoadState.Idle -> Unit
    }
}

@Composable
private fun ErrorRetryBanner(
    message: String,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        color = MaterialTheme.colorScheme.errorContainer,
        shape = RoundedCornerShape(10.dp),
        modifier = modifier,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onErrorContainer,
                modifier = Modifier.weight(1f),
            )
            Button(onClick = onRetry) {
                Icon(
                    imageVector = Icons.Default.Refresh,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text(text = stringResource(R.string.retry))
            }
        }
    }
}

@Composable
private fun StatusBanner(
    message: String,
    onDismiss: () -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.tertiaryContainer,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = message,
                style = MaterialTheme.typography.labelMedium,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onDismiss) {
                Text(text = stringResource(R.string.dismiss))
            }
        }
    }
}

@Composable
private fun MessageComposerBar(
    text: String,
    onTextChange: (String) -> Unit,
    onSend: () -> Unit,
) {
    Column {
        HorizontalDivider()
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedTextField(
                value = text,
                onValueChange = onTextChange,
                placeholder = { Text(text = stringResource(R.string.composer_placeholder)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { onSend() }),
                modifier = Modifier.weight(1f),
            )
            Spacer(modifier = Modifier.width(8.dp))
            FilledIconButton(
                onClick = onSend,
                enabled = text.isNotBlank(),
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.Send,
                    contentDescription = stringResource(R.string.cd_send_message),
                )
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun ChatScreenPreview() {
    val sampleMessages = listOf(
        ChatMessage(
            id = "msg-10000",
            conversationId = "conv",
            sequence = 10_000L,
            senderName = "You",
            isMine = true,
            text = "Window Paging handles 10k messages and jumps smoothly!",
            timestampMillis = 1_700_000_000_000L,
            replyToId = "msg-00042",
            replyPreview = "#42: Architecture decision — Window Paging...",
            deliveryStatus = DeliveryStatus.READ,
        ),
        ChatMessage(
            id = "msg-09999",
            conversationId = "conv",
            sequence = 9_999L,
            senderName = "Sara",
            isMine = false,
            text = "Zero PagingSource invalidation flicker on status updates.",
            timestampMillis = 1_699_999_940_000L,
            deliveryStatus = DeliveryStatus.SENT,
        ),
    )
    ChatDemoTheme {
        val wrapper = rememberPreviewWindowPagingListState<ChatMessage, String>(
            displayOrder = ir.ahe.abbas.windowpaging.core.model.DisplayOrder.DESCENDING,
            prefetchDistance = 8,
        )
        ChatScreen(
            state = ChatScreenState(
                paging = WindowPagingUiState(
                    items = sampleMessages,
                    isAtLiveTail = true,
                    anchorMode = AnchorMode.TAIL,
                    activeLimit = 30,
                    maxWindow = 120,
                ),
                diagnostics = DiagnosticsSummary(
                    cacheHits = 4,
                    remoteCalls = 2,
                    lastJumpTier = "REMOTE_FETCH (240ms)",
                    cachedCount = 120,
                    segmentDescriptions = listOf("#17..#67", "● #9880..#10000 (Live)"),
                ),
            ),
            listState = wrapper,
            onAction = {},
        )
    }
}
