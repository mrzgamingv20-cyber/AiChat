package com.example.aichat.data

import com.example.aichat.data.db.ChatDao
import com.example.aichat.data.db.ChatEntity
import com.example.aichat.data.db.MessageDao
import com.example.aichat.data.db.MessageEntity
import com.example.aichat.provider.ChatMessage
import com.example.aichat.provider.ProviderRegistry
import com.example.aichat.util.AppError
import com.example.aichat.util.Logger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import java.util.UUID

data class SendResult(
    val userMessage: MessageEntity?,
    val assistantMessage: MessageEntity,
    val chat: ChatEntity
)

/** Receives streaming progress; all callbacks run on the caller's dispatcher. */
interface StreamSink {
    fun onStart(messageId: String)
    fun onDelta(messageId: String, delta: String)
    fun onDone(messageId: String, content: String, stopped: Boolean)
    fun onError(messageId: String, error: AppError)
}

/**
 * Chat history and reply streaming. Conversation state lives in Room; replies
 * are streamed from the active [com.example.aichat.provider.AiProvider].
 */
class ChatRepository(
    private val chatDao: ChatDao,
    private val messageDao: MessageDao,
    private val registry: ProviderRegistry,
    private val keyStore: SecureKeyStore,
    private val settingsStore: SettingsStore
) {

    suspend fun listChats(): List<ChatEntity> = chatDao.listAll()

    suspend fun getChat(id: String): ChatEntity? = chatDao.find(id)

    suspend fun messages(chatId: String): List<MessageEntity> = messageDao.list(chatId)

    suspend fun createChat(title: String = DEFAULT_TITLE): ChatEntity {
        val now = System.currentTimeMillis()
        val chat = ChatEntity(
            id = UUID.randomUUID().toString(),
            title = title.ifBlank { DEFAULT_TITLE }.take(MAX_TITLE_LENGTH),
            createdAt = now,
            updatedAt = now
        )
        chatDao.upsert(chat)
        return chat
    }

    suspend fun renameChat(id: String, title: String): ChatEntity {
        val chat = chatDao.find(id) ?: throw AppError(AppError.NOT_FOUND, "Conversation not found.")
        val clean = title.trim().replace(Regex("\\s+"), " ").take(MAX_TITLE_LENGTH)
        val finalTitle = clean.ifBlank { DEFAULT_TITLE }
        val now = System.currentTimeMillis()
        chatDao.rename(id, finalTitle, now)
        return chat.copy(title = finalTitle, updatedAt = now)
    }

    suspend fun deleteChat(id: String) {
        // Delete explicitly instead of relying on the foreign-key cascade.
        messageDao.deleteForChat(id)
        chatDao.delete(id)
    }

    /** Stores the user turn plus an empty assistant placeholder to stream into. */
    suspend fun sendUserMessage(chatId: String, text: String): SendResult {
        val chat = chatDao.find(chatId) ?: throw AppError(AppError.NOT_FOUND, "Conversation not found.")
        val clean = validateText(text)
        val now = nextTimestamp(chatId)

        val user = MessageEntity(
            id = UUID.randomUUID().toString(),
            chatId = chatId,
            role = ChatMessage.USER,
            content = clean,
            status = STATUS_DONE,
            error = null,
            createdAt = now
        )
        val assistant = MessageEntity(
            id = UUID.randomUUID().toString(),
            chatId = chatId,
            role = ChatMessage.ASSISTANT,
            content = "",
            status = STATUS_STREAMING,
            error = null,
            createdAt = now + 1
        )
        messageDao.insert(user)
        messageDao.insert(assistant)

        val updatedChat = if (chat.title == DEFAULT_TITLE) {
            val title = makeTitle(clean)
            chatDao.rename(chatId, title, now)
            chat.copy(title = title, updatedAt = now)
        } else {
            chatDao.touch(chatId, now)
            chat.copy(updatedAt = now)
        }
        return SendResult(user, assistant, updatedChat)
    }

    /**
     * Removes the trailing assistant turn (if any) and creates a fresh
     * placeholder so the last user message can be answered again.
     */
    suspend fun prepareRegenerate(chatId: String): SendResult {
        val chat = chatDao.find(chatId) ?: throw AppError(AppError.NOT_FOUND, "Conversation not found.")
        val all = messageDao.list(chatId)
        if (all.isEmpty()) throw AppError(AppError.CONFIG, "There is nothing to regenerate yet.")

        val trailing = all.takeLastWhile { it.role == ChatMessage.ASSISTANT }
        if (trailing.isNotEmpty()) messageDao.deleteByIds(trailing.map { it.id })

        val remaining = all.dropLast(trailing.size)
        if (remaining.none { it.role == ChatMessage.USER }) {
            throw AppError(AppError.CONFIG, "There is nothing to regenerate yet.")
        }

        val now = nextTimestamp(chatId)
        val assistant = MessageEntity(
            id = UUID.randomUUID().toString(),
            chatId = chatId,
            role = ChatMessage.ASSISTANT,
            content = "",
            status = STATUS_STREAMING,
            error = null,
            createdAt = now
        )
        messageDao.insert(assistant)
        chatDao.touch(chatId, now)
        return SendResult(null, assistant, chat.copy(updatedAt = now))
    }

    /** Replaces an earlier user message and everything after it, then resends. */
    suspend fun editAndResend(chatId: String, messageId: String, text: String): SendResult {
        val chat = chatDao.find(chatId) ?: throw AppError(AppError.NOT_FOUND, "Conversation not found.")
        val all = messageDao.list(chatId)
        val index = all.indexOfFirst { it.id == messageId }
        if (index < 0) throw AppError(AppError.NOT_FOUND, "Message not found.")
        if (all[index].role != ChatMessage.USER) {
            throw AppError(AppError.CONFIG, "Only your own messages can be edited.")
        }

        val clean = validateText(text)
        messageDao.deleteByIds(all.drop(index).map { it.id })

        val now = nextTimestamp(chatId)
        val user = MessageEntity(
            id = UUID.randomUUID().toString(),
            chatId = chatId,
            role = ChatMessage.USER,
            content = clean,
            status = STATUS_DONE,
            error = null,
            createdAt = now
        )
        val assistant = MessageEntity(
            id = UUID.randomUUID().toString(),
            chatId = chatId,
            role = ChatMessage.ASSISTANT,
            content = "",
            status = STATUS_STREAMING,
            error = null,
            createdAt = now + 1
        )
        messageDao.insert(user)
        messageDao.insert(assistant)
        chatDao.touch(chatId, now)
        return SendResult(user, assistant, chat.copy(updatedAt = now))
    }

    /**
     * Streams the assistant reply into [assistantId] and persists the final
     * (or partial) text. Errors are reported through [sink], never thrown to
     * the caller, except cancellation.
     */
    suspend fun streamReply(chatId: String, assistantId: String, sink: StreamSink) {
        val full = StringBuilder()
        sink.onStart(assistantId)

        try {
            val baseConfig = settingsStore.activeConfig()
            val provider = registry.get(baseConfig.providerId)
            val apiKey = keyStore.getKey(baseConfig.providerId)
                ?: throw AppError(
                    AppError.AUTH,
                    "No API key saved for ${provider.displayName}. Open Settings to add one."
                )
            val config = baseConfig.copy(apiKey = apiKey).validated()

            val history = messageDao.list(chatId)
                .filter { it.id != assistantId && it.content.isNotBlank() && it.role != ChatMessage.SYSTEM }
                .map { ChatMessage(it.role, it.content) }
            if (history.isEmpty()) throw AppError(AppError.CONFIG, "There is nothing to send.")

            provider.streamChat(history, config).collect { delta ->
                full.append(delta)
                sink.onDelta(assistantId, delta)
            }

            if (full.isBlank()) {
                throw AppError(AppError.SERVER, "The provider returned an empty response.")
            }
            messageDao.update(assistantId, full.toString(), STATUS_DONE, null)
            sink.onDone(assistantId, full.toString(), false)
        } catch (cancelled: CancellationException) {
            withContext(NonCancellable) {
                messageDao.update(assistantId, full.toString(), STATUS_STOPPED, null)
                sink.onDone(assistantId, full.toString(), true)
            }
            throw cancelled
        } catch (t: Throwable) {
            val error = AppError.fromThrowable(t)
            Logger.e(TAG, "Stream failed (${error.code})")
            withContext(NonCancellable) {
                messageDao.update(assistantId, full.toString(), STATUS_ERROR, error.message)
                sink.onError(assistantId, error)
            }
        }
    }

    private suspend fun nextTimestamp(chatId: String): Long {
        val last = messageDao.last(chatId)?.createdAt ?: 0L
        return maxOf(System.currentTimeMillis(), last + 1)
    }

    private fun validateText(text: String): String {
        val clean = text.trim()
        if (clean.isEmpty()) throw AppError(AppError.CONFIG, "Message is empty.")
        if (clean.length > MAX_MESSAGE_LENGTH) {
            throw AppError(AppError.CONFIG, "Message is too long (maximum $MAX_MESSAGE_LENGTH characters).")
        }
        return clean
    }

    private fun makeTitle(text: String): String =
        text.replace(Regex("\\s+"), " ").trim().take(MAX_TITLE_LENGTH).ifBlank { DEFAULT_TITLE }

    companion object {
        const val DEFAULT_TITLE = "New chat"
        const val STATUS_DONE = "done"
        const val STATUS_STREAMING = "streaming"
        const val STATUS_STOPPED = "stopped"
        const val STATUS_ERROR = "error"

        private const val TAG = "ChatRepository"
        private const val MAX_TITLE_LENGTH = 60
        private const val MAX_MESSAGE_LENGTH = 32_000
    }
}
