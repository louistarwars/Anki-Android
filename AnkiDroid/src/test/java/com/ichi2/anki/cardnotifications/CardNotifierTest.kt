// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.cardnotifications

import android.app.Notification
import android.app.NotificationManager
import androidx.core.content.getSystemService
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.work.ListenableWorker
import androidx.work.testing.TestListenableWorkerBuilder
import anki.scheduler.CardAnswer.Rating
import com.ichi2.anki.R
import com.ichi2.anki.RobolectricTest
import com.ichi2.anki.common.time.MockTime
import com.ichi2.anki.common.time.TimeManager
import com.ichi2.anki.notifications.NotificationId
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Tests the whole flow of a card notification: post, show answer, grade.
 *
 * The plain text style is used: Robolectric can't draw a WebView.
 */
@RunWith(AndroidJUnit4::class)
class CardNotifierTest : RobolectricTest() {
    // the card HTML references the media folder
    override fun getCollectionStorageMode() = CollectionStorageMode.IN_MEMORY_WITH_MEDIA

    private val notificationManager get() = shadowOf(targetContext.getSystemService<NotificationManager>()!!)

    private val cardNotification: Notification?
        get() = notificationManager.getNotification(CardNotificationPresenter.NOTIFICATION_TAG, NotificationId.CARD_NOTIFICATION)

    private val Notification.title get() = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()
    private val Notification.text get() = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()

    /** The state written in the buttons of the notification */
    private val Notification.state: CardNotificationState
        get() = assertNotNull(CardNotificationState.readFrom(shadowOf(deleteIntent).savedIntent))

    private fun key(res: Int) = targetContext.getString(res)

    private val settings get() = CardNotificationSettings.load(targetContext)

    @Before
    override fun setUp() {
        super.setUp()
        editPreferences {
            putBoolean(key(R.string.card_notifications_enabled_key), true)
            putString(key(R.string.card_notifications_style_key), CardNotificationStyle.PLAIN_TEXT.prefValue)
            putBoolean(key(R.string.card_notifications_continue_key), false)
        }
    }

    @Test
    fun `the next card is posted with its deck and question`() =
        runTest {
            val card = addBasicNote("What is the capital of <b>France</b>?", "Paris").firstCard()

            assertEquals(CardNotifier.ShowResult.SHOWN, showNextCard())

            val notification = assertNotNull(cardNotification)
            assertEquals("Default", notification.title)
            assertEquals("What is the capital of France?", notification.text)
            assertEquals(card.id, notification.state.card.cardId)
            @Suppress("DEPRECATION") // the custom view of the expanded notification
            assertNotNull(notification.bigContentView, "the card and its buttons")
        }

    @Test
    fun `a card already displayed is not posted again`() =
        runTest {
            addBasicNote("question", "answer")
            showNextCard()

            assertEquals(
                CardNotifier.ShowResult.ALREADY_DISPLAYED,
                showNextCard(),
            )
        }

    @Test
    fun `no notification if nothing is due`() =
        runTest {
            assertEquals(CardNotifier.ShowResult.NOTHING_DUE, showNextCard())
            assertNull(cardNotification)
        }

    @Test
    fun `show answer then grade`() =
        runTest {
            val card = addBasicNote("question", "the answer").firstCard()
            showNextCard()
            val questionState = cardNotification!!.state

            CardNotifier.showAnswer(targetContext, questionState)

            val answer = assertNotNull(cardNotification)
            assertEquals("the answer", answer.text)
            val answerState = answer.state
            assertTrue(answerState.isAnswerShown)
            assertEquals(4, answerState.answerButtonLabels.size)

            grade(answerState, Rating.GOOD)

            card.load(col)
            assertEquals(1, card.reps, "the review was recorded")
            val message = assertNotNull(cardNotification)
            assertContains(message.text.orEmpty(), "Good")
        }

    @Test
    fun `grading shows the next card if enabled`() =
        runTest {
            editPreferences { putBoolean(key(R.string.card_notifications_continue_key), true) }
            addBasicNote("first", "answer")
            addBasicNote("second", "answer")
            showNextCard()
            val first = cardNotification!!.state

            grade(first, Rating.EASY)

            val next = assertNotNull(cardNotification)
            assertEquals("second", next.text)
        }

    @Test
    fun `the last card shows a message`() =
        runTest {
            editPreferences { putBoolean(key(R.string.card_notifications_continue_key), true) }
            addBasicNote("only", "answer")
            showNextCard()

            grade(cardNotification!!.state, Rating.EASY)

            assertContains(cardNotification!!.text.orEmpty(), "No more cards due")
        }

    @Test
    fun `a card graded twice is reported`() =
        runTest {
            val card = addBasicNote("question", "answer").firstCard()
            showNextCard()
            val state = cardNotification!!.state

            grade(state, Rating.GOOD)
            grade(state, Rating.AGAIN)

            card.load(col)
            assertEquals(1, card.reps)
            assertEquals(targetContext.getString(com.ichi2.anki.CommonString.card_notifications_already_reviewed), cardNotification!!.text)
        }

    @Test
    fun `the worker respects quiet hours`() =
        runTest {
            addBasicNote("question", "answer")
            setLocalTime(LocalDateTime.of(2026, 11, 28, 23, 30))

            assertEquals(ListenableWorker.Result.success(), runWorker(CardNotificationWorker.Trigger.PERIODIC))

            assertNull(cardNotification, "22:00 - 08:00 is quiet by default")
        }

    @Test
    fun `the worker respects the daily maximum`() =
        runTest {
            editPreferences { putString(key(R.string.card_notifications_max_per_day_key), "1") }
            addBasicNote("first", "answer")
            addBasicNote("second", "answer")
            setLocalTime(LocalDateTime.of(2026, 11, 28, 12, 0))

            runWorker(CardNotificationWorker.Trigger.PERIODIC)
            val first = assertNotNull(cardNotification)
            CardNotificationPresenter.cancel(targetContext)
            runWorker(CardNotificationWorker.Trigger.PERIODIC)

            assertEquals("first", first.text)
            assertNull(cardNotification, "only one notification per day")
        }

    @Test
    fun `sending a card now ignores quiet hours`() =
        runTest {
            addBasicNote("question", "answer")
            setLocalTime(LocalDateTime.of(2026, 11, 28, 23, 30))

            runWorker(CardNotificationWorker.Trigger.MANUAL)

            assertEquals("question", cardNotification?.text)
        }

    @Test
    fun `the worker does nothing if the feature is disabled`() =
        runTest {
            editPreferences { putBoolean(key(R.string.card_notifications_enabled_key), false) }
            addBasicNote("question", "answer")

            runWorker(CardNotificationWorker.Trigger.MANUAL)

            assertNull(cardNotification)
        }

    private suspend fun showNextCard() = CardNotifier.showNextCard(targetContext, settings, alert = true, skipIfDisplayed = true)

    /** Grades without timeout: virtual time would expire it while waiting for the collection */
    private suspend fun grade(
        state: CardNotificationState,
        rating: Rating,
    ) = CardNotifier.grade(targetContext, state, rating, nextCardTimeout = null)

    private fun setLocalTime(time: LocalDateTime) {
        TimeManager.resetWith(MockTime(time.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()))
    }

    private suspend fun runWorker(trigger: CardNotificationWorker.Trigger): ListenableWorker.Result =
        TestListenableWorkerBuilder<CardNotificationWorker>(targetContext)
            .setInputData(CardNotificationWorker.inputData(trigger))
            .build()
            .doWork()
}
