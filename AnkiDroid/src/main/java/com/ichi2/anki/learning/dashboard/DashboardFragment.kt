// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.learning.dashboard

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.ichi2.anki.CollectionManager.TR
import com.ichi2.anki.CollectionManager.withCol
import com.ichi2.anki.CommonPlurals
import com.ichi2.anki.CommonString
import com.ichi2.anki.learning.LearningSettings
import com.ichi2.anki.learning.dashboard.ProgressDashboard.englishProgress
import com.ichi2.anki.learning.dashboard.ProgressDashboard.quoteMastery
import com.ichi2.anki.learning.dashboard.ProgressDashboard.reviewActivity
import com.ichi2.anki.learning.ui.LearningComposeFragment
import com.ichi2.anki.learning.ui.LearningScaffold
import timber.log.Timber

/** The progress dashboard (option 'Progress dashboard') */
class DashboardFragment : LearningComposeFragment() {
    private data class DashboardData(
        val activity: ReviewActivity,
        val quotes: QuoteMastery,
        val english: EnglishProgress,
    )

    @Composable
    override fun Content() {
        val context = LocalContext.current
        val dailyGoal = remember { LearningSettings.from(context).dailyGoal }
        var data by remember { mutableStateOf<DashboardData?>(null) }
        LaunchedEffect(Unit) {
            data =
                try {
                    withCol { DashboardData(reviewActivity(), quoteMastery(), englishProgress()) }
                } catch (e: Exception) {
                    Timber.w(e, "could not compute the dashboard")
                    null
                }
        }

        LearningScaffold(title = stringResource(CommonString.learning_dashboard_title), onNavigateUp = ::navigateUp) { padding ->
            Column(
                modifier = Modifier.padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                val current = data
                if (current == null) {
                    CircularProgressIndicator()
                    return@Column
                }
                ActivityCard(current.activity, dailyGoal)
                if (current.quotes.overall.total > 0) QuotesCard(current.quotes)
                if (current.english.acquired + current.english.learning > 0) EnglishCard(current.english)
            }
        }
    }
}

@Composable
private fun DashboardCard(
    title: String,
    content: @Composable () -> Unit,
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            content()
        }
    }
}

@Composable
private fun ActivityCard(
    activity: ReviewActivity,
    dailyGoal: Int?,
) {
    DashboardCard(TR.statisticsTodayTitle()) {
        Text(pluralStringResource(CommonPlurals.learning_dashboard_reviews_today, activity.today, activity.today))
        if (dailyGoal != null && dailyGoal > 0) {
            LinearProgressIndicator(
                progress = { (activity.today.toFloat() / dailyGoal).coerceAtMost(1f) },
                modifier = Modifier.fillMaxWidth(),
            )
            Text(
                if (activity.today >= dailyGoal) {
                    stringResource(CommonString.learning_dashboard_goal_reached)
                } else {
                    stringResource(CommonString.learning_dashboard_goal, activity.today, dailyGoal)
                },
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        Text(
            pluralStringResource(CommonPlurals.learning_dashboard_streak, activity.streak, activity.streak) +
                " · " + pluralStringResource(CommonPlurals.learning_dashboard_best_streak, activity.bestStreak, activity.bestStreak),
            fontWeight = FontWeight.SemiBold,
        )
        ActivityBars(activity.reviewsByDay.reversed(), dailyGoal)
        Text(stringResource(CommonString.learning_dashboard_last_days), style = MaterialTheme.typography.bodySmall)
    }
}

/** The reviews of each day, today last */
@Composable
private fun ActivityBars(
    reviews: List<Int>,
    dailyGoal: Int?,
) {
    val max = maxOf(reviews.maxOrNull() ?: 0, dailyGoal ?: 0, 1)
    val reached = MaterialTheme.colorScheme.primary
    val other = MaterialTheme.colorScheme.secondary.copy(alpha = 0.5f)
    Row(
        modifier = Modifier.fillMaxWidth().height(64.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        for (count in reviews) {
            Box(modifier = Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.BottomCenter) {
                if (count > 0) {
                    Box(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .fillMaxHeight(count.toFloat() / max)
                                .background(
                                    if (dailyGoal != null && count >= dailyGoal) reached else other,
                                    RoundedCornerShape(topStart = 3.dp, topEnd = 3.dp),
                                ),
                    )
                }
            }
        }
    }
}

@Composable
private fun QuotesCard(quotes: QuoteMastery) {
    DashboardCard(stringResource(CommonString.learning_dashboard_quotes)) {
        MasteryRow(stringResource(CommonString.learning_dashboard_all_quotes), quotes.overall, emphasized = true)
        MasterySection(stringResource(CommonString.learning_dashboard_by_author), quotes.authors)
        MasterySection(stringResource(CommonString.learning_dashboard_by_work), quotes.works)
        MasterySection(stringResource(CommonString.learning_dashboard_by_theme), quotes.themes)
        MasterySection(stringResource(CommonString.learning_dashboard_by_movement), quotes.movements)
        Text(stringResource(CommonString.learning_dashboard_mastery_explanation), style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun MasterySection(
    title: String,
    groups: List<MasteryGroup>,
) {
    if (groups.isEmpty()) return
    Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 8.dp))
    for (group in groups.take(MAX_GROUPS)) MasteryRow(group.name, group.mastery)
    val weakest = groups.filter { it.mastery.total >= 2 }.minByOrNull { it.mastery.percent }
    if (groups.size > 1 && weakest != null && weakest.mastery.percent < 100) {
        Text(
            stringResource(CommonString.learning_dashboard_weakest, weakest.name),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
        )
    }
}

@Composable
private fun MasteryRow(
    name: String,
    mastery: Mastery,
    emphasized: Boolean = false,
) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(name, fontWeight = if (emphasized) FontWeight.SemiBold else FontWeight.Normal, modifier = Modifier.weight(1f))
            Text("${mastery.percent} % · ${mastery.mature}/${mastery.total}", style = MaterialTheme.typography.bodySmall)
        }
        LinearProgressIndicator(progress = { mastery.percent / 100f }, modifier = Modifier.fillMaxWidth())
    }
}

@Composable
private fun EnglishCard(english: EnglishProgress) {
    DashboardCard(stringResource(CommonString.learning_category_english)) {
        Text(pluralStringResource(CommonPlurals.learning_dashboard_words_acquired, english.acquired, english.acquired))
        Text(
            pluralStringResource(CommonPlurals.learning_dashboard_words_learning, english.learning, english.learning),
            style = MaterialTheme.typography.bodyMedium,
        )
        val level = english.level
        Text(
            if (level == null) {
                stringResource(CommonString.learning_dashboard_level_none)
            } else {
                stringResource(CommonString.learning_dashboard_level, level.name)
            },
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
        )
        val next = english.nextLevel
        if (next != null) {
            val previousWords = level?.words ?: 0
            LinearProgressIndicator(
                progress = { (english.acquired - previousWords).toFloat() / (next.words - previousWords) },
                modifier = Modifier.fillMaxWidth(),
            )
            Text(
                stringResource(CommonString.learning_dashboard_next_level, next.name, next.words),
                style = MaterialTheme.typography.bodySmall,
            )
        }
        Text(stringResource(CommonString.learning_dashboard_level_explanation), style = MaterialTheme.typography.bodySmall)
    }
}

private const val MAX_GROUPS = 6
