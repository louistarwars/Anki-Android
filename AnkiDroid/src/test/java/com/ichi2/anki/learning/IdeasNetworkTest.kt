// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.learning

import androidx.test.ext.junit.runners.AndroidJUnit4
import anki.scheduler.CardAnswer.Rating
import com.ichi2.anki.RobolectricTest
import com.ichi2.anki.cardnotifications.answerNotifiedCard
import com.ichi2.anki.learning.ideas.EssayTraining
import com.ichi2.anki.learning.ideas.EssayTraining.nextEssaySubject
import com.ichi2.anki.learning.ideas.IdeasNetwork
import com.ichi2.anki.learning.ideas.IdeasNetwork.quoteRefs
import com.ichi2.anki.learning.ideas.IdeasNetwork.syncIdeaNotes
import com.ichi2.anki.learning.notetypes.LearningNoteTypes
import com.ichi2.anki.learning.notetypes.StarterPack
import com.ichi2.anki.learning.notetypes.addStarterPack
import com.ichi2.anki.learning.notetypes.findLearningNoteType
import com.ichi2.anki.learning.notetypes.installLearningNoteType
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@RunWith(AndroidJUnit4::class)
class IdeasNetworkTest : RobolectricTest() {
    private fun addQuote(
        quote: String,
        author: String,
        themes: String,
        idea: String,
    ) {
        val (notetype, _) = col.installLearningNoteType(LearningNoteTypes.QUOTE)
        val note =
            col.newNote(notetype).apply {
                setItem("Citation", quote)
                setItem("Auteur", author)
                setItem("Thèmes", themes)
                setItem("Idée", idea)
            }
        col.addNote(note, 1)
    }

    @Test
    fun `quotes with the same idea are grouped, ignoring case and accents`() {
        addQuote("q1", "A", "liberté", "La société corrompt l’homme")
        addQuote("q2", "B", "société", "la societe corrompt l'homme")
        addQuote("q3", "C", "bonheur", "Il faut agir")

        val ideas = IdeasNetwork.ideaGroups(col.quoteRefs())

        assertEquals(2, ideas.size)
        val corruption = ideas.single { it.quotes.size == 2 }
        assertEquals(listOf("liberté", "société"), corruption.themes)
    }

    @Test
    fun `a quote with several themes is in each theme`() {
        addQuote("q1", "A", "liberté, société", "idée 1")
        addQuote("q2", "B", "", "")

        val themes = IdeasNetwork.themeGroups(col.quoteRefs())

        assertEquals(listOf("liberté", "société", ""), themes.map { it.theme })
        assertEquals(
            "q2",
            themes
                .last()
                .quotesWithoutIdea
                .single()
                .quote,
            "quotes without theme come last",
        )
    }

    @Test
    fun `idea notes are created then updated`() {
        addQuote("q1", "Rousseau", "liberté", "La société corrompt l’homme")

        assertEquals(1, col.syncIdeaNotes().added)
        assertEquals(0, col.syncIdeaNotes().let { it.added + it.updated }, "nothing changed")

        addQuote("q2", "Voltaire", "société", "La société corrompt l’homme")
        val second = col.syncIdeaNotes()
        assertEquals(0, second.added)
        assertEquals(1, second.updated)

        val ideaType = assertNotNull(col.findLearningNoteType(LearningNoteTypes.IDEA))
        val note = col.getNote(col.findNotes("mid:${ideaType.id}").single())
        assertContains(note.getItem("Citations"), "Rousseau")
        assertContains(note.getItem("Citations"), "Voltaire")
        assertEquals("liberté, société", note.getItem("Thème"))
        assertEquals(1, col.findCards("deck:Français::Idées").size)
    }

    @Test
    fun `quotes are suggested by shared themes`() {
        addQuote("q1", "A", "liberté", "")
        addQuote("q2", "B", "liberté, société", "")
        addQuote("q3", "C", "bonheur", "")

        val suggested = IdeasNetwork.quotesForThemes(col.quoteRefs(), listOf("Liberte", "societe"))

        assertEquals(listOf("q2", "q1"), suggested.map { it.quote })
    }

    @Test
    fun `essay subjects come with the quotes of their themes`() {
        col.addStarterPack(targetContext.assets, StarterPack.QUOTES)
        col.addStarterPack(targetContext.assets, StarterPack.ESSAYS)

        val subject = assertNotNull(col.nextEssaySubject(emptySet()))
        assertTrue(subject.problem.isNotEmpty())
        assertNotNull(subject.card)

        val liberty = generateSequence { col.nextEssaySubject(emptySet()) }.take(50).first { it.subject.contains("libre") }
        val feedback = EssayTraining.feedback("Je cite Rousseau et le contrat social.", liberty, col.quoteRefs())
        assertTrue(feedback.suggestedQuotes.isNotEmpty())
        assertContains(feedback.mentionedAuthors, "Jean-Jacques Rousseau")
        assertTrue(feedback.otherAuthors.isNotEmpty())
    }

    @Test
    fun `subjects not seen yet come first`() {
        col.addStarterPack(targetContext.assets, StarterPack.ESSAYS)
        val seen = mutableSetOf<Long>()
        repeat(5) { seen += assertNotNull(col.nextEssaySubject(seen)).noteId }
        assertEquals(5, seen.size, "each subject once")
    }

    @Test
    fun `a graded subject is not due anymore`() {
        col.addStarterPack(targetContext.assets, StarterPack.ESSAYS)
        val subject = assertNotNull(col.nextEssaySubject(emptySet()))
        col.answerNotifiedCard(assertNotNull(subject.card), Rating.EASY, 30_000)
        assertEquals(1, col.findCards("deck:Français::Dissertation -is:new").size)
    }
}
