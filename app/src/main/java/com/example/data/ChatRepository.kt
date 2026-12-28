package com.example.data

import com.google.firebase.Timestamp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await

class ChatRepository(
    private val db: FirebaseFirestore,
    private val auth: FirebaseAuth = FirebaseAuth.getInstance(),
) {
    private fun requireUserId(expectedUserId: String): String {
        val uid = auth.currentUser?.uid
            ?: throw IllegalStateException("Please sign in with Google to sync your chats.")
        check(uid == expectedUserId) { "Signed-in account changed; aborting cross-user operation." }
        return uid
    }

    private fun conversationsRef(userId: String) =
        db.collection("users").document(userId).collection("conversations")

    private fun messagesRef(userId: String, conversationId: String) =
        conversationsRef(userId).document(conversationId).collection("messages")

    private fun settingsRef(userId: String) =
        db.collection("users").document(userId).collection("settings").document("preferences")

    fun observeConversations(userId: String): Flow<List<Conversation>> = flow {
        val uid = requireUserId(userId)
        val path = "users/$uid/conversations"
        emitAll(
            conversationsRef(uid)
                .orderBy("updatedAt", Query.Direction.DESCENDING)
                .limit(50)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        Conversation::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE,
                    ).sortedByDescending { it.updatedAt ?: it.createdAt ?: Timestamp(0, 0) }
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val toLog = firestoreError ?: (error as? Exception)
                    if (toLog != null && auth.currentUser?.uid == uid) {
                        handleFirestoreError(toLog, OperationType.LIST, path)
                    }
                    throw error
                }
        )
    }

    fun observeMessages(userId: String, conversationId: String): Flow<List<ChatMessage>> = flow {
        val uid = requireUserId(userId)
        val path = "users/$uid/conversations/$conversationId/messages"
        emitAll(
            messagesRef(uid, conversationId)
                .orderBy("createdAt", Query.Direction.ASCENDING)
                .limit(120)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        ChatMessage::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE,
                    ).sortedBy { it.createdAt ?: Timestamp(0, 0) }
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val toLog = firestoreError ?: (error as? Exception)
                    if (toLog != null && auth.currentUser?.uid == uid) {
                        handleFirestoreError(toLog, OperationType.LIST, path)
                    }
                    throw error
                }
        )
    }

    fun observeSettings(userId: String): Flow<UserSettings> = flow {
        val uid = requireUserId(userId)
        val path = "users/$uid/settings/preferences"
        emitAll(
            settingsRef(uid)
                .snapshots()
                .map { snapshot ->
                    if (snapshot.exists()) {
                        snapshot.toObject(
                            UserSettings::class.java,
                            DocumentSnapshot.ServerTimestampBehavior.ESTIMATE,
                        ) ?: UserSettings(userId = uid)
                    } else {
                        UserSettings(userId = uid)
                    }
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val toLog = firestoreError ?: (error as? Exception)
                    if (toLog != null && auth.currentUser?.uid == uid) {
                        handleFirestoreError(toLog, OperationType.GET, path)
                    }
                    throw error
                }
        )
    }

    suspend fun saveSettings(userId: String, settings: UserSettings): Result<Unit> {
        var docPath = "users/$userId/settings/preferences"
        return try {
            val uid = requireUserId(userId)
            val docRef = settingsRef(uid)
            docPath = docRef.path
            val safeInstructions = settings.customInstructions.trim().take(2000)
            val existing = docRef.get().await()
            if (existing.exists()) {
                docRef.update(
                    mapOf(
                        "personality" to settings.resolvedPersonality().name,
                        "language" to settings.resolvedLanguage().name,
                        "engineMode" to settings.resolvedEngineMode().name,
                        "themeMode" to settings.resolvedThemeMode().name,
                        "autoReadTts" to settings.autoReadTts,
                        "webSearchDefault" to settings.webSearchDefault,
                        "customInstructions" to safeInstructions,
                        "updatedAt" to FieldValue.serverTimestamp(),
                    )
                ).await()
            } else {
                docRef.set(
                    mapOf(
                        "userId" to uid,
                        "personality" to settings.resolvedPersonality().name,
                        "language" to settings.resolvedLanguage().name,
                        "engineMode" to settings.resolvedEngineMode().name,
                        "themeMode" to settings.resolvedThemeMode().name,
                        "autoReadTts" to settings.autoReadTts,
                        "webSearchDefault" to settings.webSearchDefault,
                        "customInstructions" to safeInstructions,
                        "createdAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp(),
                    )
                ).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, docPath)
            Result.failure(e)
        }
    }

    suspend fun createConversation(
        userId: String,
        title: String,
        preview: String,
        personality: String,
    ): Result<String> {
        var docPath = "users/$userId/conversations"
        return try {
            val uid = requireUserId(userId)
            val docRef = conversationsRef(uid).document()
            docPath = docRef.path
            val safeTitle = title.trim().ifBlank { "New Chat" }.take(120)
            val safePreview = preview.trim().take(240)
            val safePersonality = personality.trim().ifBlank { AiPersonality.ASSISTANT.name }.take(40)
            docRef.set(
                mapOf(
                    "userId" to uid,
                    "title" to safeTitle,
                    "preview" to safePreview,
                    "personality" to safePersonality,
                    "messageCount" to 0L,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp(),
                )
            ).await()
            Result.success(docRef.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun updateConversation(
        userId: String,
        conversationId: String,
        title: String? = null,
        preview: String? = null,
        messageCount: Long? = null,
        personality: String? = null,
    ): Result<Unit> {
        var docPath = "users/$userId/conversations/$conversationId"
        return try {
            val uid = requireUserId(userId)
            require(conversationId.isNotBlank()) { "Conversation ID cannot be blank" }
            val docRef = conversationsRef(uid).document(conversationId)
            docPath = docRef.path
            val updates = mutableMapOf<String, Any>(
                "updatedAt" to FieldValue.serverTimestamp(),
            )
            title?.let { updates["title"] = it.trim().ifBlank { "New Chat" }.take(120) }
            preview?.let { updates["preview"] = it.trim().take(240) }
            messageCount?.let { updates["messageCount"] = it.coerceIn(0L, 100_000L) }
            personality?.let { updates["personality"] = it.trim().take(40) }
            docRef.update(updates).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun deleteConversation(userId: String, conversationId: String): Result<Unit> {
        var docPath = "users/$userId/conversations/$conversationId"
        return try {
            val uid = requireUserId(userId)
            require(conversationId.isNotBlank()) { "Conversation ID cannot be blank" }
            val convRef = conversationsRef(uid).document(conversationId)
            docPath = convRef.path
            val messages = convRef.collection("messages").get().await()
            if (!messages.isEmpty) {
                val chunks = messages.documents.chunked(400)
                for (chunk in chunks) {
                    val batch = db.batch()
                    chunk.forEach { batch.delete(it.reference) }
                    batch.commit().await()
                }
            }
            convRef.delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docPath)
            Result.failure(e)
        }
    }

    suspend fun addMessage(
        userId: String,
        conversationId: String,
        role: String,
        text: String,
        messageType: MessageType = MessageType.TEXT,
        attachmentName: String? = null,
        attachmentMime: String? = null,
        localImagePath: String? = null,
        sources: List<String>? = null,
        modelUsed: String? = null,
    ): Result<String> {
        var docPath = "users/$userId/conversations/$conversationId/messages"
        return try {
            val uid = requireUserId(userId)
            require(role == "user" || role == "model") { "Invalid role" }
            val docRef = messagesRef(uid, conversationId).document()
            docPath = docRef.path
            val rawPayload: Map<String, Any?> = mapOf(
                "userId" to uid,
                "role" to role,
                "text" to text.take(20_000),
                "messageType" to messageType.name,
                "attachmentName" to attachmentName?.take(160),
                "attachmentMime" to attachmentMime?.take(100),
                "localImagePath" to localImagePath?.take(400),
                "sources" to sources?.take(10),
                "modelUsed" to modelUsed?.take(80),
                "createdAt" to FieldValue.serverTimestamp(),
            )
            @Suppress("UNCHECKED_CAST")
            val payload = rawPayload.filterValues { it != null } as Map<String, Any>
            docRef.set(payload).await()
            Result.success(docRef.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun updateMessage(
        userId: String,
        conversationId: String,
        messageId: String,
        text: String,
        messageType: MessageType? = null,
        localImagePath: String? = null,
        sources: List<String>? = null,
        modelUsed: String? = null,
    ): Result<Unit> {
        var docPath = "users/$userId/conversations/$conversationId/messages/$messageId"
        return try {
            val uid = requireUserId(userId)
            require(messageId.isNotBlank()) { "Message ID cannot be blank" }
            val docRef = messagesRef(uid, conversationId).document(messageId)
            docPath = docRef.path
            val updates = mutableMapOf<String, Any>(
                "text" to text.take(20_000),
                "updatedAt" to FieldValue.serverTimestamp(),
            )
            messageType?.let { updates["messageType"] = it.name }
            localImagePath?.let { updates["localImagePath"] = it.take(400) }
            sources?.let { updates["sources"] = it.take(10) }
            modelUsed?.let { updates["modelUsed"] = it.take(80) }
            docRef.update(updates).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun deleteMessage(
        userId: String,
        conversationId: String,
        messageId: String,
    ): Result<Unit> {
        var docPath = "users/$userId/conversations/$conversationId/messages/$messageId"
        return try {
            val uid = requireUserId(userId)
            val docRef = messagesRef(uid, conversationId).document(messageId)
            docPath = docRef.path
            docRef.delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docPath)
            Result.failure(e)
        }
    }
}
