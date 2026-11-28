// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.cardnotifications

import com.ichi2.anki.cardnotifications.NotificationDeckChooser.TimeOfDay
import org.junit.Test
import java.time.LocalDateTime
import java.time.LocalTime
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.minutes

class NotificationDeckChooserTest {
    private val settings =
        CardNotificationSettings(
            enabled = true,
            deckId = 1,
            interval = 60.minutes,
            quietHours = null,
            maxPerDay = null,
            style = CardNotificationStyle.PLAIN_TEXT,
            showNextCardAfterGrading = true,
            morningDeckId = 10,
            afternoonDeckId = null,
            eveningDeckId = 30,
            rotationDecks = listOf(100, 200, 300),
        )

    @Test
    fun `one deck`() {
        assertEquals(listOf<Long?>(1), NotificationDeckChooser.candidateDecks(settings, LocalTime.NOON, 0))
    }

    @Test
    fun `a deck per time of day`() {
        val bySlot = settings.copy(deckMode = DeckMode.TIME_OF_DAY)
        assertEquals(listOf<Long?>(10), NotificationDeckChooser.candidateDecks(bySlot, LocalTime.of(8, 0), 0))
        assertEquals(listOf<Long?>(1), NotificationDeckChooser.candidateDecks(bySlot, LocalTime.of(14, 0), 0), "no afternoon deck")
        assertEquals(listOf<Long?>(30), NotificationDeckChooser.candidateDecks(bySlot, LocalTime.of(23, 0), 0))
        assertEquals(listOf<Long?>(30), NotificationDeckChooser.candidateDecks(bySlot, LocalTime.of(2, 0), 0))
    }

    @Test
    fun `times of day`() {
        assertEquals(TimeOfDay.EVENING, NotificationDeckChooser.timeOfDay(LocalTime.of(4, 59)))
        assertEquals(TimeOfDay.MORNING, NotificationDeckChooser.timeOfDay(LocalTime.of(5, 0)))
        assertEquals(TimeOfDay.AFTERNOON, NotificationDeckChooser.timeOfDay(LocalTime.of(12, 0)))
        assertEquals(TimeOfDay.EVENING, NotificationDeckChooser.timeOfDay(LocalTime.of(18, 0)))
    }

    @Test
    fun `decks in turn start after the last deck used`() {
        val rotation = settings.copy(deckMode = DeckMode.ROTATION)
        assertEquals(listOf<Long?>(100, 200, 300), NotificationDeckChooser.candidateDecks(rotation, LocalTime.NOON, 0))
        assertEquals(listOf<Long?>(200, 300, 100), NotificationDeckChooser.candidateDecks(rotation, LocalTime.NOON, 1))
        assertEquals(listOf<Long?>(100, 200, 300), NotificationDeckChooser.candidateDecks(rotation, LocalTime.NOON, 3))
        assertEquals(
            listOf<Long?>(1),
            NotificationDeckChooser.candidateDecks(rotation.copy(rotationDecks = emptyList()), LocalTime.NOON, 5),
            "no deck chosen",
        )
    }

    @Test
    fun `the daily quote is sent at the next chosen hour`() {
        val at = LocalDateTime.of(2026, 11, 28, 7, 30)
        assertEquals(30, CardNotificationScheduler.minutesUntilHour(at, 8))
        assertEquals(23 * 60 + 30, CardNotificationScheduler.minutesUntilHour(at, 7))
        assertEquals(24 * 60, CardNotificationScheduler.minutesUntilHour(LocalDateTime.of(2026, 11, 28, 8, 0), 8))
    }
}
