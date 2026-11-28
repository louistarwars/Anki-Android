// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.learning

import anki.scheduler.CardAnswer.Rating
import com.ichi2.anki.learning.compare.EnglishSpelling
import com.ichi2.anki.learning.compare.TolerantComparison
import com.ichi2.anki.learning.compare.TolerantComparison.Options
import com.ichi2.anki.learning.compare.TolerantComparison.WordStatus
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TolerantComparisonTest {
    private fun statuses(result: TolerantComparison.Result) = result.words.map { it.status }

    @Test
    fun `identical answers are perfect`() {
        val result = TolerantComparison.compare("Je pense, donc je suis.", "Je pense, donc je suis.")
        assertTrue(result.isPerfect)
        assertEquals(1.0, result.score)
        assertEquals(Rating.GOOD, result.suggestedRating)
    }

    @Test
    fun `case, punctuation and quotation marks are ignored`() {
        val result = TolerantComparison.compare("« Je pense, donc je suis. »", "je pense donc je suis")
        assertTrue(result.isPerfect, result.toString())
    }

    @Test
    fun `accents are ignored if enabled`() {
        assertTrue(TolerantComparison.compare("Le cœur a ses raisons", "le coeur a ses raisons").isPerfect)
        assertTrue(TolerantComparison.compare("été", "ete").isPerfect)
        assertFalse(TolerantComparison.compare("été", "ete", Options(ignoreAccents = false)).isPerfect)
    }

    @Test
    fun `a forgotten word doesn't make the following words wrong`() {
        val result = TolerantComparison.compare("Il faut cultiver notre jardin", "Il faut cultiver jardin")
        assertEquals(
            listOf(WordStatus.CORRECT, WordStatus.CORRECT, WordStatus.CORRECT, WordStatus.MISSING, WordStatus.CORRECT),
            statuses(result),
        )
        assertEquals(0.8, result.score, 0.001)
        assertEquals(Rating.HARD, result.suggestedRating)
    }

    @Test
    fun `small typos are accepted`() {
        val result = TolerantComparison.compare("necessary", "neccessary")
        assertEquals(listOf(WordStatus.TYPO), statuses(result))
        assertEquals("neccessary", result.words.single().typed)
        assertEquals(0.75, result.score, 0.001)
    }

    @Test
    fun `swapped letters are one typo`() {
        assertEquals(1, TolerantComparison.editDistance("liberty", "libetry"))
        assertEquals(
            WordStatus.TYPO,
            TolerantComparison
                .compare("liberty", "libetry")
                .words
                .single()
                .status,
        )
    }

    @Test
    fun `short words must be exact`() {
        assertEquals(
            WordStatus.MISSING,
            TolerantComparison
                .compare("cat", "cut")
                .words
                .single()
                .status,
        )
    }

    @Test
    fun `extra words lower the score`() {
        val result = TolerantComparison.compare("give up", "give it up")
        assertEquals(listOf("it"), result.extraWords)
        assertTrue(result.score < 1.0)
        assertFalse(result.isPerfect)
    }

    @Test
    fun `British and American spellings are equal`() {
        assertTrue(TolerantComparison.compare("colour", "color").isPerfect)
        assertTrue(TolerantComparison.compare("organise", "organize").isPerfect)
        assertTrue(TolerantComparison.compare("analysed", "analyzed").isPerfect)
        assertTrue(TolerantComparison.compare("travelled", "traveled").isPerfect)
        assertTrue(TolerantComparison.compare("centre", "center").isPerfect)
        assertTrue(TolerantComparison.compare("grey", "gray").isPerfect)
    }

    @Test
    fun `unrelated words are not merged by spelling rules`() {
        assertEquals("four", EnglishSpelling.canonical("four"))
        assertEquals("hour", EnglishSpelling.canonical("hour"))
        assertEquals("size", EnglishSpelling.canonical("size"))
        assertEquals("filled", EnglishSpelling.canonical("filled"))
    }

    @Test
    fun `the best accepted variant is used`() {
        val result = TolerantComparison.compareBest(listOf("to look for", "to search for"), "search for")
        assertEquals("to search for", result.expected)
        assertEquals(1, result.words.count { it.status == WordStatus.MISSING })
    }

    @Test
    fun `variants are split on semicolons and pipes`() {
        assertEquals(listOf("colour", "color", "hue"), TolerantComparison.splitVariants("colour; color | hue"))
        assertEquals(emptyList(), TolerantComparison.splitVariants(" "))
    }

    @Test
    fun `nothing typed is wrong`() {
        val result = TolerantComparison.compare("Paris", "")
        assertEquals(0.0, result.score)
        assertEquals(Rating.AGAIN, result.suggestedRating)
    }

    @Test
    fun `html of the expected answer is ignored`() {
        assertTrue(TolerantComparison.compare("<b>give</b>&nbsp;up", "give up").isPerfect)
    }
}
