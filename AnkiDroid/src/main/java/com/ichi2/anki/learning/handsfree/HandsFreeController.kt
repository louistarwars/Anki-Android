// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.learning.handsfree

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import anki.scheduler.CardAnswer.Rating
import com.ichi2.anki.CollectionManager.withCol
import com.ichi2.anki.CommonString
import com.ichi2.anki.cardnotifications.CardNotificationContent.Companion.answerWithoutQuestion
import com.ichi2.anki.cardnotifications.CardNotificationContent.Companion.htmlToPlainText
import com.ichi2.anki.cardnotifications.NotificationAnswerResult
import com.ichi2.anki.cardnotifications.NotifiedCard
import com.ichi2.anki.cardnotifications.answerButtonLabels
import com.ichi2.anki.cardnotifications.answerNotifiedCard
import com.ichi2.anki.cardnotifications.dueCardsForDeck
import com.ichi2.anki.common.time.TimeManager
import com.ichi2.anki.learning.LearningSettings
import com.ichi2.anki.learning.compare.ExpectedAnswers.expectedAnswers
import com.ichi2.anki.learning.compare.TolerantComparison
import com.ichi2.anki.libanki.DeckId
import com.ichi2.anki.observability.ChangeManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import timber.log.Timber
import java.util.Locale
import kotlin.math.roundToInt

/** A card of the hands-free review, as text */
data class HandsFreeCard(
    val notified: NotifiedCard,
    val question: String,
    val answer: String,
    val expected: List<String>,
    val intervals: List<String>,
)

/**
 * The hands-free review: reads the question, listens to the answer, compares it with the expected
 * answer, reads the answer, and listens to the grade. The grade buttons can be used at any time.
 */
