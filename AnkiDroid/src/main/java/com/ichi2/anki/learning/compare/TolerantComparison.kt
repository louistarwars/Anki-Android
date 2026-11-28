// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.learning.compare

import anki.scheduler.CardAnswer.Rating
import java.text.Normalizer
import kotlin.math.min

/**
 * Compares an answer typed (or said) by the learner with the expected answer, word by word, forgiving
 * what doesn't matter when learning a text or a word:
 * - case, punctuation and quotation marks
 * - accents, optionally (`é` = `e`)
 * - British and American spellings (`colour` = `color`), see [EnglishSpelling]
 * - small typos: one wrong letter in a word of 4+ letters, two in a word of 8+ letters
 *
 * The words of the expected answer are aligned with the typed words (longest common subsequence),
 * so a forgotten word doesn't make all the following words wrong.
 */
object TolerantComparison {
    data class Options(
        val ignoreAccents: Boolean = true,
        val englishSpelling: Boolean = true,
    )

    enum class WordStatus {
        /** The word was typed, as expected */
        CORRECT,

        /** The word was typed, with a small typo */
        TYPO,

        /** The word wasn't typed */
        MISSING,
    }

    /**
     * A word of the expected answer
     * @param text the word as written in the expected answer, with its punctuation
     * @param typed what the learner typed for this word, if [status] is [WordStatus.TYPO]
     */
    data class Word(
        val text: String,
        val status: WordStatus,
        val typed: String? = null,
    )

    /**
     * @param score 0.0 to 1.0: the share of the expected words which were typed (typos count 3/4),
     * reduced by extra words
     * @param words the words of [expected], with their status
     * @param extraWords typed words which aren't in the expected answer
     * @param expected the expected answer which matched best (one of the accepted variants)
     */
    data class Result(
        val score: Double,
        val words: List<Word>,
        val extraWords: List<String>,
        val expected: String,
    ) {
        val isPerfect: Boolean get() = words.all { it.status == WordStatus.CORRECT } && extraWords.isEmpty()

        /** The grade suggested for this answer */
        val suggestedRating: Rating
            get() =
                when {
                    score >= 0.85 -> Rating.GOOD
                    score >= 0.5 -> Rating.HARD
                    else -> Rating.AGAIN
                }
    }

    /** Compares [typed] with each accepted answer, and returns the best match */
    fun compareBest(
        accepted: List<String>,
        typed: String,
        options: Options = Options(),
    ): Result =
        accepted
            .filter { it.isNotBlank() }
            .ifEmpty { listOf("") }
            .map { compare(it, typed, options) }
            .maxBy { it.score }

    fun compare(
        expected: String,
        typed: String,
        options: Options = Options(),
    ): Result {
        val expectedTokens = tokens(expected, options)
        val typedTokens = tokens(typed, options)
        val expectedUnits = expectedTokens.filter { it.unit.isNotEmpty() }
        val typedUnits = typedTokens.filter { it.unit.isNotEmpty() }

        val alignment = align(expectedUnits.map { it.unit }, typedUnits.map { it.unit })
        val statusOfUnit = HashMap<Int, Pair<WordStatus, String?>>()
        val usedTyped = HashSet<Int>()
        for ((expectedIndex, typedIndex, exact) in alignment) {
            val status = if (exact) WordStatus.CORRECT else WordStatus.TYPO
            statusOfUnit[expectedIndex] = status to if (exact) null else typedUnits[typedIndex].text
            usedTyped += typedIndex
        }

        var unitIndex = 0
        val words =
            expectedTokens.map { token ->
                if (token.unit.isEmpty()) {
                    // punctuation only: not compared
                    Word(token.text, WordStatus.CORRECT)
                } else {
                    val (status, typedWord) = statusOfUnit[unitIndex] ?: (WordStatus.MISSING to null)
                    unitIndex++
                    Word(token.text, status, typedWord)
                }
            }
        val extraWords = typedUnits.filterIndexed { index, _ -> index !in usedTyped }.map { it.text }

        val correct = words.count { it.status == WordStatus.CORRECT && normalize(it.text, options).isNotEmpty() }
        val typos = words.count { it.status == WordStatus.TYPO }
        val score =
            if (expectedUnits.isEmpty()) {
                if (typedUnits.isEmpty()) 1.0 else 0.0
            } else {
                ((correct + 0.75 * typos) / (expectedUnits.size + 0.5 * extraWords.size)).coerceIn(0.0, 1.0)
            }
        return Result(score, words, extraWords, expected)
    }

