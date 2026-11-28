// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.cardnotifications

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ichi2.anki.RobolectricTest
import com.ichi2.anki.cardnotifications.CardNotificationContent.Companion.answerWithoutQuestion
import com.ichi2.anki.cardnotifications.CardNotificationContent.Companion.hasRichContent
import com.ichi2.anki.cardnotifications.CardNotificationContent.Companion.htmlToPlainText
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@RunWith(AndroidJUnit4::class)
class CardNotificationContentTest : RobolectricTest() {
    // the card HTML references the media folder
    override fun getCollectionStorageMode() = CollectionStorageMode.IN_MEMORY_WITH_MEDIA

    @Test
    fun `styles, scripts and tags are removed`() {
        val html = "<style>.card { color: red; }</style><script>alert('x')</script><b>bold</b> and <i>italic</i>"
        assertEquals("bold and italic", htmlToPlainText(html))
    }

    @Test
    fun `entities are decoded`() {
        assertEquals("Tom & Jerry <3 \"quotes\" café", htmlToPlainText("Tom &amp; Jerry &lt;3 &quot;quotes&quot; caf&eacute;"))
        assertEquals("a b", htmlToPlainText("a&nbsp;b"))
    }

    @Test
    fun `line breaks and blocks are kept`() {
        assertEquals("line 1\nline 2\nline 3", htmlToPlainText("line 1<br>line 2<div>line 3</div>"))
        assertEquals("item 1\nitem 2", htmlToPlainText("<ul><li>item 1</li><li>item 2</li></ul>"))
    }

    @Test
    fun `whitespace is collapsed`() {
        assertEquals("a b\n\nc", htmlToPlainText("  a    b  <br><br><br><br>  c  "))
    }

    @Test
    fun `sound and audio play tags are removed`() {
        assertEquals("word", htmlToPlainText("word [sound:word.mp3][anki:play:q:0]"))
    }

    @Test
    fun `type in the answer fields are removed`() {
        assertEquals("Capital of France?", htmlToPlainText("Capital of France?<br>[[type:Back]]"))
    }

    @Test
    fun `the question is removed from the answer`() {
        assertEquals("<b>answer</b>", answerWithoutQuestion("question<hr id=answer><b>answer</b>"))
        assertEquals("answer", answerWithoutQuestion("<style>x</style>question\n<hr id=\"answer\">answer"))
        assertEquals("only answer", answerWithoutQuestion("only answer"), "no separator: unchanged")
    }

    @Test
    fun `images and MathJax are rich content`() {
        assertTrue(hasRichContent("<img src=\"cat.jpg\">"))
        assertTrue(hasRichContent("""\(x^2\)"""))
        assertTrue(hasRichContent("""\[\sum_i i\]"""))
        assertFalse(hasRichContent("<b>plain</b> text"))
    }

    @Test
    fun `content uses the HTML of the study screen`() {
        val card = addBasicNote("What is <b>2+2</b>?", "4").firstCard()

        val content = CardNotificationContent.build(targetContext, col, card)

        assertContains(content.questionHtml, "file:///android_asset/flashcard.css", message = "uses the AnkiDroid card template")
        assertFalse(content.questionHtml.contains("vertically_centered"), "the notification is as tall as the card")
        assertContains(content.questionHtml, "What is <b>2+2</b>?")
        assertContains(content.questionHtml, "class=\"card card1")
        assertContains(content.answerHtml, "<hr id=answer>")
        assertEquals("What is 2+2?", content.questionText)
        assertEquals("4", content.answerText)
        assertFalse(content.hasRichContent)
        assertEquals("Default", content.deckName)
        assertEquals(4, content.answerButtonLabels.size)
        assertEquals(NotifiedCard.from(card), content.notifiedCard)
    }
}
