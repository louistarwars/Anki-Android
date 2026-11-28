// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.learning.english

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import com.ichi2.anki.CollectionManager.withCol
import com.ichi2.anki.CommonString
import com.ichi2.anki.SingleFragmentActivity
import com.ichi2.anki.learning.LearningFeature
import com.ichi2.anki.learning.LearningSettings
import com.ichi2.anki.learning.english.EnglishWords.knownEnglishWords
import com.ichi2.anki.learning.ui.LearningComposeFragment
import com.ichi2.anki.learning.ui.LearningScaffold
import kotlinx.coroutines.launch
import timber.log.Timber

/**
 * The English reader (option 'English reader'): a pasted or shared text, where the words of the
 * cards are in colour. Tapping a word shows it in the dictionary, and adds it to the cards with
 * its sentence.
 */
class ReaderFragment : LearningComposeFragment() {
    /** A tapped word: its paragraph, and its position in the paragraph */
    private data class Selection(
        val paragraph: Int,
        val range: IntRange,
    )

    @Composable
    override fun Content() {
        val context = LocalContext.current
        val resources = LocalResources.current
        val scope = rememberCoroutineScope()
        val snackbar = remember { SnackbarHostState() }
        val settings = remember { LearningSettings.from(context) }
        val initialText = arguments?.getString(ARG_TEXT).orEmpty()
        var text by rememberSaveable { mutableStateOf(initialText) }
        var editing by rememberSaveable { mutableStateOf(initialText.isBlank()) }
        var selection by remember { mutableStateOf<Selection?>(null) }
        var known by remember { mutableStateOf(emptySet<String>()) }
        LaunchedEffect(Unit) {
            known =
                try {
                    withCol { knownEnglishWords() }
                } catch (e: Exception) {
                    Timber.w(e, "could not load the English words")
                    emptySet()
                }
        }
        val paragraphs = remember(text) { paragraphsOf(text) }

        LearningScaffold(
            title = stringResource(CommonString.learning_reader_title),
            onNavigateUp = ::navigateUp,
            snackbarHostState = snackbar,
            actions = {
                if (!editing) {
                    TextButton(onClick = {
                        selection = null
                        editing = true
                    }) { Text(stringResource(CommonString.learning_reader_edit)) }
                }
            },
            bottomBar = {
                val current = selection
                if (!editing && current != null) {
                    val paragraph = paragraphs[current.paragraph]
                    Surface(tonalElevation = 3.dp, shadowElevation = 8.dp) {
                        EnglishWordForm(
                            initialWord = paragraph.substring(current.range),
                            sentence = TextSelection.sentenceAround(paragraph, current.range),
                            knownWords = known,
                            dictionaryEnabled = settings.isEnabled(LearningFeature.DICTIONARY),
                            onAdded = { word, deck ->
                                known = known + EnglishWords.normalize(word)
                                selection = null
                                scope.launch { snackbar.showSnackbar(resources.getString(CommonString.learning_word_added, word, deck)) }
                            },
                            onCancel = { selection = null },
                            modifier =
                                Modifier
                                    .heightIn(max = 420.dp)
                                    .verticalScroll(rememberScrollState())
                                    .padding(16.dp)
                                    .fillMaxWidth(),
                        )
                    }
                }
            },
        ) { padding ->
            if (editing) {
                Column(
                    modifier = Modifier.padding(padding).padding(16.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    OutlinedTextField(
                        value = text,
                        onValueChange = { text = it },
                        label = { Text(stringResource(CommonString.learning_reader_paste)) },
                        minLines = 8,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Button(enabled = text.isNotBlank(), onClick = { editing = false }) {
                        Text(stringResource(CommonString.learning_reader_read))
                    }
                }
                return@LearningScaffold
            }
            val coverage = remember(text, known) { TextSelection.coverage(text, known) }
            LazyColumn(
                modifier = Modifier.fillMaxSize().padding(padding),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item {
                    Text(
                        stringResource(CommonString.learning_reader_coverage, coverage.words, coverage.percent),
                        style = MaterialTheme.typography.labelLarge,
                    )
                    Text(stringResource(CommonString.learning_reader_hint), style = MaterialTheme.typography.bodySmall)
                }
                itemsIndexed(paragraphs) { index, paragraph ->
                    ReaderParagraph(
                        text = paragraph,
                        known = known,
                        selected = selection?.takeIf { it.paragraph == index }?.range,
                        onWordTap = { range -> selection = Selection(index, range) },
                    )
                }
            }
        }
    }

    companion object {
        const val ARG_TEXT = "text"

        fun getIntent(
            context: Context,
            text: String = "",
        ): Intent = SingleFragmentActivity.getIntent(context, ReaderFragment::class, Bundle().apply { putString(ARG_TEXT, text) })

        fun paragraphsOf(text: String): List<String> = text.split('\n').map { it.trim() }.filter { it.isNotEmpty() }
    }
}

/** A paragraph of the reader: the words of the cards are in colour, and the words can be tapped */
@Composable
private fun ReaderParagraph(
    text: String,
    known: Set<String>,
    selected: IntRange?,
    onWordTap: (IntRange) -> Unit,
) {
    val knownColor = MaterialTheme.colorScheme.primary
    val selectedBackground = MaterialTheme.colorScheme.tertiaryContainer
    val annotated =
        remember(text, known, selected, knownColor, selectedBackground) {
            buildAnnotatedString {
                append(text)
                for (range in TextSelection.wordRanges(text)) {
                    if (EnglishWords.normalize(text.substring(range)) in known) {
                        addStyle(
                            SpanStyle(color = knownColor, textDecoration = TextDecoration.Underline),
                            range.first,
                            range.last + 1,
                        )
                    }
                }
                if (selected != null) {
                    addStyle(
                        SpanStyle(background = selectedBackground, fontWeight = FontWeight.SemiBold, color = Color.Unspecified),
                        selected.first,
                        selected.last + 1,
                    )
                }
            }
        }
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    Text(
        text = annotated,
        style = MaterialTheme.typography.bodyLarge.copy(lineHeight = MaterialTheme.typography.bodyLarge.lineHeight * 1.25),
        onTextLayout = { layout = it },
        modifier =
            Modifier.fillMaxWidth().pointerInput(text) {
                detectTapGestures { position ->
                    val offset = layout?.getOffsetForPosition(position) ?: return@detectTapGestures
                    // the offset is after the character when tapping its right half
                    val range = TextSelection.wordAt(text, offset) ?: TextSelection.wordAt(text, offset - 1)
                    range?.let(onWordTap)
                }
            },
    )
}
