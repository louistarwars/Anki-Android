// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.learning

import android.app.Application
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ichi2.anki.RobolectricTest
import com.ichi2.anki.SingleFragmentActivity
import com.ichi2.anki.learning.english.AddEnglishWordFragment
import com.ichi2.anki.learning.english.EnglishDictionary
import com.ichi2.anki.learning.english.EnglishWordDraft
import com.ichi2.anki.learning.english.EnglishWords
import com.ichi2.anki.learning.english.EnglishWords.addEnglishWord
import com.ichi2.anki.learning.english.EnglishWords.knownEnglishWords
import com.ichi2.anki.learning.english.ReaderFragment
import com.ichi2.anki.learning.english.ShareToCardActivity
import com.ichi2.anki.learning.english.TextSelection
import com.ichi2.anki.learning.english.audioFileName
import com.ichi2.anki.learning.notetypes.StarterPack
import com.ichi2.anki.learning.notetypes.addStarterPack
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(AndroidJUnit4::class)
class EnglishToolsTest : RobolectricTest() {
    // the audio is written to the media folder
    override fun getCollectionStorageMode() = CollectionStorageMode.ON_DISK

    private fun enable(vararg features: LearningFeature) =
        editPreferences {
            for (feature in features) putBoolean(targetContext.getString(feature.keyRes), true)
        }

    @Test
    fun `a dictionary response is parsed`() {
        val entry =
            assertNotNull(
                EnglishDictionary.parse(
                    """
                    [{"word":"serendipity","phonetics":[{"text":"/ˌsɛɹənˈdɪpɪti/","audio":""},
                      {"text":"","audio":"https://example.org/serendipity-uk.mp3"}],
                      "meanings":[
                        {"partOfSpeech":"noun","definitions":[
                          {"definition":"A combination of events which have come together by chance.",
                           "example":"It was pure serendipity."},
                          {"definition":"Another meaning"}]},
                        {"partOfSpeech":"verb","definitions":[]},
                        {"partOfSpeech":"adjective","definitions":[{"definition":"lucky"}]}]},
                     {"word":"serendipity","meanings":[]}]
                    """.trimIndent(),
                ),
            )
        assertEquals("serendipity", entry.word)
        assertEquals("/ˌsɛɹənˈdɪpɪti/", entry.phonetic)
        assertEquals("https://example.org/serendipity-uk.mp3", entry.audioUrl)
        assertEquals(listOf("noun", "adjective"), entry.meanings.map { it.partOfSpeech })
        assertEquals("It was pure serendipity.", entry.firstExample)
        assertEquals(
            "noun: A combination of events which have come together by chance.\nadjective: lucky",
            entry.definitionsText,
        )
    }

    @Test
    fun `unknown words and invalid responses aren't parsed`() {
        assertNull(EnglishDictionary.parse("""{"title":"No Definitions Found"}"""))
        assertNull(EnglishDictionary.parse("[]"))
        assertNull(EnglishDictionary.parse("<html>"))
    }

    @Test
    fun `an English word is added with its context, definitions and audio`() {
        val entry =
            EnglishDictionary.parse(
                """[{"word":"thorough","phonetic":"/ˈθʌɹə/","meanings":[{"partOfSpeech":"adjective",
                   "definitions":[{"definition":"Detailed and complete.","example":"a thorough search"}]}]}]""",
            )
        val draft =
            EnglishWordDraft(
                word = "thorough",
                translation = "minutieux",
                context = "She made a Thorough <check>.",
                entry = entry,
                audio = "en_thorough.mp3" to byteArrayOf(1, 2, 3),
            )

        val note = col.getNote(col.addEnglishWord(draft))

        assertEquals("thorough", note.getItem("Anglais"))
        assertEquals("minutieux", note.getItem("Français"))
        assertEquals("/ˈθʌɹə/", note.getItem("Phonétique"))
        assertEquals("She made a <b>Thorough</b> &lt;check&gt;.", note.getItem("Exemple"))
        assertEquals("adjective: Detailed and complete.", note.getItem("Notes"))
        assertEquals("[sound:en_thorough.mp3]", note.getItem("Audio"))
        assertTrue(col.media.have("en_thorough.mp3"))
        assertEquals(EnglishWords.VOCABULARY_DECK, col.decks.name(note.cards(col).first().did))
    }

