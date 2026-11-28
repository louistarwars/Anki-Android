// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.learning

import com.ichi2.anki.common.time.TimeManager
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** The date and time from [TimeManager], so they can be changed in tests */
object LearningClock {
    private fun now() = Instant.ofEpochMilli(TimeManager.time.intTimeMS()).atZone(ZoneId.systemDefault())

    fun today(): LocalDate = now().toLocalDate()

    /**
     * When the next Anki day starts, in milliseconds.
     * @param rolloverHour the hour the day starts at (option 'Start of next day')
     */
    fun nextDayStartMs(rolloverHour: Int): Long {
        val now = now()
        val start = now.toLocalDate().atTime(rolloverHour, 0).atZone(now.zone)
        return (if (start.isAfter(now)) start else start.plusDays(1)).toInstant().toEpochMilli()
    }
}
