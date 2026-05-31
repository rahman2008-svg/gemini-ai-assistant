package com.example.data.repository

import com.example.data.api.Content
import com.example.data.api.GenerateContentRequest
import com.example.data.api.GeminiApiClient
import com.example.data.api.Part
import com.example.data.database.ChatDao
import com.example.data.database.ChatMessage
import com.example.data.database.ChatSession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

class ChatRepository(private val chatDao: ChatDao) {

    val allSessions: Flow<List<ChatSession>> = chatDao.getAllSessions()

    fun getMessagesForSession(sessionId: Long): Flow<List<ChatMessage>> {
        return chatDao.getMessagesForSession(sessionId)
    }

    suspend fun createNewSession(title: String, modelName: String, temperature: Float): Long = withContext(Dispatchers.IO) {
        val session = ChatSession(
            title = title,
            modelName = modelName,
            temperature = temperature
        )
        chatDao.insertSession(session)
    }

    suspend fun updateSessionTitle(sessionId: Long, newTitle: String) = withContext(Dispatchers.IO) {
        val sessions = chatDao.getAllSessions().first()
        val session = sessions.find { it.id == sessionId }
        if (session != null) {
            chatDao.updateSession(session.copy(title = newTitle))
        }
    }

    suspend fun deleteSession(sessionId: Long) = withContext(Dispatchers.IO) {
        chatDao.deleteSessionById(sessionId)
    }

    suspend fun insertMessage(message: ChatMessage): Long = withContext(Dispatchers.IO) {
        chatDao.insertMessage(message)
    }

    suspend fun clearSessionMessages(sessionId: Long) = withContext(Dispatchers.IO) {
        chatDao.clearMessagesForSession(sessionId)
    }

    /**
     * Sends the prompt to Gemini API while compiling full context from Room.
     * Updates the message states reactively.
     */
    suspend fun sendMessageToGemini(
        sessionId: Long,
        userPrompt: String,
        session: ChatSession,
        systemInstruction: String? = null
    ): Unit = withContext(Dispatchers.IO) {
        // 1. Insert the User message
        val userMsgId = chatDao.insertMessage(
            ChatMessage(
                sessionId = sessionId,
                role = "user",
                text = userPrompt,
                status = "success"
            )
        )

        // 2. Insert placeholder model message in Room
        val placeholderMsgId = chatDao.insertMessage(
            ChatMessage(
                sessionId = sessionId,
                role = "model",
                text = "Thinking...",
                status = "sending"
            )
        )

        // 3. Compile full message context for the Request (filter out "sending" or "error" runs)
        val history = chatDao.getMessagesForSession(sessionId).first()
        val apiContents = history
            .filter { it.status == "success" && it.id != placeholderMsgId && it.id != userMsgId }
            .map {
                Content(
                    role = it.role,
                    parts = listOf(Part(text = it.text))
                )
            }
            .toMutableList()

        // Append the current prompt as the latest turn
        apiContents.add(
            Content(
                role = "user",
                parts = listOf(Part(text = userPrompt))
            )
        )

        // Check for Gemini API Key
        val apiKey = GeminiApiClient.getApiKey()
        if (apiKey.isEmpty()) {
            chatDao.insertMessage(
                ChatMessage(
                    id = placeholderMsgId,
                    sessionId = sessionId,
                    role = "model",
                    text = "API Key not found! Please configure your GEMINI_API_KEY securely in the Secrets panel in AI Studio.",
                    status = "error"
                )
            )
            return@withContext
        }

        // 4. Construct Request
        val request = GenerateContentRequest(
            contents = apiContents,
            generationConfig = com.example.data.api.GenerationConfig(
                temperature = session.temperature
            ),
            systemInstruction = systemInstruction?.let {
                Content(parts = listOf(Part(text = it)))
            }
        )

        try {
            // 5. Call API
            val response = GeminiApiClient.service.generateContent(
                modelName = session.modelName,
                apiKey = apiKey,
                request = request
            )

            // Parse response
            val replyText = response.candidates?.firstOrNull()?.content?.parts?.firstOrNull()?.text
            val errorMsg = response.error?.message

            if (replyText != null) {
                // Success - update the message in database
                chatDao.insertMessage(
                    ChatMessage(
                        id = placeholderMsgId,
                        sessionId = sessionId,
                        role = "model",
                        text = replyText,
                        status = "success"
                    )
                )

                // If session title was the default, automatically update it with a summary or the prompt prefix
                val currentTitle = session.title
                if (currentTitle == "New Chat" || currentTitle.trim().isEmpty()) {
                    val newTitle = if (userPrompt.length > 25) userPrompt.substring(0, 22) + "..." else userPrompt
                    chatDao.updateSession(session.copy(title = newTitle))
                }
            } else if (errorMsg != null) {
                // API returned structured API Error
                chatDao.insertMessage(
                    ChatMessage(
                        id = placeholderMsgId,
                        sessionId = sessionId,
                        role = "model",
                        text = "API Error: $errorMsg",
                        status = "error"
                    )
                )
            } else {
                // Unknown response format
                chatDao.insertMessage(
                    ChatMessage(
                        id = placeholderMsgId,
                        sessionId = sessionId,
                        role = "model",
                        text = "Received empty or unexpected response from model.",
                        status = "error"
                    )
                )
            }
        } catch (e: Exception) {
            // 6. Network/Internal error
            chatDao.insertMessage(
                ChatMessage(
                    id = placeholderMsgId,
                    sessionId = sessionId,
                    role = "model",
                    text = "Network Error: ${e.localizedMessage ?: "Failed to connect to Gemini API. Check your internet connection."}",
                    status = "error"
                )
            )
        }
    }
}
