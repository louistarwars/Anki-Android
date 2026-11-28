// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.learning.handsfree

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import kotlinx.coroutines.suspendCancellableCoroutine
import timber.log.Timber
import java.util.Locale
import java.util.UUID
import kotlin.coroutines.resume

/**
 * Text to speech and speech recognition, as suspending functions. Must be used from the main thread.
 * Open for tests.
 */
open class Speech(
    private val context: Context,
) {
    private var tts: TextToSpeech? = null
    private var recognizer: SpeechRecognizer? = null

    open val isRecognitionAvailable: Boolean get() = SpeechRecognizer.isRecognitionAvailable(context)

    private suspend fun textToSpeech(): TextToSpeech? {
        tts?.let { return it }
        return suspendCancellableCoroutine { continuation ->
            var created: TextToSpeech? = null
            created =
                TextToSpeech(context) { status ->
                    if (status == TextToSpeech.SUCCESS) {
                        tts = created
                        if (continuation.isActive) continuation.resume(created)
                    } else {
                        Timber.w("text to speech unavailable: %d", status)
                        created?.shutdown()
                        if (continuation.isActive) continuation.resume(null)
                    }
                }
            continuation.invokeOnCancellation { if (tts == null) created.shutdown() }
        }
    }

    /**
     * Reads [text] aloud and returns once it is read.
     * @return false if text to speech isn't available
     */
    open suspend fun speak(
        text: String,
        locale: Locale,
    ): Boolean {
        if (text.isBlank()) return true
        val engine = textToSpeech() ?: return false
        if (engine.isLanguageAvailable(locale) >= TextToSpeech.LANG_AVAILABLE) engine.language = locale
        return suspendCancellableCoroutine { continuation ->
            val id = UUID.randomUUID().toString()
            engine.setOnUtteranceProgressListener(
                object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) = Unit

                    override fun onDone(utteranceId: String?) {
                        if (utteranceId == id && continuation.isActive) continuation.resume(true)
                    }

                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) {
                        if (utteranceId == id && continuation.isActive) continuation.resume(false)
                    }

                    override fun onError(
                        utteranceId: String?,
                        errorCode: Int,
                    ) {
                        if (utteranceId == id && continuation.isActive) continuation.resume(false)
                    }
                },
            )
            if (engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, id) != TextToSpeech.SUCCESS) {
                continuation.resume(false)
            }
            continuation.invokeOnCancellation { engine.stop() }
        }
    }

    /**
     * Listens to the learner.
     * @return what was understood, best first; empty if nothing was understood
     */
    open suspend fun listen(locale: Locale): List<String> {
        if (!isRecognitionAvailable) return emptyList()
        val speechRecognizer = recognizer ?: SpeechRecognizer.createSpeechRecognizer(context).also { recognizer = it }
        return suspendCancellableCoroutine { continuation ->
            speechRecognizer.setRecognitionListener(
                object : RecognitionListener {
                    override fun onResults(results: Bundle?) {
                        val texts = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty()
                        if (continuation.isActive) continuation.resume(texts)
                    }

                    override fun onError(error: Int) {
                        Timber.i("speech recognition: error %d", error)
                        if (continuation.isActive) continuation.resume(emptyList())
                    }

                    override fun onReadyForSpeech(params: Bundle?) = Unit

                    override fun onBeginningOfSpeech() = Unit

                    override fun onRmsChanged(rmsdB: Float) = Unit

                    override fun onBufferReceived(buffer: ByteArray?) = Unit

                    override fun onEndOfSpeech() = Unit

                    override fun onPartialResults(partialResults: Bundle?) = Unit

                    override fun onEvent(
                        eventType: Int,
                        params: Bundle?,
                    ) = Unit
                },
            )
            val intent =
                Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE, locale.toLanguageTag())
                    .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5)
            speechRecognizer.startListening(intent)
            continuation.invokeOnCancellation { speechRecognizer.cancel() }
        }
    }

    open fun stop() {
        tts?.stop()
        recognizer?.cancel()
    }

    open fun shutdown() {
        tts?.shutdown()
        tts = null
        recognizer?.destroy()
        recognizer = null
    }
}
