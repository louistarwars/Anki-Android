// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.cardnotifications

import android.content.Context
import android.graphics.Bitmap
import androidx.core.content.edit
import anki.scheduler.CardAnswer.Rating
import com.ichi2.anki.CollectionManager.withCol
import com.ichi2.anki.CommonString
import com.ichi2.anki.backend.stripHTML
import com.ichi2.anki.cardviewer.SingleCardSide
import com.ichi2.anki.cardviewer.TypeAnswer
import com.ichi2.anki.common.time.TimeManager
import com.ichi2.anki.learning.DailyItem
import com.ichi2.anki.learning.DailyItems.dailyItem
import com.ichi2.anki.learning.LearningSettings
import com.ichi2.anki.learning.compare.TolerantComparison
import com.ichi2.anki.libanki.Card
import com.ichi2.anki.libanki.Collection
import com.ichi2.anki.libanki.DeckId
import com.ichi2.anki.observability.ChangeManager
import com.ichi2.themes.Themes
import com.ichi2.widget.WidgetStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import net.ankiweb.rsdroid.BackendException
import net.ankiweb.rsdroid.exceptions.BackendNotFoundException
import timber.log.Timber
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.math.roundToInt
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * Shows cards in notifications, and grades them.
 *
 * @see CardNotificationWorker posts a card regularly
 * @see CardNotificationActionReceiver handles the buttons of the notification
 */
object CardNotifier {
    /** Result of [showNextCard] */
    enum class ShowResult {
        SHOWN,

        /** The card is already displayed by the notification: nothing was posted */
        ALREADY_DISPLAYED,
        NOTHING_DUE,
    }

    /**
     * Posts the next card due in the deck of [settings], as the study screen would show it.
     *
     * Both sides are drawn now: 'Show answer' then only displays the cached back of the card.
     *
     * @param alert whether the notification makes a sound/vibrates. `false`: replace silently
     * @param skipIfDisplayed don't post the card again if the notification already displays it
     */
    suspend fun showNextCard(
        context: Context,
        settings: CardNotificationSettings,
        alert: Boolean,
        skipIfDisplayed: Boolean,
    ): ShowResult {
        val appContext = context.applicationContext
        withContext(Dispatchers.Main) { Themes.updateCurrentTheme(appContext) }

        val now = LocalDateTime.ofInstant(Instant.ofEpochMilli(TimeManager.time.intTimeMS()), ZoneId.systemDefault())
        val stateStore = CardNotificationWorker.stateStore(appContext)
        val rotationIndex = stateStore.getInt(PREF_ROTATION_INDEX, 0)
        val candidateDecks = NotificationDeckChooser.candidateDecks(settings, now.toLocalTime(), rotationIndex)

        val picked =
            withCol {
                for ((offset, deck) in candidateDecks.withIndex()) {
                    val card = pickCard(deck, settings.maxLength) ?: continue
                    val studyDeckId =
                        deck?.takeIf { decks.have(it) }
                            ?: settings.deckId?.takeIf { decks.have(it) }
                            ?: decks.getCurrentId()
                    return@withCol Triple(studyDeckId, CardNotificationContent.build(context, this, card), offset)
                }
                null
            } ?: return ShowResult.NOTHING_DUE
        val (studyDeckId, content, offset) = picked
        if (settings.deckMode == DeckMode.ROTATION) {
            // the next notification comes from the next deck in turn
            stateStore.edit { putInt(PREF_ROTATION_INDEX, rotationIndex + offset + 1) }
        }

        if (skipIfDisplayed && CardNotificationPresenter.displayedCardId(appContext) == content.notifiedCard.cardId) {
            Timber.i("card notification: card already displayed")
            return ShowResult.ALREADY_DISPLAYED
        }

        val state =
            CardNotificationState(
                card = content.notifiedCard,
                studyDeckId = studyDeckId,
                deckName = content.deckName,
                questionText = content.questionText,
                answerText = content.answerText,
                hasRichContent = content.hasRichContent,
                questionShownAt = TimeManager.time.intTimeMS(),
                answerButtonLabels = content.answerButtonLabels,
            )

        val cache = CardBitmapCache(appContext)
        var front: Bitmap? = null
        if (settings.style == CardNotificationStyle.CARD_DESIGN) {
            front = render(appContext, content.questionHtml, scrollToAnswer = false)
            val back = render(appContext, content.answerHtml, scrollToAnswer = true)
            withContext(Dispatchers.IO) {
                cache.keepOnly(content.notifiedCard)
                front?.let { cache.save(content.notifiedCard, SingleCardSide.FRONT, it) }
                back?.let { cache.save(content.notifiedCard, SingleCardSide.BACK, it) }
            }
        } else {
            withContext(Dispatchers.IO) { cache.keepOnly(null) }
        }

        // a new notification alerts the user, an update of the existing one doesn't
        if (alert) CardNotificationPresenter.cancel(appContext)
        CardNotificationPresenter.showQuestion(appContext, state, front, settings.style, alert, settings.replyEnabled)
        return ShowResult.SHOWN
    }

