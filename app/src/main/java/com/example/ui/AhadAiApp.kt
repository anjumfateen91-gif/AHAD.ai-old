package com.example.ui

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.WifiOff
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.credentials.CredentialManager
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.R
import com.example.data.AiRepository
import com.example.data.ChatRepository
import com.example.data.MediaHelper
import com.example.data.ThemeMode
import com.example.data.UiState
import com.example.data.VoiceController
import com.example.ui.theme.AhadAiTheme
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.launch

@Composable
fun AhadAiApp() {
    var currentUser by remember { mutableStateOf(Firebase.auth.currentUser) }

    DisposableEffect(Unit) {
        val listener = FirebaseAuth.AuthStateListener { auth ->
            currentUser = auth.currentUser
        }
        Firebase.auth.addAuthStateListener(listener)
        onDispose { Firebase.auth.removeAuthStateListener(listener) }
    }

    val user = currentUser
    if (user == null) {
        AhadAiTheme(themeMode = ThemeMode.CYBER_DARK) {
            AuthScreen(onAuthSuccess = { currentUser = Firebase.auth.currentUser })
        }
    } else {
        key(user.uid) {
            AuthenticatedChatHost(
                currentUserId = user.uid,
                userEmail = user.email,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AuthenticatedChatHost(
    currentUserId: String,
    userEmail: String?,
) {
    val chatViewModel: ChatViewModel = viewModel(
        key = currentUserId,
        factory = viewModelFactory {
            initializer {
                val app = checkNotNull(this[APPLICATION_KEY]) { "APPLICATION_KEY missing" }
                val databaseId = app.getString(R.string.firestore_database_id)
                val db = FirebaseFirestore.getInstance(databaseId)
                ChatViewModel(
                    chatRepository = ChatRepository(db),
                    aiRepository = AiRepository(),
                    mediaHelper = MediaHelper(app.applicationContext),
                    voiceController = VoiceController(app.applicationContext),
                    currentUserId = currentUserId,
                )
            }
        },
    )

    val settings by chatViewModel.settings.collectAsStateWithLifecycle()
    val conversationsState by chatViewModel.conversationsState.collectAsStateWithLifecycle()
    val messagesState by chatViewModel.messagesState.collectAsStateWithLifecycle()
    val activeConversationId by chatViewModel.activeConversationId.collectAsStateWithLifecycle()
    val inputText by chatViewModel.inputText.collectAsStateWithLifecycle()
    val pendingAttachment by chatViewModel.pendingAttachment.collectAsStateWithLifecycle()
    val webSearchEnabled by chatViewModel.webSearchEnabled.collectAsStateWithLifecycle()
    val imageGenMode by chatViewModel.imageGenMode.collectAsStateWithLifecycle()
    val isGenerating by chatViewModel.isGenerating.collectAsStateWithLifecycle()
    val isGeneratingImage by chatViewModel.isGeneratingImage.collectAsStateWithLifecycle()
    val streamingText by chatViewModel.streamingText.collectAsStateWithLifecycle()
    val searchQuery by chatViewModel.searchQuery.collectAsStateWithLifecycle()
    val toastMessage by chatViewModel.toastMessage.collectAsStateWithLifecycle()
    val isOffline by chatViewModel.isOffline.collectAsStateWithLifecycle()
    val isListening by chatViewModel.voiceController.isListening.collectAsStateWithLifecycle()
    val speakingMessageId by chatViewModel.voiceController.speakingMessageId.collectAsStateWithLifecycle()
    val voiceError by chatViewModel.voiceController.voiceError.collectAsStateWithLifecycle()

    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val credentialManager = remember(context) { CredentialManager.create(context) }
    val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
    val snackbarHostState = remember { SnackbarHostState() }
    val listState = rememberLazyListState()

    var showAttachSheet by remember { mutableStateOf(false) }
    var showSettingsSheet by remember { mutableStateOf(false) }
    var previewImagePath by remember { mutableStateOf<String?>(null) }

    val startVoiceInput: () -> Unit = {
        if (isListening) {
            chatViewModel.voiceController.stopListening()
        } else {
            chatViewModel.voiceController.startListening(
                language = settings.resolvedLanguage(),
                onPartialResult = { partial -> chatViewModel.updateInput(partial) },
                onFinalResult = { finalText -> chatViewModel.updateInput(finalText) },
            )
        }
    }

    val micPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) startVoiceInput()
        else chatViewModel.showToast(context.getString(R.string.mic_permission_needed))
    }

    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia(),
    ) { uri -> uri?.let { chatViewModel.attachImage(it) } }

    val documentPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri -> uri?.let { chatViewModel.attachDocument(it) } }

    BackHandler(enabled = drawerState.isOpen) {
        scope.launch { drawerState.close() }
    }

    LaunchedEffect(toastMessage) {
        val msg = toastMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
        chatViewModel.consumeToast()
    }

    LaunchedEffect(voiceError) {
        val err = voiceError ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(err)
        chatViewModel.voiceController.clearVoiceError()
    }

    val messages = (messagesState as? UiState.Success)?.data.orEmpty()
    LaunchedEffect(messages.size, streamingText.length) {
        val targetCount = messages.size + if (isGenerating) 1 else 0
        if (targetCount > 0) {
            listState.animateScrollToItem((targetCount - 1).coerceAtLeast(0))
        }
    }

    val copyToClipboard: (String) -> Unit = { content ->
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        cm?.setPrimaryClip(ClipData.newPlainText("AHAD AI", content))
        chatViewModel.showToast(context.getString(R.string.copied_to_clipboard))
    }

    val shareText: (String) -> Unit = { content ->
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, content)
        }
        try {
            context.startActivity(Intent.createChooser(intent, "Share via"))
        } catch (_: Exception) {
        }
    }

    AhadAiTheme(themeMode = settings.resolvedThemeMode()) {
        val primary = MaterialTheme.colorScheme.primary
        val secondary = MaterialTheme.colorScheme.secondary

        ModalNavigationDrawer(
            drawerState = drawerState,
            drawerContent = {
                ModalDrawerSheet(
                    drawerContainerColor = MaterialTheme.colorScheme.surface,
                ) {
                    ChatHistoryDrawerContent(
                        conversationsState = conversationsState,
                        activeConversationId = activeConversationId,
                        searchQuery = searchQuery,
                        userEmail = userEmail,
                        onSearchChange = chatViewModel::updateSearchQuery,
                        onNewChat = {
                            chatViewModel.startNewChat()
                            scope.launch { drawerState.close() }
                        },
                        onSelectConversation = { id ->
                            chatViewModel.selectConversation(id)
                            scope.launch { drawerState.close() }
                        },
                        onRenameConversation = chatViewModel::renameConversation,
                        onDeleteConversation = chatViewModel::deleteConversation,
                        onSignOut = {
                            chatViewModel.stopGenerating()
                            chatViewModel.voiceController.stopSpeaking()
                            signOutAhad(credentialManager, scope)
                        },
                    )
                }
            },
        ) {
            Scaffold(
                containerColor = MaterialTheme.colorScheme.background,
                contentWindowInsets = WindowInsets.safeDrawing,
                snackbarHost = { SnackbarHost(snackbarHostState) },
                topBar = {
                    TopAppBar(
                        colors = TopAppBarDefaults.topAppBarColors(
                            containerColor = Color.Transparent,
                        ),
                        navigationIcon = {
                            IconButton(
                                onClick = { scope.launch { drawerState.open() } },
                                modifier = Modifier.testTag("open_drawer_button"),
                            ) {
                                Icon(
                                    Icons.Rounded.Menu,
                                    contentDescription = stringResource(R.string.cd_open_drawer),
                                    tint = MaterialTheme.colorScheme.onBackground,
                                )
                            }
                        },
                        title = {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = "AHAD AI",
                                    style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                                    color = MaterialTheme.colorScheme.onBackground,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Box(
                                    modifier = Modifier
                                        .size(8.dp)
                                        .clip(CircleShape)
                                        .background(if (isOffline) MaterialTheme.colorScheme.error else primary),
                                )
                            }
                        },
                        actions = {
                            IconButton(
                                onClick = chatViewModel::startNewChat,
                                modifier = Modifier.testTag("top_new_chat_button"),
                            ) {
                                Icon(
                                    Icons.Rounded.Add,
                                    contentDescription = stringResource(R.string.cd_new_chat),
                                    tint = MaterialTheme.colorScheme.onBackground,
                                )
                            }
                            IconButton(
                                onClick = { showSettingsSheet = true },
                                modifier = Modifier.testTag("open_settings_button"),
                            ) {
                                Icon(
                                    Icons.Rounded.Tune,
                                    contentDescription = stringResource(R.string.cd_open_settings),
                                    tint = MaterialTheme.colorScheme.onBackground,
                                )
                            }
                        },
                    )
                },
            ) { innerPadding ->
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                        .drawBehind {
                            drawCircle(
                                brush = Brush.radialGradient(
                                    colors = listOf(primary.copy(alpha = 0.12f), Color.Transparent),
                                    center = Offset(size.width * 0.5f, 0f),
                                    radius = size.width * 0.9f,
                                ),
                            )
                            drawCircle(
                                brush = Brush.radialGradient(
                                    colors = listOf(secondary.copy(alpha = 0.08f), Color.Transparent),
                                    center = Offset(size.width * 0.9f, size.height * 0.85f),
                                    radius = size.width * 0.65f,
                                ),
                            )
                        },
                    contentAlignment = Alignment.TopCenter,
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .widthIn(max = 720.dp),
                    ) {
                        if (isOffline) {
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceVariant,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.Center,
                                ) {
                                    Icon(Icons.Rounded.WifiOff, null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = stringResource(R.string.offline_notice),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurface,
                                    )
                                }
                            }
                        }

                        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                            when (messagesState) {
                                is UiState.Error -> {
                                    val err = (messagesState as UiState.Error).message
                                    Text(
                                        text = err,
                                        color = MaterialTheme.colorScheme.error,
                                        style = MaterialTheme.typography.bodyMedium,
                                        modifier = Modifier
                                            .align(Alignment.Center)
                                            .padding(24.dp),
                                    )
                                }
                                is UiState.Loading -> {}
                                is UiState.Success -> {
                                    if (messages.isEmpty() && !isGenerating) {
                                        LazyColumn(
                                            modifier = Modifier.fillMaxSize(),
                                            contentPadding = PaddingValues(vertical = 16.dp),
                                            verticalArrangement = Arrangement.Center,
                                        ) {
                                            item {
                                                WelcomeHero(
                                                    onStarterClick = { prompt, web, img ->
                                                        chatViewModel.useStarterPrompt(prompt, web, img)
                                                    },
                                                )
                                            }
                                        }
                                    } else {
                                        val lastModelIdx = messages.indexOfLast { it.role == "model" }
                                        LazyColumn(
                                            state = listState,
                                            modifier = Modifier.fillMaxSize(),
                                            contentPadding = PaddingValues(top = 8.dp, bottom = 12.dp),
                                        ) {
                                            itemsIndexed(messages, key = { _, item -> item.id }) { idx, msg ->
                                                ChatMessageItem(
                                                    message = msg,
                                                    isLastModelMessage = idx == lastModelIdx && !isGenerating,
                                                    isSpeaking = speakingMessageId == msg.id,
                                                    onCopy = copyToClipboard,
                                                    onSpeak = { target ->
                                                        chatViewModel.voiceController.toggleSpeak(
                                                            messageId = target.id,
                                                            text = target.text,
                                                            preferredLanguage = settings.resolvedLanguage(),
                                                        )
                                                    },
                                                    onShare = shareText,
                                                    onRegenerate = chatViewModel::regenerateLastResponse,
                                                    onOpenImage = { previewImagePath = it },
                                                    onSaveImage = chatViewModel::saveImageToGallery,
                                                )
                                            }
                                            if (isGenerating) {
                                                item(key = "streaming_placeholder") {
                                                    StreamingReplyBubble(
                                                        text = streamingText,
                                                        isGeneratingImage = isGeneratingImage,
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        ChatComposerBar(
                            inputText = inputText,
                            isGenerating = isGenerating,
                            isListening = isListening,
                            webSearchEnabled = webSearchEnabled,
                            imageGenMode = imageGenMode,
                            pendingAttachment = pendingAttachment,
                            onInputChanged = chatViewModel::updateInput,
                            onSend = chatViewModel::sendMessage,
                            onStop = chatViewModel::stopGenerating,
                            onAttachClick = { showAttachSheet = true },
                            onVoiceClick = {
                                val hasMic = ContextCompat.checkSelfPermission(
                                    context,
                                    Manifest.permission.RECORD_AUDIO,
                                ) == PackageManager.PERMISSION_GRANTED
                                if (hasMic) startVoiceInput()
                                else micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                            },
                            onToggleWebSearch = chatViewModel::toggleWebSearch,
                            onToggleImageGen = chatViewModel::toggleImageGenMode,
                            onRemoveAttachment = chatViewModel::clearAttachment,
                        )
                    }
                }
            }
        }

        if (showAttachSheet) {
            AttachmentPickerSheet(
                onDismiss = { showAttachSheet = false },
                onPickPhoto = {
                    photoPickerLauncher.launch(
                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                    )
                },
                onPickFile = {
                    documentPickerLauncher.launch(
                        arrayOf(
                            "text/*",
                            "application/pdf",
                            "application/json",
                            "application/xml",
                            "application/javascript",
                        )
                    )
                },
                onStartImageGen = {
                    if (!imageGenMode) chatViewModel.toggleImageGenMode()
                },
            )
        }

        if (showSettingsSheet) {
            SettingsBottomSheet(
                currentSettings = settings,
                deviceProfile = chatViewModel.deviceProfile,
                onDismiss = { showSettingsSheet = false },
                onSave = chatViewModel::saveSettings,
            )
        }

        previewImagePath?.let { path ->
            FullscreenImageDialog(
                localPath = path,
                onDismiss = { previewImagePath = null },
                onSave = { chatViewModel.saveImageToGallery(path) },
            )
        }
    }
}
