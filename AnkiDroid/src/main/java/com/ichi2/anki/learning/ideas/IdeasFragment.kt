// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.learning.ideas

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.ichi2.anki.CollectionManager.withCol
import com.ichi2.anki.CommonString
import com.ichi2.anki.learning.ideas.IdeasNetwork.quoteRefs
import com.ichi2.anki.learning.ideas.IdeasNetwork.syncIdeaNotes
import com.ichi2.anki.learning.ui.LearningComposeFragment
import com.ichi2.anki.learning.ui.LearningScaffold
import kotlinx.coroutines.launch
import timber.log.Timber

/**
 * The ideas map: themes, their ideas, and the quotes which illustrate them.
 *
 * 'Update the cards' creates or updates the Idea notes, whose cards ask for quotes illustrating an idea.
 */
class IdeasFragment : LearningComposeFragment() {
    @Composable
    override fun Content() {
        val context = LocalContext.current
        val resources = LocalResources.current
        val scope = rememberCoroutineScope()
        val snackbar = remember { SnackbarHostState() }
        var quotes by remember { mutableStateOf<List<QuoteRef>?>(null) }
        var filter by remember { mutableStateOf("") }

        LaunchedEffect(Unit) {
            quotes =
                try {
                    withCol { quoteRefs() }
                } catch (e: Exception) {
                    Timber.w(e, "could not load the quotes")
                    emptyList()
                }
        }

        LearningScaffold(
            title = stringResource(CommonString.learning_ideas_title),
            onNavigateUp = ::navigateUp,
            snackbarHostState = snackbar,
            actions = {
                TextButton(onClick = {
                    scope.launch {
                        val result = withCol { syncIdeaNotes() }
                        snackbar.showSnackbar(resources.getString(CommonString.learning_ideas_synced, result.added, result.updated))
                    }
                }) { Text(stringResource(CommonString.learning_ideas_sync)) }
            },
        ) { padding ->
            val all = quotes
            if (all == null) {
                CircularProgressIndicator(modifier = Modifier.padding(padding).padding(24.dp))
                return@LearningScaffold
            }
            val visible =
                if (filter.isBlank()) {
                    all
                } else {
                    val key = IdeasNetwork.key(filter)
                    all.filter { quote ->
                        listOf(quote.quote, quote.author, quote.work, quote.idea, quote.themes.joinToString(" "))
                            .any { IdeasNetwork.key(it).contains(key) }
                    }
                }
            val groups = IdeasNetwork.themeGroups(visible)
            LazyColumn(
                modifier = Modifier.fillMaxSize().padding(padding),
                contentPadding =
                    androidx.compose.foundation.layout
                        .PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                item {
                    OutlinedTextField(
                        value = filter,
                        onValueChange = { filter = it },
                        label = { Text(stringResource(CommonString.learning_ideas_search)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                if (all.isEmpty()) {
                    item { Text(stringResource(CommonString.learning_ideas_empty), style = MaterialTheme.typography.bodyLarge) }
                }
                for (group in groups) {
                    item(key = "theme:${group.theme}") {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            group.theme.ifEmpty { stringResource(CommonString.learning_ideas_no_theme) },
                            style = MaterialTheme.typography.titleLarge,
                        )
                    }
                    items(group.ideas, key = { "idea:${group.theme}:${it.idea}" }) { idea -> IdeaCard(idea.idea, idea.quotes) }
                    if (group.quotesWithoutIdea.isNotEmpty()) {
                        item(key = "noidea:${group.theme}") {
                            IdeaCard(stringResource(CommonString.learning_ideas_no_idea), group.quotesWithoutIdea)
                        }
                    }
                }
            }
        }
    }
}

/** An idea and its quotes */
@Composable
private fun IdeaCard(
    idea: String,
    quotes: List<QuoteRef>,
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(idea, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            for (quote in quotes) {
                Text(quote.quote, style = MaterialTheme.typography.bodyLarge, fontStyle = FontStyle.Italic)
                if (quote.source.isNotEmpty()) Text(quote.source, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}
