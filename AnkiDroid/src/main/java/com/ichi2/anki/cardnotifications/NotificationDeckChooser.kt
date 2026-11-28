// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.cardnotifications

import com.ichi2.anki.libanki.DeckId
import java.time.LocalTime

/** Chooses the decks a card notification may come from, see [DeckMode] */
object NotificationDeckChooser {
    /** The part of the day of [time]: morning 5:00-12:00, afternoon 12:00-18:00, evening 18:00-5:00 */
    enum class TimeOfDay { MORNING, AFTERNOON, EVENING }

    fun timeOfDay(time: LocalTime): TimeOfDay =
        when (time.hour) {
            in 5 until 12 -> TimeOfDay.MORNING
            in 12 until 18 -> TimeOfDay.AFTERNOON
            else -> TimeOfDay.EVENING
        }

    /**
     * The decks to try, in order: the first one with a card due provides the card.
     *
     * @param rotationIndex the number of cards sent by [DeckMode.ROTATION] so far: the next deck in turn
     * @return `null` stands for [CardNotificationSettings.deckId]
     */
    fun candidateDecks(
        settings: CardNotificationSettings,
        time: LocalTime,
        rotationIndex: Int,
    ): List<DeckId?> =
        when (settings.deckMode) {
            DeckMode.SINGLE -> listOf(settings.deckId)
            DeckMode.TIME_OF_DAY -> {
                val slotDeck =
                    when (timeOfDay(time)) {
                        TimeOfDay.MORNING -> settings.morningDeckId
                        TimeOfDay.AFTERNOON -> settings.afternoonDeckId
                        TimeOfDay.EVENING -> settings.eveningDeckId
                    }
                listOf(slotDeck ?: settings.deckId)
            }
            DeckMode.ROTATION -> {
                val decks = settings.rotationDecks
                if (decks.isEmpty()) {
                    listOf(settings.deckId)
                } else {
                    val start = Math.floorMod(rotationIndex, decks.size)
                    decks.drop(start) + decks.take(start)
                }
            }
        }
}
