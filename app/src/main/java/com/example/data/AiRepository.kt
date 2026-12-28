package com.example.data

import android.graphics.Bitmap
import android.util.Log
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.Content
import com.google.firebase.ai.type.ImagePart
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.ResponseModality
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.Tool
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeout
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private const val TAG = "AhadAiRepository"
private const val PRIMARY_MODEL = "gemini-4-hydrogen"
private const val FALLBACK_MODEL = "gemini-3.5-flash-lite"
private const val IMAGE_GEN_MODEL = "gemini-nano-banana-2.1"

private const val PRIMARY_TIMEOUT_MS = 25_000L
private const val FALLBACK_TIMEOUT_MS = 35_000L
private const val IMAGE_GEN_TIMEOUT_MS = 60_000L

private val TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:429|503|504)\\b")
private val NON_TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:400|401|403)\\b")
private val TRANSIENT_SERVER_ERROR_PHRASES = listOf(
    "unavailable",
    "overloaded",
    "high demand",
    "resource exhausted",
    "resource_exhausted",
    "quota",
    "rate limit",
    "too many requests",
    "deadline exceeded",
)

data class AiReplyResult(
    val text: String,
    val modelUsed: String,
    val sources: List<String> = emptyList(),
)

data class AiImageResult(
    val bitmap: Bitmap,
    val caption: String,
    val modelUsed: String,
)

class AiRepository {

    private val imageGenModel: GenerativeModel by lazy {
        Firebase.ai.generativeModel(
            modelName = IMAGE_GEN_MODEL,
            generationConfig = generationConfig {
                responseModalities = listOf(ResponseModality.IMAGE)
            },
        )
    }

    private fun buildSystemInstruction(settings: UserSettings): Content {
        val personality = settings.resolvedPersonality()
        val language = settings.resolvedLanguage()
        val engine = settings.resolvedEngineMode()

        val languageRule = when (language) {
            AppLanguage.AUTO -> "Automatically respond in the exact language the user writes in. Support Bengali (বাংলা), English, and other languages naturally."
            AppLanguage.ENGLISH -> "Respond primarily in clear, natural English unless the user explicitly asks for another language."
            AppLanguage.BENGALI -> "Respond primarily in natural, warm, accurate Bengali (বাংলা) unless the user explicitly asks for English or code."
        }

        val compactnessRule = when (engine) {
            EngineMode.LOW_DATA -> "Keep replies crisp, well-structured, and compact to save mobile bandwidth."
            EngineMode.LITE_FAST -> "Be concise, fast, and direct."
            EngineMode.BALANCED -> "Provide clear, thorough yet well-structured answers suitable for a mobile screen."
        }

        val customBlock = settings.customInstructions.trim().take(2000)
        val combined = buildString {
            appendLine("You are AHAD AI, a futuristic personal AI assistant crafted for mobile users.")
            appendLine(personality.promptDirective)
            appendLine(languageRule)
            appendLine(compactnessRule)
            if (customBlock.isNotEmpty()) {
                appendLine("User Custom System Instructions:")
                appendLine(customBlock)
            }
        }
        return content { text(combined.trim()) }
    }

    private fun createChatModel(
        modelName: String,
        level: ThinkingLevel,
        systemInstruction: Content,
        enableWebSearch: Boolean,
    ): GenerativeModel {
        val tools = if (enableWebSearch) listOf(Tool.googleSearch()) else null
        return Firebase.ai.generativeModel(
            modelName = modelName,
            generationConfig = generationConfig {
                thinkingConfig = thinkingConfig {
                    thinkingLevel = level
                }
            },
            systemInstruction = systemInstruction,
            tools = tools,
        )
    }

