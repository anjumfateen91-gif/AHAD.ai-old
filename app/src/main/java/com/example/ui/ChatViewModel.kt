package com.example.ui

import android.net.Uri
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.AiRepository
import com.example.data.ChatMessage
import com.example.data.ChatRepository
import com.example.data.Conversation
import com.example.data.DeviceProfile
import com.example.data.MediaHelper
import com.example.data.MessageType
import com.example.data.PendingAttachment
import com.example.data.UiState
import com.example.data.UserSettings
import com.example.data.VoiceController
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val TAG = "ChatViewModel"
private const val STOP_TIMEOUT_MS = 5000L

@OptIn(ExperimentalCoroutinesApi::class)
class ChatViewModel(
    private val chatRepository: ChatRepository,
    private val aiRepository: AiRepository,
    private val mediaHelper: MediaHelper,
    val voiceController: VoiceController,
    private val currentUserId: String,
) : ViewModel() {

    val deviceProfile: DeviceProfile = mediaHelper.getDeviceProfile()

    private val _activeConversationId = MutableStateFlow<String?>(null)
    val activeConversationId: StateFlow<String?> = _activeConversationId.asStateFlow()

    private val _inputText = MutableStateFlow("")
    val inputText: StateFlow<String> = _inputText.asStateFlow()

    private val _pendingAttachment = MutableStateFlow<PendingAttachment?>(null)
    val pendingAttachment: StateFlow<PendingAttachment?> = _pendingAttachment.asStateFlow()

    private val _webSearchEnabled = MutableStateFlow(false)
    val webSearchEnabled: StateFlow<Boolean> = _webSearchEnabled.asStateFlow()

    private val _imageGenMode = MutableStateFlow(false)
    val imageGenMode: StateFlow<Boolean> = _imageGenMode.asStateFlow()

    private val _isGenerating = MutableStateFlow(false)
    val isGenerating: StateFlow<Boolean> = _isGenerating.asStateFlow()

    private val _isGeneratingImage = MutableStateFlow(false)
    val isGeneratingImage: StateFlow<Boolean> = _isGeneratingImage.asStateFlow()

    private val _streamingText = MutableStateFlow("")
    val streamingText: StateFlow<String> = _streamingText.asStateFlow()

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _toastMessage = MutableStateFlow<String?>(null)
    val toastMessage: StateFlow<String?> = _toastMessage.asStateFlow()

    private val _isOffline = MutableStateFlow(!mediaHelper.isOnline())
    val isOffline: StateFlow<Boolean> = _isOffline.asStateFlow()

    private var generationJob: Job? = null
    private var defaultWebApplied = false

    val settings: StateFlow<UserSettings> = chatRepository.observeSettings(currentUserId)
        .map { loaded ->
            if (!defaultWebApplied) {
                defaultWebApplied = true
                _webSearchEnabled.value = loaded.webSearchDefault
            }
            loaded
        }
        .catch { error ->
            val fsError = generateSequence(error) { it.cause }
                .filterIsInstance<FirebaseFirestoreException>()
                .firstOrNull()
            if (fsError == null && error is CancellationException) throw error
            Log.w(TAG, "Error observing settings", fsError ?: error)
            emit(UserSettings(userId = currentUserId))
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
            initialValue = UserSettings(userId = currentUserId),
        )

    val conversationsState: StateFlow<UiState<List<Conversation>>> =
        chatRepository.observeConversations(currentUserId)
            .map<List<Conversation>, UiState<List<Conversation>>> { UiState.Success(it) }
            .catch { error ->
                val fsError = generateSequence(error) { it.cause }
                    .filterIsInstance<FirebaseFirestoreException>()
                    .firstOrNull()
                if (fsError == null && error is CancellationException) throw error
                val root = fsError ?: error
                Log.w(TAG, "Error observing conversations", root)
                emit(UiState.Error(root.message ?: "Failed to load chat history"))
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
                initialValue = UiState.Loading,
            )

    val messagesState: StateFlow<UiState<List<ChatMessage>>> = _activeConversationId
        .flatMapLatest { convId ->
            if (convId.isNullOrBlank()) {
                flowOf<UiState<List<ChatMessage>>>(UiState.Success(emptyList()))
            } else {
                chatRepository.observeMessages(currentUserId, convId)
                    .map<List<ChatMessage>, UiState<List<ChatMessage>>> { UiState.Success(it) }
                    .catch { error ->
                        val fsError = generateSequence(error) { it.cause }
                            .filterIsInstance<FirebaseFirestoreException>()
                            .firstOrNull()
                        if (fsError == null && error is CancellationException) throw error
                        val root = fsError ?: error
                        Log.w(TAG, "Error observing messages", root)
                        emit(UiState.Error(root.message ?: "Failed to load messages"))
                    }
            }
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
            initialValue = UiState.Success(emptyList()),
        )

    fun updateInput(value: String) {
        _inputText.value = value
    }

    fun updateSearchQuery(query: String) {
        _searchQuery.value = query
    }

    fun toggleWebSearch() {
        _webSearchEnabled.value = !_webSearchEnabled.value
        if (_webSearchEnabled.value) _imageGenMode.value = false
    }

    fun toggleImageGenMode() {
        _imageGenMode.value = !_imageGenMode.value
        if (_imageGenMode.value) {
            _webSearchEnabled.value = false
            _pendingAttachment.value = null
        }
    }

    fun attachImage(uri: Uri) {
        val name = mediaHelper.queryDisplayName(uri)
        val mime = mediaHelper.queryMimeType(uri)
        _imageGenMode.value = false
        _pendingAttachment.value = PendingAttachment.ImageAttachment(
            displayName = name,
            mimeType = mime,
            uriString = uri.toString(),
        )
    }

    fun attachDocument(uri: Uri) {
        val name = mediaHelper.queryDisplayName(uri)
        val mime = mediaHelper.queryMimeType(uri)
        val size = mediaHelper.querySizeBytes(uri)
        if (mime == "application/pdf" && size > 12 * 1024 * 1024L) {
            showToast("PDF must be under 12 MB for low-RAM mobile analysis.")
            return
        }
        _imageGenMode.value = false
        _pendingAttachment.value = PendingAttachment.DocumentAttachment(
            displayName = name,
            mimeType = mime,
            uriString = uri.toString(),
            sizeBytes = size,
        )
    }

    fun clearAttachment() {
        _pendingAttachment.value = null
    }

    fun startNewChat() {
        stopGenerating()
        voiceController.stopSpeaking()
        _activeConversationId.value = null
        _inputText.value = ""
        _pendingAttachment.value = null
        _imageGenMode.value = false
        _streamingText.value = ""
    }

    fun selectConversation(conversationId: String) {
        if (_activeConversationId.value == conversationId) return
        stopGenerating()
        voiceController.stopSpeaking()
        _activeConversationId.value = conversationId
        _streamingText.value = ""
    }

    fun useStarterPrompt(prompt: String, enableWeb: Boolean = false, imageMode: Boolean = false) {
        _inputText.value = prompt
        _webSearchEnabled.value = enableWeb
        _imageGenMode.value = imageMode
        sendMessage()
    }

    fun stopGenerating() {
        generationJob?.cancel()
        generationJob = null
        _isGenerating.value = false
        _isGeneratingImage.value = false
        _streamingText.value = ""
    }

    fun sendMessage() {
        if (_isGenerating.value) return
        val rawPrompt = _inputText.value.trim()
        val attachment = _pendingAttachment.value
        if (rawPrompt.isBlank() && attachment == null) return

        val online = mediaHelper.isOnline()
        _isOffline.value = !online

        val currentSettings = settings.value
        val promptForDisplay = rawPrompt.ifBlank {
            when (attachment) {
                is PendingAttachment.ImageAttachment -> "Analyze this image"
                is PendingAttachment.DocumentAttachment -> "Analyze ${attachment.displayName}"
                null -> ""
            }
        }
        val imageGen = _imageGenMode.value
        val webSearch = _webSearchEnabled.value

        _inputText.value = ""
        _pendingAttachment.value = null

        val currentHistory = (messagesState.value as? UiState.Success)?.data.orEmpty()

        generationJob = viewModelScope.launch {
            _isGenerating.value = true
            _isGeneratingImage.value = imageGen
            _streamingText.value = ""

            var convId = _activeConversationId.value
            try {
                // Save user-attached image locally (lightweight compressed JPEG) for display
                var userLocalImagePath: String? = null
                var scaledBitmap = if (attachment is PendingAttachment.ImageAttachment) {
                    withContext(Dispatchers.IO) {
                        val bmp = mediaHelper.decodeScaledBitmap(Uri.parse(attachment.uriString), maxDim = 1024)
                        if (bmp != null) {
                            userLocalImagePath = mediaHelper.saveBitmapLocally(bmp, prefix = "usr")
                        }
                        bmp
                    }
                } else null

                val loadedDoc = if (attachment is PendingAttachment.DocumentAttachment) {
                    withContext(Dispatchers.IO) {
                        mediaHelper.loadDocument(
                            Uri.parse(attachment.uriString),
                            attachment.displayName,
                            attachment.mimeType,
                        )
                    }
                } else null

                if (attachment is PendingAttachment.DocumentAttachment && loadedDoc == null) {
                    showToast("Unable to read that file. Try a text, code, CSV, JSON, or PDF under 12 MB.")
                    return@launch
                }

                // Create conversation if starting fresh
                if (convId == null) {
                    val title = promptForDisplay.take(48).ifBlank { "New Chat" }
                    val created = chatRepository.createConversation(
                        userId = currentUserId,
                        title = title,
                        preview = promptForDisplay.take(120),
                        personality = currentSettings.resolvedPersonality().name,
                    )
                    convId = created.getOrNull()
                    if (convId == null) {
                        showToast(created.exceptionOrNull()?.localizedMessage ?: "Failed to create conversation.")
                        return@launch
                    }
                    _activeConversationId.value = convId
                }

                val targetConvId = convId
                val userMsgResult = chatRepository.addMessage(
                    userId = currentUserId,
                    conversationId = targetConvId,
                    role = "user",
                    text = promptForDisplay,
                    messageType = if (imageGen) MessageType.IMAGE_GEN else MessageType.TEXT,
                    attachmentName = attachment?.displayName,
                    attachmentMime = attachment?.mimeType,
                    localImagePath = userLocalImagePath,
                )
                if (userMsgResult.isFailure) {
                    showToast("Could not save message to cloud history.")
                }

                val baseCount = currentHistory.size.toLong() + 1L

                // Honest offline local utility fallback (never fakes Gemini!)
                if (!online) {
                    val localAnswer = aiRepository.tryOfflineLocalHelper(promptForDisplay, deviceProfile)
                    val replyText = localAnswer
                        ?: "You appear to be offline. Cached chats, voice playback, and quick local helpers (time, date, basic math, or 'device info') still work. Reconnect to reach Gemini AI."
                    chatRepository.addMessage(
                        userId = currentUserId,
                        conversationId = targetConvId,
                        role = "model",
                        text = replyText,
                        messageType = if (localAnswer != null) MessageType.TEXT else MessageType.ERROR,
                        modelUsed = "local-helper",
                    )
                    chatRepository.updateConversation(
                        userId = currentUserId,
                        conversationId = targetConvId,
                        preview = replyText.take(120),
                        messageCount = baseCount + 1L,
                    )
                    return@launch
                }

                if (imageGen) {
                    val imageResult = aiRepository.generateImage(promptForDisplay)
                    val localPath = withContext(Dispatchers.IO) {
                        mediaHelper.saveBitmapLocally(imageResult.bitmap, prefix = "gen")
                    }
                    chatRepository.addMessage(
                        userId = currentUserId,
                        conversationId = targetConvId,
                        role = "model",
                        text = imageResult.caption,
                        messageType = MessageType.IMAGE_GEN,
                        localImagePath = localPath,
                        modelUsed = imageResult.modelUsed,
                    )
                    chatRepository.updateConversation(
                        userId = currentUserId,
                        conversationId = targetConvId,
                        preview = "Generated image",
                        messageCount = baseCount + 1L,
                    )
                    _imageGenMode.value = false
                } else {
                    val aiReply = aiRepository.streamReply(
                        historyMessages = currentHistory,
                        userPrompt = rawPrompt,
                        settings = currentSettings,
                        enableWebSearch = webSearch,
                        imageBitmap = scaledBitmap,
                        documentBytes = loadedDoc?.bytes,
                        documentMime = loadedDoc?.mimeType,
                        documentName = loadedDoc?.name,
                        documentText = loadedDoc?.textContent,
                        onChunk = { partial ->
                            _streamingText.value = partial
                        },
                    )
                    val savedId = chatRepository.addMessage(
                        userId = currentUserId,
                        conversationId = targetConvId,
                        role = "model",
                        text = aiReply.text,
                        messageType = MessageType.TEXT,
                        sources = aiReply.sources.takeIf { it.isNotEmpty() },
                        modelUsed = aiReply.modelUsed,
                    ).getOrNull()
                    chatRepository.updateConversation(
                        userId = currentUserId,
                        conversationId = targetConvId,
                        preview = aiReply.text.take(120),
                        messageCount = baseCount + 1L,
                    )
                    if (currentSettings.autoReadTts && savedId != null) {
                        voiceController.toggleSpeak(savedId, aiReply.text, currentSettings.resolvedLanguage())
                    }
                }
                scaledBitmap = null
            } catch (e: TimeoutCancellationException) {
                Log.e(TAG, "AI request timed out", e)
                val targetConvId = convId
                val msg = "Request timed out. On slow connections, try Lite Fast mode in Settings."
                if (targetConvId != null) {
                    chatRepository.addMessage(
                        userId = currentUserId,
                        conversationId = targetConvId,
                        role = "model",
                        text = msg,
                        messageType = MessageType.ERROR,
                    )
                } else {
                    showToast(msg)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "AI request failed", e)
                val msg = e.localizedMessage ?: "Generation failed. Please try again."
                val targetConvId = convId
                if (targetConvId != null) {
                    chatRepository.addMessage(
                        userId = currentUserId,
                        conversationId = targetConvId,
                        role = "model",
                        text = msg,
                        messageType = MessageType.ERROR,
                    )
                } else {
                    showToast(msg)
                }
            } finally {
                _streamingText.value = ""
                _isGenerating.value = false
                _isGeneratingImage.value = false
                generationJob = null
            }
        }
    }

    fun regenerateLastResponse() {
        if (_isGenerating.value) return
        val convId = _activeConversationId.value ?: return
        val messages = (messagesState.value as? UiState.Success)?.data.orEmpty()
        val lastUserIndex = messages.indexOfLast { it.role == "user" }
        if (lastUserIndex < 0) return
        val lastUserMessage = messages[lastUserIndex]
        val trailingModelMessage = messages.drop(lastUserIndex + 1).lastOrNull { it.role == "model" }
        val priorHistory = messages.take(lastUserIndex)

        generationJob = viewModelScope.launch {
            _isGenerating.value = true
            _isGeneratingImage.value = lastUserMessage.resolvedType() == MessageType.IMAGE_GEN
            _streamingText.value = ""
            try {
                if (lastUserMessage.resolvedType() == MessageType.IMAGE_GEN) {
                    val img = aiRepository.generateImage(lastUserMessage.text)
                    val path = withContext(Dispatchers.IO) { mediaHelper.saveBitmapLocally(img.bitmap, "gen") }
                    if (trailingModelMessage != null) {
                        chatRepository.updateMessage(
                            userId = currentUserId,
                            conversationId = convId,
                            messageId = trailingModelMessage.id,
                            text = img.caption,
                            messageType = MessageType.IMAGE_GEN,
                            localImagePath = path,
                            modelUsed = img.modelUsed,
                        )
                    } else {
                        chatRepository.addMessage(
                            userId = currentUserId,
                            conversationId = convId,
                            role = "model",
                            text = img.caption,
                            messageType = MessageType.IMAGE_GEN,
                            localImagePath = path,
                            modelUsed = img.modelUsed,
                        )
                    }
                } else {
                    val reply = aiRepository.streamReply(
                        historyMessages = priorHistory,
                        userPrompt = lastUserMessage.text,
                        settings = settings.value,
                        enableWebSearch = _webSearchEnabled.value,
                        onChunk = { _streamingText.value = it },
                    )
                    if (trailingModelMessage != null) {
                        chatRepository.updateMessage(
                            userId = currentUserId,
                            conversationId = convId,
                            messageId = trailingModelMessage.id,
                            text = reply.text,
                            messageType = MessageType.TEXT,
                            sources = reply.sources.takeIf { it.isNotEmpty() },
                            modelUsed = reply.modelUsed,
                        )
                    } else {
                        chatRepository.addMessage(
                            userId = currentUserId,
                            conversationId = convId,
                            role = "model",
                            text = reply.text,
                            messageType = MessageType.TEXT,
                            sources = reply.sources.takeIf { it.isNotEmpty() },
                            modelUsed = reply.modelUsed,
                        )
                    }
                    chatRepository.updateConversation(
                        userId = currentUserId,
                        conversationId = convId,
                        preview = reply.text.take(120),
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Regenerate failed", e)
                showToast(e.localizedMessage ?: "Failed to regenerate response.")
            } finally {
                _streamingText.value = ""
                _isGenerating.value = false
                _isGeneratingImage.value = false
                generationJob = null
            }
        }
    }

    fun renameConversation(conversationId: String, newTitle: String) {
        val cleaned = newTitle.trim()
        if (cleaned.isBlank()) return
        viewModelScope.launch {
            val result = chatRepository.updateConversation(
                userId = currentUserId,
                conversationId = conversationId,
                title = cleaned,
            )
            if (result.isFailure) showToast("Failed to rename conversation.")
        }
    }

    fun deleteConversation(conversationId: String) {
        viewModelScope.launch {
            val result = chatRepository.deleteConversation(currentUserId, conversationId)
            if (result.isSuccess) {
                if (_activeConversationId.value == conversationId) {
                    _activeConversationId.value = null
                }
            } else {
                showToast("Failed to delete conversation.")
            }
        }
    }

    fun saveSettings(updated: UserSettings) {
        viewModelScope.launch {
            val result = chatRepository.saveSettings(currentUserId, updated)
            if (result.isSuccess) {
                _webSearchEnabled.value = updated.webSearchDefault
                showToast("Settings saved")
            } else {
                showToast("Could not save settings. Please check connection.")
            }
        }
    }

    fun saveImageToGallery(localPath: String) {
        viewModelScope.launch {
            val ok = withContext(Dispatchers.IO) { mediaHelper.saveImageToGallery(localPath) }
            showToast(if (ok) "Image saved to Gallery" else "Could not save image")
        }
    }

    fun showToast(message: String) {
        _toastMessage.value = message
    }

    fun consumeToast() {
        _toastMessage.value = null
    }

    override fun onCleared() {
        super.onCleared()
        stopGenerating()
        voiceController.release()
    }
}
