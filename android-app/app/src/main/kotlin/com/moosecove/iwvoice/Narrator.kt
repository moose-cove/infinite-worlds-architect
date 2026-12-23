package com.moosecove.iwvoice

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener

/** Reads text aloud with the phone's text-to-speech voice. Main thread only. */
class Narrator(context: Context) {

    private val handler = Handler(Looper.getMainLooper())
    private var ready: Boolean? = null // null until the engine answers
    private var job = 0
    private var onFinished: ((Boolean) -> Unit)? = null
    private var waiting: String? = null

    var speaking = false
        private set

    private val tts: TextToSpeech = TextToSpeech(context.applicationContext) { status ->
        handler.post {
            ready = status == TextToSpeech.SUCCESS
            waiting?.let { text ->
                waiting = null
                play(text)
            }
        }
    }

    init {
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String) = Unit
            override fun onDone(id: String) {
                handler.post { if (id == "$job:last") finish(true) }
            }

            @Deprecated("Deprecated in Java")
            override fun onError(id: String) = failed(id)
            override fun onError(id: String, code: Int) = failed(id)
            private fun failed(id: String) {
                handler.post { if (id.startsWith("$job:")) finish(false) }
            }
        })
    }

    /** [finished] gets true once everything was read, false if speech failed; not called on [stop]. */
    fun speak(text: String, finished: (Boolean) -> Unit) {
        stop()
        speaking = true
        onFinished = finished
        if (ready == null) waiting = text else play(text)
    }

    fun stop() {
        job++
        waiting = null
        onFinished = null
        speaking = false
        tts.stop()
    }

    fun shutdown() {
        stop()
        tts.shutdown()
    }

    private fun play(text: String) {
        val pieces = splitForSpeech(text, TextToSpeech.getMaxSpeechInputLength() - 1)
        if (ready != true || pieces.isEmpty()) return finish(false)
        pieces.forEachIndexed { i, piece ->
            val id = if (i == pieces.lastIndex) "$job:last" else "$job:$i"
            if (tts.speak(piece, TextToSpeech.QUEUE_ADD, null, id) != TextToSpeech.SUCCESS) {
                tts.stop()
                return finish(false)
            }
        }
    }

    private fun finish(ok: Boolean) {
        job++
        speaking = false
        onFinished.also { onFinished = null }?.invoke(ok)
    }
}