class HandsFreeController(
    private val context: Context,
    private val scope: CoroutineScope,
    private val speech: Speech = Speech(context),
) {
    enum class Status {
        IDLE,
        READING_QUESTION,
        LISTENING_ANSWER,
        READING_ANSWER,
        LISTENING_GRADE,

        /** The grade wasn't understood: waiting for a button */
        WAITING,
        FINISHED,
    }

    var status by mutableStateOf(Status.IDLE)
        private set
    var card by mutableStateOf<HandsFreeCard?>(null)
        private set
    var answerShown by mutableStateOf(false)
        private set
    var heard by mutableStateOf<String?>(null)
        private set
    var score by mutableStateOf<Int?>(null)
        private set
    var reviewed by mutableIntStateOf(0)
        private set

    var deckId: DeckId? = null
    private var job: Job? = null
    private var startedAt = 0L
    private val deviceLocale: Locale = context.resources.configuration.locales[0]
    private val settings = LearningSettings.from(context)

    val isRunning: Boolean get() = status != Status.IDLE && status != Status.FINISHED
    val recognitionAvailable: Boolean get() = speech.isRecognitionAvailable

    fun start() = launch { loop() }

    fun stop() {
        job?.cancel()
        speech.stop()
        status = Status.IDLE
    }

    /** Shows (and reads) the answer, without waiting for the learner's answer */
    fun reveal() {
        val current = card ?: return
        launch { if (revealAndListen(current)) loop() }
    }

    fun grade(rating: Rating) {
        val current = card ?: return
        launch {
            grade(current, rating)
            loop()
        }
    }

    fun shutdown() {
        job?.cancel()
        speech.shutdown()
    }

    private fun launch(block: suspend () -> Unit) {
        job?.cancel()
        speech.stop()
        job =
            scope.launch {
                try {
                    block()
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Timber.w(e, "hands-free review failed")
                    status = Status.IDLE
                }
            }
    }

    private suspend fun loop() {
        while (true) {
            val next = loadNextCard()
            if (next == null) {
                card = null
                status = Status.FINISHED
                speech.speak(context.getString(CommonString.learning_hands_free_finished), deviceLocale)
                return
            }
            card = next
            answerShown = false
            heard = null
            score = null
            startedAt = TimeManager.time.intTimeMS()
            if (!askQuestion(next)) return
            if (!revealAndListen(next)) return
        }
    }

    private suspend fun loadNextCard(): HandsFreeCard? =
        withCol {
            dueCardsForDeck(deckId, 1).firstOrNull()?.let { card ->
                val answer = htmlToPlainText(answerWithoutQuestion(card.answer(this)))
                HandsFreeCard(
                    notified = NotifiedCard.from(card),
                    question = htmlToPlainText(card.question(this)),
                    answer = answer,
                    expected = expectedAnswers(card, context.resources, answer),
                    intervals = answerButtonLabels(card),
                )
            }
        }

    /**
     * Reads the question and listens to the answer.
     * @return false if the review stops
     */
    private suspend fun askQuestion(card: HandsFreeCard): Boolean {
        val answerLocale = LanguageGuess.guess(card.expected.first(), deviceLocale)
        var readQuestion = true
        repeat(MAX_ATTEMPTS + 1) {
            if (readQuestion) {
                status = Status.READING_QUESTION
                speakText(card.question)
            }
            if (!speech.isRecognitionAvailable) {
                status = Status.WAITING
                return false
            }
            status = Status.LISTENING_ANSWER
            val utterances = speech.listen(answerLocale)
            when (VoiceCommands.parse(utterances, allowGrades = false)) {
                VoiceCommand.Stop -> {
                    status = Status.IDLE
                    return false
                }
                VoiceCommand.Repeat -> readQuestion = true
                VoiceCommand.Reveal -> return true
                else -> {
                    if (utterances.isNotEmpty()) {
                        compare(card, utterances)
                        return true
                    }
                    // nothing heard: listen again, without reading the question
                    readQuestion = false
                }
            }
        }
        return true
    }

    private fun compare(
        card: HandsFreeCard,
        utterances: List<String>,
    ) {
        val options = TolerantComparison.Options(ignoreAccents = settings.ignoreAccents)
        val best =
            utterances
                .map { it to TolerantComparison.compareBest(card.expected, it, options) }
                .maxBy { it.second.score }
        heard = best.first
        score = (best.second.score * 100).roundToInt()
    }

    /**
     * Reads the answer and listens to the grade.
     * @return false if the review stops or waits for a button
     */
    private suspend fun revealAndListen(card: HandsFreeCard): Boolean {
        answerShown = true
        status = Status.READING_ANSWER
        val feedback =
            when (score) {
                null -> null
                in 85..100 -> CommonString.learning_hands_free_say_correct
                in 50..84 -> CommonString.learning_hands_free_say_almost
                else -> CommonString.learning_hands_free_say_wrong
            }
        feedback?.let { speech.speak(context.getString(it), deviceLocale) }
        speech.speak(context.getString(CommonString.learning_hands_free_say_answer), deviceLocale)
        speakText(card.answer)
        if (!speech.isRecognitionAvailable) {
            status = Status.WAITING
            return false
        }
        repeat(MAX_ATTEMPTS) { attempt ->
            status = Status.READING_ANSWER
            speech.speak(
                context.getString(
                    if (attempt ==
                        0
                    ) {
                        CommonString.learning_hands_free_say_grade
                    } else {
                        CommonString.learning_hands_free_say_not_understood
                    },
                ),
                deviceLocale,
            )
            status = Status.LISTENING_GRADE
            when (val command = VoiceCommands.parse(speech.listen(deviceLocale), allowGrades = true)) {
                is VoiceCommand.Grade -> {
                    grade(card, command.rating)
                    return true
                }
                VoiceCommand.Stop -> {
                    status = Status.IDLE
                    return false
                }
                VoiceCommand.Repeat -> speakText(card.answer)
                else -> Unit
            }
        }
        status = Status.WAITING
        return false
    }

    private suspend fun grade(
        card: HandsFreeCard,
        rating: Rating,
    ) {
        val result = withCol { answerNotifiedCard(card.notified, rating, TimeManager.time.intTimeMS() - startedAt) }
        if (result is NotificationAnswerResult.Answered) {
            reviewed++
            ChangeManager.notifySubscribers(result.changes, this)
        }
    }

    /** Reads [text] line by line, each line with the voice of its language */
    private suspend fun speakText(text: String) {
        var locale = deviceLocale
        for (line in speakableLines(text)) {
            locale = LanguageGuess.guess(line, locale)
            speech.speak(line, locale)
        }
    }

    companion object {
        private const val MAX_ATTEMPTS = 2
        private const val MAX_SPOKEN_LENGTH = 600
        private val phoneticRegex = Regex("^[/\\[].*[/\\]]$")

        /** The lines to read: without phonetic transcriptions, at most [MAX_SPOKEN_LENGTH] characters */
        fun speakableLines(text: String): List<String> {
            var length = 0
            return text
                .lines()
                .map { it.trim() }
                .filter { it.isNotEmpty() && !phoneticRegex.matches(it) }
                .takeWhile { line ->
                    length += line.length
                    length <= MAX_SPOKEN_LENGTH || length == line.length
                }
        }
    }
}
