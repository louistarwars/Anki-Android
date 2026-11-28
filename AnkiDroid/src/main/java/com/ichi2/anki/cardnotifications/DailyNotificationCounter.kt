// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.cardnotifications

import android.content.SharedPreferences
import androidx.core.content.edit
import java.time.LocalDate

/**
 * Counts the card notifications sent by the periodic schedule, to respect
 * [CardNotificationSettings.maxPerDay].
 *
 * The count is reset when the local calendar date changes.
 * Cards shown after grading a card from a notification are not counted: the user asked for them.
 */
class DailyNotificationCounter(
    private val prefs: SharedPreferences,
) {
    fun countFor(today: LocalDate): Int {
        val date = prefs.getString(PREF_COUNT_DATE, null)
        return if (date == today.toString()) prefs.getInt(PREF_COUNT, 0) else 0
    }

    fun isLimitReached(
        today: LocalDate,
        maxPerDay: Int?,
    ): Boolean = maxPerDay != null && countFor(today) >= maxPerDay

    fun increment(today: LocalDate) {
        val newCount = countFor(today) + 1
        prefs.edit {
            putString(PREF_COUNT_DATE, today.toString())
            putInt(PREF_COUNT, newCount)
        }
    }

    companion object {
        private const val PREF_COUNT_DATE = "cardNotificationsCountDate"
        private const val PREF_COUNT = "cardNotificationsCount"
    }
}
