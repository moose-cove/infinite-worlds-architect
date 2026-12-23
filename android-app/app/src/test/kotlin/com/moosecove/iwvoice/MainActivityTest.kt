package com.moosecove.iwvoice

import android.Manifest.permission.RECORD_AUDIO
import android.content.ComponentName
import android.content.Context
import android.content.IntentFilter
import android.os.Bundle
import android.speech.SpeechRecognizer
import android.view.View
import android.webkit.ValueCallback
import android.webkit.WebView
import android.widget.TextView
import java.util.concurrent.TimeUnit.MILLISECONDS
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowLooper
import org.robolectric.shadows.ShadowSpeechRecognizer
import org.robolectric.shadows.ShadowTextToSpeech
import org.robolectric.shadows.ShadowWebView

/** Records the bridge calls the app makes and answers them like iw-bridge.js would. */
@Implements(WebView::class)
class FakePage : ShadowWebView() {
    @Implementation
    override fun evaluateJavascript(script: String, callback: ValueCallback<String>?) {
        val call = Regex("window\\.iwVoice\\.(.*) : null$").find(script)?.groupValues?.get(1) ?: return
        calls += call
        callback?.onReceiveValue(replies[call.substringBefore('(')] ?: """{"ok":true,"text":"in the box"}""")
    }

    companion object {
        val calls = mutableListOf<String>()
        val replies = mutableMapOf<String, String>()
    }
}

/** The voice flow from recognizer to page and back, with the page and speech engines faked. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], shadows = [FakePage::class])
class MainActivityTest {
    private lateinit var controller: ActivityController<MainActivity>
    private val activity get() = controller.get()
    private val app = RuntimeEnvironment.getApplication()

    @Before fun open() {
        FakePage.calls.clear()
        FakePage.replies.clear()
        shadowOf(app).grantPermissions(RECORD_AUDIO)
        val recognizer = ComponentName("speech", "speech.Service")
        shadowOf(app.packageManager).addServiceIfNotPresent(recognizer)
        shadowOf(app.packageManager)
            .addIntentFilterForService(recognizer, IntentFilter("android.speech.RecognitionService"))
        controller = Robolectric.buildActivity(MainActivity::class.java).setup()
    }

    @After fun close() {
        controller.pause().stop().destroy()
    }

    private fun tap(id: Int) = activity.findViewById<View>(id).performClick()
    private fun text(id: Int) = activity.findViewById<TextView>(id).text.toString()
    private fun status() = text(R.id.status)
    private fun string(id: Int) = activity.getString(id)

    private val recognizer: ShadowSpeechRecognizer
        get() {
            ShadowLooper.idleMainLooper() // the listener is attached through the looper
            return shadowOf(ShadowSpeechRecognizer.getLatestSpeechRecognizer())
        }
    private fun heard(text: String) =
        Bundle().apply { putStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION, arrayListOf(text)) }

    private fun say(text: String) {
        recognizer.triggerOnResults(heard(text))
        ShadowLooper.idleMainLooper(200, MILLISECONDS)
    }

    @Test fun dictationGoesIntoThePageAndKeepsListening() {
        tap(R.id.mic)
        recognizer.triggerOnPartialResults(heard("I open"))
        assertEquals("I open", text(R.id.transcript))
        say("I open the \"red\" door")
        say("and wait")
        assertEquals(listOf("insert(\"I open the \\\"red\\\" door\")", "insert(\"and wait\")"), FakePage.calls)
        assertEquals("in the box", text(R.id.transcript))
        assertEquals(string(R.string.status_listening), status())
    }

    @Test fun sayingSendPlaysTheTurnOnceAndStopsListening() {
        tap(R.id.mic)
        say("Send it.")
        assertEquals(listOf("submit()"), FakePage.calls)
        assertEquals(string(R.string.status_waiting), status())
    }

    @Test fun sendButtonWaitsForTheWordsBeingRecognized() {
        tap(R.id.mic)
        recognizer.triggerOnPartialResults(heard("I run"))
        tap(R.id.send)
        assertEquals(emptyList<String>(), FakePage.calls)
        assertEquals(string(R.string.status_finishing), status())
        say("I run away")
        assertEquals(listOf("insert(\"I run away\")", "submit()"), FakePage.calls)
    }

    @Test fun leavingTheAppDropsAPendingSend() {
        tap(R.id.mic)
        recognizer.triggerOnPartialResults(heard("I run"))
        tap(R.id.send)
        controller.pause().stop()
        ShadowLooper.runUiThreadTasksIncludingDelayedTasks()
        assertFalse("submit()" in FakePage.calls)
        controller.start().resume()
    }

    @Test fun wordsSurviveARecognizerThatFailsAfterThem() {
        tap(R.id.mic)
        recognizer.triggerOnPartialResults(heard("I hide"))
        recognizer.triggerOnError(SpeechRecognizer.ERROR_NETWORK)
        assertEquals(listOf("insert(\"I hide\")"), FakePage.calls)
    }

    @Test fun stopFinishesEvenIfTheRecognizerNeverAnswers() {
        tap(R.id.mic)
        recognizer.triggerOnPartialResults(heard("I hide"))
        tap(R.id.mic)
        ShadowLooper.runUiThreadTasksIncludingDelayedTasks()
        assertEquals(listOf("insert(\"I hide\")"), FakePage.calls)
        assertEquals(string(R.string.status_draft), status())
    }

    @Test fun twoSilentRoundsEndTheSession() {
        tap(R.id.mic)
        repeat(2) {
            assertEquals(string(R.string.status_listening), status())
            recognizer.triggerOnError(SpeechRecognizer.ERROR_SPEECH_TIMEOUT)
            ShadowLooper.idleMainLooper(200, MILLISECONDS)
        }
        assertEquals(string(R.string.status_ready), status())
    }

    @Test fun pageRefusalsAreExplained() {
        FakePage.replies["submit"] = """{"ok":false,"reason":"empty"}"""
        tap(R.id.send)
        assertEquals(string(R.string.err_empty), text(R.id.transcript))
        FakePage.replies["submit"] = "null" // no bridge on this page
        tap(R.id.send)
        assertEquals(string(R.string.err_no_page), text(R.id.transcript))
    }

    @Test fun newTurnsAreReadOnlyWhenAsked() {
        activity.onTurn("The bell rings.", listOf("Run"))
        assertFalse(string(R.string.status_reading) == status())
        tap(R.id.read_aloud)
        activity.onTurn("The bell rings.", listOf("Run"))
        assertEquals(string(R.string.status_reading), status())
    }

    @Test fun handsFreeReadsTheTurnThenListens() {
        app.getSharedPreferences("settings", Context.MODE_PRIVATE).edit().putBoolean("handsFree", true).commit()
        val tts = shadowOf(ShadowTextToSpeech.getLastTextToSpeechInstance())
        tts.onInitListener.onInit(android.speech.tts.TextToSpeech.SUCCESS)
        ShadowLooper.idleMainLooper()
        activity.onTurn("The bell rings.", listOf("Run", "Hide."))
        ShadowLooper.runUiThreadTasksIncludingDelayedTasks()
        assertEquals(listOf("The bell rings.", "Option 1: Run.", "Option 2: Hide."), tts.spokenTextList)
        assertEquals(string(R.string.status_listening), status())
        assertTrue(activity.findViewById<View>(R.id.mic).isActivated)
    }
}
