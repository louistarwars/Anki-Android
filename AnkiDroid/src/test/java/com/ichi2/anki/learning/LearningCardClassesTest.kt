// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.learning

import androidx.core.content.edit
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ichi2.anki.R
import com.ichi2.anki.RobolectricTest
import com.ichi2.anki.cardviewer.TypeAnswer
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull

@RunWith(AndroidJUnit4::class)
class LearningCardClassesTest : RobolectricTest() {
    // the card HTML references the media folder
    override fun getCollectionStorageMode() = CollectionStorageMode.IN_MEMORY_WITH_MEDIA

    private val settings get() = LearningSettings.from(targetContext)

    @Test
    fun `more words are hidden as the interval grows`() {
        assertEquals(25, LearningCardClasses.maskPercent(0))
        assertEquals(50, LearningCardClasses.maskPercent(3))
        assertEquals(75, LearningCardClasses.maskPercent(10))
        assertEquals(100, LearningCardClasses.maskPercent(60))
    }

    @Test
    fun `no class while the options are disabled`() {
        val card = addBasicNote("q", "a").firstCard()
        assertEquals("", LearningCardClasses.forCard(settings, card))
    }

    @Test
    fun `enabled options become classes`() {
        getPreferences().edit {
            for (feature in LearningFeature.entries) putBoolean(targetContext.getString(feature.keyRes), true)
        }
        val card = addBasicNote("q", "a").firstCard()
        assertEquals("ad-progressive ad-mask-25 ad-first-letters ad-recite ad-pronounce", LearningCardClasses.forCard(settings, card))
    }

    @Test
    fun `the study screen renders the classes`() {
        getPreferences().edit { putBoolean(targetContext.getString(R.string.learning_first_letters_key), true) }
        val card = addBasicNote("q", "a").firstCard()
        val html =
            com.ichi2.anki.cardviewer.AndroidCardRenderContext
                .createInstance(targetContext, col, TypeAnswer.createInstance(getPreferences()))
                .renderCard(col, card, com.ichi2.anki.cardviewer.SingleCardSide.FRONT)
                .html
        assertContains(html, "ad-first-letters")
    }

    @Test
    fun `typed answers read the preference keys of the settings screen`() {
        // TypeAnswer reads the keys without resources: they must match preferences_learning_tools.xml
        assertEquals("learningTolerantTyping", targetContext.getString(R.string.learning_tolerant_typing_key))
        assertEquals("learningIgnoreAccents", targetContext.getString(R.string.learning_ignore_accents_key))
        assertNull(TypeAnswer.createInstance(getPreferences()).tolerantComparison)
        getPreferences().edit { putBoolean("learningTolerantTyping", true) }
        assertNotNull(TypeAnswer.createInstance(getPreferences()).tolerantComparison)
    }

    @Test
    fun `typed answers are compared word by word, with accepted variants`() {
        getPreferences().edit { putBoolean("learningTolerantTyping", true) }
        val notetype = col.notetypes.byName("Basic (type in the answer)")!!
        col.notetypes.addFieldLegacy(notetype, col.notetypes.newField("Variantes"))
        val note =
            col.newNote(col.notetypes.byName("Basic (type in the answer)")!!).apply {
                setItem("Front", "couleur")
                setItem("Back", "colour")
                setItem("Variantes", "hue")
            }
        col.addNote(note, 1)
        val typeAnswer = TypeAnswer.createInstance(getPreferences())
        typeAnswer.updateInfo(col, note.firstCard(col), targetContext.resources)
        assertEquals(listOf("hue"), typeAnswer.acceptedVariants)

        val american = typeAnswer.filterAnswer("[[type:Back]]", "color", "colour")
        assertContains(american, "typeGood")
        assertContains(american, "100")
        val variant = typeAnswer.filterAnswer("[[type:Back]]", "hue", "colour")
        assertContains(variant, "typeGood")
        val wrong = typeAnswer.filterAnswer("[[type:Back]]", "red", "colour")
        assertContains(wrong, "typeMissed")
        assertFalse(wrong.contains("typeGood"))
    }
}
