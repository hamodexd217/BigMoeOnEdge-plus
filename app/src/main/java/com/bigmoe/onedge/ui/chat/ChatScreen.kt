package com.bigmoe.onedge.ui.chat

import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.rememberDrawerState
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.setValue
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.bigmoe.onedge.core.EngineState
import com.bigmoe.onedge.core.GenerationPhase
import com.bigmoe.onedge.ui.history.HistoryViewModel
import com.bigmoe.onedge.ui.home.ChatHistoryPanel
import com.bigmoe.onedge.ui.models.ModelPickerButton
import com.bigmoe.onedge.ui.models.ModelViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.launch
import com.bigmoe.onedge.data.local.entity.MessageRole
import com.bigmoe.onedge.workspace.FileKinds
import com.bigmoe.onedge.data.local.datastore.AppVisualStyle
import com.bigmoe.onedge.ui.theme.AppTheme
import com.bigmoe.onedge.i18n.tr

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatScreen(
    viewModel: ChatViewModel,
    historyViewModel: HistoryViewModel,
    onNewChat: () -> Unit,
    onOpenChat: (String) -> Unit,
    onNavigateHome: () -> Unit,
    onNavigateToModels: () -> Unit,
    onOpenFile: (String) -> Unit,
    modelViewModel: ModelViewModel,
    wideMode: Boolean = false,
    historyPaneVisible: Boolean = true,
    onToggleHistoryPane: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val uiState by viewModel.uiState.collectAsState()
    val latestUiState = rememberUpdatedState(uiState)
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    // Copies [text] verbatim and says so.
    val copyToClipboard: (String) -> Unit = { text ->
        clipboard.setText(AnnotatedString(text))
        android.widget.Toast.makeText(context, tr("Copied"), android.widget.Toast.LENGTH_SHORT).show()
    }
    DisposableEffect(Unit) {
        onDispose { viewModel.flushDraft() }
    }
    val listState = rememberLazyListState()
    val chatsDrawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
    val drawerScope = rememberCoroutineScope()
    var showFilesSheet by remember { mutableStateOf(false) }
    var editingMessage by remember { mutableStateOf<ChatMessageUiModel?>(null) }

    // The live bubble shows while a response is in progress: reasoning-only counts too (a reasoning model
    // can think for a while before the first answer token), and so does a running tool.
    val showLiveBubble = uiState.isGeneratingHere
    val itemCount = uiState.messages.size + if (showLiveBubble) 1 else 0

    // Build web-source associations once per message-list update. Doing indexOfFirst/subList
    // inside each lazy row made source discovery quadratic and repeated it during recomposition.
    val sourcesByAssistantId = remember(uiState.messages) {
        val result = HashMap<String, List<String>>()
        var currentTurnSources = linkedSetOf<String>()
        uiState.messages.forEach { item ->
            when (item.role) {
                MessageRole.USER -> currentTurnSources = linkedSetOf()
                MessageRole.TOOL -> currentTurnSources.addAll(extractWebSources(item.text).map { it.first })
                MessageRole.ASSISTANT -> result[item.id] = currentTurnSources.toList()
                MessageRole.SYSTEM, MessageRole.CONTEXT, MessageRole.SUMMARY -> Unit
            }
        }
        result
    }

    // "Follow" = the list sticks to the newest text while the model writes. The moment the person drags the list
    // up to read something, following stops (the model keeps writing below); the arrow button or reaching the
    // bottom again turns it back on. Programmatic scrolling never goes through nested scroll, so only real
    // finger movement switches it off.
    var follow by remember { mutableStateOf(true) }
    val atBottom by remember { derivedStateOf { !listState.canScrollForward } }
    val stopFollowing = remember {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                // finger moving down = the content moves down = the person is looking at EARLIER text
                if (available.y > 0f) follow = false
                return Offset.Zero
            }
        }
    }
    LaunchedEffect(atBottom) {
        if (atBottom) follow = true
    }

    // Coalesce bursty token/reasoning updates into a bounded-rate autoscroll. Scrolling to an
    // enormous offset for every token made the UI do unnecessary layout work while generation ran.
    LaunchedEffect(listState, follow, itemCount) {
        if (follow && itemCount > 0) {
            snapshotFlow {
                    val latest = latestUiState.value
                    Triple(latest.messages.size, latest.liveText.length, latest.liveReasoning.length)
                }
                .conflate()
                .collect {
                    if (follow && itemCount > 0) {
                        listState.scrollToItem(itemCount - 1)
                        listState.scrollBy(1_000_000f) // a tall last item: show its END, not its top
                    }
                    delay(32) // at most about 30 follow-scroll passes per second
                }
        }
    }

    ModalNavigationDrawer(
        modifier = modifier,
        drawerState = chatsDrawerState,
        gesturesEnabled = !wideMode,
        drawerContent = {
            ModalDrawerSheet(
                drawerContainerColor = if (AppTheme.visualStyle == AppVisualStyle.SOLID) MaterialTheme.colorScheme.surfaceContainerLow
                else MaterialTheme.colorScheme.surface.copy(alpha = 0.94f)
            ) {
                ChatHistoryPanel(
                    embedded = true,
                    viewModel = historyViewModel,
                    selectedSessionId = uiState.currentSession?.id,
                    onNewChat = {
                        drawerScope.launch {
                            chatsDrawerState.close()
                            onNewChat()
                        }
                    },
                    onOpenChat = { id ->
                        drawerScope.launch {
                            chatsDrawerState.close()
                            onOpenChat(id)
                        }
                    },
                    modifier = Modifier.fillMaxSize()
                )
            }
        }
    ) {
    Scaffold(
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = if (AppTheme.visualStyle == AppVisualStyle.SOLID) MaterialTheme.colorScheme.surface else Color.Transparent
                ),
                title = {
                    Column {
                        Text(uiState.currentSession?.title ?: tr("New chat"), maxLines = 1)
                        val names = uiState.currentSession?.modelNames.orEmpty()
                        if (names.isNotEmpty()) {
                            Text(
                                text = if (names.size == 1) names.first() else tr("Models: {0}", names.joinToString(", ")),
                                maxLines = 1,
                                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.secondary
                            )
                        }
                    }
                },
                navigationIcon = {
                    if (!wideMode) {
                        IconButton(onClick = { drawerScope.launch { chatsDrawerState.open() } }) {
                            Icon(imageVector = Icons.Default.Menu, contentDescription = tr("Open chats"))
                        }
                    } else {
                        IconButton(onClick = onToggleHistoryPane) {
                            Icon(
                                imageVector = Icons.Default.Menu,
                                contentDescription = if (historyPaneVisible) tr("Hide chat history pane") else tr("Show chat history pane")
                            )
                        }
                    }
                },
                actions = {
                    // Always-visible escape hatch back to the main Chats/Home page.
                    // This is especially useful on tablets where the chat is a permanent split pane.
                    IconButton(onClick = onNavigateHome) {
                        Icon(imageVector = Icons.Default.Home, contentDescription = tr("Home"))
                    }
                    IconButton(onClick = { showFilesSheet = true }) {
                        Icon(imageVector = Icons.Default.FolderOpen, contentDescription = tr("Chat files"))
                    }
                    // Opens a small list of your models (load / unload) instead of jumping to the Models page.
                    ModelPickerButton(
                        viewModel = modelViewModel,
                        isGenerating = uiState.isGenerating,
                        onManageModels = onNavigateToModels
                    )
                }
            )
        },
        modifier = Modifier.fillMaxSize(),
        containerColor = if (AppTheme.visualStyle == AppVisualStyle.SOLID) MaterialTheme.colorScheme.surface else Color.Transparent
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .consumeWindowInsets(innerPadding)
                .imePadding()
        ) {
            EngineBanner(state = uiState.engineState, onOpenModels = onNavigateToModels)
            Box(modifier = Modifier.fillMaxWidth().weight(1f)) {
                if (uiState.messages.isEmpty() && !showLiveBubble) {
                    EmptyChatView(onSuggestionSelected = { prompt -> viewModel.sendMessage(prompt) })
                } else {
                    LazyColumn(state = listState, modifier = Modifier.fillMaxSize().nestedScroll(stopFollowing)) {
                        items(items = uiState.messages, key = { it.id }) { message ->
                            if (message.role == MessageRole.SUMMARY) {
                                CompactionCard(summary = message.text)
                            } else if (message.role == MessageRole.TOOL) {
                                if (ImageSearchResultParser.parse(message.text) != null) {
                                    ImageSearchResultsCard(body = message.text)
                                } else {
                                    ToolResultCard(body = message.text, toolMs = message.toolMs)
                                }
                            } else {
                                val messageAttachments = uiState.attachments.filter { it.messageId == message.id }
                                val turnTools = if (message.role == MessageRole.ASSISTANT) {
                                    sourcesByAssistantId[message.id].orEmpty()
                                } else emptyList()
                                ChatMessageBubble(
                                    text = message.text,
                                    isUser = message.role == MessageRole.USER,
                                    additionalSources = turnTools,
                                    reasoning = message.reasoning,
                                    toolCalls = message.toolCalls,
                                    artifacts = message.artifacts,
                                    onOpenArtifact = viewModel::openArtifact,
                                    stats = formatStats(
                                        message.tokensPerSecond,
                                        message.prefillMs,
                                        message.generatedTokens,
                                        message.cacheHitPct,
                                        message.generationElapsedMs,
                                        message.contextUsed,
                                        message.contextTotal,
                                        message.prefillTokens,
                                        message.thinkingMs
                                    ),
                                    thinkingMs = message.thinkingMs,
                                    note = message.note,
                                    onOpenCodeArtifact = viewModel::saveCodeAsArtifact,
                                    nativeUiEnabled = uiState.settings.interactiveUiEnabled,
                                    onNativeUiAction = viewModel::sendMessage,
                                    // Long-press: user message -> Edit + Copy, assistant message -> Copy.
                                    onEdit = if (message.role == MessageRole.USER && !uiState.isGenerating) {
                                        { editingMessage = message }
                                    } else null,
                                    // The complete message exactly as stored: no telemetry, labels or renderer fences.
                                    onCopy = if (message.rawContent.isNotEmpty()) {
                                        { copyToClipboard(message.rawContent) }
                                    } else null
                                )
                                if (message.role == MessageRole.USER && messageAttachments.isNotEmpty()) {
                                    AttachmentMessageChips(messageAttachments, onOpenFile)
                                }
                                if (message.role == MessageRole.ASSISTANT) {
                                    ArtifactMessageChips(uiState.artifacts.filter { it.messageId == message.id && it.language != FileKinds.FOLDER }, onOpenFile)
                                }
                            }
                            Spacer(modifier = Modifier.height(2.dp))
                        }
                        if (showLiveBubble) {
                            item(key = "live_bubble") {
                              Column {
                                if (uiState.liveText.isEmpty() && uiState.liveReasoning.isEmpty()) {
                                    // Minimal activity affordance: no extra live-status/telemetry row.
                                    Row(
                                        modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 14.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                    }
                                } else {
                                    ChatMessageBubble(
                                        text = uiState.liveText,
                                        isUser = false,
                                        isStreaming = true,
                                        reasoning = uiState.liveReasoning.ifEmpty { null },
                                        isReasoningStreaming = uiState.liveText.isEmpty(),
                                        thinkingMs = uiState.liveTiming.thinkingMs,
                                        thinkingStartedAt = uiState.liveTiming.phaseStartedAt.takeIf { uiState.liveTiming.phase == GenerationPhase.THINKING },
                                        onOpenCodeArtifact = viewModel::saveCodeAsArtifact,
                                        nativeUiEnabled = uiState.settings.interactiveUiEnabled,
                                        onNativeUiAction = viewModel::sendMessage
                                    )
                                }
                                LiveStatusLine(uiState.liveTiming)
                              }
                            }
                        }
                    }
                }
                if (!follow && itemCount > 0) {
                    SmallFloatingActionButton(
                        onClick = { follow = true },
                        containerColor = MaterialTheme.colorScheme.secondaryContainer,
                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.align(Alignment.BottomEnd).padding(end = 16.dp, bottom = 12.dp)
                    ) {
                        Icon(Icons.Default.KeyboardArrowDown, contentDescription = tr("Jump to the newest text"))
                    }
                }
            }

            uiState.notice?.let { NoticeBar(text = it, onDismiss = { viewModel.dismissNotice() }) }

            Box(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                contentAlignment = Alignment.Center
            ) {
            ChatInputBar(
                textValue = uiState.inputDraft,
                onTextChanged = viewModel::setInputDraft,
                onSendClicked = {
                    if ((uiState.inputDraft.isNotBlank() || uiState.pendingAttachments.isNotEmpty()) && !uiState.isGenerating) {
                        follow = true
                        viewModel.sendMessage(uiState.inputDraft)
                    }
                },
                onStopClicked = { viewModel.stopGeneration() },
                isGenerating = uiState.isGenerating,
                isWebSearchEnabled = uiState.settings.isWebSearchEnabled,
                onToggleWebSearch = { viewModel.toggleWebSearch() },
                isThinkingEnabled = uiState.settings.thinkingEnabled,
                thinkingSwitchable = uiState.thinkingSwitchable,
                onToggleThinking = { viewModel.toggleThinking() },
                effortSupported = uiState.effortSupported,
                reasoningEffort = uiState.settings.reasoningEffort,
                onSelectReasoningEffort = { viewModel.setReasoningEffort(it) },
                thinkingLevel = uiState.settings.thinkingLevel,
                onSelectThinkingLevel = { viewModel.setThinkingLevel(it) },
                visionActive = uiState.visionActive,
                pendingAttachments = uiState.pendingAttachments,
                onAddAttachment = { uri, kind -> viewModel.addAttachment(context.contentResolver, uri, kind) },
                onRemoveAttachment = viewModel::removePendingAttachment,
                toolsFilesEnabled = uiState.settings.toolsFilesEnabled,
                toolsCodeEnabled = uiState.settings.toolsCodeEnabled,
                toolsUtilitiesEnabled = uiState.settings.toolsUtilitiesEnabled,
                onToggleToolFiles = viewModel::toggleToolFiles,
                onToggleToolCode = viewModel::toggleToolCode,
                onToggleToolUtilities = viewModel::toggleToolUtilities,
                toolsExternalEnabled = uiState.settings.toolsExternalEnabled,
                onToggleToolExternal = viewModel::toggleToolExternal,
                toolRoutingEnabled = uiState.settings.toolRoutingEnabled,
                onToggleToolRouting = viewModel::toggleToolRouting,
                nativeUiEnabled = uiState.settings.interactiveUiEnabled,
                onToggleNativeUi = viewModel::toggleNativeUi,
                chooseFromOptions = uiState.chooseFromOptions,
                choiceOptions = uiState.choiceOptions,
                onToggleChooseFromOptions = viewModel::toggleChooseFromOptions,
                onChoiceOptionsChanged = viewModel::setChoiceOptions,
                modifier = Modifier.widthIn(max = 720.dp).fillMaxWidth().padding(vertical = 8.dp)
            )
            }
        }
    }
    }

    LaunchedEffect(uiState.openFilePath) {
        uiState.openFilePath?.let { path ->
            onOpenFile(path)
            viewModel.consumeOpenFile()
        }
    }

    editingMessage?.let { message ->
        var editedText by remember(message.id) { mutableStateOf(message.text) }
        AlertDialog(
            onDismissRequest = { editingMessage = null },
            title = { Text(tr("Edit message")) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = editedText,
                        onValueChange = { editedText = it },
                        modifier = Modifier.fillMaxWidth(),
                        minLines = 4,
                        maxLines = 10
                    )
                    Text(
                        tr("The replies after this message are removed and a new answer is generated."),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            },
            confirmButton = {
                TextButton(
                    enabled = editedText.isNotBlank() && !uiState.isGenerating,
                    onClick = {
                        follow = true
                        viewModel.editUserMessage(message.id, editedText)
                        editingMessage = null
                    }
                ) { Text(tr("Save & regenerate")) }
            },
            dismissButton = {
                TextButton(onClick = { editingMessage = null }) { Text(tr("Cancel")) }
            }
        )
    }

    if (showFilesSheet) {
        ChatFilesSheet(
            artifacts = uiState.artifacts,
            attachments = uiState.attachments,
            onOpenFile = { path -> showFilesSheet = false; onOpenFile(path) },
            onDismiss = { showFilesSheet = false }
        )
    }

    uiState.pendingConfirmation?.let { request ->
        AlertDialog(
            onDismissRequest = { viewModel.resolveConfirmation(false) },
            title = { Text(request.title) },
            text = {
                Column(Modifier.heightIn(max = 430.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(request.message)
                    request.diff?.let { DiffPreview(it) }
                }
            },
            confirmButton = { TextButton(onClick = { viewModel.resolveConfirmation(true) }) { Text(if (request.destructive) tr("Delete") else tr("Accept")) } },
            dismissButton = { TextButton(onClick = { viewModel.resolveConfirmation(false) }) { Text(if (request.destructive) tr("Cancel") else tr("Reject")) } }
        )
    }
}