    private data class Token(
        val text: String,
        val unit: String,
    )

    private val htmlTagRegex = Regex("<[^>]*>")
    private val whitespaceRegex = Regex("\\s+")

    private fun tokens(
        text: String,
        options: Options,
    ): List<Token> =
        text
            .replace(htmlTagRegex, " ")
            .replace("&nbsp;", " ")
            .split(whitespaceRegex)
            .filter { it.isNotEmpty() }
            .map { Token(it, comparableUnit(it, options)) }

    private val combiningMarksRegex = Regex("\\p{Mn}+")
    private val nonAlphanumericRegex = Regex("[^\\p{L}\\p{N}]+")

    /** The word in lowercase, without punctuation (and without accents, if [Options.ignoreAccents]) */
    fun normalize(
        word: String,
        options: Options = Options(),
    ): String {
        var result = word.lowercase().replace("œ", "oe").replace("æ", "ae")
        if (options.ignoreAccents) {
            result = Normalizer.normalize(result, Normalizer.Form.NFD).replace(combiningMarksRegex, "")
        }
        return result.replace(nonAlphanumericRegex, "")
    }

    private fun comparableUnit(
        word: String,
        options: Options,
    ): String {
        val normalized = normalize(word, options)
        return if (options.englishSpelling) EnglishSpelling.canonical(normalized) else normalized
    }

    private data class Match(
        val expectedIndex: Int,
        val typedIndex: Int,
        val exact: Boolean,
    )

    /**
     * Aligns the two sequences of words: weighted longest common subsequence, where an exact match
     * counts 1 and a typo 0.75.
     */
    private fun align(
        expected: List<String>,
        typed: List<String>,
    ): List<Match> {
        val n = expected.size
        val m = typed.size
        val best = Array(n + 1) { DoubleArray(m + 1) }
        for (i in 1..n) {
            for (j in 1..m) {
                val weight = matchWeight(expected[i - 1], typed[j - 1])
                val diagonal = if (weight > 0) best[i - 1][j - 1] + weight else Double.NEGATIVE_INFINITY
                best[i][j] = maxOf(best[i - 1][j], best[i][j - 1], diagonal)
            }
        }
        val matches = ArrayList<Match>()
        var i = n
        var j = m
        while (i > 0 && j > 0) {
            val weight = matchWeight(expected[i - 1], typed[j - 1])
            when {
                weight > 0 && best[i][j] == best[i - 1][j - 1] + weight -> {
                    matches += Match(i - 1, j - 1, exact = weight == 1.0)
                    i--
                    j--
                }
                best[i][j] == best[i - 1][j] -> i--
                else -> j--
            }
        }
        return matches.reversed()
    }

    private fun matchWeight(
        expected: String,
        typed: String,
    ): Double {
        if (expected == typed) return 1.0
        val allowed =
            when {
                expected.length >= 8 -> 2
                expected.length >= 4 -> 1
                else -> 0
            }
        if (allowed == 0 || kotlin.math.abs(expected.length - typed.length) > allowed) return 0.0
        return if (editDistance(expected, typed) <= allowed) 0.75 else 0.0
    }

    /** Damerau-Levenshtein distance (optimal string alignment): a swap of two letters is one typo */
    fun editDistance(
        a: String,
        b: String,
    ): Int {
        val d = Array(a.length + 1) { IntArray(b.length + 1) }
        for (i in 0..a.length) d[i][0] = i
        for (j in 0..b.length) d[0][j] = j
        for (i in 1..a.length) {
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                d[i][j] = min(min(d[i - 1][j] + 1, d[i][j - 1] + 1), d[i - 1][j - 1] + cost)
                if (i > 1 && j > 1 && a[i - 1] == b[j - 2] && a[i - 2] == b[j - 1]) {
                    d[i][j] = min(d[i][j], d[i - 2][j - 2] + 1)
                }
            }
        }
        return d[a.length][b.length]
    }

    /** Splits a field listing accepted answers: `color; colour | hue` */
    fun splitVariants(field: String): List<String> =
        field
            .replace(htmlTagRegex, " ")
            .split(';', '|')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
}
