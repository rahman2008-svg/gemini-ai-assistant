package com.example.engine

import android.view.inputmethod.InputConnection

class TextEngine {
    private val composingText = StringBuilder()

    fun getComposingText(): String = composingText.toString()

    fun clearComposing() {
        composingText.clear()
    }

    fun hasComposingText(): Boolean = composingText.isNotEmpty()

    fun handleCharacter(char: Char, ic: InputConnection?) {
        composingText.append(char)
        ic?.setComposingText(composingText.toString(), 1)
    }

    fun handleDelete(ic: InputConnection?) {
        if (composingText.isNotEmpty()) {
            composingText.deleteAt(composingText.length - 1)
            if (composingText.isNotEmpty()) {
                ic?.setComposingText(composingText.toString(), 1)
            } else {
                ic?.commitText("", 1)
            }
        } else {
            // Delete actual character before cursor if there's no active composition
            ic?.deleteSurroundingText(1, 0)
        }
    }

    fun commitComposingWord(ic: InputConnection?, wordOverride: String? = null) {
        val textToCommit = wordOverride ?: composingText.toString()
        if (textToCommit.isNotEmpty()) {
            ic?.commitText(textToCommit, 1)
            clearComposing()
        }
    }

    fun commitSpace(ic: InputConnection?) {
        if (composingText.isNotEmpty()) {
            commitComposingWord(ic)
        }
        ic?.commitText(" ", 1)
    }

    // Extracts the prior word before the active composition to feed the bigram predictor
    fun getPreviousWord(ic: InputConnection?): String? {
        val beforeText = ic?.getTextBeforeCursor(100, 0) ?: return null
        val trimmed = beforeText.trim()
        if (trimmed.isEmpty()) return null
        
        // Find indices
        val textStr = beforeText.toString()
        val words = textStr.split(Regex("\\s+"))
        
        if (composingText.isNotEmpty() && words.size > 1) {
            return words[words.size - 2].filter { it.isLetter() }
        } else if (composingText.isEmpty() && words.isNotEmpty()) {
            return words.last().filter { it.isLetter() }
        }
        return null
    }
}