    /**
     * The card of [deckId] to show: the top of its study queue. With [maxLength], the first card of the
     * queue whose text is short enough.
     */
    private fun Collection.pickCard(
        deckId: DeckId?,
        maxLength: Int?,
    ): Card? {
        if (maxLength == null) return queueStateForDeck(deckId)?.topCard
        return dueCardsForDeck(deckId, SHORT_CARD_CANDIDATES).firstOrNull { card ->
            val question = CardNotificationContent.htmlToPlainText(card.question(this))
            val answer = CardNotificationContent.htmlToPlainText(CardNotificationContent.answerWithoutQuestion(card.answer(this)))
            question.length + answer.length <= maxLength
        }
    }

    /**
     * Shows the answer, with the correction of the answer [typed] in the notification.
     *
     * The answer is compared word by word ([TolerantComparison]) with the field of `{{type:…}}` if the card
     * has one, else with the first line of the answer.
     */
    suspend fun reply(
        context: Context,
        state: CardNotificationState,
        typed: String,
    ) {
        val learningSettings = LearningSettings.from(context)
        val (expected, variants) =
            try {
                withCol {
                    val card = getCard(state.card.cardId)
                    val typeAnswer = TypeAnswer(useInputTag = false, autoFocus = false, tolerantComparison = TolerantComparison.Options())
                    typeAnswer.updateInfo(this, card, context.resources)
                    val fromTypeField = typeAnswer.correct?.let { stripHTML(it).trim() }?.takeIf { it.isNotEmpty() }
                    (fromTypeField ?: firstLine(state.answerText)) to typeAnswer.acceptedVariants
                }
            } catch (e: BackendNotFoundException) {
                firstLine(state.answerText) to emptyList()
            }
        val result =
            TolerantComparison.compareBest(
                listOf(expected) + variants,
                typed,
                TolerantComparison.Options(ignoreAccents = learningSettings.ignoreAccents),
            )
        val feedback =
            buildString {
                append(
                    context.getString(
                        CommonString.card_notifications_reply_feedback,
                        (result.score * 100).roundToInt(),
                        CardNotificationPresenter.ratingLabel(context, result.suggestedRating),
                    ),
                )
                val typos = result.words.filter { it.status == TolerantComparison.WordStatus.TYPO }
                if (typos.isNotEmpty()) {
                    append('\n')
                    append(
                        context.getString(
                            CommonString.card_notifications_reply_typos,
                            typos.joinToString(", ") { "${it.typed} → ${it.text}" },
                        ),
                    )
                }
                val missing = result.words.filter { it.status == TolerantComparison.WordStatus.MISSING }.map { it.text }
                if (missing.isNotEmpty()) {
                    append('\n')
                    append(context.getString(CommonString.card_notifications_reply_missing, missing.joinToString(" ")))
                }
            }
        showAnswer(context, state, feedback)
    }

    private fun firstLine(text: String) =
        text
            .lineSequence()
            .map { it.trim() }
            .firstOrNull { it.isNotEmpty() }
            .orEmpty()

    /** Sends the quote of the day, from the notes of the Quote note type */
    suspend fun showDailyQuote(context: Context): Boolean {
        val appContext = context.applicationContext
        val today = LocalDate.ofInstant(Instant.ofEpochMilli(TimeManager.time.intTimeMS()), ZoneId.systemDefault())
        val item = withCol { dailyItem(today, setOf(DailyItem.Kind.QUOTE)) } ?: return false
        CardNotificationPresenter.showDailyQuote(appContext, item)
        return true
    }

    /**
     * Replaces the question by the answer and the answer buttons
     * @param feedback the correction of an answer typed in the notification
     */
    suspend fun showAnswer(
        context: Context,
        state: CardNotificationState,
        feedback: String? = null,
    ) {
        val appContext = context.applicationContext
        val settings = CardNotificationSettings.load(appContext)
        withContext(Dispatchers.Main) { Themes.updateCurrentTheme(appContext) }

        // the intervals depend on the time: compute them now, as the study screen does
        val labels =
            try {
                withCol { answerButtonLabels(getCard(state.card.cardId)) }
            } catch (e: Exception) {
                Timber.w(e, "could not compute the answer button labels")
                state.answerButtonLabels
            }

        var back: Bitmap? = null
        if (settings.style == CardNotificationStyle.CARD_DESIGN) {
            back = withContext(Dispatchers.IO) { CardBitmapCache(appContext).load(state.card, SingleCardSide.BACK) }
            if (back == null) {
                Timber.d("back of the card not cached: drawing it")
                val html =
                    try {
                        withCol { CardNotificationContent.build(context, this, getCard(state.card.cardId)).answerHtml }
                    } catch (e: Exception) {
                        Timber.w(e, "could not build the answer")
                        null
                    }
                if (html != null) back = render(appContext, html, scrollToAnswer = true)
            }
        }

        val answerState = state.copy(answerShownAt = TimeManager.time.intTimeMS(), answerButtonLabels = labels)
        CardNotificationPresenter.showAnswer(appContext, answerState, back, settings.style, feedback)
    }

