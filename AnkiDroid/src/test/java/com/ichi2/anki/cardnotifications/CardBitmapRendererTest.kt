// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.cardnotifications

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ichi2.anki.cardnotifications.CardBitmapRenderer.Companion.cropTop
import com.ichi2.anki.cardnotifications.CardBitmapRenderer.PageMetrics
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

@RunWith(AndroidJUnit4::class)
class CardBitmapRendererTest {
    @Test
    fun `short cards are not cropped`() {
        assertEquals(0, cropTop(contentHeight = 300, maxHeight = 600, focusTop = 200, margin = 10))
    }

    @Test
    fun `tall questions keep their top`() {
        assertEquals(0, cropTop(contentHeight = 2000, maxHeight = 600, focusTop = null, margin = 10))
    }

    @Test
    fun `tall answers keep the answer visible`() {
        assertEquals(890, cropTop(contentHeight = 2000, maxHeight = 600, focusTop = 900, margin = 10))
    }

    @Test
    fun `the crop stays within the card`() {
        assertEquals(1400, cropTop(contentHeight = 2000, maxHeight = 600, focusTop = 1900, margin = 10), "bottom")
        assertEquals(0, cropTop(contentHeight = 2000, maxHeight = 600, focusTop = 5, margin = 10), "top")
    }

    @Test
    fun `page metrics are parsed from evaluateJavascript`() {
        // evaluateJavascript returns the JSON string returned by JSON.stringify(), JSON-encoded
        val result = "\"{\\\"height\\\":512.5,\\\"answerTop\\\":-1,\\\"ready\\\":true,\\\"dpr\\\":2.75}\""

        val metrics = assertNotNull(PageMetrics.parse(result))

        assertEquals(PageMetrics(contentHeight = 512.5f, answerTop = -1f, isReady = true, devicePixelRatio = 2.75f), metrics)
    }

    @Test
    fun `invalid page metrics are ignored`() {
        assertNull(PageMetrics.parse(null))
        assertNull(PageMetrics.parse("null"))
        assertNull(PageMetrics.parse("\"not json\""))
    }
}
