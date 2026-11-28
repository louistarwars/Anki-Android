// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.learning

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.work.ListenableWorker
import androidx.work.testing.TestListenableWorkerBuilder
import anki.scheduler.CardAnswer.Rating
import com.ichi2.anki.R
import com.ichi2.anki.RobolectricTest
import com.ichi2.anki.cardnotifications.NotifiedCard
import com.ichi2.anki.cardnotifications.answerNotifiedCard
import com.ichi2.anki.learning.dashboard.CefrLevel
import com.ichi2.anki.learning.dashboard.EnglishProgress
import com.ichi2.anki.learning.dashboard.Mastery
import com.ichi2.anki.learning.dashboard.ProgressDashboard
import com.ichi2.anki.learning.dashboard.ProgressDashboard.englishProgress
import com.ichi2.anki.learning.dashboard.ProgressDashboard.quoteMastery
import com.ichi2.anki.learning.dashboard.ProgressDashboard.reviewActivity
import com.ichi2.anki.learning.english.EnglishWordDraft
import com.ichi2.anki.learning.english.EnglishWords.addEnglishWord
import com.ichi2.anki.learning.exam.ExamPlanWorker
import com.ichi2.anki.learning.exam.ExamPlanner
import com.ichi2.anki.learning.exam.ExamPlanner.applyExamPlan
import com.ichi2.anki.learning.exam.ExamPlanner.createRevisionDeck
import com.ichi2.anki.learning.exam.ExamPlanner.examPlan
import com.ichi2.anki.learning.notetypes.LearningNoteTypes
import com.ichi2.anki.learning.notetypes.installLearningNoteType
import com.ichi2.anki.libanki.Card
import com.ichi2.anki.libanki.CardType
import com.ichi2.anki.libanki.DeckId
import com.ichi2.anki.libanki.QueueType
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(AndroidJUnit4::class)
class ExamAndDashboardTest : RobolectricTest() {
    private val today get() = LearningClock.today()

    /** Makes [card] a review card, due in [dueInDays] days, with an [interval] */
    private fun makeReview(
        card: Card,
        dueInDays: Int,
        interval: Int,
    ) {
        card.type = CardType.Rev
        card.queue = QueueType.Rev
        card.due = col.sched.today + dueInDays
        card.ivl = interval
        col.updateCards(listOf(card), skipUndoEntry = true)
    }

    private fun addCards(
        deckId: DeckId,
        count: Int,
    ): List<Card> =
        List(count) { index ->
            addBasicNote("q$index", "a$index").firstCard().also { card ->
                card.did = deckId
                col.updateCards(listOf(card), skipUndoEntry = true)
            }
        }

    // Exam mode

    @Test
    fun `new cards are spread over the days before the revision days`() {
        assertEquals(3, ExamPlanner.revisionDays(30))
        assertEquals(2, ExamPlanner.revisionDays(7))
        assertEquals(0, ExamPlanner.revisionDays(2))
        // 270 cards, 30 days: 27 learning days
        assertEquals(10, ExamPlanner.recommendedNewPerDay(270, 30))
        assertEquals(1, ExamPlanner.recommendedNewPerDay(1, 30))
        assertEquals(50, ExamPlanner.recommendedNewPerDay(50, 0), "the day of the exam: everything")
        assertEquals(0, ExamPlanner.recommendedNewPerDay(0, 10))
    }

    @Test
    fun `the plan counts the cards of the deck and its subdecks`() {
        val deck = addDeck("Bac")
        val subdeck = addDeck("Bac::Philosophie")
        addCards(deck, 6)
        val sub = addCards(subdeck, 4)
        makeReview(sub[0], dueInDays = 3, interval = 30)
        makeReview(sub[1], dueInDays = 40, interval = 5)
        addCards(addDeck("Autre"), 5)

        val plan = assertNotNull(col.examPlan(deck, today.plusDays(20), today))

        assertEquals(20, plan.daysLeft)
        assertEquals(8, plan.counts.newCards)
        assertEquals(2, plan.counts.learnedCards)
        assertEquals(1, plan.counts.matureCards)
        assertEquals(1, plan.counts.dueBeforeExam)
        // 8 cards over 17 days
        assertEquals(1, plan.recommendedNewPerDay)
        assertTrue(plan.isOnTrack, "the default preset has 20 new cards per day")
    }

    @Test
    fun `applying the plan changes the new cards per day of the preset`() {
        val deck = addDeck("Bac")
        addCards(deck, 30)
        val plan = assertNotNull(col.examPlan(deck, today.plusDays(1), today))
        assertEquals(30, plan.recommendedNewPerDay)
        assertFalse(plan.isOnTrack)

        assertTrue(col.applyExamPlan(plan))

        assertEquals(
            30,
            col.decks
                .configDictForDeckId(deck)
                .new.perDay,
        )
        assertFalse(col.applyExamPlan(plan), "already applied")
    }

    @Test
    fun `nothing is changed after the exam`() {
        val deck = addDeck("Bac")
        addCards(deck, 30)
        val plan = assertNotNull(col.examPlan(deck, today.minusDays(1), today))
        assertTrue(plan.isPast)
        assertFalse(col.applyExamPlan(plan))
    }

