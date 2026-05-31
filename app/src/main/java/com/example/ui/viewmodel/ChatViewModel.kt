package com.example.ui.viewmodel

import android.app.Application
import androidx.lifecycle.*
import com.example.data.database.AppDatabase
import com.example.data.database.ChatMessage
import com.example.data.database.ChatSession
import com.example.data.repository.ChatRepository
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch

class ChatViewModel(application: Application) : AndroidViewModel(application) {

    private val db = AppDatabase.getDatabase(application)
    private val repository = ChatRepository(db.chatDao())

    // UI state for sessions
    val sessions: StateFlow<List<ChatSession>> = repository.allSessions
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

    // Current active session ID
    private val _currentSessionId = MutableStateFlow<Long?>(null)
    val currentSessionId: StateFlow<Long?> = _currentSessionId.asStateFlow()

    // Current active session object
    val currentSession: StateFlow<ChatSession?> = combine(sessions, _currentSessionId) { list, id ->
        list.find { it.id == id }
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = null
    )

    // Messages flow for the selected session
    val currentMessages: StateFlow<List<ChatMessage>> = _currentSessionId
        .flatMapLatest { id ->
            if (id != null) {
                repository.getMessagesForSession(id)
            } else {
                flowOf(emptyList())
            }
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

    // Input text in chat box
    val inputText = MutableStateFlow("")

    // Model configuration panel state
    val selectedModel = MutableStateFlow("gemini-3.5-flash")
    val selectedTemperature = MutableStateFlow(0.7f)
    val systemInstructionText = MutableStateFlow("You are a helpful and polite AI Assistant.")

    // Track state of active loading (sending)
    val isSending: StateFlow<Boolean> = currentMessages.map { messages ->
        messages.any { it.status == "sending" }
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = false
    )

    init {
        // Automatically select the latest session if any exists
        viewModelScope.launch {
            sessions.collectFirst { list ->
                if (list.isNotEmpty() && _currentSessionId.value == null) {
                    _currentSessionId.value = list.first().id
                }
            }
        }
    }

    private suspend fun <T> Flow<T>.collectFirst(action: suspend (T) -> Unit) {
        val flow = this
        flow.take(1).collect(action)
    }

    fun selectSession(sessionId: Long) {
        _currentSessionId.value = sessionId
    }

    fun startNewSession(onCreated: (Long) -> Unit = {}) {
        viewModelScope.launch {
            val title = "New Chat"
            val newId = repository.createNewSession(
                title = title,
                modelName = selectedModel.value,
                temperature = selectedTemperature.value
            )
            _currentSessionId.value = newId
            onCreated(newId)
        }
    }

    fun deleteSession(sessionId: Long) {
        viewModelScope.launch {
            repository.deleteSession(sessionId)
            if (_currentSessionId.value == sessionId) {
                // If we deleted the active session, fallback to the latest one left
                val remaining = sessions.value.filter { it.id != sessionId }
                if (remaining.isNotEmpty()) {
                    _currentSessionId.value = remaining.first().id
                } else {
                    _currentSessionId.value = null
                }
            }
        }
    }

    fun editSessionTitle(sessionId: Long, newTitle: String) {
        viewModelScope.launch {
            repository.updateSessionTitle(sessionId, newTitle)
        }
    }

    fun clearActiveSessionHistory() {
        val sessionId = _currentSessionId.value ?: return
        viewModelScope.launch {
            repository.clearSessionMessages(sessionId)
        }
    }

    fun sendPrompt(prompt: String = inputText.value.trim()) {
        if (prompt.isEmpty()) return
        val sessionId = _currentSessionId.value
        val currentSess = currentSession.value

        viewModelScope.launch {
            inputText.value = "" // Clear input field immediately for crisp response feel
            
            if (sessionId == null || currentSess == null) {
                // No session active—auto-create a session first!
                val newId = repository.createNewSession(
                    title = if (prompt.length > 25) prompt.substring(0, 22) + "..." else prompt,
                    modelName = selectedModel.value,
                    temperature = selectedTemperature.value
                )
                _currentSessionId.value = newId
                
                // Get the newly created session
                val newlyCreated = repository.allSessions.first().find { it.id == newId }
                if (newlyCreated != null) {
                    repository.sendMessageToGemini(
                        sessionId = newId,
                        userPrompt = prompt,
                        session = newlyCreated,
                        systemInstruction = systemInstructionText.value.ifBlank { null }
                    )
                }
            } else {
                // Use active session
                repository.sendMessageToGemini(
                    sessionId = sessionId,
                    userPrompt = prompt,
                    session = currentSess,
                    systemInstruction = systemInstructionText.value.ifBlank { null }
                )
            }
        }
    }

    class Factory(private val application: Application) : ViewModelProvider.Factory {
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            if (modelClass.isAssignableFrom(ChatViewModel::class.java)) {
                @Suppress("UNCHECKED_CAST")
                return ChatViewModel(application) as T
            }
            throw IllegalArgumentException("Unknown ViewModel class")
        }
    }
}
