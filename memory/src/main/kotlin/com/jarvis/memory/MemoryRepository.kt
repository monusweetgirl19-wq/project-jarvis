package com.jarvis.memory

import kotlinx.coroutines.flow.Flow

class MemoryRepository(private val database: JarvisDatabase) {

    private val conversationDao = database.conversationDao()
    private val messageDao = database.messageDao()
    private val memoryDao = database.memoryDao()
    private val summaryDao = database.summaryDao()

    fun observeMessages(conversationId: Long): Flow<List<MessageEntity>> =
        messageDao.observeMessages(conversationId)

    fun observeMemories(): Flow<List<MemoryEntity>> = memoryDao.observeAll()

    suspend fun ensureDefaultConversation(): Long {
        val existing = conversationDao.getById(DEFAULT_CONVERSATION_ID)
        if (existing != null) return existing.id
        return conversationDao.insert(
            ConversationEntity(
                id = DEFAULT_CONVERSATION_ID,
                title = "C.Y.R.U.S. Primary Session"
            )
        )
    }

    suspend fun addMessage(
        conversationId: Long,
        role: String,
        content: String,
        modelUsed: String? = null
    ): Long {
        ensureDefaultConversation()
        val id = messageDao.insert(
            MessageEntity(
                conversationId = conversationId,
                role = role,
                content = content,
                modelUsed = modelUsed
            )
        )
        conversationDao.touch(conversationId)
        maybeUpdateSummary(conversationId)
        return id
    }

    suspend fun getRecentContextMessages(conversationId: Long, limit: Int = 14): List<MessageEntity> {
        return messageDao.getRecentMessages(conversationId, limit).reversed()
    }

    suspend fun getSummary(conversationId: Long): String? {
        return summaryDao.getForConversation(conversationId)?.summary
    }

    suspend fun getRelevantMemories(query: String, limit: Int = 8): List<MemoryEntity> {
        val all = memoryDao.getAll()
        if (all.isEmpty()) return emptyList()
        val tokens = query.lowercase()
            .split(Regex("[^a-z0-9]+"))
            .filter { it.length >= 3 }
            .toSet()

        return all.sortedByDescending { memory ->
            val memLower = memory.content.lowercase()
            val overlap = tokens.count { token -> memLower.contains(token) }
            val pinnedBonus = if (memory.pinned) 10 else 0
            pinnedBonus + overlap * 3 + memory.importance
        }.take(limit)
    }

    suspend fun captureMemoriesFromUserMessage(userMessage: String): List<MemoryEntity> {
        val extracted = MemoryExtractor.extract(userMessage)
        if (extracted.isEmpty()) return emptyList()
        val existing = memoryDao.getAll().map { it.content.lowercase() }.toSet()
        val saved = mutableListOf<MemoryEntity>()
        for ((_, candidate) in extracted) {
            if (candidate.content.lowercase() in existing) continue
            val entity = MemoryEntity(
                category = candidate.category,
                content = candidate.content,
                importance = candidate.importance
            )
            val id = memoryDao.insert(entity)
            saved += entity.copy(id = id)
        }
        return saved
    }

    suspend fun saveMemory(
        content: String,
        category: String = "fact",
        importance: Int = 3,
        pinned: Boolean = false
    ): Long {
        return memoryDao.insert(
            MemoryEntity(
                category = category,
                content = content.trim(),
                importance = importance.coerceIn(1, 5),
                pinned = pinned
            )
        )
    }

    suspend fun updateMemory(memory: MemoryEntity) {
        memoryDao.update(memory.copy(updatedAt = System.currentTimeMillis()))
    }

    suspend fun deleteMemory(memory: MemoryEntity) {
        memoryDao.delete(memory)
    }

    suspend fun clearConversationHistory(conversationId: Long = DEFAULT_CONVERSATION_ID) {
        messageDao.clearConversation(conversationId)
        summaryDao.clearAll()
    }

    suspend fun clearAllData() {
        messageDao.clearAll()
        memoryDao.clearAll()
        summaryDao.clearAll()
        conversationDao.clearAll()
        ensureDefaultConversation()
    }

    private suspend fun maybeUpdateSummary(conversationId: Long) {
        val count = messageDao.countForConversation(conversationId)
        if (count < 16 || count % 8 != 0) return
        val older = messageDao.getRecentMessages(conversationId, 24).reversed().take(12)
        val snippet = older
            .filter { it.role == "user" }
            .map { it.content.replace("\n", " ").take(90) }
            .joinToString("; ")
        if (snippet.isNotBlank()) {
            summaryDao.upsert(
                SummaryEntity(
                    conversationId = conversationId,
                    summary = "Earlier topics discussed: $snippet",
                    messageCountCovered = count
                )
            )
        }
    }

    companion object {
        const val DEFAULT_CONVERSATION_ID = 1L
    }
}
