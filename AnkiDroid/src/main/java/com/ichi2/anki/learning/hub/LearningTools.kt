// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.learning.hub

import android.content.Context
import android.content.Intent
import androidx.annotation.StringRes
import androidx.fragment.app.Fragment
import com.ichi2.anki.CommonString
import com.ichi2.anki.SingleFragmentActivity
import com.ichi2.anki.learning.LearningFeature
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
        )
}
