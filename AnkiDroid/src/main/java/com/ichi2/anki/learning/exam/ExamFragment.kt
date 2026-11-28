// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.learning.exam

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.ichi2.anki.CollectionManager.withCol
import com.ichi2.anki.CommonPlurals
import com.ichi2.anki.CommonString
import com.ichi2.anki.learning.LearningClock
import com.ichi2.anki.learning.LearningSettings
import com.ichi2.anki.learning.exam.ExamPlanner.applyExamPlan
import com.ichi2.anki.learning.exam.ExamPlanner.createRevisionDeck
import com.ichi2.anki.learning.exam.ExamPlanner.examPlan
import com.ichi2.anki.learning.ui.LearningComposeFragment
import com.ichi2.anki.learning.ui.LearningScaffold
import com.ichi2.anki.learning.ui.openLearningSettings
import kotlinx.coroutines.launch
import timber.log.Timber
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/** The exam countdown and plan (option 'Exam mode') */
class ExamFragment : LearningComposeFragment() {
    @Composable
    override fun Content() {
        val context = LocalContext.current
        val resources = LocalResources.current
        val scope = rememberCoroutineScope()
        val snackbar = remember { SnackbarHostState() }
        val settings = remember { LearningSettings.from(context) }
        var plan by remember { mutableStateOf<ExamPlan?>(null) }
        var loaded by remember { mutableStateOf(false) }
        var reload by remember { mutableIntStateOf(0) }

        LaunchedEffect(reload) {
            val deckId = settings.examDeckId
            val examDate = settings.examDate
            plan =
                if (deckId == null || examDate == null) {
                    null
                } else {
                    try {
                        withCol {
                            val current = examPlan(deckId, examDate, LearningClock.today())
                            // with 'Adjust new cards per day', the plan is applied when it is seen
                            if (current != null && settings.adjustNewCardsForExam && applyExamPlan(current)) {
                                examPlan(deckId, examDate, LearningClock.today())
                            } else {
                                current
                            }
                        }
                    } catch (e: Exception) {
                        Timber.w(e, "could not compute the exam plan")
                        null
                    }
                }
            loaded = true
        }

        LearningScaffold(
            title = stringResource(CommonString.learning_exam_title),
            onNavigateUp = ::navigateUp,
            snackbarHostState = snackbar,
        ) { padding ->
            Column(
                modifier = Modifier.padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                val current = plan
                when {
                    !loaded -> CircularProgressIndicator()
                    current == null -> {
                        Text(stringResource(CommonString.learning_exam_not_set), style = MaterialTheme.typography.bodyLarge)
                        Button(onClick = { openLearningSettings(context) }) { Text(stringResource(CommonString.learning_hub_settings)) }
                    }
                    else ->
                        ExamPlanContent(
                            plan = current,
                            autoAdjust = settings.adjustNewCardsForExam,
                            onApply = {
                                scope.launch {
                                    withCol { applyExamPlan(current) }
                                    snackbar.showSnackbar(
                                        resources.getString(CommonString.learning_exam_applied, current.recommendedNewPerDay),
                                    )
                                    reload++
                                }
                            },
                            onRevise = {
                                scope.launch {
                                    val name = resources.getString(CommonString.learning_exam_revision_deck)
                                    val (_, cards) = withCol { createRevisionDeck(current, name) }
                                    snackbar.showSnackbar(resources.getString(CommonString.learning_exam_revision_created, name, cards))
                                }
                            },
                        )
                }
            }
        }
    }
}

@Composable
private fun ExamPlanContent(
    plan: ExamPlan,
    autoAdjust: Boolean,
    onApply: () -> Unit,
    onRevise: () -> Unit,
) {
    val date = plan.examDate.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.LONG))
    Text(
        when {
            plan.isPast -> stringResource(CommonString.learning_exam_past)
            plan.daysLeft == 0 -> stringResource(CommonString.learning_exam_today)
            else -> pluralStringResource(CommonPlurals.learning_exam_days_left, plan.daysLeft, plan.daysLeft)
        },
        style = MaterialTheme.typography.headlineMedium,
        fontWeight = FontWeight.SemiBold,
    )
    Text("${plan.deckName} · $date", style = MaterialTheme.typography.titleMedium)

    val counts = plan.counts
    val total = counts.newCards + counts.learnedCards
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (total > 0) {
                LinearProgressIndicator(progress = { counts.learnedCards.toFloat() / total }, modifier = Modifier.fillMaxWidth())
            }
            Stat(stringResource(CommonString.learning_exam_learned), "${counts.learnedCards} / $total")
            Stat(stringResource(CommonString.learning_exam_mature), counts.matureCards.toString())
            Stat(stringResource(CommonString.learning_exam_new_cards), counts.newCards.toString())
            Stat(stringResource(CommonString.learning_exam_due), counts.dueBeforeExam.toString())
        }
    }
    if (plan.isPast) return

    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (counts.newCards == 0) {
                Text(stringResource(CommonString.learning_exam_all_seen))
            } else {
                Text(
                    stringResource(CommonString.learning_exam_recommended, plan.recommendedNewPerDay),
                    style = MaterialTheme.typography.titleMedium,
                )
                if (plan.revisionDays > 0) {
                    Text(pluralStringResource(CommonPlurals.learning_exam_revision_days, plan.revisionDays, plan.revisionDays))
                }
                Text(stringResource(CommonString.learning_exam_current, plan.newPerDay))
                Text(
                    stringResource(if (plan.isOnTrack) CommonString.learning_exam_on_track else CommonString.learning_exam_behind),
                    color = if (plan.isOnTrack) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                )
                if (autoAdjust) {
                    Text(stringResource(CommonString.learning_exam_auto), style = MaterialTheme.typography.bodySmall)
                } else if (plan.newPerDay != plan.recommendedNewPerDay) {
                    Button(onClick = onApply) { Text(stringResource(CommonString.learning_exam_apply, plan.recommendedNewPerDay)) }
                }
            }
        }
    }
    if (counts.dueBeforeExam > 0) {
        OutlinedButton(onClick = onRevise) { Text(stringResource(CommonString.learning_exam_revise_all)) }
        Text(stringResource(CommonString.learning_exam_revise_all_summary), style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun Stat(
    label: String,
    value: String,
) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, modifier = Modifier.weight(1f, fill = false))
        Text(value, fontWeight = FontWeight.SemiBold)
    }
}
