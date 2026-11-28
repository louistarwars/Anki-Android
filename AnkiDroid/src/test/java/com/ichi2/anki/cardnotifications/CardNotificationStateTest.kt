// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.cardnotifications

import android.content.Intent
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.test.assertEquals
import kotlin.test.assertNull

@RunWith(AndroidJUnit4::class)
class CardNotificationStateTest {
    @Test
    fun `state is kept in intents`() {
        val state =
            CardNotificationState(
                card = NotifiedCard(cardId = 12, deckId = 34, mod = 56, reps = 7),
                studyDeckId = 89,
                deckName = "Deck",
                questionText = "question",
                answerText = "answer",
                hasRichContent = true,
                questionShownAt = 1000,
                answerShownAt = 2000,
                answerButtonLabels = listOf("<1m", "6m", "10m", "4d"),
            )

        assertEquals(state, CardNotificationState.readFrom(state.writeTo(Intent())))
    }

    @Test
    fun `an intent without a card has no state`() {
        assertNull(CardNotificationState.readFrom(Intent()))
    }
}
