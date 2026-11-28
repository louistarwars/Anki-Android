// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.learning.notetypes

import anki.notetypes.StockNotetype
import com.ichi2.anki.libanki.Collection
import com.ichi2.anki.libanki.NotetypeJson
import com.ichi2.anki.libanki.Notetypes
import com.ichi2.anki.libanki.getStockNotetype
import timber.log.Timber

/** A card type of a [LearningNoteType] */
data class LearningTemplate(
    val name: String,
    val front: String,
    val back: String,
)

/**
 * A note type of the learning tools.
 *
 * @param id identifies the note type in the collection, even if the user renamed it: the CSS starts
 * with `/* ankidroid-learning:<id> */`
 */
data class LearningNoteType(
    val id: String,
    val name: String,
    val fields: List<String>,
    val templates: List<LearningTemplate>,
    val css: String,
    val isCloze: Boolean = false,
) {
    val marker: String get() = "/* ankidroid-learning:$id */"
}

/**
 * The note types of the 'French & English' learning tools. Field and card names are in French: the
 * tools are made to learn French literature and English, for French speakers.
 */
object LearningNoteTypes {
    private val BASE_CSS =
        """
        .card { font-family: Georgia, "Noto Serif", serif; font-size: 20px; line-height: 1.5;
          text-align: center; color: #1f2933; background-color: #fbfaf7; }
        .card.nightMode, .card.night_mode { color: #e8e6e3; background-color: #202124; }
        .prompt { font-family: sans-serif; font-size: 13px; letter-spacing: .06em; text-transform: uppercase;
          color: #9a6b1f; margin: 6px 0 12px; }
        .nightMode .prompt { color: #e0b96a; }
        .quote { font-size: 22px; font-style: italic; margin: 12px 6px; }
        .who { font-size: 17px; color: #4b5563; margin: 6px 0; }
        .nightMode .who { color: #b8bcc2; }
        .meta, .theme { font-family: sans-serif; font-size: 14px; color: #6b7280; margin: 4px 0; }
        .idea { font-size: 18px; margin: 10px 6px; padding: 8px 12px; border-left: 4px solid #d4a017; text-align: left;
          background: rgba(212, 160, 23, .08); }
        .context, .example, .notes, .explanation { font-size: 16px; color: #4b5563; margin: 10px 6px; text-align: left; }
        .nightMode .context, .nightMode .example, .nightMode .notes, .nightMode .explanation { color: #c4c7cc; }
        .word { font-size: 30px; font-weight: bold; margin: 10px 0 4px; }
        .ipa { font-family: sans-serif; font-size: 17px; color: #6b7280; }
        .answer { font-size: 22px; margin: 8px 0; }
        .trap { font-size: 17px; color: #b3261e; margin: 6px 0; }
        .nightMode .trap { color: #f2b8b5; }
        ul.citations { text-align: left; font-size: 17px; }
        .ad-aid { color: #4b5563; }
        .ad-blank { color: #b3261e; border-bottom: 2px solid #b3261e; letter-spacing: .08em; }
        .ad-button { font-family: sans-serif; font-size: 16px; margin: 10px 6px; padding: 10px 18px; border: none;
          border-radius: 20px; background: #1976d2; color: #fff; }
        .ad-button:disabled { opacity: .5; }
        .ad-result { font-size: 18px; margin: 8px 6px; }
        .ad-ok { color: #2e7d32; }
        .ad-near { color: #e65100; }
        .ad-missing { color: #b3261e; text-decoration: underline wavy; }
        .ad-score { font-family: sans-serif; font-weight: bold; margin-top: 6px; }
        .ad-notification .ad-interactive { display: none; }
        """.trimIndent()

    private const val WHO =
        """<div class="who"><b>{{Auteur}}</b>{{#Œuvre}}, <i>{{Œuvre}}</i>{{/Œuvre}}""" +
            """{{#Date}} ({{Date}}){{/Date}}</div>"""

    val QUOTE =
        LearningNoteType(
            id = "quote",
            name = "Citation",
            fields = listOf("Citation", "Auteur", "Œuvre", "Date", "Mouvement", "Thèmes", "Idée", "Contexte"),
            templates =
                listOf(
                    LearningTemplate(
                        name = "Citation → auteur",
                        front = """<div class="prompt">Qui l'a écrit ? Dans quelle œuvre ?</div><div class="quote">{{Citation}}</div>""",
                        back =
                            """
                            {{FrontSide}}
                            <hr id=answer>
                            $WHO
                            {{#Mouvement}}<div class="meta">{{Mouvement}}</div>{{/Mouvement}}
                            {{#Idée}}<div class="idea">{{Idée}}</div>{{/Idée}}
                            {{#Contexte}}<div class="context">{{Contexte}}</div>{{/Contexte}}
                            """.trimIndent(),
                    ),
                    LearningTemplate(
                        name = "Réciter la citation",
                        front =
                            """
                            <div class="prompt">Récite la citation</div>
                            $WHO
                            {{#Idée}}<div class="idea">{{Idée}}</div>{{/Idée}}
                            <div id="ad-source" hidden>{{Citation}}</div>
                            <div id="ad-aid" class="quote ad-aid"></div>
                            <div id="ad-speech" class="ad-interactive" data-lang="fr-FR" data-speak="🎤 Réciter"></div>
                            ${LearningTemplateScripts.RECITE_QUOTE}
                            """.trimIndent(),
                        back =
                            """
                            {{FrontSide}}
                            <hr id=answer>
                            <div class="quote">{{Citation}}</div>
                            {{#Contexte}}<div class="context">{{Contexte}}</div>{{/Contexte}}
                            """.trimIndent(),
                    ),
                    LearningTemplate(
                        name = "Idée → citation",
                        front =
                            """
                            {{#Idée}}
                            <div class="prompt">Quelle citation illustre cette idée ?</div>
                            <div class="idea">{{Idée}}</div>
                            {{#Thèmes}}<div class="theme">{{Thèmes}}</div>{{/Thèmes}}
                            {{/Idée}}
                            """.trimIndent(),
                        back = "{{FrontSide}}\n<hr id=answer>\n<div class=\"quote\">{{Citation}}</div>\n$WHO",
                    ),
                    LearningTemplate(
                        name = "Situer la citation",
                        front =
                            """
                            {{#Mouvement}}
                            <div class="prompt">Situe cette citation : siècle, mouvement</div>
                            <div class="quote">{{Citation}}</div>
                            <div class="who">{{Auteur}}</div>
                            {{/Mouvement}}
                            """.trimIndent(),
                        back =
                            """
                            {{FrontSide}}
                            <hr id=answer>
                            <div class="answer">{{Mouvement}}</div>
                            $WHO
                            """.trimIndent(),
                    ),
                ),
            css = BASE_CSS,
        )

    val IDEA =
        LearningNoteType(
            id = "idea",
            name = "Idée",
            fields = listOf("Idée", "Thème", "Citations", "Notes"),
            templates =
                listOf(
                    LearningTemplate(
                        name = "Idée → citations",
                        front =
                            """
                            <div class="prompt">Donne au moins deux citations qui illustrent cette idée</div>
                            <div class="idea">{{Idée}}</div>
                            {{#Thème}}<div class="theme">{{Thème}}</div>{{/Thème}}
                            """.trimIndent(),
                        back = "{{FrontSide}}\n<hr id=answer>\n{{Citations}}\n{{#Notes}}<div class=\"notes\">{{Notes}}</div>{{/Notes}}",
                    ),
                ),
            css = BASE_CSS,
        )

    val ESSAY_SUBJECT =
        LearningNoteType(
            id = "essay",
            name = "Sujet de dissertation",
            fields = listOf("Sujet", "Thème", "Problématique", "Plan", "Citations utiles"),
            templates =
                listOf(
                    LearningTemplate(
                        name = "Sujet → plan",
                        front =
                            """
                            <div class="prompt">Problématique, plan en trois parties, citations</div>
                            <div class="answer">{{Sujet}}</div>
                            {{#Thème}}<div class="theme">{{Thème}}</div>{{/Thème}}
                            """.trimIndent(),
                        back =
                            """
                            {{FrontSide}}
                            <hr id=answer>
                            {{#Problématique}}<div class="idea">{{Problématique}}</div>{{/Problématique}}
                            {{#Plan}}<div class="context">{{Plan}}</div>{{/Plan}}
                            {{#Citations utiles}}<div class="context">{{Citations utiles}}</div>{{/Citations utiles}}
                            """.trimIndent(),
                    ),
                ),
            css = BASE_CSS,
        )

    private const val PRONOUNCE_BOX =
        """<div id="ad-speech" class="ad-interactive" data-lang="en-US" data-listen="🔊 Écouter" data-speak="🎤 Prononcer"></div>"""

    val ENGLISH_VOCABULARY =
        LearningNoteType(
            id = "english",
            name = "Vocabulaire anglais",
            fields = listOf("Anglais", "Français", "Variantes", "Phonétique", "Exemple", "Audio", "Notes"),
            templates =
                listOf(
                    LearningTemplate(
                        name = "Anglais → français",
                        front =
                            """
                            <div class="word">{{Anglais}}</div>
                            {{#Phonétique}}<div class="ipa">{{Phonétique}}</div>{{/Phonétique}}
                            {{Audio}}
                            <div id="ad-source" hidden>{{Anglais}}</div>
                            $PRONOUNCE_BOX
                            ${LearningTemplateScripts.PRONOUNCE}
                            """.trimIndent(),
                        back =
                            """
                            {{FrontSide}}
                            <hr id=answer>
                            <div class="answer">{{Français}}</div>
                            {{#Exemple}}<div class="example">{{Exemple}}</div>{{/Exemple}}
                            {{#Notes}}<div class="notes">{{Notes}}</div>{{/Notes}}
                            """.trimIndent(),
                    ),
                    LearningTemplate(
                        name = "Français → anglais (écrire)",
                        front =
                            """
                            {{#Français}}
                            <div class="prompt">En anglais ?</div>
                            <div class="word">{{Français}}</div>
                            {{type:Anglais}}
                            {{/Français}}
                            """.trimIndent(),
                        back =
                            """
                            <div class="prompt">En anglais ?</div>
                            <div class="word">{{Français}}</div>
                            <hr id=answer>
                            {{type:Anglais}}
                            {{#Phonétique}}<div class="ipa">{{Phonétique}}</div>{{/Phonétique}}
                            {{Audio}}
                            {{#Exemple}}<div class="example">{{Exemple}}</div>{{/Exemple}}
                            """.trimIndent(),
                    ),
                ),
            css = BASE_CSS,
        )

    val FALSE_FRIEND =
        LearningNoteType(
            id = "false_friend",
            name = "Faux ami",
            fields = listOf("Anglais", "Vrai sens", "Piège", "Exemple", "Traduction"),
            templates =
                listOf(
                    LearningTemplate(
                        name = "Faux ami → vrai sens",
                        front =
                            """
                            <div class="prompt">Faux ami : que veut vraiment dire…</div>
                            <div class="word">{{Anglais}}</div>
                            <div id="ad-source" hidden>{{Anglais}}</div>
                            $PRONOUNCE_BOX
                            ${LearningTemplateScripts.PRONOUNCE}
                            """.trimIndent(),
                        back =
                            """
                            {{FrontSide}}
                            <hr id=answer>
                            <div class="answer">{{Vrai sens}}</div>
                            {{#Piège}}<div class="trap">≠ {{Piège}}</div>{{/Piège}}
                            {{#Exemple}}<div class="example">{{Exemple}}</div>{{/Exemple}}
                            {{#Traduction}}<div class="example"><i>{{Traduction}}</i></div>{{/Traduction}}
                            """.trimIndent(),
                    ),
                ),
            css = BASE_CSS,
        )

    val PHRASAL_VERB =
        LearningNoteType(
            id = "phrasal_verb",
            name = "Verbe à particule",
            fields = listOf("Verbe", "Sens", "Exemple", "Traduction"),
            templates =
                listOf(
                    LearningTemplate(
                        name = "Verbe → sens",
                        front = "<div class=\"word\">{{Verbe}}</div>",
                        back =
                            """
                            {{FrontSide}}
                            <hr id=answer>
                            <div class="answer">{{Sens}}</div>
                            {{#Exemple}}<div class="example">{{Exemple}}</div>{{/Exemple}}
                            {{#Traduction}}<div class="example"><i>{{Traduction}}</i></div>{{/Traduction}}
                            """.trimIndent(),
                    ),
                    LearningTemplate(
                        name = "Sens → verbe (écrire)",
                        front = "<div class=\"prompt\">Quel verbe à particule ?</div><div class=\"answer\">{{Sens}}</div>{{type:Verbe}}",
                        back =
                            """
                            <div class="prompt">Quel verbe à particule ?</div><div class="answer">{{Sens}}</div>
                            <hr id=answer>
                            {{type:Verbe}}
                            {{#Exemple}}<div class="example">{{Exemple}}</div>{{/Exemple}}
                            """.trimIndent(),
                    ),
                ),
            css = BASE_CSS,
        )

    val ENGLISH_GRAMMAR =
        LearningNoteType(
            id = "english_grammar",
            name = "Grammaire anglaise",
            fields = listOf("Texte", "Explication"),
            templates =
                listOf(
                    LearningTemplate(
                        name = "Texte à trous",
                        front = "{{cloze:Texte}}",
                        back = "{{cloze:Texte}}\n{{#Explication}}<div class=\"explanation\">{{Explication}}</div>{{/Explication}}",
                    ),
                ),
            css = BASE_CSS,
            isCloze = true,
        )

    val ALL = listOf(QUOTE, IDEA, ESSAY_SUBJECT, ENGLISH_VOCABULARY, FALSE_FRIEND, PHRASAL_VERB, ENGLISH_GRAMMAR)
}

/** The note type created from [type], if it is in the collection (it may have been renamed) */
fun Collection.findLearningNoteType(type: LearningNoteType): NotetypeJson? =
    notetypes
        .allNamesAndIds()
        .mapNotNull { notetypes.get(it.id) }
        .firstOrNull { it.css.startsWith(type.marker) }

/**
 * Adds [type] to the collection, if it isn't there.
 * @return the note type, and whether it was added
 */
fun Collection.installLearningNoteType(type: LearningNoteType): Pair<NotetypeJson, Boolean> {
    findLearningNoteType(type)?.let { return it to false }
    Timber.i("adding learning note type %s", type.id)
    val notetype =
        if (type.isCloze) {
            getStockNotetype(StockNotetype.Kind.KIND_CLOZE).apply {
                fields =
                    com.ichi2.anki.libanki
                        .Fields(org.json.JSONArray())
                templates =
                    com.ichi2.anki.libanki
                        .CardTemplates(org.json.JSONArray())
            }
        } else {
            notetypes.new(type.name)
        }
    notetype.name = type.name
    notetypes.ensureNameUnique(notetype)
    for (field in type.fields) {
        notetypes.addFieldLegacy(notetype, notetypes.newField(field))
    }
    for (template in type.templates) {
        notetypes.addTemplate(
            notetype,
            Notetypes.newTemplate(template.name).also {
                it.qfmt = template.front
                it.afmt = template.back
            },
        )
    }
    notetype.css = type.marker + "\n" + type.css
    notetypes.add(notetype)
    return (findLearningNoteType(type) ?: notetype) to true
}
