// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.cardnotifications

import androidx.test.ext.junit.runners.AndroidJUnit4
import anki.scheduler.CardAnswer.Rating
import com.ichi2.anki.RobolectricTest
import com.ichi2.anki.libanki.QueueType
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

@RunWith(AndroidJUnit4::class)
class NotificationCardPickerTest : RobolectricTest() {
    @Test
    fun `the card of the selected deck is the top of the study queue`() {
        addBasicNote("first", "back")
        addBasicNote("second", "back")
        val expected = col.sched.currentQueueState()!!.topCard

        val picked = col.queueStateForDeck(deckId = null)

        assertEquals(expected.id, picked?.topCard?.id)
    }

    @Test
    fun `nothing due means no card`() {
        addBasicNote("new", "back").firstCard().apply {
            queue = QueueType.Suspended
            col.updateCards(listOf(this), skipUndoEntry = true)
        }
        assertNull(col.queueStateForDeck(deckId = null))
    }

    @Test
    fun `a learning card due now comes before new cards, as in the study screen`() {
        addBasicNote("new 1", "back")
        val learning = addBasicNote("learning", "back").firstCard()
        col.sched.answerCard(learning, Rating.AGAIN)
        // make the learning step due now
        learning.load(col)
        learning.due -= 120
        col.updateCards(listOf(learning), skipUndoEntry = true)

        assertEquals(learning.id, col.queueStateForDeck(deckId = null)?.topCard?.id)
    }

    @Test
    fun `a card of another deck is picked without side effects`() {
        val otherDeck = addDeck("Other")
        val defaultNote = addBasicNote("default deck", "back")
        val otherNote = addBasicNote("other deck", "back")
        col.setDeck(otherNote.cardIds(col), otherDeck)
        // the user reviewed a card in the app: it can be undone
        col.sched.answerCard(col.sched.currentQueueState()!!, Rating.GOOD)
        val undoBefore = col.undoStatus()
        val selectedBefore = col.decks.getCurrentId()
        val modBefore = col.mod

        val picked = col.queueStateForDeck(otherDeck)

        assertEquals(otherNote.cardIds(col).single(), picked?.topCard?.id, "card of the requested deck")
        assertNotEquals(defaultNote.cardIds(col).single(), picked?.topCard?.id)
        assertEquals(selectedBefore, col.decks.getCurrentId(), "the selected deck is restored")
        assertEquals(undoBefore.undo, col.undoStatus().undo, "the user can still undo their review")
        assertNull(col.undoStatus().redo, "the temporary selection can't be redone")
        assertEquals(modBefore, col.mod, "no sync is required")
    }

    @Test
    fun `a deleted deck falls back to the selected deck`() {
        val note = addBasicNote("default deck", "back")
        assertEquals(note.cardIds(col).single(), col.queueStateForDeck(deckId = 123456789L)?.topCard?.id)
    }

    @Test
    fun `grading a notified card records a review with the scheduler`() {
        val card = addBasicNote("question", "answer").firstCard()
        val notified = NotifiedCard.from(card)

        val result = col.answerNotifiedCard(notified, Rating.GOOD, timeTakenMs = 4.seconds.inWholeMilliseconds)

        val answered = assertIs<NotificationAnswerResult.Answered>(result)
        assertTrue(answered.nextIntervalLabel.isNotEmpty(), "interval label: '${answered.nextIntervalLabel}'")
        card.load(col)
        assertEquals(1, card.reps)
        assertEquals(1, col.db.queryScalar("select count() from revlog where cid = ?", card.id))
        val timeTaken = col.db.queryScalar("select time from revlog where cid = ?", card.id)
        assertTrue(timeTaken in 4000..4100, "time taken: $timeTaken")
        assertEquals("Answer Card", col.undoStatus().undo, "the review can be undone in the app")
    }

    @Test
    fun `the time taken is capped by the deck options`() {
        val card = addBasicNote("question", "answer").firstCard()

        col.answerNotifiedCard(NotifiedCard.from(card), Rating.GOOD, timeTakenMs = 10.minutes.inWholeMilliseconds)

        val limit = col.decks.configDictForDeckId(card.did).maxTaken * 1000
        assertEquals(limit, col.db.queryScalar("select time from revlog where cid = ?", card.id))
    }

    @Test
    fun `a card reviewed in the app since the notification is not graded twice`() {
        val card = addBasicNote("question", "answer").firstCard()
        val notified = NotifiedCard.from(card)
        // reviewed in the study screen after the notification was posted
        col.sched.answerCard(card, Rating.GOOD)

        val result = col.answerNotifiedCard(notified, Rating.EASY, timeTakenMs = 1000)

        assertEquals(NotificationAnswerResult.CardChanged, result)
        assertEquals(1, col.db.queryScalar("select count() from revlog where cid = ?", card.id))
    }

    @Test
    fun `pressing a button twice records a single review`() {
        val card = addBasicNote("question", "answer").firstCard()
        val notified = NotifiedCard.from(card)

        assertIs<NotificationAnswerResult.Answered>(col.answerNotifiedCard(notified, Rating.GOOD, 1000))
        assertEquals(NotificationAnswerResult.CardChanged, col.answerNotifiedCard(notified, Rating.GOOD, 1000))
        assertEquals(1, col.db.queryScalar("select count() from revlog where cid = ?", card.id))
    }

    @Test
    fun `a suspended card is not graded`() {
        val card = addBasicNote("question", "answer").firstCard()
        val notified = NotifiedCard.from(card)
        col.sched.suspendCards(listOf(card.id))

        assertEquals(NotificationAnswerResult.CardChanged, col.answerNotifiedCard(notified, Rating.GOOD, 1000))
    }

    @Test
    fun `a deleted card is reported`() {
        val card = addBasicNote("question", "answer").firstCard()
        val notified = NotifiedCard.from(card)
        col.removeCardsAndOrphanedNotes(listOf(card.id))

        assertEquals(NotificationAnswerResult.CardMissing, col.answerNotifiedCard(notified, Rating.GOOD, 1000))
    }

    @Test
    fun `answer buttons show the intervals of the study screen`() {
        val card = addBasicNote("question", "answer").firstCard()
        val labels = col.answerButtonLabels(card)
        assertEquals(4, labels.size)
        assertEquals(col.sched.describeNextStates(col.backend.getSchedulingStates(card.id)), labels)
        assertNotNull(labels.firstOrNull { it.isNotEmpty() })
    }
}
