// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.learning.english

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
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
 * Adds an English word to the cards: from the learning tools, or from a text shared by another app
 * (see [ShareToCardActivity]).
 */
class AddEnglishWordFragment : LearningComposeFragment() {
    private val sharedText: String get() = arguments?.getString(ARG_TEXT).orEmpty().trim()

    @Composable
    override fun Content() {
        val context = LocalContext.current
        val resources = LocalResources.current
        val scope = rememberCoroutineScope()
        val snackbar = remember { SnackbarHostState() }
        val settings = remember { LearningSettings.from(context) }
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
        val text = sharedText
        val singleWord = TextSelection.words(text).size == 1

        LearningScaffold(
            title = stringResource(CommonString.learning_add_word_title),
            onNavigateUp = ::navigateUp,
            snackbarHostState = snackbar,
        ) { padding ->
            EnglishWordForm(
                initialWord = if (singleWord) TextSelection.words(text).first() else "",
                sentence = if (singleWord) "" else text,
                knownWords = known,
                dictionaryEnabled = settings.isEnabled(LearningFeature.DICTIONARY),
                onAdded = { word, deck ->
                    known = known + EnglishWords.normalize(word)
                    scope.launch { snackbar.showSnackbar(resources.getString(CommonString.learning_word_added, word, deck)) }
                },
                modifier =
                    Modifier
                        .padding(padding)
                        .verticalScroll(rememberScrollState())
                        .padding(16.dp)
                        .fillMaxWidth(),
            )
        }
    }

    companion object {
        const val ARG_TEXT = "text"

        fun getIntent(
            context: Context,
            text: String = "",
        ): Intent = SingleFragmentActivity.getIntent(context, AddEnglishWordFragment::class, Bundle().apply { putString(ARG_TEXT, text) })
    }
}
