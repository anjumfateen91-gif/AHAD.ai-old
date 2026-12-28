package com.example.data

import androidx.annotation.Keep
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp

enum class AiPersonality(
    val displayName: String,
    val subtitle: String,
    val promptDirective: String,
) {
    ASSISTANT(
        "Assistant",
        "Balanced & smart",
        "You are helpful, accurate, clear, and concise. Organize answers neatly with short paragraphs or bullet points when useful.",
    ),
    CODER(
        "Coder",
        "Clean dev mode",
        "You are a senior software engineer. Give accurate, minimal, well-commented code with brief practical explanations.",
    ),
    TEACHER(
        "Teacher",
        "Step-by-step tutor",
        "You are a patient, encouraging educator. Explain concepts step by step with simple analogies and quick examples.",
    ),
    CREATIVE(
        "Creative",
        "Imaginative writer",
        "You are a vivid, imaginative creative partner. Offer original ideas, engaging storytelling, and polished phrasing.",
    ),
    BENGALI_FRIEND(
        "বন্ধু (Friend)",
        "Warm বাংলা style",
        "You are a warm, friendly companion fluent in natural Bengali (বাংলা) and English. Blend culturally natural phrasing and clear helpfulness.",
    ),
    CUSTOM(
        "Custom",
        "Your instructions",
        "Follow the user's custom system instructions closely while remaining accurate, respectful, and helpful.",
    ),
}

enum class AppLanguage(val displayName: String, val localeTag: String) {
    AUTO("Auto (EN / বাংলা)", ""),
    ENGLISH("English", "en-US"),
    BENGALI("বাংলা (Bengali)", "bn-BD"),
}

enum class EngineMode(val displayName: String, val description: String) {
    BALANCED("Balanced", "Gemini Hydrogen + Lite failover"),
    LITE_FAST("Lite Fast", "Ultra-fast, low bandwidth"),
    LOW_DATA("Low RAM / Data", "Compact replies & shorter history"),
}

enum class ThemeMode(val displayName: String) {
    CYBER_DARK("Obsidian Cyan"),
    AMOLED_DARK("AMOLED Black"),
    LIGHT("Daylight"),
}

enum class MessageType {
    TEXT,
    IMAGE_GEN,
    ERROR,
}

@Keep
@IgnoreExtraProperties
data class UserSettings(
    val userId: String = "",
    val personality: String = AiPersonality.ASSISTANT.name,
    val language: String = AppLanguage.AUTO.name,
    val engineMode: String = EngineMode.BALANCED.name,
    val themeMode: String = ThemeMode.CYBER_DARK.name,
    val autoReadTts: Boolean = false,
    val webSearchDefault: Boolean = false,
    val customInstructions: String = "",
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null,
) {
    fun resolvedPersonality(): AiPersonality =
        enumValues<AiPersonality>().firstOrNull { it.name == personality } ?: AiPersonality.ASSISTANT

    fun resolvedLanguage(): AppLanguage =
        enumValues<AppLanguage>().firstOrNull { it.name == language } ?: AppLanguage.AUTO

    fun resolvedEngineMode(): EngineMode =
        enumValues<EngineMode>().firstOrNull { it.name == engineMode } ?: EngineMode.BALANCED

    fun resolvedThemeMode(): ThemeMode =
        enumValues<ThemeMode>().firstOrNull { it.name == themeMode } ?: ThemeMode.CYBER_DARK
}

@Keep
@IgnoreExtraProperties
data class Conversation(
    @DocumentId val id: String = "",
    val userId: String = "",
    val title: String = "New Chat",
    val preview: String = "",
    val personality: String = AiPersonality.ASSISTANT.name,
    val messageCount: Long = 0L,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null,
)

@Keep
@IgnoreExtraProperties
data class ChatMessage(
    @DocumentId val id: String = "",
    val userId: String = "",
    val role: String = "user",
    val text: String = "",
    val messageType: String = MessageType.TEXT.name,
    val attachmentName: String? = null,
    val attachmentMime: String? = null,
    val localImagePath: String? = null,
    val sources: List<String>? = null,
    val modelUsed: String? = null,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null,
) {
    fun resolvedType(): MessageType =
        enumValues<MessageType>().firstOrNull { it.name == messageType } ?: MessageType.TEXT
}

sealed interface PendingAttachment {
    val displayName: String
    val mimeType: String

    data class ImageAttachment(
        override val displayName: String,
        override val mimeType: String,
        val uriString: String,
    ) : PendingAttachment

    data class DocumentAttachment(
        override val displayName: String,
        override val mimeType: String,
        val uriString: String,
        val sizeBytes: Long,
    ) : PendingAttachment
}

sealed interface UiState<out T> {
    data object Loading : UiState<Nothing>
    data class Success<T>(val data: T) : UiState<T>
    data class Error(val message: String) : UiState<Nothing>
}

data class DeviceProfile(
    val totalRamGb: Double,
    val availableRamGb: Double,
    val lowRamDevice: Boolean,
    val androidVersionLabel: String,
    val speechAvailable: Boolean,
)
