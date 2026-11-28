// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.cardnotifications

import org.junit.Test
import java.time.LocalTime
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class QuietHoursTest {
    @Test
    fun `quiet hours spanning midnight`() {
        val quietHours = QuietHours(startHour = 22, endHour = 8)
        assertTrue(quietHours.contains(LocalTime.of(22, 0)), "start is included")
        assertTrue(quietHours.contains(LocalTime.of(23, 59)))
        assertTrue(quietHours.contains(LocalTime.of(0, 0)))
        assertTrue(quietHours.contains(LocalTime.of(7, 59)))
        assertFalse(quietHours.contains(LocalTime.of(8, 0)), "end is excluded")
        assertFalse(quietHours.contains(LocalTime.of(12, 0)))
        assertFalse(quietHours.contains(LocalTime.of(21, 59)))
    }

    @Test
    fun `quiet hours within a day`() {
        val quietHours = QuietHours(startHour = 13, endHour = 15)
        assertFalse(quietHours.contains(LocalTime.of(12, 59)))
        assertTrue(quietHours.contains(LocalTime.of(13, 0)))
        assertTrue(quietHours.contains(LocalTime.of(14, 30)))
        assertFalse(quietHours.contains(LocalTime.of(15, 0)))
    }

    @Test
    fun `identical start and end means no quiet hours`() {
        val quietHours = QuietHours(startHour = 9, endHour = 9)
        for (hour in 0..23) {
            assertFalse(quietHours.contains(LocalTime.of(hour, 30)), "hour $hour")
        }
    }

    @Test
    fun `invalid hours are rejected`() {
        assertFailsWith<IllegalArgumentException> { QuietHours(startHour = 24, endHour = 8) }
        assertFailsWith<IllegalArgumentException> { QuietHours(startHour = 22, endHour = -1) }
    }
}
