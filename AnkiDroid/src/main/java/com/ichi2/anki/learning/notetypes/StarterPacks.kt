// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.learning.notetypes

import android.content.res.AssetManager
import com.ichi2.anki.libanki.Collection
import org.json.JSONObject
import timber.log.Timber

/**
 * Notes to start with, added from the settings: famous quotes, essay subjects, false friends,
 * phrasal verbs and English grammar. See `assets/learning`.
 */
enum class StarterPack(
    val assetFiles: List<String>,
) {
    QUOTES(listOf("learning/starter_quotes.json")),
    ESSAYS(listOf("learning/starter_essays.json")),
    ENGLISH(
        listOf(
            "learning/starter_false_friends.json",
            "learning/starter_phrasal_verbs.json",
            "learning/starter_grammar.json",
        ),
    ),
}

/**
 * The content of a starter file
 * @param tag added to the notes: a file is only added once
 */
data class StarterContent(
    val deck: String,
    val noteTypeId: String,
    val tag: String,
    val notes: List<Map<String, String>>,
) {
    companion object {
        fun parse(json: String): StarterContent {
            val root = JSONObject(json)
            val notes = root.getJSONArray("notes")
            return StarterContent(
                deck = root.getString("deck"),
                noteTypeId = root.getString("noteType"),
                tag = root.getString("tag"),
                notes =
                    (0 until notes.length()).map { index ->
                        val fields = notes.getJSONObject(index).getJSONObject("fields")
                        fields.keys().asSequence().associateWith { fields.getString(it) }
                    },
            )
        }

        fun load(
            assets: AssetManager,
            path: String,
        ): StarterContent = parse(assets.open(path).bufferedReader().use { it.readText() })
    }
}

/** Result of [addStarterPack] */
data class StarterPackResult(
    val addedNotes: Int,
    val decks: List<String>,
)

/**
 * Adds the notes of [pack] to their decks, installing their note types if needed.
 * Files which were already added (their tag is in the collection) are skipped.
 */
fun Collection.addStarterPack(
    assets: AssetManager,
    pack: StarterPack,
): StarterPackResult {
    var added = 0
    val decks = ArrayList<String>()
    for (file in pack.assetFiles) {
        val content = StarterContent.load(assets, file)
        added += addStarterContent(content)
        decks += content.deck
    }
    return StarterPackResult(added, decks)
}

/** @return the number of notes added. 0 if the content was already added */
fun Collection.addStarterContent(content: StarterContent): Int {
    // '_' and '*' are wildcards in searches
    val tagSearch = content.tag.replace("_", "\\_").replace("*", "\\*")
    if (findNotes("tag:$tagSearch").isNotEmpty()) {
        Timber.i("starter content already added: %s", content.tag)
        return 0
    }
    val type =
        LearningNoteTypes.ALL.firstOrNull { it.id == content.noteTypeId }
            ?: throw IllegalArgumentException("unknown note type ${content.noteTypeId}")
    val (notetype, _) = installLearningNoteType(type)
    val deckId = decks.id(content.deck)
    for (fields in content.notes) {
        val note = newNote(notetype)
        for ((name, value) in fields) {
            if (name in note.keys()) note.setItem(name, value)
        }
        note.addTag(content.tag)
        addNote(note, deckId)
    }
    return content.notes.size
}
