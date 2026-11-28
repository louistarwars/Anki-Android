// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.learning

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ichi2.anki.RobolectricTest
import com.ichi2.anki.common.storage.CollectionHelper
import com.ichi2.anki.common.storage.StorageDecision
import com.ichi2.anki.learning.notetypes.StarterPack
import com.ichi2.anki.learning.notetypes.addStarterPack
import com.ichi2.anki.learning.widget.DailyItemWidgetProvider
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

@RunWith(AndroidJUnit4::class)
class DailyItemWidgetTest : RobolectricTest() {
    @After
    fun resetStorage() {
        CollectionHelper.storageDecisionTestOverride = null
    }

    @Test
    fun `the widget shows a quote of the starter deck`() =
        runTest {
            col.addStarterPack(targetContext.assets, StarterPack.QUOTES)
            val item = assertNotNull(DailyItemWidgetProvider.itemOfTheDay(targetContext))
            assertEquals(DailyItem.Kind.QUOTE, item.kind)
        }

    @Test
    fun `the collection isn't opened before the storage is chosen`() =
        runTest {
            col.addStarterPack(targetContext.assets, StarterPack.QUOTES)
            CollectionHelper.storageDecisionTestOverride = StorageDecision.Undecided
            assertNull(DailyItemWidgetProvider.itemOfTheDay(targetContext))
        }
}
