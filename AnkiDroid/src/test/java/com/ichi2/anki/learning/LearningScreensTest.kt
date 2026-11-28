// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.learning

import androidx.fragment.app.Fragment
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ichi2.anki.RobolectricTest
import com.ichi2.anki.SingleFragmentActivity
import com.ichi2.anki.learning.hub.LearningHubFragment
import com.ichi2.anki.learning.hub.LearningTools
import com.ichi2.anki.learning.notetypes.StarterPack
import com.ichi2.anki.learning.notetypes.addStarterPack
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.reflect.KClass
import kotlin.test.assertNotNull

/** Every screen of the learning tools opens, with and without content */
@RunWith(AndroidJUnit4::class)
class LearningScreensTest : RobolectricTest() {
    private fun launch(screen: KClass<out Fragment>) {
        val activity =
            startActivityNormallyOpenCollectionWithIntent(
                SingleFragmentActivity::class.java,
                SingleFragmentActivity.getIntent(targetContext, screen),
            )
        advanceRobolectricLooper()
        assertNotNull(activity.fragment?.view, screen.simpleName)
    }

    @Test
    fun `screens open on an empty collection`() {
        launch(LearningHubFragment::class)
        LearningTools.ALL.forEach { launch(it.screen) }
    }

    @Test
    fun `screens open with content`() {
        col.addStarterPack(targetContext.assets, StarterPack.QUOTES)
        col.addStarterPack(targetContext.assets, StarterPack.ESSAYS)
        col.addStarterPack(targetContext.assets, StarterPack.ENGLISH)
        LearningTools.ALL.forEach { launch(it.screen) }
    }
}