@Composable
private fun DiffPreview(diff: String) {
    Column(Modifier.fillMaxWidth().padding(8.dp)) {
        diff.lineSequence().forEach { line ->
            val color = when {
                line.startsWith("+") && !line.startsWith("+++") -> Color(0xFF3AA76D)
                line.startsWith("-") && !line.startsWith("---") -> Color(0xFFD45B5B)
                else -> MaterialTheme.colorScheme.onSurfaceVariant
            }
            Text(line, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall, color = color)
        }
    }
}

@Composable
private fun AttachmentMessageChips(attachments: List<com.bigmoe.onedge.data.repository.AttachmentDomainModel>, onOpenFile: (String) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        attachments.forEach { a ->
            Text(
                "${a.kind.name.lowercase().replaceFirstChar { it.uppercase() }}: ${a.name}",
                modifier = Modifier.padding(vertical = 3.dp).clickable(onClick = { onOpenFile(a.path) }),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary
            )
        }
    }
}

@Composable
private fun ArtifactMessageChips(artifacts: List<com.bigmoe.onedge.data.repository.ArtifactDomainModel>, onOpenFile: (String) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        artifacts.forEach { a ->
            Text(
                tr("Artifact: {0}", a.title),
                modifier = Modifier.padding(vertical = 3.dp).clickable(onClick = { onOpenFile(a.path) }),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary
            )
        }
    }
}

