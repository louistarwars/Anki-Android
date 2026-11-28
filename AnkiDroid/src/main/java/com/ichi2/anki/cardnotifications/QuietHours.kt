// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.cardnotifications

import java.time.LocalTime

/**
 * A daily period, from [startHour]:00 (inclusive) to [endHour]:00 (exclusive), during which no card
 * notification is sent.
 *
 * The period may span midnight: `22 -> 8` means from 22:00 to 08:00 the next morning.
 * If [startHour] == [endHour], the period is empty.
 */
data class QuietHours(
    val startHour: Int,
    val endHour: Int,
) {
    init {
        require(startHour in 0..23) { "startHour: $startHour" }
        require(endHour in 0..23) { "endHour: $endHour" }
    }

    fun contains(time: LocalTime): Boolean {
        val hour = time.hour
        return when {
            startHour == endHour -> false
            startHour < endHour -> hour in startHour until endHour
            // spans midnight
            else -> hour >= startHour || hour < endHour
        }
    }
}
