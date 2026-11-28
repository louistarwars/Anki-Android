// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.learning.english

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.ichi2.anki.CollectionManager.withCol
import com.ichi2.anki.CommonString
import com.ichi2.anki.learning.english.EnglishWords.addEnglishWord
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import timber.log.Timber

private enum class LookupState { IDLE, LOADING, FOUND, NOT_FOUND }

/**
 * Creates an English vocabulary card: the word, its translation, the sentence where it was found
 * and, with the online dictionary, its definitions, phonetics and audio.
 *
 * @param initialWord the word to add, if it is known
 * @param sentence the sentence of the word: its words can be selected when [initialWord] is empty
 * @param knownWords the words already in the cards, see [EnglishWords.normalize]
 * @param onAdded called with the added word, on the main thread
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun EnglishWordForm(
    initialWord: String,
    sentence: String,
    knownWords: Set<String>,
    dictionaryEnabled: Boolean,
    onAdded: (word: String, deck: String) -> Unit,
    modifier: Modifier = Modifier,
    onCancel: (() -> Unit)? = null,
) {
    val scope = rememberCoroutineScope()
    var word by remember(initialWord) { mutableStateOf(initialWord) }
    var translation by remember(initialWord) { mutableStateOf("") }
    // a sentence of one word isn't an example
    var context by remember(initialWord, sentence) {
        mutableStateOf(if (TextSelection.words(sentence).size > 1) sentence else "")
    }
    var entry by remember(initialWord) { mutableStateOf<DictionaryEntry?>(null) }
    var lookup by remember(initialWord) { mutableStateOf(LookupState.IDLE) }
    var includeAudio by remember { mutableStateOf(true) }
    var adding by remember { mutableStateOf(false) }
    // the words of the sentence, to choose the word(s) of the card
    val sentenceWords = remember(sentence) { TextSelection.words(sentence).take(MAX_CHIPS) }
    val selected = remember(sentence, initialWord) { mutableStateListOf<Int>() }

    fun lookUp(query: String) {
        if (!dictionaryEnabled || query.isBlank()) return
        lookup = LookupState.LOADING
        scope.launch {
            val found = EnglishDictionary.lookup(query)
            // the word may have changed during the lookup
            if (word.trim() != query.trim()) return@launch
            entry = found
            lookup = if (found == null) LookupState.NOT_FOUND else LookupState.FOUND
        }
    }

    // look up the word chosen by a tap
    LaunchedEffect(initialWord) {
        if (initialWord.isNotBlank()) lookUp(initialWord)
    }
    // look up the words chosen in the sentence, once the choice is made
    LaunchedEffect(selected.toList()) {
        if (selected.isEmpty()) return@LaunchedEffect
        delay(600)
        lookUp(word)
    }

    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (initialWord.isBlank() && sentenceWords.size > 1) {
            Text(stringResource(CommonString.learning_word_choose), style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                sentenceWords.forEachIndexed { index, chipWord ->
                    FilterChip(
                        selected = index in selected,
                        onClick = {
                            if (index in selected) selected.remove(index) else selected.add(index)
                            selected.sort()
                            word = selected.joinToString(" ") { sentenceWords[it] }
                            entry = null
                            lookup = LookupState.IDLE
                        },
                        label = { Text(chipWord) },
                    )
                }
            }
        }
        OutlinedTextField(
            value = word,
            onValueChange = {
                word = it
                entry = null
                lookup = LookupState.IDLE
            },
            label = { Text(stringResource(CommonString.learning_word_english)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        if (EnglishWords.normalize(word) in knownWords && word.isNotBlank()) {
            Text(stringResource(CommonString.learning_word_known), color = MaterialTheme.colorScheme.primary)
        }
        if (dictionaryEnabled) {
            DictionaryResult(lookup, entry, onLookUp = { lookUp(word) }, lookupEnabled = word.isNotBlank())
        }
        OutlinedTextField(
            value = translation,
            onValueChange = { translation = it },
            label = { Text(stringResource(CommonString.learning_word_translation)) },
            supportingText = {
                if (entry != null) Text(stringResource(CommonString.learning_word_translation_optional))
            },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = context,
            onValueChange = { context = it },
            label = { Text(stringResource(CommonString.learning_word_context)) },
            modifier = Modifier.fillMaxWidth(),
        )
        val audioUrl = entry?.audioUrl
        if (audioUrl != null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = includeAudio, onCheckedChange = { includeAudio = it })
                Text(stringResource(CommonString.learning_word_audio))
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                enabled = !adding && word.isNotBlank() && (translation.isNotBlank() || entry != null),
                onClick = {
                    adding = true
                    scope.launch {
                        try {
                            val audio =
                                if (audioUrl != null && includeAudio) {
                                    EnglishDictionary.downloadAudio(audioUrl)?.let { audioFileName(word, audioUrl) to it }
                                } else {
                                    null
                                }
                            val draft = EnglishWordDraft(word.trim(), translation, context, entry, audio)
                            withCol { addEnglishWord(draft) }
                            onAdded(draft.word, EnglishWords.VOCABULARY_DECK)
                            word = ""
                            translation = ""
                            entry = null
                            lookup = LookupState.IDLE
                            selected.clear()
                        } catch (e: Exception) {
                            Timber.w(e, "could not add the English word")
                        } finally {
                            adding = false
                        }
                    }
                },
            ) { Text(stringResource(CommonString.learning_word_add)) }
            if (onCancel != null) {
                TextButton(onClick = onCancel) { Text(stringResource(CommonString.close)) }
            }
        }
    }
}

@Composable
private fun DictionaryResult(
    lookup: LookupState,
    entry: DictionaryEntry?,
    onLookUp: () -> Unit,
    lookupEnabled: Boolean,
) {
    when (lookup) {
        LookupState.IDLE ->
            TextButton(onClick = onLookUp, enabled = lookupEnabled) {
                Text(stringResource(CommonString.learning_word_lookup))
            }
        LookupState.LOADING ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                Text(stringResource(CommonString.learning_word_looking_up))
            }
        LookupState.NOT_FOUND ->
            Text(stringResource(CommonString.learning_word_not_found), style = MaterialTheme.typography.bodyMedium)
        LookupState.FOUND ->
            if (entry != null) {
                Column(modifier = Modifier.padding(horizontal = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(entry.word, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.titleMedium)
                        entry.phonetic?.let { Text(it, style = MaterialTheme.typography.titleMedium) }
                    }
                    for (meaning in entry.meanings) {
                        Text("${meaning.partOfSpeech} · ${meaning.definition}", style = MaterialTheme.typography.bodyMedium)
                        meaning.example?.let { Text(it, style = MaterialTheme.typography.bodySmall, fontStyle = FontStyle.Italic) }
                    }
                }
            }
    }
}

/** A media file name for the pronunciation of [word] */
internal fun audioFileName(
    word: String,
    url: String,
): String {
    val extension = url.substringAfterLast('.', "mp3").substringBefore('?').takeIf { it.length in 2..4 } ?: "mp3"
    val name =
        word
            .lowercase()
            .replace(Regex("[^a-z0-9]+"), "_")
            .trim('_')
            .ifEmpty { "word" }
    return "en_$name.$extension"
}

private const val MAX_CHIPS = 40
