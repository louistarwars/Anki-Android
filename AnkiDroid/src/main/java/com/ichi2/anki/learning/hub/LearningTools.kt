// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.learning.hub

import android.content.Context
import android.content.Intent
import androidx.annotation.StringRes
import androidx.fragment.app.Fragment
import com.ichi2.anki.CommonString
import com.ichi2.anki.SingleFragmentActivity
import com.ichi2.anki.learning.LearningFeature
import com.ichi2.anki.learning.dashboard.DashboardFragment
import com.ichi2.anki.learning.english.AddEnglishWordFragment
import com.ichi2.anki.learning.english.ReaderFragment
import com.ichi2.anki.learning.exam.ExamFragment
import com.ichi2.anki.learning.handsfree.HandsFreeFragment
import com.ichi2.anki.learning.ideas.DissertationFragment
import com.ichi2.anki.learning.ideas.IdeasFragment
import kotlin.reflect.KClass

/**
 * A screen of the learning tools, listed in [LearningHubFragment] while [features] has an enabled option
 */
data class LearningTool(
    val features: List<LearningFeature>,
    @StringRes val title: Int,
    @StringRes val summary: Int,
    val screen: KClass<out Fragment>,
) {
    fun intent(context: Context): Intent = SingleFragmentActivity.getIntent(context, screen)
}

/** The screens of the learning tools */
object LearningTools {
    val ALL: List<LearningTool> =
        listOf(
            LearningTool(
                listOf(LearningFeature.IDEAS_NETWORK),
                CommonString.learning_ideas_title,
                CommonString.learning_ideas_summary,
                IdeasFragment::class,
            ),
            LearningTool(
                listOf(LearningFeature.DISSERTATION),
                CommonString.learning_dissertation_title,
                CommonString.learning_dissertation_summary,
                DissertationFragment::class,
            ),
            LearningTool(
                listOf(LearningFeature.READER),
                CommonString.learning_reader_title,
                CommonString.learning_reader_summary,
                ReaderFragment::class,
            ),
            LearningTool(
                listOf(LearningFeature.ENGLISH_NOTE_TYPE, LearningFeature.SHARE_TO_CARD, LearningFeature.DICTIONARY),
                CommonString.learning_add_word_title,
                CommonString.learning_add_word_summary,
                AddEnglishWordFragment::class,
            ),
            LearningTool(
                listOf(LearningFeature.HANDS_FREE),
                CommonString.learning_hands_free_title,
                CommonString.learning_hands_free_summary,
                HandsFreeFragment::class,
            ),
            LearningTool(
                listOf(LearningFeature.EXAM_MODE),
                CommonString.learning_exam_title,
                CommonString.learning_exam_summary,
                ExamFragment::class,
            ),
            LearningTool(
                listOf(LearningFeature.DASHBOARD),
                CommonString.learning_dashboard_title,
                CommonString.learning_dashboard_summary,
                DashboardFragment::class,
            ),
        )
}