    @Test
    fun `without translation, the definitions are the French side`() {
        val entry =
            EnglishDictionary.parse(
                """[{"word":"cosy","meanings":[{"partOfSpeech":"adjective","definitions":[{"definition":"Warm and comfortable.",
                   "example":"a cosy room"}]}]}]""",
            )
        val note = col.getNote(col.addEnglishWord(EnglishWordDraft("cosy", "", entry = entry)))

        assertEquals("adjective: Warm and comfortable.", note.getItem("Français"))
        assertEquals("a <b>cosy</b> room", note.getItem("Exemple"), "the example of the dictionary is used")
        assertEquals("", note.getItem("Notes"))
    }

    @Test
    fun `known words come from the English note types`() {
        col.addStarterPack(targetContext.assets, StarterPack.ENGLISH)
        col.addEnglishWord(EnglishWordDraft("Thorough", "minutieux"))

        val known = col.knownEnglishWords()

        assertContains(known, "thorough")
        assertContains(known, "actually", "false friend")
        assertContains(known, "give up", "phrasal verb")
    }

    @Test
    fun `words and sentences are found in a text`() {
        val text = "I don't know. \"Serendipity\" is well-known! Really?"

        assertEquals(listOf("I", "don't", "know", "Serendipity", "is", "well-known", "Really"), TextSelection.words(text))
        val serendipity = assertNotNull(TextSelection.wordAt(text, text.indexOf("rendip")))
        assertEquals("Serendipity", text.substring(serendipity))
        assertEquals("\"Serendipity\" is well-known!", TextSelection.sentenceAround(text, serendipity))
        assertNull(TextSelection.wordAt(text, text.indexOf(' ')), "a space isn't a word")
        assertEquals("I don't know.", TextSelection.sentenceAround(text, TextSelection.wordAt(text, 3)!!))
    }

    @Test
    fun `the coverage counts different words`() {
        val coverage = TextSelection.coverage("The cat and THE dog.", setOf("the", "dog"))
        assertEquals(4, coverage.words)
        assertEquals(2, coverage.known)
        assertEquals(50, coverage.percent)
    }

    @Test
    fun `audio file names are safe`() {
        assertEquals("en_give_up.mp3", audioFileName("Give up!", "https://example.org/give-up.mp3"))
        assertEquals("en_word.ogg", audioFileName("…", "https://example.org/a.ogg?x=1"))
        assertEquals("en_cat.mp3", audioFileName("cat", "https://example.org/audio"))
    }

    private fun share(text: String): Intent? {
        val intent =
            Intent(targetContext, ShareToCardActivity::class.java)
                .setAction(Intent.ACTION_SEND)
                .setType("text/plain")
                .putExtra(Intent.EXTRA_TEXT, text)
        // the activity is disabled in the manifest, so it can't be resolved
        Robolectric.buildActivity(ShareToCardActivity::class.java, intent).use { it.setup() }
        return shadowOf(targetContext.applicationContext as Application).nextStartedActivity
    }

    private val Intent.fragmentName get() = getStringExtra(SingleFragmentActivity.EXTRA_FRAGMENT_NAME)

    @Test
    fun `a shared text opens the English card screen`() {
        enable(LearningFeature.SHARE_TO_CARD)
        val started = assertNotNull(share("It was pure serendipity."))
        assertEquals(AddEnglishWordFragment::class.java.name, started.fragmentName)
        assertEquals(
            "It was pure serendipity.",
            started.getBundleExtra(SingleFragmentActivity.EXTRA_FRAGMENT_ARGS)?.getString(AddEnglishWordFragment.ARG_TEXT),
        )
    }

    @Test
    fun `a long shared text opens the reader, if enabled`() {
        val longText = List(40) { "word$it" }.joinToString(" ")
        enable(LearningFeature.SHARE_TO_CARD)
        assertEquals(AddEnglishWordFragment::class.java.name, share(longText)?.fragmentName)
        enable(LearningFeature.READER)
        assertEquals(ReaderFragment::class.java.name, share(longText)?.fragmentName)
    }

    @Test
    fun `nothing is opened while the option is disabled`() {
        assertNull(share("serendipity"))
    }

    @Test
    fun `the share target is enabled with its option`() {
        val component = ComponentName(targetContext, ShareToCardActivity::class.java)
        LearningComponents.apply(targetContext)
        assertEquals(PackageManager.COMPONENT_ENABLED_STATE_DISABLED, targetContext.packageManager.getComponentEnabledSetting(component))
        enable(LearningFeature.SHARE_TO_CARD)
        LearningComponents.apply(targetContext)
        assertEquals(PackageManager.COMPONENT_ENABLED_STATE_ENABLED, targetContext.packageManager.getComponentEnabledSetting(component))
    }
}