    @Test
    fun `the revision deck has the cards due before the exam`() {
        val deck = addDeck("Bac")
        val cards = addCards(deck, 4)
        makeReview(cards[0], dueInDays = 2, interval = 4)
        makeReview(cards[1], dueInDays = 9, interval = 10)
        makeReview(cards[2], dueInDays = 30, interval = 30)
        val plan = assertNotNull(col.examPlan(deck, today.plusDays(10), today))

        val (filteredId, count) = col.createRevisionDeck(plan, "Révision avant l’examen")

        assertTrue(col.decks.isFiltered(filteredId))
        assertEquals(2, count)
        // created again: the same deck is updated
        assertEquals(filteredId, col.createRevisionDeck(plan, "Révision avant l’examen").first)
    }

    @Test
    fun `the worker applies the plan when the option is enabled`() =
        runTest {
            val deck = addDeck("Bac")
            addCards(deck, 40)
            editPreferences {
                putBoolean(targetContext.getString(R.string.learning_exam_key), true)
                putString(targetContext.getString(R.string.learning_exam_date_key), today.plusDays(1).toString())
                putString(targetContext.getString(R.string.learning_exam_deck_key), deck.toString())
            }
            assertEquals(ListenableWorker.Result.success(), runExamWorker())
            assertEquals(
                20,
                col.decks
                    .configDictForDeckId(deck)
                    .new.perDay,
                "'adjust' is disabled",
            )

            editPreferences { putBoolean(targetContext.getString(R.string.learning_exam_adjust_key), true) }
            assertEquals(ListenableWorker.Result.success(), runExamWorker())
            assertEquals(
                40,
                col.decks
                    .configDictForDeckId(deck)
                    .new.perDay,
            )
        }

    private suspend fun runExamWorker() = TestListenableWorkerBuilder<ExamPlanWorker>(targetContext).build().doWork()

    // Dashboard

    @Test
    fun `streaks are counted up to today, or yesterday`() {
        assertEquals(3 to 3, ProgressDashboard.streaks(setOf(0, 1, 2, 5)))
        assertEquals(2 to 4, ProgressDashboard.streaks(setOf(1, 2, 10, 11, 12, 13)), "today has no reviews yet")
        assertEquals(0 to 2, ProgressDashboard.streaks(setOf(3, 4)))
        assertEquals(0 to 0, ProgressDashboard.streaks(emptySet()))
    }

    @Test
    fun `today's reviews are counted`() =
        runTest {
            val card = addBasicNote("q", "a").firstCard()
            col.answerNotifiedCard(NotifiedCard.from(card), Rating.GOOD, 1000)

            val activity = col.reviewActivity()

            assertEquals(1, activity.today)
            assertEquals(14, activity.reviewsByDay.size)
            assertEquals(1, activity.streak)
        }

    private fun addQuote(
        author: String,
        work: String,
        themes: String,
    ): List<Card> {
        val (notetype, _) = col.installLearningNoteType(LearningNoteTypes.QUOTE)
        val note =
            col.newNote(notetype).apply {
                setItem("Citation", "c")
                setItem("Auteur", author)
                setItem("Œuvre", work)
                setItem("Thèmes", themes)
            }
        col.addNote(note, 1)
        return note.cards(col)
    }

    @Test
    fun `quotes mastery is grouped by author, work and theme`() {
        val camus = addQuote("Camus", "La Peste", "absurde, révolte")
        addQuote("camus", "L’Étranger", "Absurde")
        addQuote("Hugo", "Les Misérables", "misère")
        camus.forEach { makeReview(it, dueInDays = 10, interval = 30) }

        val mastery = col.quoteMastery()

        val cardsPerQuote = camus.size
        assertEquals(Mastery(mature = cardsPerQuote, new = 2 * cardsPerQuote), mastery.overall)
        val author = mastery.authors.first()
        assertEquals("Camus", author.name, "case doesn't matter, the largest group first")
        assertEquals(50, author.mastery.percent)
        assertEquals(listOf("absurde", "misère", "révolte"), mastery.themes.map { it.name }.sorted())
        assertEquals(3, mastery.works.size)
    }

    @Test
    fun `the English level is estimated from the acquired words`() {
        assertNull(EnglishProgress(acquired = 120, learning = 0).level)
        assertEquals(CefrLevel.A1, EnglishProgress(acquired = 120, learning = 0).nextLevel)
        assertEquals(CefrLevel.B1, EnglishProgress(acquired = 2500, learning = 0).level)
        assertEquals(CefrLevel.B2, EnglishProgress(acquired = 2500, learning = 0).nextLevel)
        assertNull(EnglishProgress(acquired = 20000, learning = 0).nextLevel)

        val acquired = col.getNote(col.addEnglishWord(EnglishWordDraft("thorough", "minutieux")))
        makeReview(acquired.cards(col).first(), dueInDays = 10, interval = 25)
        val seen = col.getNote(col.addEnglishWord(EnglishWordDraft("cosy", "douillet")))
        makeReview(seen.cards(col).first(), dueInDays = 1, interval = 2)
        col.addEnglishWord(EnglishWordDraft("new", "nouveau"))

        assertEquals(EnglishProgress(acquired = 1, learning = 1), col.englishProgress())
    }
}
