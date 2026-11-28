// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.cardnotifications

import androidx.annotation.CheckResult
import anki.collection.OpChanges
import anki.scheduler.CardAnswer.Rating
import com.ichi2.anki.common.time.TimeManager
import com.ichi2.anki.libanki.Card
import com.ichi2.anki.libanki.CardId
import com.ichi2.anki.libanki.Collection
import com.ichi2.anki.libanki.DeckId
import com.ichi2.anki.libanki.sched.CurrentQueueState
import net.ankiweb.rsdroid.exceptions.BackendNotFoundException
import timber.log.Timber

/**
 * Returns the state of the study queue of [deckId], exactly as the study screen would build it,
 * or `null` if no card is due.
 *
 * The backend only builds the queue of the selected deck. If [deckId] isn't selected, it is selected
 * temporarily, then the selection is undone. Selecting a deck is an undoable operation which bumps
 * the modification time of the collection: undoing it restores both, and a no-op selection then
 * removes the 'Select deck' step from the redo stack. As a result, the user keeps their undo history
 * (for example 'Undo answer card'), and no sync is required.
 *
 * Must be called in a single [com.ichi2.anki.CollectionManager.withCol] block, so no other
 * operation runs between the selection and the undo.
 *
 * @param deckId the deck to study. `null`: the deck currently selected.
 */
@CheckResult
fun Collection.queueStateForDeck(deckId: DeckId?): CurrentQueueState? = withDeckSelected(deckId) { sched.currentQueueState() }

/**
 * The next cards of the study queue of [deckId], in the order the study screen would show them.
 * See [queueStateForDeck] for how the deck is selected.
 *
 * @param limit the maximum number of cards
 */
@CheckResult
fun Collection.dueCardsForDeck(
    deckId: DeckId?,
    limit: Int,
): List<Card> =
    withDeckSelected(deckId) {
        backend.getQueuedCards(fetchLimit = limit, intradayLearningOnly = false).cardsList.map { Card(it.card) }
    }

/** Runs [block] while [deckId] is selected, then restores the selection: see [queueStateForDeck] */
private fun <T> Collection.withDeckSelected(
    deckId: DeckId?,
    block: Collection.() -> T,
): T {
    val selectedDeck = decks.getCurrentId()
    if (deckId == null || deckId == selectedDeck || !decks.have(deckId)) {
        return block()
    }

    val stepBeforeSelection = undoStatus().lastStep
    decks.select(deckId)
    try {
        return block()
    } finally {
        restoreDeckSelection(selectedDeck, stepBeforeSelection)
    }
}

private fun Collection.restoreDeckSelection(
    selectedDeck: DeckId,
    stepBeforeSelection: Int,
) {
    val status = undoStatus()
    if (status.undoAvailable && status.lastStep != stepBeforeSelection) {
        // our 'select deck' step is the latest one: undo it, then clear the redo stack
        undo()
        decks.select(decks.getCurrentId())
    }
    if (decks.getCurrentId() != selectedDeck) {
        Timber.w("restoring the selected deck with a new operation")
        decks.select(selectedDeck)
    }
}

/**
 * Identifies the version of a card which was shown in a notification.
 *
 * If the card changed since it was shown (for example: it was reviewed in the app), grading it from
 * the notification would record a second review, so the grade is refused.
 */
data class NotifiedCard(
    val cardId: CardId,
    val deckId: DeckId,
    val mod: Long,
    val reps: Int,
) {
    companion object {
        fun from(card: Card) = NotifiedCard(cardId = card.id, deckId = card.did, mod = card.mod, reps = card.reps)
    }
}

/** Result of [answerNotifiedCard] */
sealed interface NotificationAnswerResult {
    /**
     * The review was recorded
     * @param nextIntervalLabel the time until the card is shown again, for example `10m` or `4d`
     * @param isLeech whether the card became a leech
     */
    data class Answered(
        val changes: OpChanges,
        val nextIntervalLabel: String,
        val isLeech: Boolean,
    ) : NotificationAnswerResult

    /** The card was reviewed, suspended, buried or edited after the notification was sent */
    data object CardChanged : NotificationAnswerResult

    /** The card was deleted */
    data object CardMissing : NotificationAnswerResult
}

/**
 * Records a review of a card shown in a notification, with the scheduler used by the study screen.
 *
 * The scheduling states are computed now: the intervals are the ones the study screen would show
 * at this moment.
 *
 * @param timeTakenMs the time spent on the card. Capped by the 'maximum answer seconds' deck option
 */
fun Collection.answerNotifiedCard(
    notified: NotifiedCard,
    rating: Rating,
    timeTakenMs: Long,
): NotificationAnswerResult {
    val card =
        try {
            getCard(notified.cardId)
        } catch (e: BackendNotFoundException) {
            Timber.i("card was deleted")
            return NotificationAnswerResult.CardMissing
        }
    if (card.reps != notified.reps || card.mod != notified.mod || card.queue.buriedOrSuspended()) {
        Timber.i("card changed since it was notified")
        return NotificationAnswerResult.CardChanged
    }

    val states = backend.getSchedulingStates(card.id)
    val labels = sched.describeNextStates(states)
    // Card.timeTaken() is capped by the time limit of the deck options
    card.timerStarted = TimeManager.time.intTimeMS() - timeTakenMs.coerceAtLeast(0)
    val answer = sched.buildAnswer(card, states, rating)
    val changes = sched.answerCard(answer)
    return NotificationAnswerResult.Answered(
        changes = changes,
        nextIntervalLabel = labels.getOrElse(rating.number) { "" },
        isLeech = rating == Rating.AGAIN && sched.stateIsLeech(answer.newState),
    )
}

/** The labels of the 4 answer buttons for [card], for example `[<1m, 6m, 10m, 4d]` */
fun Collection.answerButtonLabels(card: Card): List<String> = sched.describeNextStates(backend.getSchedulingStates(card.id))
