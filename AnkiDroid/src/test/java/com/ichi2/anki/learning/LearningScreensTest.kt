// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.learning

import android.content.Intent
import androidx.fragment.app.Fragment
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ichi2.anki.R
import com.ichi2.anki.RobolectricTest
import com.ichi2.anki.SingleFragmentActivity
import com.ichi2.anki.learning.english.AddEnglishWordFragment
import com.ichi2.anki.learning.english.ReaderFragment
import com.ichi2.anki.learning.exam.ExamFragment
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
    private fun launch(screen: KClass<out Fragment>) = launch(SingleFragmentActivity.getIntent(targetContext, screen))

    private fun launch(intent: Intent) {
        val activity = startActivityNormallyOpenCollectionWithIntent(SingleFragmentActivity::class.java, intent)
        advanceRobolectricLooper()
        assertNotNull(activity.fragment?.view, intent.getStringExtra(SingleFragmentActivity.EXTRA_FRAGMENT_NAME))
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

    @Test
    fun `the exam screen opens with a plan`() {
        col.addStarterPack(targetContext.assets, StarterPack.QUOTES)
        val deck = col.decks.idForName("Français::Citations")!!
        editPreferences {
            putBoolean(targetContext.getString(R.string.learning_exam_key), true)
            putString(targetContext.getString(R.string.learning_exam_date_key), LearningClock.today().plusDays(30).toString())
            putString(targetContext.getString(R.string.learning_exam_deck_key), deck.toString())
        }
        launch(ExamFragment::class)
    }

    @Test
    fun `English screens open with a text`() {
        col.addStarterPack(targetContext.assets, StarterPack.ENGLISH)
        val text = "Don't give up now!\nIt was actually pure serendipity."
        launch(ReaderFragment.getIntent(targetContext, text))
        launch(AddEnglishWordFragment.getIntent(targetContext, text))
        launch(AddEnglishWordFragment.getIntent(targetContext, "serendipity"))
    }
}
