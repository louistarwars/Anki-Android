// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.learning.compare

import android.content.res.Resources
import com.ichi2.anki.backend.stripHTML
import com.ichi2.anki.cardviewer.TypeAnswer
import com.ichi2.anki.libanki.Card
import com.ichi2.anki.libanki.Collection

/** What a learner should answer to a card, to compare it with [TolerantComparison] */
object ExpectedAnswers {
    /**
     * The field of `{{type:…}}` and its accepted variants if the card has one, else the first line
     * of the answer.
     * @param answerText the text of the answer, without the question
     */
    fun Collection.expectedAnswers(
        card: Card,
        resources: Resources,
        answerText: String,
    ): List<String> {
        val typeAnswer = TypeAnswer(useInputTag = false, autoFocus = false, tolerantComparison = TolerantComparison.Options())
        typeAnswer.updateInfo(this, card, resources)
        val fromTypeField = typeAnswer.correct?.let { stripHTML(it).trim() }?.takeIf { it.isNotEmpty() }
        return listOf(fromTypeField ?: firstLine(answerText)) + typeAnswer.acceptedVariants
    }

    fun firstLine(text: String) =
        text
            .lineSequence()
            .map { it.trim() }
            .firstOrNull { it.isNotEmpty() }
            .orEmpty()
}
