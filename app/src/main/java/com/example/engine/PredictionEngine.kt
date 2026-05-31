package com.example.engine

import android.content.Context
import android.util.Log
import com.example.data.WordDao
import com.example.data.UserHistory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.InputStreamReader

class PredictionEngine(
    private val context: Context,
    private val wordDao: WordDao
) {
    private val englishWords = mutableListOf<String>()
    private val banglaWords = mutableListOf<String>()

    val banglishMap = mapOf(
        "ami" to "আমি",
        "tumi" to "তুমি",
        "amra" to "আমরা",
        "tomra" to "তোমরা",
        "bhalo" to "ভালো",
        "kemon" to "কেমন",
        "acho" to "আছো",
        "amar" to "আমার",
        "sonar" to "সোনার",
        "bangla" to "বাংলা",
        "bangladesh" to "বাংলাদেশ",
        "dhaka" to "ঢাকা",
        "bhat" to "ভাত",
        "khabo" to "খাবো",
        "korchi" to "করছি",
        "jacchi" to "যাচ্ছি",
        "aschi" to "আসছি",
        "ekta" to "একটি",
        "ebong" to "এবং",
        "kintu" to "কিন্তু",
        "karon" to "কারণ",
        "jodi" to "যদি",
        "tobe" to "তবে",
        "ei" to "এই",
        "shei" to "সেই",
        "sob" to "সব",
        "onek" to "অনেক",
        "olpo" to "অল্প",
        "kichu" to "কিছু",
        "notun" to "নতুন",
        "shubho" to "শুভ",
        "dhonnobad" to "ধন্যবাদ",
        "desh" to "দেশ",
        "boi" to "বই",
        "kolom" to "কলম",
        "kaj" to "কাজ",
        "khela" to "খেলা",
        "gan" to "গান",
        "sundor" to "সুন্দর",
        "khub" to "খুব",
        "hobe" to "হবে",
        "na" to "না"
    )

    suspend fun loadDictionaries() = withContext(Dispatchers.IO) {
        try {
            context.assets.open("dictionary_en.txt").use { input ->
                BufferedReader(InputStreamReader(input)).use { reader ->
                    var line: String?
                    while (reader.readLine().also { line = it } != null) {
                        line?.trim()?.let { if (it.isNotEmpty()) englishWords.add(it) }
                    }
                }
            }
            context.assets.open("dictionary_bn.txt").use { input ->
                BufferedReader(InputStreamReader(input)).use { reader ->
                    var line: String?
                    while (reader.readLine().also { line = it } != null) {
                        line?.trim()?.let { if (it.isNotEmpty()) banglaWords.add(it) }
                    }
                }
            }
        } catch (e: Exception) {
            Log.e("PredictionEngine", "Error loading dictionaries", e)
        }
    }

    // Handles predictive and auto-corrective word lookups offline
    suspend fun getPredictions(
        prefix: String,
        contextWord: String?,
        isBanglaMode: Boolean
    ): List<String> = withContext(Dispatchers.IO) {
        if (prefix.isEmpty()) {
            if (contextWord != null) {
                val dbPredictions = wordDao.getPredictionsForContext(contextWord).map { it.word }
                if (dbPredictions.isNotEmpty()) return@withContext dbPredictions
            }
            return@withContext emptyList()
        }

        val result = mutableListOf<String>()

        // 1. Phonics/Banglish mappings
        if (isBanglaMode) {
            val banglishMatch = banglishMap[prefix.lowercase()]
            if (banglishMatch != null) {
                result.add(banglishMatch)
            }
            banglishMap.forEach { (banglish, bangla) ->
                if (banglish.startsWith(prefix.lowercase()) && banglish != prefix.lowercase()) {
                    if (result.size < 5 && !result.contains(bangla)) {
                        result.add(bangla)
                    }
                }
            }
        }

        // 2. Room typing database prefix suggestions
        try {
            val dbPrefixMatches = wordDao.getPredictionsForPrefix(prefix).map { it.word }
            result.addAll(dbPrefixMatches)
        } catch (e: Exception) {
            Log.e("PredictionEngine", "DB query error", e)
        }

        // 3. Dictionary asset suggestions
        val dict = if (isBanglaMode) banglaWords else englishWords
        for (word in dict) {
            if (word.startsWith(prefix, ignoreCase = true)) {
                if (!result.contains(word)) {
                    result.add(word)
                }
            }
            if (result.size >= 6) break
        }

        // 4. Auto-correction spelling searches
        if (result.isEmpty() && prefix.length > 2) {
            val candidates = dict.map { word ->
                Pair(word, levenshtein(prefix.lowercase(), word.lowercase()))
            }
            .filter { it.second <= 1 || (prefix.length > 5 && it.second <= 2) }
            .sortedBy { it.second }
            .map { it.first }
            
            result.addAll(candidates.take(3))
        }

        return@withContext result.distinct().take(5)
    }

    suspend fun learnWord(word: String, contextWord: String?) = withContext(Dispatchers.IO) {
        if (word.isBlank() || word.length > 30) return@withContext
        try {
            val existing = wordDao.getWordWithContext(word, contextWord)
            if (existing != null) {
                wordDao.update(existing.copy(count = existing.count + 1, timestamp = System.currentTimeMillis()))
            } else {
                wordDao.insert(UserHistory(word = word, context = contextWord, count = 1))
            }
        } catch (e: Exception) {
            Log.e("PredictionEngine", "Error learning word", e)
        }
    }

    private fun levenshtein(s1: String, s2: String): Int {
        val dp = Array(s1.length + 1) { IntArray(s2.length + 1) }
        for (i in 0..s1.length) dp[i][0] = i
        for (j in 0..s2.length) dp[0][j] = j
        for (i in 1..s1.length) {
            for (j in 1..s2.length) {
                val cost = if (s1[i - 1] == s2[j - 1]) 0 else 1
                dp[i][j] = minOf(
                    dp[i - 1][j] + 1,
                    dp[i][j - 1] + 1,
                    dp[i - 1][j - 1] + cost
                )
            }
        }
        return dp[s1.length][s2.length]
    }
}