    private fun isTransientAiFailure(e: Exception): Boolean {
        if (e is RequestTimeoutException || e is QuotaExceededException) {
            return true
        }
        if (e is ServerException) {
            val message = e.message.orEmpty().lowercase()
            if ("app check" in message || NON_TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message)) {
                return false
            }
            return TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message) ||
                TRANSIENT_SERVER_ERROR_PHRASES.any { phrase -> phrase in message }
        }
        return false
    }

    private suspend fun <T> runWithFallback(
        primary: GenerativeModel,
        fallback: GenerativeModel,
        useLiteDirectly: Boolean,
        block: suspend (GenerativeModel, String) -> T,
    ): T {
        if (useLiteDirectly) {
            return withTimeout(FALLBACK_TIMEOUT_MS) { block(fallback, FALLBACK_MODEL) }
        }
        try {
            return withTimeout(PRIMARY_TIMEOUT_MS) { block(primary, PRIMARY_MODEL) }
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "Primary model timed out after ${PRIMARY_TIMEOUT_MS}ms; falling back", e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isTransientAiFailure(e)) throw e
            Log.w(TAG, "Primary model transient error; falling back to $FALLBACK_MODEL", e)
        }
        return withTimeout(FALLBACK_TIMEOUT_MS) { block(fallback, FALLBACK_MODEL) }
    }

    suspend fun streamReply(
        historyMessages: List<ChatMessage>,
        userPrompt: String,
        settings: UserSettings,
        enableWebSearch: Boolean,
        imageBitmap: Bitmap? = null,
        documentBytes: ByteArray? = null,
        documentMime: String? = null,
        documentName: String? = null,
        documentText: String? = null,
        onChunk: (String) -> Unit,
    ): AiReplyResult {
        val sysInstruction = buildSystemInstruction(settings)
        val useLiteOnly = settings.resolvedEngineMode() != EngineMode.BALANCED
        val primary = createChatModel(PRIMARY_MODEL, ThinkingLevel.LOW, sysInstruction, enableWebSearch)
        val fallback = createChatModel(FALLBACK_MODEL, ThinkingLevel.MINIMAL, sysInstruction, enableWebSearch)

        val maxTurns = if (settings.resolvedEngineMode() == EngineMode.LOW_DATA) 8 else 16
        val history = historyMessages
            .filter { it.resolvedType() != MessageType.ERROR && it.text.isNotBlank() }
            .takeLast(maxTurns)
            .map { msg ->
                val role = if (msg.role == "model") "model" else "user"
                content(role) { text(msg.text.take(4000)) }
            }

        val requestContent = content("user") {
            if (imageBitmap != null) {
                image(imageBitmap)
            }
            if (documentBytes != null && !documentMime.isNullOrBlank()) {
                inlineData(documentBytes, documentMime)
            }
            if (!documentText.isNullOrBlank()) {
                val safeName = documentName ?: "document"
                text("Attached file ($safeName):\n---\n${documentText.take(45_000)}\n---")
            }
            text(userPrompt.ifBlank { "Please analyze the attached content thoroughly." })
        }

        return runWithFallback(primary, fallback, useLiteOnly) { model, modelName ->
            val chat = model.startChat(history = history)
            val buffer = StringBuilder()
            val sources = linkedSetOf<String>()

            chat.sendMessageStream(requestContent).collect { chunk ->
                val delta = chunk.text
                if (!delta.isNullOrEmpty()) {
                    buffer.append(delta)
                    onChunk(buffer.toString())
                }
                chunk.candidates.firstOrNull()?.groundingMetadata?.groundingChunks?.forEach { gChunk ->
                    val uri = gChunk.web?.uri
                    if (!uri.isNullOrBlank() && sources.size < 6) {
                        sources.add(uri)
                    }
                }
            }

            val finalText = buffer.toString().trim()
            if (finalText.isBlank()) {
                throw IllegalStateException("AHAD AI returned an empty response. Please try again.")
            }
            AiReplyResult(
                text = finalText,
                modelUsed = modelName,
                sources = sources.toList(),
            )
        }
    }

    suspend fun generateImage(prompt: String): AiImageResult {
        val cleanPrompt = prompt.trim()
        require(cleanPrompt.isNotBlank()) { "Please describe the image you want to create." }
        return withTimeout(IMAGE_GEN_TIMEOUT_MS) {
            val response = imageGenModel.generateContent(cleanPrompt)
            val imagePart = response.candidates.firstOrNull()
                ?.content?.parts?.filterIsInstance<ImagePart>()
                ?.firstOrNull()
            val bitmap = imagePart?.image
                ?: throw IllegalStateException(
                    "No image was returned by the model. Image generation requires a Firebase Blaze billing plan."
                )
            AiImageResult(
                bitmap = bitmap,
                caption = "Generated image for: $cleanPrompt",
                modelUsed = IMAGE_GEN_MODEL,
            )
        }
    }

    /**
     * Honest zero-network local helper for basic math, time/date, and greetings when offline.
     */
    fun tryOfflineLocalHelper(prompt: String, deviceProfile: DeviceProfile): String? {
        val normalized = prompt.trim().lowercase(Locale.ROOT)
        if (normalized in listOf("time", "what time is it", "date", "today", "সময়", "তারিখ")) {
            val formatted = SimpleDateFormat("EEEE, d MMM yyyy • hh:mm a", Locale.getDefault()).format(Date())
            return "Offline Local Helper:\n$formatted\n\n(Reconnect to internet for full AHAD AI Gemini responses.)"
        }
        if (normalized.contains("ram") || normalized.contains("memory") || normalized.contains("device info")) {
            val ramStr = String.format(Locale.US, "%.1f GB available / %.1f GB total", deviceProfile.availableRamGb, deviceProfile.totalRamGb)
            return "Offline Device Status:\n• RAM: $ramStr\n• Android: ${deviceProfile.androidVersionLabel}\n• Low-RAM Mode: ${if (deviceProfile.lowRamDevice) "Enabled" else "Standard"}\n• Voice Recognition: ${if (deviceProfile.speechAvailable) "Supported" else "Unavailable"}"
        }
        val mathMatch = Regex("^([0-9]+(?:\\.[0-9]+)?)\\s*([+\\-*/×÷])\\s*([0-9]+(?:\\.[0-9]+)?)$").matchEntire(normalized)
        if (mathMatch != null) {
            val a = mathMatch.groupValues[1].toDoubleOrNull() ?: return null
            val op = mathMatch.groupValues[2]
            val b = mathMatch.groupValues[3].toDoubleOrNull() ?: return null
            val result = when (op) {
                "+" -> a + b
                "-" -> a - b
                "*", "×" -> a * b
                "/", "÷" -> if (b != 0.0) a / b else Double.NaN
                else -> return null
            }
            val display = if (result.isNaN()) "Undefined (division by zero)"
            else if (result % 1.0 == 0.0) result.toLong().toString()
            else String.format(Locale.US, "%.4f", result).trimEnd('0').trimEnd('.')
            return "Offline Calculator:\n$a $op $b = **$display**"
        }
        return null
    }
}
