// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.learning.english

import com.ichi2.anki.web.HttpFetcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONException
import timber.log.Timber
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * An entry of the English dictionary
 * @param audioUrl a recording of the pronunciation
 */
data class DictionaryEntry(
    val word: String,
    val phonetic: String?,
    val audioUrl: String?,
    val meanings: List<Meaning>,
) {
    data class Meaning(
        val partOfSpeech: String,
        val definition: String,
        val example: String?,
    )

    /** The meanings as one text: `noun: definition` per line */
    val definitionsText: String
        get() = meanings.joinToString("\n") { "${it.partOfSpeech}: ${it.definition}" }

    /** The first example of the meanings */
    val firstExample: String? get() = meanings.firstNotNullOfOrNull { it.example }
}

/**
 * The free English dictionary of https://dictionaryapi.dev (option 'Online dictionary').
 *
 * Only the looked-up word is sent. Without network, or for an unknown word, nothing is found.
 */
object EnglishDictionary {
    private const val API_URL = "https://api.dictionaryapi.dev/api/v2/entries/en/"
    private const val MAX_MEANINGS = 3

    private val client by lazy {
        HttpFetcher
            .getOkHttpBuilder(false)
            .callTimeout(15, TimeUnit.SECONDS)
            .build()
    }

    /** @return the entry of [word], or `null` if it is unknown or the dictionary can't be reached */
    suspend fun lookup(word: String): DictionaryEntry? {
        val cleaned = word.trim().lowercase()
        if (cleaned.isEmpty()) return null
        return withContext(Dispatchers.IO) {
            try {
                val url = (
                    API_URL
                        .toHttpUrl()
                        .newBuilder()
                        .addPathSegment(cleaned)
                        .build()
                )
                client.newCall(Request.Builder().url(url).build()).execute().use { response ->
                    if (!response.isSuccessful) {
                        Timber.i("dictionary: %d for a word", response.code)
                        return@withContext null
                    }
                    parse(response.body.string())
                }
            } catch (e: IOException) {
                Timber.w(e, "dictionary lookup failed")
                null
            }
        }
    }

    /** Downloads the audio of an entry. `null` on failure */
    suspend fun downloadAudio(url: String): ByteArray? =
        withContext(Dispatchers.IO) {
            try {
                client.newCall(Request.Builder().url(url).build()).execute().use { response ->
                    if (response.isSuccessful) response.body.bytes() else null
                }
            } catch (e: Exception) {
                Timber.w(e, "audio download failed")
                null
            }
        }

    /** Parses a response of dictionaryapi.dev: the first entry, and its first meanings */
    fun parse(json: String): DictionaryEntry? =
        try {
            val entries = JSONArray(json)
            if (entries.length() == 0) {
                null
            } else {
                val entry = entries.getJSONObject(0)
                val phonetics = entry.optJSONArray("phonetics") ?: JSONArray()
                val phoneticTexts = (0 until phonetics.length()).map { phonetics.getJSONObject(it).optString("text") }
                val audios = (0 until phonetics.length()).map { phonetics.getJSONObject(it).optString("audio") }
                val meaningsJson = entry.optJSONArray("meanings") ?: JSONArray()
                val meanings =
                    (0 until meaningsJson.length()).mapNotNull { index ->
                        val meaning = meaningsJson.getJSONObject(index)
                        val definitions = meaning.optJSONArray("definitions") ?: return@mapNotNull null
                        if (definitions.length() == 0) return@mapNotNull null
                        val first = definitions.getJSONObject(0)
                        DictionaryEntry.Meaning(
                            partOfSpeech = meaning.optString("partOfSpeech"),
                            definition = first.optString("definition"),
                            example = first.optString("example").ifEmpty { null },
                        )
                    }
                DictionaryEntry(
                    word = entry.optString("word"),
                    phonetic = entry.optString("phonetic").ifEmpty { null } ?: phoneticTexts.firstOrNull { it.isNotEmpty() },
                    audioUrl = audios.firstOrNull { it.isNotEmpty() },
                    meanings = meanings.take(MAX_MEANINGS),
                )
            }
        } catch (e: JSONException) {
            Timber.w(e, "invalid dictionary response")
            null
        }
}
