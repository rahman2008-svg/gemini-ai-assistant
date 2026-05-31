package com.example.service

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.PointF
import android.inputmethodservice.InputMethodService
import android.util.Log
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.lifecycle.*
import androidx.savedstate.*
import com.example.data.SmartKeyboardDatabase
import com.example.engine.PredictionEngine
import com.example.engine.SwipeEngine
import com.example.engine.TextEngine
import com.example.ui.theme.MyApplicationTheme
import com.example.ui.KeyboardView
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

class SmartKeyboardService : InputMethodService(), LifecycleOwner, ViewModelStoreOwner, SavedStateRegistryOwner {

    // --- Lifecycle implementation ---
    private val lifecycleRegistry = LifecycleRegistry(this)
    override val lifecycle: Lifecycle get() = lifecycleRegistry

    private val store = ViewModelStore()
    override val viewModelStore: ViewModelStore get() = store

    private val savedStateRegistryController = SavedStateRegistryController.create(this)
    override val savedStateRegistry: SavedStateRegistry get() = savedStateRegistryController.savedStateRegistry

    // --- Core states and engines ---
    private val serviceJob = SupervisorJob()
    private val serviceScope = CoroutineScope(Dispatchers.Main + serviceJob)

    lateinit var database: SmartKeyboardDatabase
    lateinit var predictionEngine: PredictionEngine
    lateinit var swipeEngine: SwipeEngine
    val textEngine = TextEngine()

    // UI States
    val isBanglaMode = MutableStateFlow(false)
    val suggestions = MutableStateFlow<List<String>>(emptyList())
    val activeContextWord = MutableStateFlow<String?>(null)

    // Clipboard and Emoji states
    private var clipboardManager: ClipboardManager? = null
    private val _clipboardHistory = MutableStateFlow<List<String>>(emptyList())
    val clipboardHistory: StateFlow<List<String>> get() = _clipboardHistory

    private val _recentEmojis = MutableStateFlow<List<String>>(listOf("😀", "😂", "👍", "❤️", "🔥"))
    val recentEmojis: StateFlow<List<String>> get() = _recentEmojis

    override fun onCreate() {
        super.onCreate()
        savedStateRegistryController.performRestore(null)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)

        // Initialize Database & Engines
        database = SmartKeyboardDatabase.getDatabase(this)
        predictionEngine = PredictionEngine(this, database.wordDao)
        swipeEngine = SwipeEngine()

        // Load offline dictionaries
        serviceScope.launch {
            predictionEngine.loadDictionaries()
            updateSuggestions()
        }

