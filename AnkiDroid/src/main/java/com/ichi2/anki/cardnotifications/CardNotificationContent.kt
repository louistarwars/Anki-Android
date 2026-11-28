// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.cardnotifications

import android.content.Context
import androidx.annotation.VisibleForTesting
import com.ichi2.anki.backend.stripHTMLAndSpecialFields
import com.ichi2.anki.cardviewer.AndroidCardRenderContext
import com.ichi2.anki.cardviewer.CardAppearance
import com.ichi2.anki.cardviewer.CardTemplate
import com.ichi2.anki.cardviewer.SingleCardSide
import com.ichi2.anki.cardviewer.TypeAnswer
import com.ichi2.anki.common.preferences.sharedPrefs
import com.ichi2.anki.learning.LearningSettings
import com.ichi2.anki.libanki.Card
import com.ichi2.anki.libanki.Collection
import com.ichi2.anki.libanki.Decks
import com.ichi2.anki.libanki.template.MathJax
import com.ichi2.anki.reviewer.ReviewerCustomFonts

/**
 * What a card notification displays for a card.
 *
 * @param questionHtml full HTML page of the question, as loaded by the study screen
 * @param answerHtml full HTML page of the answer, as loaded by the study screen
 * @param questionText the question as plain text, for the collapsed notification and accessibility
 * @param answerText the answer, without the question, as plain text
 * @param hasRichContent whether the card contains images or MathJax, which plain text can't show
 */
class CardNotificationContent(
    val notifiedCard: NotifiedCard,
    val deckName: String,
    val questionHtml: String,
    val answerHtml: String,
    val questionText: String,
    val answerText: String,
    val hasRichContent: Boolean,
    val answerButtonLabels: List<String>,
) {
    companion object {
        /**
         * Builds the content of a notification for [card] with the HTML pipeline of the study screen
         * ([AndroidCardRenderContext]): same card template, CSS, fonts, zoom, night mode and MathJax.
         *
         * Differences with the study screen, which only make sense in a notification:
         * - the content is not vertically centered (the notification is as tall as the card)
         * - audio play buttons are hidden (sounds can't be played from a picture of the card)
         *
         * [com.ichi2.themes.Themes.currentTheme] must be up to date: it selects the night mode CSS.
         */
        fun build(
            context: Context,
            col: Collection,
            card: Card,
        ): CardNotificationContent {
            val prefs = context.sharedPrefs()
            val typeAnswer = TypeAnswer.createInstance(prefs).apply { updateInfo(col, card, context.resources) }
            val appearance =
                CardAppearance(
                    customFonts = ReviewerCustomFonts(),
                    cardZoom = prefs.getInt("cardZoom", 100),
                    imageZoom = prefs.getInt("imageZoom", 100),
                    centerVertically = false,
                    fontScale = context.resources.configuration.fontScale,
                )
            val renderContext =
                AndroidCardRenderContext(
                    typeAnswer = typeAnswer,
                    cardAppearance = appearance,
                    cardTemplate = CardTemplate.load(context),
                    showAudioPlayButtons = false,
                    learningSettings = LearningSettings.from(context),
                )
            val questionHtml = renderContext.renderCard(col, card, SingleCardSide.FRONT).html
            val answerHtml = renderContext.renderCard(col, card, SingleCardSide.BACK).html

            val rawQuestion = card.question(col)
            val rawAnswer = card.answer(col)
            return CardNotificationContent(
                notifiedCard = NotifiedCard.from(card),
                deckName = Decks.basename(col.decks.name(card.currentDeckId())),
                questionHtml = questionHtml,
                answerHtml = answerHtml,
                questionText = htmlToPlainText(rawQuestion),
                answerText = htmlToPlainText(answerWithoutQuestion(rawAnswer)),
                hasRichContent = hasRichContent(rawQuestion) || hasRichContent(rawAnswer),
                answerButtonLabels = col.answerButtonLabels(card),
            )
        }

        private val blockTagRegex = Regex("(?i)</?(div|p|li|tr|h[1-6]|blockquote|pre|table|ul|ol)\\b[^>]*>")
        private val lineBreakRegex = Regex("(?i)<(br|hr)\\b[^>]*>")
        private val answerSeparatorRegex = Regex("(?is)^.*<hr[^>]*\\bid\\s*=\\s*[\"']?answer\\b[^>]*>")
        private val imageRegex = Regex("(?i)<(img|svg|video|canvas)\\b")
        private val soundRegex = Regex("\\[sound:[^]]*]")
        private val horizontalSpaceRegex = Regex("[ \\t\\u00A0]+")
        private val blankLinesRegex = Regex("\n{3,}")

        /** Marks the boundaries of block elements while tags are removed */
        private const val BLOCK_BOUNDARY = '\u0001'
        private val blockBoundariesRegex = Regex("[\\s$BLOCK_BOUNDARY]*$BLOCK_BOUNDARY[\\s$BLOCK_BOUNDARY]*")

        /**
         * Converts the HTML of a card side to readable text: `<style>`/`<script>` and tags are removed,
         * entities are decoded, block elements and `<br>` become line breaks.
         */
        @VisibleForTesting
        fun htmlToPlainText(html: String): String {
            val withLineBreaks =
                html
                    .replace(soundRegex, "")
                    .replace(lineBreakRegex, "\n")
                    .replace(blockTagRegex, BLOCK_BOUNDARY.toString())
            // consecutive block boundaries (`</li><li>`) make a single line break
            return stripHTMLAndSpecialFields(withLineBreaks)
                .replace(blockBoundariesRegex, "\n")
                .lines()
                .joinToString("\n") { it.replace(horizontalSpaceRegex, " ").trim() }
                .replace(blankLinesRegex, "\n\n")
                .trim()
        }

        /**
         * The study screen shows the answer below the question (`{{FrontSide}}<hr id=answer>`):
         * for the text of the answer, only keep what follows `<hr id=answer>`.
         */
        @VisibleForTesting
        fun answerWithoutQuestion(answerHtml: String): String = answerHtml.replaceFirst(answerSeparatorRegex, "")

        /** Whether [html] contains elements which plain text can't show: images or MathJax */
        @VisibleForTesting
        fun hasRichContent(html: String): Boolean = imageRegex.containsMatchIn(html) || MathJax.textContainsMathjax(html)
    }
}
