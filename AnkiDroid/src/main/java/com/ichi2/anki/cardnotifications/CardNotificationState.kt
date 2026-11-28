// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.cardnotifications

import android.content.Intent
import com.ichi2.anki.libanki.DeckId

/**
 * What a card notification displays, and how to act on it.
 *
 * Stored in the intents of the notification buttons with primitive extras only: unlike
 * [android.os.Parcelable]s, they can be read by any future version of the app (see #23084).
 *
 * @param studyDeckId the deck whose queue provided the card, opened when the notification is tapped
 * @param questionShownAt when the question was posted, in epoch milliseconds
 * @param answerShownAt when the answer was shown, in epoch milliseconds. `0` while the question is shown
 * @param answerButtonLabels the intervals of the 4 answer buttons, as in the study screen
 */
data class CardNotificationState(
    val card: NotifiedCard,
    val studyDeckId: DeckId,
    val deckName: String,
    val questionText: String,
    val answerText: String,
    val hasRichContent: Boolean,
    val questionShownAt: Long,
    val answerShownAt: Long = 0,
    val answerButtonLabels: List<String> = emptyList(),
) {
    val isAnswerShown: Boolean get() = answerShownAt > 0

    fun writeTo(intent: Intent): Intent =
        intent
            .putExtra(EXTRA_CARD_ID, card.cardId)
            .putExtra(EXTRA_CARD_DECK_ID, card.deckId)
            .putExtra(EXTRA_CARD_MOD, card.mod)
            .putExtra(EXTRA_CARD_REPS, card.reps)
            .putExtra(EXTRA_STUDY_DECK_ID, studyDeckId)
            .putExtra(EXTRA_DECK_NAME, deckName)
            .putExtra(EXTRA_QUESTION_TEXT, questionText)
            .putExtra(EXTRA_ANSWER_TEXT, answerText)
            .putExtra(EXTRA_HAS_RICH_CONTENT, hasRichContent)
            .putExtra(EXTRA_QUESTION_SHOWN_AT, questionShownAt)
            .putExtra(EXTRA_ANSWER_SHOWN_AT, answerShownAt)
            .putExtra(EXTRA_ANSWER_BUTTON_LABELS, answerButtonLabels.toTypedArray())

    companion object {
        private const val EXTRA_CARD_ID = "com.ichi2.anki.cardnotifications.CARD_ID"
        private const val EXTRA_CARD_DECK_ID = "com.ichi2.anki.cardnotifications.CARD_DECK_ID"
        private const val EXTRA_CARD_MOD = "com.ichi2.anki.cardnotifications.CARD_MOD"
        private const val EXTRA_CARD_REPS = "com.ichi2.anki.cardnotifications.CARD_REPS"
        private const val EXTRA_STUDY_DECK_ID = "com.ichi2.anki.cardnotifications.STUDY_DECK_ID"
        private const val EXTRA_DECK_NAME = "com.ichi2.anki.cardnotifications.DECK_NAME"
        private const val EXTRA_QUESTION_TEXT = "com.ichi2.anki.cardnotifications.QUESTION_TEXT"
        private const val EXTRA_ANSWER_TEXT = "com.ichi2.anki.cardnotifications.ANSWER_TEXT"
        private const val EXTRA_HAS_RICH_CONTENT = "com.ichi2.anki.cardnotifications.HAS_RICH_CONTENT"
        private const val EXTRA_QUESTION_SHOWN_AT = "com.ichi2.anki.cardnotifications.QUESTION_SHOWN_AT"
        private const val EXTRA_ANSWER_SHOWN_AT = "com.ichi2.anki.cardnotifications.ANSWER_SHOWN_AT"
        private const val EXTRA_ANSWER_BUTTON_LABELS = "com.ichi2.anki.cardnotifications.ANSWER_BUTTON_LABELS"

        /** @return the state written by [writeTo], or `null` if [intent] has none */
        fun readFrom(intent: Intent): CardNotificationState? {
            val cardId = intent.getLongExtra(EXTRA_CARD_ID, 0)
            if (cardId == 0L) return null
            return CardNotificationState(
                card =
                    NotifiedCard(
                        cardId = cardId,
                        deckId = intent.getLongExtra(EXTRA_CARD_DECK_ID, 0),
                        mod = intent.getLongExtra(EXTRA_CARD_MOD, 0),
                        reps = intent.getIntExtra(EXTRA_CARD_REPS, -1),
                    ),
                studyDeckId = intent.getLongExtra(EXTRA_STUDY_DECK_ID, 0),
                deckName = intent.getStringExtra(EXTRA_DECK_NAME).orEmpty(),
                questionText = intent.getStringExtra(EXTRA_QUESTION_TEXT).orEmpty(),
                answerText = intent.getStringExtra(EXTRA_ANSWER_TEXT).orEmpty(),
                hasRichContent = intent.getBooleanExtra(EXTRA_HAS_RICH_CONTENT, false),
                questionShownAt = intent.getLongExtra(EXTRA_QUESTION_SHOWN_AT, 0),
                answerShownAt = intent.getLongExtra(EXTRA_ANSWER_SHOWN_AT, 0),
                answerButtonLabels = intent.getStringArrayExtra(EXTRA_ANSWER_BUTTON_LABELS)?.toList().orEmpty(),
            )
        }
    }
}