    /**
     * Records the review of the notified card, with the scheduler of the study screen.
     *
     * The notification then shows the next card (if enabled), or a confirmation.
     *
     * @param nextCardTimeout how long the next card may take to be drawn. If it takes longer,
     * [CardNotificationWorker] shows it instead. `null`: no timeout
     */
    suspend fun grade(
        context: Context,
        state: CardNotificationState,
        rating: Rating,
        nextCardTimeout: Duration? = 5.seconds,
    ) {
        val appContext = context.applicationContext
        val settings = CardNotificationSettings.load(appContext)
        // time spent on the answer side, which the notification can measure
        val timeTakenMs = if (state.isAnswerShown) TimeManager.time.intTimeMS() - state.answerShownAt else 0

        val result =
            try {
                withContext(NonCancellable) {
                    withCol { answerNotifiedCard(state.card, rating, timeTakenMs) }
                }
            } catch (e: BackendException) {
                Timber.w(e, "could not grade the notified card")
                null
            }

        val message =
            when (result) {
                is NotificationAnswerResult.Answered -> {
                    withContext(NonCancellable + Dispatchers.Main) {
                        ChangeManager.notifySubscribers(result.changes, initiator = this@CardNotifier)
                    }
                    WidgetStatus.updateInBackground(appContext)
                    buildString {
                        append(
                            context.getString(
                                CommonString.card_notifications_graded,
                                CardNotificationPresenter.ratingLabel(context, rating),
                                result.nextIntervalLabel,
                            ),
                        )
                        if (result.isLeech) {
                            append('\n')
                            append(context.getString(CommonString.leech_notification))
                        }
                    }
                }
                NotificationAnswerResult.CardChanged, NotificationAnswerResult.CardMissing ->
                    context.getString(CommonString.card_notifications_already_reviewed)
                null -> {
                    CardNotificationPresenter.showMessage(
                        appContext,
                        state.deckName,
                        context.getString(CommonString.card_notifications_grading_failed),
                        state.studyDeckId,
                        timeout = null,
                    )
                    return
                }
            }

        if (!settings.enabled || !settings.showNextCardAfterGrading) {
            CardNotificationPresenter.showMessage(appContext, state.deckName, message, state.studyDeckId)
            return
        }

        // feedback while the next card is drawn
        CardNotificationPresenter.showMessage(appContext, state.deckName, message, state.studyDeckId, timeout = null)
        val shown =
            if (nextCardTimeout == null) {
                showNextCardOrFinish(appContext, settings, message, state.studyDeckId)
            } else {
                withTimeoutOrNull(nextCardTimeout) {
                    showNextCardOrFinish(appContext, settings, message, state.studyDeckId)
                }
            }
        if (shown == null) {
            Timber.i("next card too slow to draw: delegating to the worker")
            CardNotificationScheduler.showCardNow(appContext, CardNotificationWorker.Trigger.AFTER_GRADING, message)
        }
    }

    /**
     * Shows the next card after a grade. If no card is due, says so.
     * @param previousMessage the result of the grade, kept if no card is due
     */
    suspend fun showNextCardOrFinish(
        context: Context,
        settings: CardNotificationSettings,
        previousMessage: String?,
        studyDeckId: DeckId?,
    ): ShowResult {
        val result = showNextCard(context, settings, alert = false, skipIfDisplayed = false)
        if (result == ShowResult.NOTHING_DUE) {
            val deckName =
                try {
                    withCol { decks.name(settings.deckId?.takeIf { decks.have(it) } ?: decks.getCurrentId()) }
                } catch (e: Exception) {
                    ""
                }
            val done = context.getString(CommonString.card_notifications_all_done, deckName)
            val text = listOfNotNull(previousMessage, done).joinToString("\n")
            CardNotificationPresenter.showMessage(context, context.getString(CommonString.card_notifications_title), text, studyDeckId)
        }
        return result
    }

    private const val PREF_ROTATION_INDEX = "cardNotificationsRotationIndex"

    /** With [CardNotificationSettings.maxLength], the number of due cards considered */
    private const val SHORT_CARD_CANDIDATES = 30

    private suspend fun render(
        context: Context,
        html: String,
        scrollToAnswer: Boolean,
    ): Bitmap? =
        withContext(Dispatchers.Main) {
            CardBitmapRenderer(context).render(CardNotificationPresenter.renderRequest(context, html, scrollToAnswer))
        }
}
