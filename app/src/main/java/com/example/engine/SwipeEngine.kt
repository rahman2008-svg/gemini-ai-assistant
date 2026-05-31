package com.example.engine

import android.graphics.PointF
import kotlin.math.hypot

class SwipeEngine {

    // Relative keyboard layout positions of characters on a standard QWERTY layout (used for distance check)
    // Row 0 has 10 keys, Row 1 has 9 keys, Row 2 has 7 keys, normalized to 0.0 .. 1.0 of row length.
    private val keyRatios = mapOf(
        'q' to Pair(0.05f, 0.16f), 'w' to Pair(0.15f, 0.16f), 'e' to Pair(0.25f, 0.16f), 'r' to Pair(0.35f, 0.16f),
        't' to Pair(0.45f, 0.16f), 'y' to Pair(0.55f, 0.16f), 'u' to Pair(0.65f, 0.16f), 'i' to Pair(0.75f, 0.16f),
        'o' to Pair(0.85f, 0.16f), 'p' to Pair(0.95f, 0.16f),

        'a' to Pair(0.10f, 0.50f), 's' to Pair(0.20f, 0.50f), 'd' to Pair(0.30f, 0.50f), 'f' to Pair(0.40f, 0.50f),
        'g' to Pair(0.50f, 0.50f), 'h' to Pair(0.60f, 0.50f), 'j' to Pair(0.70f, 0.50f), 'k' to Pair(0.80f, 0.50f),
        'l' to Pair(0.90f, 0.50f),

        'z' to Pair(0.20f, 0.83f), 'x' to Pair(0.30f, 0.83f), 'c' to Pair(0.40f, 0.83f), 'v' to Pair(0.50f, 0.83f),
        'b' to Pair(0.60f, 0.83f), 'n' to Pair(0.70f, 0.83f), 'm' to Pair(0.80f, 0.83f)
    )

    // Translates pixel movement stream to relative coordinate series (0..1)
    fun processSwipePath(
        pathPoints: List<PointF>,
        keyboardWidth: Float,
        keyboardHeight: Float,
        dictionary: List<String>,
        isBanglaMode: Boolean
    ): List<String> {
        if (pathPoints.size < 4 || keyboardWidth <= 0 || keyboardHeight <= 0 || dictionary.isEmpty()) {
            return emptyList()
        }

        // 1. Convert pixel coordinate path to character sequences
        val keySequence = mutableListOf<Char>()
        for (point in pathPoints) {
            val rx = point.x / keyboardWidth
            val ry = point.y / keyboardHeight
            val closestChar = findClosestCharacter(rx, ry)
            if (closestChar != null && (keySequence.isEmpty() || keySequence.last() != closestChar)) {
                keySequence.add(closestChar)
            }
        }

        if (keySequence.size < 3) return emptyList()

        // 2. Filter candidates matching subsequence ordering
        val candidates = mutableListOf<Pair<String, Float>>()
        val firstChar = keySequence.first()
        val lastChar = keySequence.last()

        for (word in dictionary) {
            val lowercaseWord = word.lowercase()
            if (lowercaseWord.length < 3) continue

            // Must match first and last characters near path ends
            if (distanceBetweenChars(firstChar, lowercaseWord.first()) > 0.35f ||
                distanceBetweenChars(lastChar, lowercaseWord.last()) > 0.35f) {
                continue
            }

            // Word must be a subsequence of the swiped path
            if (isSubsequence(lowercaseWord, keySequence)) {
                // Calculate physical distance score
                val score = calculatePathDistanceScore(lowercaseWord, pathPoints, keyboardWidth, keyboardHeight)
                candidates.add(Pair(word, score))
            }
        }

        // Return top predictions with the lowest physical drift score
        return candidates.sortedBy { it.second }.map { it.first }.take(3)
    }

    private fun findClosestCharacter(rx: Float, ry: Float): Char? {
        var minDistance = Float.MAX_VALUE
        var closest: Char? = null
        for ((char, pos) in keyRatios) {
            val dist = hypot(rx - pos.first, ry - pos.second)
            if (dist < minDistance) {
                minDistance = dist
                closest = char
            }
        }
        return closest
    }

    private fun distanceBetweenChars(c1: Char, c2: Char): Float {
        val p1 = keyRatios[c1] ?: return 1.0f
        val p2 = keyRatios[c2] ?: return 1.0f
        return hypot(p1.first - p2.first, p1.second - p2.second)
    }

    private fun isSubsequence(word: String, pathSec: List<Char>): Boolean {
        var wordIndex = 0
        var pathIndex = 0
        while (wordIndex < word.length && pathIndex < pathSec.size) {
            if (word[wordIndex] == pathSec[pathIndex] || distanceBetweenChars(word[wordIndex], pathSec[pathIndex]) < 0.25f) {
                wordIndex++
            }
            pathIndex++
        }
        return wordIndex == word.length
    }

    private fun calculatePathDistanceScore(
        word: String,
        points: List<PointF>,
        width: Float,
        height: Float
    ): Float {
        var totalDrift = 0.0f
        for (char in word) {
            val charPos = keyRatios[char] ?: continue
            val charWorldX = charPos.first * width
            val charWorldY = charPos.second * height

            // Find the closest point in user swipe path to the actual key
            var minPointDrift = Float.MAX_VALUE
            for (point in points) {
                val dist = hypot(point.x - charWorldX, point.y - charWorldY)
                if (dist < minPointDrift) {
                    minPointDrift = dist
                }
            }
            totalDrift += minPointDrift
        }
        return totalDrift / word.length
    }
}
