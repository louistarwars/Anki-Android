// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.cardnotifications

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ichi2.anki.R
import com.ichi2.anki.RobolectricTest
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes

@RunWith(AndroidJUnit4::class)
class CardNotificationSettingsTest : RobolectricTest() {
    private val settings get() = CardNotificationSettings.load(targetContext)

    private fun key(res: Int) = targetContext.getString(res)

    @Test
    fun `feature is disabled by default`() {
        with(settings) {
            assertFalse(enabled)
            assertNull(deckId, "current deck")
            assertEquals(60.minutes, interval)
            assertEquals(QuietHours(startHour = 22, endHour = 8), quietHours)
            assertEquals(20, maxPerDay)
            assertEquals(CardNotificationStyle.CARD_DESIGN, style)
            assertTrue(showNextCardAfterGrading)
        }
    }

    @Test
    fun `settings are read from preferences`() {
        editPreferences {
            putBoolean(key(R.string.card_notifications_enabled_key), true)
            putString(key(R.string.card_notifications_deck_key), "1234")
            putString(key(R.string.card_notifications_interval_key), "240")
            putString(key(R.string.card_notifications_quiet_start_key), "23")
            putString(key(R.string.card_notifications_quiet_end_key), "6")
            putString(key(R.string.card_notifications_max_per_day_key), "0")
            putString(key(R.string.card_notifications_style_key), "text")
            putBoolean(key(R.string.card_notifications_continue_key), false)
        }
        with(settings) {
            assertTrue(enabled)
            assertEquals(1234L, deckId)
            assertEquals(240.minutes, interval)
            assertEquals(QuietHours(startHour = 23, endHour = 6), quietHours)
            assertNull(maxPerDay, "0 means no limit")
            assertEquals(CardNotificationStyle.PLAIN_TEXT, style)
            assertFalse(showNextCardAfterGrading)
        }
    }

    @Test
    fun `quiet hours can be disabled`() {
        editPreferences { putBoolean(key(R.string.card_notifications_quiet_hours_key), false) }
        assertNull(settings.quietHours)
    }

    @Test
    fun `invalid values fall back to defaults`() {
        editPreferences {
            putString(key(R.string.card_notifications_interval_key), "7")
            putString(key(R.string.card_notifications_deck_key), "not a number")
            putString(key(R.string.card_notifications_style_key), "unknown")
        }
        with(settings) {
            assertEquals(CardNotificationSettings.DEFAULT_INTERVAL, interval, "WorkManager can't run more often than every 15 minutes")
            assertNull(deckId)
            assertEquals(CardNotificationStyle.CARD_DESIGN, style)
        }
    }

    @Test
    fun `daily counter resets every day`() {
        val counter = DailyNotificationCounter(CardNotificationWorker.stateStore(targetContext))
        val today = LocalDate.of(2026, 11, 28)
        assertEquals(0, counter.countFor(today))
        repeat(3) { counter.increment(today) }
        assertEquals(3, counter.countFor(today))
        assertTrue(counter.isLimitReached(today, maxPerDay = 3))
        assertFalse(counter.isLimitReached(today, maxPerDay = 4))
        assertFalse(counter.isLimitReached(today, maxPerDay = null), "no limit")

        val tomorrow = today.plusDays(1)
        assertEquals(0, counter.countFor(tomorrow))
        assertFalse(counter.isLimitReached(tomorrow, maxPerDay = 3))
        counter.increment(tomorrow)
        assertEquals(1, counter.countFor(tomorrow))
    }
}
