package com.moosecove.iwvoice

import android.Manifest.permission.RECORD_AUDIO
import android.app.AlertDialog
import android.content.pm.PackageManager.PERMISSION_GRANTED
import android.os.Bundle
import android.speech.SpeechRecognizer
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.webkit.WebView
import android.widget.ImageButton
import android.widget.PopupMenu
import android.widget.TextView
import android.widget.ToggleButton
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.lifecycle.Lifecycle

class MainActivity : ComponentActivity(), SpeechInput.Listener, IwPage.Listener {

    private lateinit var web: WebView
    private lateinit var page: IwPage
    private lateinit var speech: SpeechInput
    private lateinit var narrator: Narrator

    private lateinit var status: TextView
    private lateinit var transcript: TextView
    private lateinit var mic: ImageButton
    private lateinit var readAloud: ToggleButton

    private var draft = "" // last known text of the action box, as far as voice has touched it
    private var problem: String? = null
    private var waitingForTurn = false
    private var afterSpeech: (() -> Unit)? = null // runs when the current dictation has finished

    private val prefs by lazy { getSharedPreferences("settings", MODE_PRIVATE) }
    private var handsFree: Boolean
        get() = prefs.getBoolean("handsFree", false)
        set(on) = prefs.edit().putBoolean("handsFree", on).apply()

