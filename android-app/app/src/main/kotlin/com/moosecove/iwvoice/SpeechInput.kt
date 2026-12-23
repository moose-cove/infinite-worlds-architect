package com.moosecove.iwvoice

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import java.util.Locale

/**
 * One dictation session over Android's [SpeechRecognizer]. The platform recognizer ends after every
 * pause, so a session restarts it until [stop] is called or [MAX_SILENT_ROUNDS] rounds hear nothing.
 * Main thread only.
 */
class SpeechInput(private val context: Context, private val listener: Listener) {

    interface Listener {
        fun onPartial(text: String)
        fun onUtterance(text: String)
        /** The session is over; [error] is a SpeechRecognizer code, or null for a normal end. */
        fun onEnded(error: Int?)
    }

    private val handler = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    private var partial = ""
    private var silentRounds = 0
    private var busyRetries = 0

    /** True until [Listener.onEnded] fires, including while the last words are being finished. */
    var running = false
        private set
    var stopping = false
        private set

    val available get() = SpeechRecognizer.isRecognitionAvailable(context)

    fun start() {
        if (running) return
        running = true
        stopping = false
        silentRounds = 0
        busyRetries = 0
        recognizer = SpeechRecognizer.createSpeechRecognizer(context).apply {
            setRecognitionListener(callbacks)
        }
        listen()
    }

    /** Stop after the words already spoken have been recognized. */
    fun stop() {
        if (!running || stopping) return
        stopping = true
        handler.removeCallbacksAndMessages(null)
        recognizer?.stopListening()
        // Between rounds, or with a recognizer that never answers, no callback will come.
        handler.postDelayed({ finishRound(partial, null) }, FINISH_TIMEOUT_MS)
    }

    /** Stop now and drop anything unfinished. */
    fun cancel() {
        if (!running) return
        partial = ""
        end(null)
    }

    private fun listen() {
        partial = ""
        recognizer?.startListening(
            Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault().toLanguageTag())
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    putExtra(
                        RecognizerIntent.EXTRA_ENABLE_FORMATTING,
                        RecognizerIntent.FORMATTING_OPTIMIZE_QUALITY,
                    )
                }
            },
        )
    }

    /** A round finished with [text] (maybe empty): report it, then listen again or end. */
    private fun finishRound(text: String, error: Int?) {
        if (!running) return
        partial = ""
        silentRounds = if (text.isBlank()) silentRounds + 1 else 0
        if (text.isNotBlank()) listener.onUtterance(text)
        if (!running) return // the listener cancelled
        if (stopping || error != null || silentRounds >= MAX_SILENT_ROUNDS) {
            end(error)
        } else {
            handler.postDelayed(::listen, RESTART_DELAY_MS)
        }
    }

    private fun end(error: Int?) {
        handler.removeCallbacksAndMessages(null)
        recognizer?.destroy()
        recognizer = null
        running = false
        stopping = false
        listener.onEnded(error)
    }

    private fun Bundle?.best() =
        this?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()

    private val callbacks = object : RecognitionListener {
        override fun onPartialResults(results: Bundle?) {
            val text = results.best()
            if (text.isBlank()) return
            partial = text
            listener.onPartial(text)
        }

        // Some recognizers finish with an empty result or an error after good partials; keep those.
        override fun onResults(results: Bundle?) {
            busyRetries = 0
            finishRound(results.best().ifBlank { partial }, null)
        }

        override fun onError(error: Int) {
            when (error) {
                SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT ->
                    finishRound(partial, null)
                SpeechRecognizer.ERROR_RECOGNIZER_BUSY, SpeechRecognizer.ERROR_CLIENT ->
                    if (!stopping && busyRetries++ < MAX_BUSY_RETRIES) {
                        handler.postDelayed(::listen, BUSY_DELAY_MS)
                    } else {
                        finishRound(partial, if (stopping) null else error)
                    }
                else -> finishRound(partial, error)
            }
        }

        override fun onReadyForSpeech(params: Bundle?) = Unit
        override fun onBeginningOfSpeech() = Unit
        override fun onRmsChanged(rmsdB: Float) = Unit
        override fun onBufferReceived(buffer: ByteArray?) = Unit
        override fun onEndOfSpeech() = Unit
        override fun onEvent(eventType: Int, params: Bundle?) = Unit
    }

    private companion object {
        const val MAX_SILENT_ROUNDS = 2
        const val MAX_BUSY_RETRIES = 3
        const val RESTART_DELAY_MS = 100L
        const val BUSY_DELAY_MS = 500L
        const val FINISH_TIMEOUT_MS = 2500L
    }
}