@Composable
private fun EngineBanner(state: EngineState, onOpenModels: () -> Unit) {
    when (state) {
        is EngineState.Ready -> Unit
        is EngineState.Loading -> BannerRow(
            text = tr("Loading model… this can take a minute."),
            action = null,
            onAction = {},
            showSpinner = true
        )
        is EngineState.Failed -> BannerRow(
            text = tr("Model failed to load: {0}", state.message.take(160)),
            action = tr("Models"),
            onAction = onOpenModels
        )
        EngineState.Unloaded -> BannerRow(
            text = tr("No model loaded • Tap the model icon in the top-right to load one."),
            action = null,
            onAction = onOpenModels
        )
    }
}

@Composable
private fun BannerRow(
    text: String,
    action: String?,
    onAction: () -> Unit,
    showSpinner: Boolean = false
) {
    Surface(
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (showSpinner) CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
            Text(
                text = text,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier.weight(1f)
            )
            if (action != null) TextButton(onClick = onAction) { Text(action) }
        }
    }
}

@Composable
private fun NoticeBar(text: String, onDismiss: () -> Unit) {
    Surface(
        color = MaterialTheme.colorScheme.errorContainer,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp)
    ) {
        Row(
            modifier = Modifier.padding(start = 12.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = text,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onErrorContainer,
                modifier = Modifier.weight(1f)
            )
            IconButton(onClick = onDismiss) {
                Icon(imageVector = Icons.Default.Close, contentDescription = tr("Dismiss"))
            }
        }
    }
}

