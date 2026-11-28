// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.learning

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import anki.scheduler.CardAnswer.Rating
import com.ichi2.anki.RobolectricTest
import com.ichi2.anki.learning.handsfree.HandsFreeController
import com.ichi2.anki.learning.handsfree.HandsFreeController.Status
import com.ichi2.anki.learning.handsfree.LanguageGuess
import com.ichi2.anki.learning.handsfree.Speech
import com.ichi2.anki.learning.handsfree.VoiceCommand
import com.ichi2.anki.learning.handsfree.VoiceCommands
import com.ichi2.anki.libanki.CardType
import kotlinx.coroutines.test.advanceUntilIdle
import org.junit.Test
import org.junit.runner.RunWith
import java.util.Locale
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertNull

@RunWith(AndroidJUnit4::class)
class HandsFreeTest : RobolectricTest() {
    /** Says the [utterances], one per call to [listen] */
    private class FakeSpeech(
        context: Context,
        vararg utterances: List<String>,
        override val isRecognitionAvailable: Boolean = true,
    ) : Speech(context) {
        private val toSay = ArrayDeque(utterances.toList())
        val spoken = mutableListOf<Pair<String, Locale>>()
        val listenedIn = mutableListOf<Locale>()

        override suspend fun speak(
            text: String,
            locale: Locale,
        ): Boolean {
            spoken += text to locale
            return true
        }

        override suspend fun listen(locale: Locale): List<String> {
            listenedIn += locale
            return toSay.removeFirstOrNull().orEmpty()
        }

        override fun stop() = Unit

        override fun shutdown() = Unit
    }

    @Test
    fun `grades are understood in French and English`() {
        fun grade(text: String) = (VoiceCommands.parse(listOf(text), allowGrades = true) as? VoiceCommand.Grade)?.rating
        assertEquals(Rating.GOOD, grade("Bien"))
        assertEquals(Rating.GOOD, grade("c'est bon"))
        assertEquals(Rating.EASY, grade("trop facile !"))
        assertEquals(Rating.HARD, grade("Difficile"))
        assertEquals(Rating.AGAIN, grade("encore"))
        assertEquals(Rating.AGAIN, grade("again"))
        assertEquals(Rating.EASY, grade("easy"))
    }

    @Test
    fun `commands are recognised, answers aren't commands`() {
        assertEquals(VoiceCommand.Repeat, VoiceCommands.parse(listOf("encore une fois"), allowGrades = true))
        assertEquals(VoiceCommand.Repeat, VoiceCommands.parse(listOf("Répète"), allowGrades = false))
        assertEquals(VoiceCommand.Reveal, VoiceCommands.parse(listOf("je ne sais pas"), allowGrades = false))
        assertEquals(VoiceCommand.Reveal, VoiceCommands.parse(listOf("I don't know"), allowGrades = false))
        assertEquals(VoiceCommand.Stop, VoiceCommands.parse(listOf("Stop"), allowGrades = false))
        assertNull(VoiceCommands.parse(listOf("bien"), allowGrades = false), "'bien' may be the answer")
        assertNull(VoiceCommands.parse(listOf("il faut bien que jeunesse se passe"), allowGrades = true), "too long")
        assertEquals(
            Rating.GOOD,
            (VoiceCommands.parse(listOf("bean", "bien"), allowGrades = true) as VoiceCommand.Grade).rating,
            "the alternatives are tried",
        )
    }

    @Test
    fun `the language of a text is guessed`() {
        assertEquals(Locale.FRENCH, LanguageGuess.guess("L’homme est condamné à être libre", Locale.ENGLISH))
        assertEquals(Locale.ENGLISH, LanguageGuess.guess("The early bird catches the worm", Locale.FRENCH))
        assertEquals(Locale.FRENCH, LanguageGuess.guess("minutieux", Locale.FRENCH), "no clue: the default")
        assertEquals(Locale.FRENCH, LanguageGuess.guess("Été", Locale.ENGLISH))
    }

    @Test
    fun `phonetics aren't read, long texts are cut`() {
        assertEquals(listOf("thorough", "minutieux"), HandsFreeController.speakableLines("thorough\n/ˈθʌɹə/\n\nminutieux"))
        val long = List(20) { "x".repeat(50) }.joinToString("\n")
        assertEquals(12, HandsFreeController.speakableLines(long).size)
    }

    @Test
    fun `a card is answered and graded by voice`() =
        runTest {
            val card = addBasicNote("Capital of Italy?", "Rome").firstCard()
            // 'easy': the card isn't shown again today
            val speech = FakeSpeech(targetContext, listOf("Rome"), listOf("facile"))
            val controller = HandsFreeController(targetContext, this, speech).apply { deckId = card.did }

            controller.start()
            advanceUntilIdle()

            assertEquals(Status.FINISHED, controller.status)
            assertEquals(1, controller.reviewed)
            assertEquals(100, controller.score)
            assertEquals(CardType.Rev, col.getCard(card.id).type)
            val spoken = speech.spoken.map { it.first }
            assertContains(spoken, "Capital of Italy?")
            assertContains(spoken, "Rome")
            assertEquals(Locale.ENGLISH, speech.spoken.first { it.first == "Capital of Italy?" }.second)
        }

    @Test
    fun `an ungraded card waits for a button`() =
        runTest {
            val card = addBasicNote("Capital of Italy?", "Rome").firstCard()
            val speech = FakeSpeech(targetContext, listOf("Milan"), listOf("hmm"), emptyList())
            val controller = HandsFreeController(targetContext, this, speech).apply { deckId = card.did }

            controller.start()
            advanceUntilIdle()

            assertEquals(Status.WAITING, controller.status)
            assertEquals(0, controller.score)
            controller.grade(Rating.AGAIN)
            advanceUntilIdle()
            assertEquals(1, controller.reviewed)
        }

    @Test
    fun `without speech recognition, the card is read and waits`() =
        runTest {
            val card = addBasicNote("Capital of Italy?", "Rome").firstCard()
            val speech = FakeSpeech(targetContext, isRecognitionAvailable = false)
            val controller = HandsFreeController(targetContext, this, speech).apply { deckId = card.did }

            controller.start()
            advanceUntilIdle()
            assertEquals(Status.WAITING, controller.status)
            controller.reveal()
            advanceUntilIdle()
            assertEquals(Status.WAITING, controller.status)
            assertContains(speech.spoken.map { it.first }, "Rome")
        }
}
