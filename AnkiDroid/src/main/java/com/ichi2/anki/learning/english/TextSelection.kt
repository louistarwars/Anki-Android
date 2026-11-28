// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.learning.english

/** Finds words and sentences in a text, for the reader and the share target */
object TextSelection {
    private fun isWordChar(c: Char) = c.isLetterOrDigit() || c == '\'' || c == '’' || c == '-'

    /** The word at [offset] of [text], or `null` if [offset] isn't on a word */
    fun wordAt(
        text: String,
        offset: Int,
    ): IntRange? {
        if (text.isEmpty()) return null
        val index = offset.coerceIn(0, text.length - 1)
        if (!isWordChar(text[index])) return null
        var start = index
        while (start > 0 && isWordChar(text[start - 1])) start--
        var end = index
        while (end < text.length - 1 && isWordChar(text[end + 1])) end++
        // don't include quotes or hyphens around the word
        while (start < end && !text[start].isLetterOrDigit()) start++
        while (end > start && !text[end].isLetterOrDigit()) end--
        return start..end
    }

    /** The sentence containing [range] of [text] */
    fun sentenceAround(
        text: String,
        range: IntRange,
    ): String {
        val enders = charArrayOf('.', '!', '?', '\n')
        var start = range.first
        while (start > 0 && text[start - 1] !in enders) start--
        var end = range.last
        while (end < text.length - 1 && text[end] !in enders) end++
        return text.substring(start, end + 1).trim()
    }

    private val wordRegex = Regex("[\\p{L}\\p{N}][\\p{L}\\p{N}'’-]*")

    /** The words of [text], in order */
    fun words(text: String): List<String> = wordRanges(text).map { text.substring(it) }

    /** The positions of the words of [text], in order */
    fun wordRanges(text: String): List<IntRange> =
        wordRegex
            .findAll(text)
            .map { match ->
                var end = match.range.last
                while (end > match.range.first && text[end] in "'’-") end--
                match.range.first..end
            }.toList()

    /** How many different words of [text] are in [known]: see [EnglishWords.normalize] */
    fun coverage(
        text: String,
        known: Set<String>,
    ): Coverage {
        val unique = words(text).map { EnglishWords.normalize(it) }.filter { it.isNotEmpty() }.toSet()
        return Coverage(words = unique.size, known = unique.count { it in known })
    }

    data class Coverage(
        val words: Int,
        val known: Int,
    ) {
        val percent: Int get() = if (words == 0) 0 else known * 100 / words
    }
}