    private val askForMic = registerForActivityResult(RequestPermission()) { granted ->
        if (granted) startListening() else show(getString(R.string.err_mic_permission))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContentView(R.layout.main)
        status = findViewById(R.id.status)
        transcript = findViewById(R.id.transcript)
        mic = findViewById(R.id.mic)
        readAloud = findViewById(R.id.read_aloud)
        web = findViewById(R.id.web)
        page = IwPage(web, this)
        speech = SpeechInput(this, this)
        narrator = Narrator(this)

        fitSystemBars(findViewById(R.id.root))
        mic.setOnClickListener { if (speech.running) speech.stop() else startListening() }
        findViewById<View>(R.id.send).setOnClickListener { whenSpeechIsDone(::send) }
        findViewById<View>(R.id.more).setOnClickListener(::showMenu)
        readAloud.isChecked = prefs.getBoolean("readAloud", false)
        readAloud.setOnCheckedChangeListener { _, on ->
            prefs.edit().putBoolean("readAloud", on).apply()
            if (!on) narrator.stop()
            refresh()
        }
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (web.canGoBack()) web.goBack() else moveTaskToBack(true)
            }
        })

        page.openSite()
        refresh()
    }

    override fun onStop() {
        hush()
        refresh()
        super.onStop()
    }

    override fun onDestroy() {
        hush()
        narrator.shutdown()
        web.destroy()
        super.onDestroy()
    }

    // ---------------------------------------------------------------- dictation

    private fun startListening() {
        narrator.stop()
        problem = null
        when {
            !speech.available -> show(getString(R.string.err_no_recognizer))
            checkSelfPermission(RECORD_AUDIO) != PERMISSION_GRANTED -> askForMic.launch(RECORD_AUDIO)
            else -> {
                speech.start()
                refresh()
            }
        }
    }

    /** Let the words already spoken land in the box before acting on it. */
    private fun whenSpeechIsDone(action: () -> Unit) {
        if (!speech.running) return action()
        afterSpeech = action
        speech.stop()
        refresh()
    }

    override fun onPartial(text: String) {
        problem = null
        transcript.text = text
    }

    override fun onUtterance(text: String) {
        when (val said = interpret(text)) {
            is Utterance.Dictate -> page.insert(said.text, ::onEdited)
            is Utterance.Option -> page.option(said.number, ::onEdited)
            Utterance.Scratch -> page.scratch(::onEdited)
            Utterance.Clear -> page.clear(::onEdited)
            Utterance.StopListening -> speech.stop()
            Utterance.Send -> endSpeechThen(::send)
            Utterance.ReadTurn -> endSpeechThen(::readTurn)
            Utterance.ReadOptions -> endSpeechThen(::readOptions)
        }
        refresh()
    }

    /** For spoken commands: their utterance is already complete, so there is nothing to wait for. */
    private fun endSpeechThen(action: () -> Unit) {
        afterSpeech = action
        speech.cancel()
    }

    override fun onEnded(error: Int?) {
        if (error != null) problem = describe(error)
        val next = afterSpeech
        afterSpeech = null
        next?.invoke()
        refresh()
    }

    private fun onEdited(result: IwPage.Result) {
        if (result.ok) {
            draft = result.text
            problem = null
        } else {
            problem = describe(result.reason)
        }
        refresh()
    }

    private fun send() = page.submit { result ->
        if (result.ok) {
            draft = ""
            waitingForTurn = true
            problem = null
        } else {
            problem = describe(result.reason)
        }
        refresh()
    }

    // ---------------------------------------------------------------- reading aloud

    override fun onTurn(text: String, options: List<String>) {
        waitingForTurn = false
        draft = ""
        val onScreen = lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
        if (onScreen && !speech.running && (readAloud.isChecked || handsFree)) narrate(text, options)
        refresh()
    }

    private fun readTurn() = page.read { story, options ->
        if (story.isBlank()) show(getString(R.string.err_no_story)) else narrate(story, options)
    }

    private fun readOptions() = page.read { _, options ->
        if (options.isEmpty()) show(getString(R.string.err_no_option)) else narrate("", options)
    }

    private fun narrate(story: String, options: List<String>) {
        val spokenOptions = options.mapIndexed { i, option ->
            getString(R.string.spoken_option, i + 1, option.trimEnd('.'))
        }
        narrator.speak((listOf(story) + spokenOptions).joinToString("\n")) { ok ->
            if (!ok) problem = getString(R.string.err_tts) else if (handsFree) startListening()
            refresh()
        }
        problem = null
        refresh()
    }

    /** Stop listening and talking, and forget any action that was waiting for speech to finish. */
    private fun hush() {
        afterSpeech = null
        speech.cancel()
        narrator.stop()
    }

    // ---------------------------------------------------------------- page events

    override fun onPageStarted() {
        hush()
        waitingForTurn = false
        draft = ""
        problem = null
        refresh()
    }

    override fun onLoadFailed() = show(getString(R.string.err_load))

    override fun onRendererGone() = recreate()

    // ---------------------------------------------------------------- panel

    private fun show(message: String) {
        problem = message
        refresh()
    }

    private fun refresh() {
        status.setText(
            when {
                speech.stopping -> R.string.status_finishing
                speech.running -> R.string.status_listening
                narrator.speaking -> R.string.status_reading
                waitingForTurn -> R.string.status_waiting
                draft.isNotEmpty() -> R.string.status_draft
                else -> R.string.status_ready
            },
        )
        transcript.text = problem ?: draft.ifEmpty { getString(R.string.hint_idle) }
        mic.isActivated = speech.running
        mic.contentDescription = getString(if (speech.running) R.string.mic_stop else R.string.mic_start)

        val busy = speech.running || narrator.speaking || (handsFree && waitingForTurn)
        val flag = WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
        if (busy) window.addFlags(flag) else window.clearFlags(flag)
    }

    private fun showMenu(anchor: View) {
        PopupMenu(this, anchor).apply {
            inflate(R.menu.more)
            menu.findItem(R.id.menu_hands_free).isChecked = handsFree
            menu.findItem(R.id.menu_site)
                .setTitle(if (page.showingDemo) R.string.menu_live else R.string.menu_demo)
            setOnMenuItemClickListener { item ->
                when (item.itemId) {
                    R.id.menu_hands_free -> handsFree = !handsFree
                    R.id.menu_read_turn -> whenSpeechIsDone(::readTurn)
                    R.id.menu_help -> showHelp()
                    R.id.menu_site -> if (page.showingDemo) page.openSite() else page.openDemo()
                    R.id.menu_reload -> page.reload()
                }
                refresh()
                true
            }
            show()
        }
    }

    private fun showHelp() {
        AlertDialog.Builder(this)
            .setTitle(R.string.help_title)
            .setMessage(R.string.help_body)
            .setPositiveButton(R.string.close, null)
            .show()
    }

    private fun fitSystemBars(root: View) = root.setOnApplyWindowInsetsListener { view, insets ->
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
            val bars = insets.getInsets(
                WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime(),
            )
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            WindowInsets.CONSUMED
        } else {
            view.onApplyWindowInsets(insets)
        }
    }

    private fun describe(reason: String?) = getString(
        when (reason) {
            null -> R.string.err_no_page
            "dialog" -> R.string.err_dialog
            "empty" -> R.string.err_empty
            "busy" -> R.string.err_busy
            "nothing-to-undo" -> R.string.err_nothing_to_undo
            "changed" -> R.string.err_changed
            "no-option" -> R.string.err_no_option
            else -> R.string.err_no_field
        },
    )

    private fun describe(error: Int) = when (error) {
        SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT, SpeechRecognizer.ERROR_SERVER ->
            getString(R.string.err_speech_network)
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> getString(R.string.err_mic_permission)
        SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED, SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE ->
            getString(R.string.err_speech_language)
        else -> getString(R.string.err_speech_other, error)
    }
}
