// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.learning.compare

import android.content.res.Resources
import android.text.TextUtils
import anki.scheduler.CardAnswer.Rating
import com.ichi2.anki.CommonString
import com.ichi2.anki.learning.compare.TolerantComparison.WordStatus
import kotlin.math.roundToInt

/**
 * Displays a [TolerantComparison.Result] on the back of a card: the expected answer, word by word,
 * colored like the comparison of the study screen (`typeGood`, `typeMissed`, `typeBad` in
 * `flashcard.css`), then the extra words, the score and the suggested grade.
 */
object TolerantComparisonHtml {
    /** Localized texts of the comparison */
    data class Labels(
        val extraWords: String,
        val score: String,
        val ratings: Map<Rating, String>,
    ) {
        companion object {
            fun from(resources: Resources) =
                Labels(
                    extraWords = resources.getString(CommonString.learning_typed_extra_words),
                    score = resources.getString(CommonString.learning_typed_score),
                    ratings =
                        mapOf(
                            Rating.AGAIN to resources.getString(CommonString.ease_button_again),
                            Rating.HARD to resources.getString(CommonString.ease_button_hard),
                            Rating.GOOD to resources.getString(CommonString.ease_button_good),
                            Rating.EASY to resources.getString(CommonString.ease_button_easy),
                        ),
                )

            /** Used when no resources are available */
            val DEFAULT =
                Labels(
                    extraWords = "Extra words: %s",
                    score = "Score %1\$d%% · suggested: %2\$s",
                    ratings = mapOf(Rating.AGAIN to "Again", Rating.HARD to "Hard", Rating.GOOD to "Good", Rating.EASY to "Easy"),
                )
        }
    }

    private const val TYPO_STYLE = "background-color:#ffb74d"

    fun render(
        result: TolerantComparison.Result,
        labels: Labels,
    ): String =
        buildString {
            append("<div id=\"typeans\" class=\"ad-typed\"><code>")
            result.words.forEachIndexed { index, word ->
                if (index > 0) append(' ')
                val text = TextUtils.htmlEncode(word.text)
                when (word.status) {
                    WordStatus.CORRECT -> append("<span class=\"typeGood\">").append(text).append("</span>")
                    WordStatus.TYPO -> {
                        val typed = TextUtils.htmlEncode(word.typed.orEmpty())
                        append("<span class=\"typeBad\" style=\"$TYPO_STYLE\" title=\"").append(typed).append("\">")
                        append(text).append("</span>")
                    }
                    WordStatus.MISSING -> append("<span class=\"typeMissed\">").append(text).append("</span>")
                }
            }
            append("</code>")
            if (result.extraWords.isNotEmpty()) {
                val extra = result.extraWords.joinToString(" ") { "<span class=\"typeBad\">${TextUtils.htmlEncode(it)}</span>" }
                append("<div class=\"ad-typed-extra\">").append(labels.extraWords.format(extra)).append("</div>")
            }
            val percent = (result.score * 100).roundToInt()
            val rating = labels.ratings[result.suggestedRating].orEmpty()
            append("<div class=\"ad-typed-score\"><small>")
            append(TextUtils.htmlEncode(labels.score.format(percent, rating)))
            append("</small></div></div>")
        }
}
