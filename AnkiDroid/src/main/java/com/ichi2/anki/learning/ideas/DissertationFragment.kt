// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.learning.ideas

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import anki.scheduler.CardAnswer.Rating
import com.ichi2.anki.CollectionManager.withCol
import com.ichi2.anki.CommonString
import com.ichi2.anki.cardnotifications.NotificationAnswerResult
import com.ichi2.anki.cardnotifications.answerNotifiedCard
import com.ichi2.anki.common.time.TimeManager
import com.ichi2.anki.learning.ideas.EssayTraining.nextEssaySubject
import com.ichi2.anki.learning.ideas.IdeasNetwork.quoteRefs
import com.ichi2.anki.learning.ui.GradeButtons
import com.ichi2.anki.learning.ui.LearningComposeFragment
import com.ichi2.anki.learning.ui.LearningScaffold
import com.ichi2.anki.libanki.NoteId
import com.ichi2.anki.observability.ChangeManager
import kotlinx.coroutines.launch
import timber.log.Timber

/**
 * Essay training: a subject is drawn (due subjects first), the learner writes a plan, then compares it
 * with the expected problem, plan and quotes, and grades the subject's card.
 */
class DissertationFragment : LearningComposeFragment() {
    @Composable
    override fun Content() {
        val context = LocalContext.current
        val scope = rememberCoroutineScope()
        val snackbar = remember { SnackbarHostState() }
        var loading by remember { mutableStateOf(true) }
        var subject by remember { mutableStateOf<EssaySubject?>(null) }
        var quotes by remember { mutableStateOf<List<QuoteRef>>(emptyList()) }
        var plan by remember { mutableStateOf("") }
        var revealed by remember { mutableStateOf(false) }
        var graded by remember { mutableStateOf(false) }
        var startedAt by remember { mutableLongStateOf(TimeManager.time.intTimeMS()) }
        val seen = remember { mutableSetOf<NoteId>() }

        fun loadNext() {
            scope.launch {
                loading = true
                try {
                    val next = withCol { nextEssaySubject(seen) }
                    quotes = withCol { quoteRefs() }
                    next?.let { seen += it.noteId }
                    subject = next
                } catch (e: Exception) {
                    Timber.w(e, "could not load an essay subject")
                    subject = null
                }
                plan = ""
                revealed = false
                graded = false
                startedAt = TimeManager.time.intTimeMS()
                loading = false
            }
        }
        LaunchedEffect(Unit) { loadNext() }

        LearningScaffold(
            title = stringResource(CommonString.learning_dissertation_title),
            onNavigateUp = ::navigateUp,
            snackbarHostState = snackbar,
        ) { padding ->
            Column(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .padding(padding)
                        .verticalScroll(rememberScrollState())
                        .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                val current = subject
                when {
                    loading -> CircularProgressIndicator()
                    current == null ->
                        Text(
                            stringResource(CommonString.learning_dissertation_empty),
                            style = MaterialTheme.typography.bodyLarge,
                        )
                    else -> {
                        Card(modifier = Modifier.fillMaxWidth()) {
                            Column(modifier = Modifier.padding(16.dp)) {
                                Text(current.subject, style = MaterialTheme.typography.headlineSmall)
                                if (current.themes.isNotEmpty()) {
                                    Text(current.themes.joinToString(" · "), style = MaterialTheme.typography.bodyMedium)
                                }
                            }
                        }
                        OutlinedTextField(
                            value = plan,
                            onValueChange = { plan = it },
                            label = { Text(stringResource(CommonString.learning_dissertation_plan_hint)) },
                            modifier = Modifier.fillMaxWidth().heightIn(min = 160.dp),
                        )
                        if (!revealed) {
                            Button(onClick = { revealed = true }, modifier = Modifier.fillMaxWidth()) {
                                Text(stringResource(CommonString.learning_dissertation_reveal))
                            }
                        } else {
                            Correction(current, EssayTraining.feedback(plan, current, quotes))
                            if (current.card != null && !graded) {
                                Text(stringResource(CommonString.learning_dissertation_grade), style = MaterialTheme.typography.titleSmall)
                                GradeButtons(onGrade = { rating -> grade(current, rating, startedAt, snackbar) { graded = true } })
                            }
                            OutlinedButton(onClick = { loadNext() }, modifier = Modifier.fillMaxWidth()) {
                                Text(stringResource(CommonString.learning_dissertation_next))
                            }
                        }
                    }
                }
            }
        }
    }

    /** Records the review of the subject's card */
    private fun grade(
        subject: EssaySubject,
        rating: Rating,
        startedAt: Long,
        snackbar: SnackbarHostState,
        onGraded: () -> Unit,
    ) {
        val card = subject.card ?: return
        val context = requireContext()
        viewLifecycleOwner.lifecycleScope.launch {
            val result = withCol { answerNotifiedCard(card, rating, TimeManager.time.intTimeMS() - startedAt) }
            onGraded()
            if (result is NotificationAnswerResult.Answered) {
                ChangeManager.notifySubscribers(result.changes, this@DissertationFragment)
                snackbar.showSnackbar(context.getString(CommonString.learning_graded, result.nextIntervalLabel))
            } else {
                snackbar.showSnackbar(context.getString(CommonString.card_notifications_already_reviewed))
            }
        }
    }
}

/** The expected answer, and what the plan covers */
@Composable
private fun Correction(
    subject: EssaySubject,
    feedback: EssayFeedback,
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Section(stringResource(CommonString.learning_dissertation_problem), subject.problem)
        Section(stringResource(CommonString.learning_dissertation_expected_plan), subject.plan)
        Section(stringResource(CommonString.learning_dissertation_useful_quotes), subject.usefulQuotes)
        if (feedback.suggestedQuotes.isNotEmpty()) {
            Text(stringResource(CommonString.learning_dissertation_your_quotes), style = MaterialTheme.typography.titleMedium)
            for (quote in feedback.suggestedQuotes) {
                Text(quote.quote, fontStyle = FontStyle.Italic, style = MaterialTheme.typography.bodyLarge)
                Text(quote.source, style = MaterialTheme.typography.bodySmall)
            }
        }
        if (feedback.mentionedAuthors.isNotEmpty()) {
            Text(stringResource(CommonString.learning_dissertation_mentioned, feedback.mentionedAuthors.joinToString(", ")))
        }
        if (feedback.otherAuthors.isNotEmpty()) {
            Text(stringResource(CommonString.learning_dissertation_not_mentioned, feedback.otherAuthors.joinToString(", ")))
        }
    }
}

@Composable
private fun Section(
    title: String,
    text: String,
) {
    if (text.isBlank()) return
    Column {
        Text(title, style = MaterialTheme.typography.titleMedium)
        Text(text, style = MaterialTheme.typography.bodyLarge)
    }
}
