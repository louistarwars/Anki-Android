// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.learning.handsfree

import android.Manifest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.ichi2.anki.CollectionManager.withCol
import com.ichi2.anki.CommonPlurals
import com.ichi2.anki.CommonString
import com.ichi2.anki.common.permissions.hasPermission
import com.ichi2.anki.learning.handsfree.HandsFreeController.Status
import com.ichi2.anki.learning.ui.GradeButtons
import com.ichi2.anki.learning.ui.LearningComposeFragment
import com.ichi2.anki.learning.ui.LearningScaffold
import com.ichi2.anki.libanki.DeckNameId
import timber.log.Timber

/**
 * The hands-free review (option 'Hands-free review'): the cards are read aloud, the learner answers
 * and grades them by voice. The screen stays on while the review runs.
 */
class HandsFreeFragment : LearningComposeFragment() {
    private var controller: HandsFreeController? = null

    // the review starts once the microphone can be used, or without it: the buttons still work
    private val microphonePermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { controller?.start() }

    private fun start(controller: HandsFreeController) {
        if (hasPermission(requireContext(), Manifest.permission.RECORD_AUDIO)) {
            controller.start()
        } else {
            microphonePermission.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    @Composable
    override fun Content() {
        val context = LocalContext.current
        val scope = rememberCoroutineScope()
        val controller = remember { HandsFreeController(context, scope) }
        DisposableEffect(controller) {
            this@HandsFreeFragment.controller = controller
            onDispose {
                controller.shutdown()
                this@HandsFreeFragment.controller = null
            }
        }
        var decks by remember { mutableStateOf(emptyList<DeckNameId>()) }
        var deck by remember { mutableStateOf<DeckNameId?>(null) }
        LaunchedEffect(Unit) {
            try {
                withCol {
                    decks = this.decks.allNamesAndIds(includeFiltered = true)
                    val current = this.decks.current()
                    deck = DeckNameId(current.name, current.id)
                }
            } catch (e: Exception) {
                Timber.w(e, "could not load the decks")
            }
        }
        LaunchedEffect(deck) { controller.deckId = deck?.id }
        val view = LocalView.current
        DisposableEffect(controller.isRunning) {
            view.keepScreenOn = controller.isRunning
            onDispose { view.keepScreenOn = false }
        }

        LearningScaffold(title = stringResource(CommonString.learning_hands_free_title), onNavigateUp = ::navigateUp) { padding ->
            Column(
                modifier = Modifier.padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                DeckChooser(decks, deck, enabled = !controller.isRunning) { deck = it }
                if (controller.isRunning) {
                    OutlinedButton(onClick = controller::stop) { Text(stringResource(CommonString.learning_hands_free_stop)) }
                } else {
                    Button(onClick = { start(controller) }, enabled = deck != null) {
                        Text(stringResource(CommonString.learning_hands_free_start))
                    }
                    Text(stringResource(CommonString.learning_hands_free_intro), style = MaterialTheme.typography.bodyMedium)
                }
                if (!controller.recognitionAvailable) {
                    Text(stringResource(CommonString.learning_hands_free_no_recognition), color = MaterialTheme.colorScheme.error)
                }
                StatusLine(controller)
                controller.card?.let { card -> CurrentCard(controller, card) }
                if (controller.reviewed > 0) {
                    Text(
                        pluralStringResource(CommonPlurals.learning_hands_free_reviewed, controller.reviewed, controller.reviewed),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        }
    }
}

@Composable
private fun DeckChooser(
    decks: List<DeckNameId>,
    selected: DeckNameId?,
    enabled: Boolean,
    onSelect: (DeckNameId) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        TextButton(onClick = { expanded = true }, enabled = enabled && decks.isNotEmpty()) {
            Text(stringResource(CommonString.learning_hands_free_deck, selected?.name.orEmpty()))
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            for (deck in decks) {
                DropdownMenuItem(text = { Text(deck.name) }, onClick = {
                    expanded = false
                    onSelect(deck)
                })
            }
        }
    }
}

@Composable
private fun StatusLine(controller: HandsFreeController) {
    val text =
        when (controller.status) {
            Status.IDLE -> return
            Status.READING_QUESTION -> CommonString.learning_hands_free_reading
            Status.LISTENING_ANSWER -> CommonString.learning_hands_free_listening
            Status.READING_ANSWER -> CommonString.learning_hands_free_reading_answer
            Status.LISTENING_GRADE -> CommonString.learning_hands_free_listening_grade
            Status.WAITING -> CommonString.learning_hands_free_waiting
            Status.FINISHED -> CommonString.learning_hands_free_finished
        }
    Text(stringResource(text), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
    if (controller.status == Status.LISTENING_ANSWER || controller.status == Status.LISTENING_GRADE) {
        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
    }
}

@Composable
private fun CurrentCard(
    controller: HandsFreeController,
    card: HandsFreeCard,
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(card.question, style = MaterialTheme.typography.titleLarge)
            controller.heard?.let { heard ->
                Text(stringResource(CommonString.learning_hands_free_heard, heard), style = MaterialTheme.typography.bodyMedium)
            }
            controller.score?.let { score ->
                Text(stringResource(CommonString.learning_hands_free_score, score), fontWeight = FontWeight.SemiBold)
            }
            if (controller.answerShown) {
                HorizontalDivider()
                Text(card.answer, style = MaterialTheme.typography.bodyLarge)
            }
        }
    }
    if (!controller.answerShown) {
        Row {
            OutlinedButton(onClick = controller::reveal) { Text(stringResource(CommonString.learning_hands_free_show_answer)) }
        }
    } else {
        GradeButtons(onGrade = controller::grade, intervals = card.intervals, modifier = Modifier.fillMaxWidth())
        if (controller.status == Status.WAITING) {
            TextButton(onClick = controller::reveal) { Text(stringResource(CommonString.learning_hands_free_listen_again)) }
        }
    }
}