        // Initialize Clipboard Manager
        clipboardManager = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        clipboardManager?.let { manager ->
            // Load initial history
            manager.primaryClip?.let { clip ->
                if (clip.itemCount > 0) {
                    val initialText = clip.getItemAt(0).text?.toString()
                    if (!initialText.isNullOrBlank()) {
                        addToClipboardHistory(initialText)
                    }
                }
            }
            // Listen to clipboard mutations
            manager.addPrimaryClipChangedListener {
                manager.primaryClip?.let { clip ->
                    if (clip.itemCount > 0) {
                        val text = clip.getItemAt(0).text?.toString()
                        if (!text.isNullOrBlank()) {
                            addToClipboardHistory(text)
                        }
                    }
                }
            }
        }
    }

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        textEngine.clearComposing()
        activeContextWord.value = textEngine.getPreviousWord(currentInputConnection)
        serviceScope.launch {
            updateSuggestions()
        }
    }

    override fun onCreateInputView(): View {
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_START)

        val composeView = ComposeView(this).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setViewTreeLifecycleOwner(this@SmartKeyboardService)
            setViewTreeViewModelStoreOwner(this@SmartKeyboardService)
            setViewTreeSavedStateRegistryOwner(this@SmartKeyboardService)
        }

        composeView.setContent {
            MyApplicationTheme {
                KeyboardView(service = this@SmartKeyboardService)
            }
        }

        return composeView
    }

    override fun onDestroy() {
        super.onDestroy()
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
        store.clear()
        serviceJob.cancel()
    }

    // --- Business Logic methods ---

    fun handleKeyPress(char: Char) {
        val ic = currentInputConnection ?: return
        textEngine.handleCharacter(char, ic)
        activeContextWord.value = textEngine.getPreviousWord(ic)
        serviceScope.launch {
            updateSuggestions()
        }
    }

    fun handleDelete() {
        val ic = currentInputConnection ?: return
        textEngine.handleDelete(ic)
        activeContextWord.value = textEngine.getPreviousWord(ic)
        serviceScope.launch {
            updateSuggestions()
        }
    }

    fun handleSpace() {
        val ic = currentInputConnection ?: return
        val currentWord = textEngine.getComposingText()
        val prevWord = textEngine.getPreviousWord(ic)

        // Commit current composing word and space
        textEngine.commitSpace(ic)

        // Learn the committed word offline
        if (currentWord.isNotEmpty()) {
            serviceScope.launch {
                predictionEngine.learnWord(currentWord, prevWord)
                activeContextWord.value = currentWord
                updateSuggestions()
            }
        } else {
            activeContextWord.value = prevWord
            serviceScope.launch {
                updateSuggestions()
            }
        }
    }

    fun handleEnter() {
        val ic = currentInputConnection ?: return
        val currentWord = textEngine.getComposingText()
        val prevWord = textEngine.getPreviousWord(ic)

        if (composingTextExists()) {
            textEngine.commitComposingWord(ic)
            if (currentWord.isNotEmpty()) {
                serviceScope.launch {
                    predictionEngine.learnWord(currentWord, prevWord)
                }
            }
        }

        // Send a newline event
        ic.commitText("\n", 1)
        activeContextWord.value = null
        serviceScope.launch {
            updateSuggestions()
        }
    }

    fun selectSuggestion(word: String) {
        val ic = currentInputConnection ?: return
        val prevWord = textEngine.getPreviousWord(ic)
        textEngine.commitComposingWord(ic, word)
        
        // Also feed space following suggestion selection automatically
        ic.commitText(" ", 1)

        activeContextWord.value = word
        serviceScope.launch {
            predictionEngine.learnWord(word, prevWord)
            updateSuggestions()
        }
    }

    fun handleSwipeGesture(pathPoints: List<PointF>, keyboardWidth: Float, keyboardHeight: Float) {
        if (pathPoints.isEmpty() || keyboardWidth <= 0f || keyboardHeight <= 0f) return
        serviceScope.launch {
            val databaseWords = withContext(Dispatchers.IO) {
                // Return dictionary as offline source
                val assetsWords = if (isBanglaMode.value) "dictionary_bn.txt" else "dictionary_en.txt"
                val list = mutableListOf<String>()
                try {
                    assets.open(assetsWords).use { input ->
                        input.bufferedReader().useLines { lines ->
                            list.addAll(lines.filter { it.isNotBlank() })
                        }
                    }
                } catch (e: Exception) {
                    Log.e("SmartKeyboardService", "Swipe read error", e)
                }
                list
            }

            val swipeResults = swipeEngine.processSwipePath(
                pathPoints = pathPoints,
                keyboardWidth = keyboardWidth,
                keyboardHeight = keyboardHeight,
                dictionary = databaseWords,
                isBanglaMode = isBanglaMode.value
            )

            if (swipeResults.isNotEmpty()) {
                val primaryResult = swipeResults.first()
                val ic = currentInputConnection ?: return@launch
                val prevWord = textEngine.getPreviousWord(ic)

                // Swap spelling out to the input field
                textEngine.commitComposingWord(ic, primaryResult)
                ic.commitText(" ", 1)

                predictionEngine.learnWord(primaryResult, prevWord)
                activeContextWord.value = primaryResult

                // update suggestions list to show other path outcomes
                suggestions.value = swipeResults
            }
        }
    }

    fun toggleLanguage() {
        isBanglaMode.value = !isBanglaMode.value
        textEngine.clearComposing()
        activeContextWord.value = textEngine.getPreviousWord(currentInputConnection)
        serviceScope.launch {
            updateSuggestions()
        }
    }

    fun commitTextDirectly(text: String) {
        val ic = currentInputConnection ?: return
        if (composingTextExists()) {
            textEngine.clearComposing()
        }
        ic.commitText(text, 1)
        activeContextWord.value = textEngine.getPreviousWord(ic)
        serviceScope.launch {
            updateSuggestions()
        }
    }

    fun recordUsedEmoji(emoji: String) {
        val current = _recentEmojis.value.toMutableList()
        current.remove(emoji)
        current.add(0, emoji)
        _recentEmojis.value = current.take(10)
    }

    private fun composingTextExists(): Boolean = textEngine.hasComposingText()

    private suspend fun updateSuggestions() {
        val currentComposing = textEngine.getComposingText()
        val contextWValue = activeContextWord.value
        val isBmValue = isBanglaMode.value

        val results = predictionEngine.getPredictions(
            prefix = currentComposing,
            contextWord = contextWValue,
            isBanglaMode = isBmValue
        )
        suggestions.value = results
    }

    private fun addToClipboardHistory(text: String) {
        val current = _clipboardHistory.value.toMutableList()
        current.remove(text)
        current.add(0, text)
        _clipboardHistory.value = current.take(20)
    }

    // Clipboard add helper (manual)
    fun copyToClipboard(text: String) {
        clipboardManager?.let { manager ->
            val clip = ClipData.newPlainText("IME Copy", text)
            manager.setPrimaryClip(clip)
        }
    }
}
