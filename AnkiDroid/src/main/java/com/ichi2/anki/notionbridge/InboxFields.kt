// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.notionbridge

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.text.Normalizer

/** The result of reading the 'Champs' property of a note to import */
sealed interface InboxFieldsResult {
    /** The values, one per field of the note type, in its order (empty for absent fields) */
    data class Valid(
        val values: List<String>,
    ) : InboxFieldsResult

    /** A message in French, written in the 'Erreur' property */
    data class Invalid(
        val message: String,
    ) : InboxFieldsResult
}

/** Reads and checks the JSON object of 'Champs': `{"<field>": "<HTML value>"}` */
object InboxFields {
    private fun nfc(text: String) = Normalizer.normalize(text, Normalizer.Form.NFC)

    /**
     * Values are kept as they are (HTML, MathJax, `{{c1::…}}`), only trimmed.
     * @param fieldNames the fields of the note type, in order
     * @param isCloze whether the note type is a cloze: a field must then contain `{{c`
     */
    fun parse(
        json: String,
        fieldNames: List<String>,
        isCloze: Boolean,
    ): InboxFieldsResult {
        if (json.isBlank()) {
            return InboxFieldsResult.Invalid("« Champs » est vide : écris un objet JSON {\"nom du champ\": \"valeur\"}.")
        }
        val element =
            try {
                Json.parseToJsonElement(json.trim())
            } catch (e: SerializationException) {
                return InboxFieldsResult.Invalid("JSON invalide dans « Champs » : ${e.message?.lineSequence()?.firstOrNull().orEmpty()}")
            } catch (e: IllegalArgumentException) {
                return InboxFieldsResult.Invalid("JSON invalide dans « Champs » : ${e.message?.lineSequence()?.firstOrNull().orEmpty()}")
            }
        val obj =
            element as? JsonObject
                ?: return InboxFieldsResult.Invalid("« Champs » doit être un objet JSON {\"nom du champ\": \"valeur\"}.")

        val fieldIndex = fieldNames.withIndex().associate { (index, name) -> nfc(name) to index }
        val unknown = obj.keys.filter { nfc(it) !in fieldIndex }
        if (unknown.isNotEmpty()) {
            val names = unknown.joinToString(", ") { "« $it »" }
            val label = if (unknown.size == 1) "Champ inconnu" else "Champs inconnus"
            return InboxFieldsResult.Invalid("$label : $names. Champs valides : ${fieldNames.joinToString(", ")}.")
        }

        val values = MutableList(fieldNames.size) { "" }
        for ((key, value) in obj) {
            val text =
                (value as? JsonPrimitive)?.takeIf { it.isString }?.content
                    ?: return InboxFieldsResult.Invalid("La valeur du champ « $key » doit être une chaîne de caractères.")
            values[fieldIndex.getValue(nfc(key))] = text.trim()
        }
        if (values.first().isEmpty()) {
            return InboxFieldsResult.Invalid("Le premier champ « ${fieldNames.first()} » est vide.")
        }
        if (isCloze && values.none { it.contains("{{c") }) {
            return InboxFieldsResult.Invalid("Type de note texte à trous : aucun champ ne contient de trou {{c1::…}}.")
        }
        return InboxFieldsResult.Valid(values)
    }
}
