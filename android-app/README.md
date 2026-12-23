# IW Voice: Android prototype

An unofficial Android app for playing [Infinite Worlds](https://infiniteworlds.app) by voice. It shows the real site in a WebView and adds a panel below it: talk, and your words appear in the action box; say "send it" to play the turn; have each new turn read aloud. It is a sub-project of this repo and not part of the Claude Code plugin.

**Status: prototype.** See [What has been tested](#what-has-been-tested) before relying on it.

## Try it

Needs Android 10 or later, and a speech recognition service (on most phones, *Speech Recognition & Synthesis from Google*).

1. Get `app-debug.apk` onto the phone, open it, and allow installs from that source when asked. Or, with USB debugging on: `adb install -r app-debug.apk`.
2. Start with **⋮ › Open offline demo**. It is a canned three-turn story in the shape of the IW play screen, with no account and no credits, so you can learn the controls safely.
3. **⋮ › Open Infinite Worlds**, sign in with email and password (the login is kept on the phone), and open a game.

| Control | What it does |
|---|---|
| Mic | Starts dictating into the action box, or into whatever text field you tapped last. It keeps listening through pauses. Tap again to stop. |
| Send | Presses **Take action**, after any words still being recognized have landed. **This can use credits.** |
| Read aloud | Reads each new turn and its suggested actions. |
| ⋮ › Hands-free | Reads each turn, then turns the mic on by itself. |

Spoken commands count only when they are the whole utterance, so "I send it to the queen" is still story text: **send it** / **take action**, **option two** (copies a suggestion into the box; does not play it), **scratch that**, **clear everything**, **read the turn**, **read the options**, **stop listening**. Spoken punctuation: comma, question mark, exclamation point, open/close quote, new line, new paragraph.

## Build

Needs JDK 17+ and the Android SDK (platform 36). Opening `android-app/` in Android Studio handles both.

```bash
cd android-app
./gradlew assembleDebug testDebugUnitTest lintDebug   # APK: app/build/outputs/apk/debug/app-debug.apk
node --test web-tests/*.test.js                       # page bridge, needs Playwright + Chromium
```

Debug APKs are signed with the building machine's own key. An APK built on another machine won't install over an existing one until you uninstall it, which also signs you out. Neither test suite runs in the repo's CI yet.

## How it works

```
mic → SpeechInput (Android SpeechRecognizer) → interpret() ─ command ─→ MainActivity
                                                    └ words → IwPage → iw-bridge.js → IW's textarea
IW page changes → iw-bridge.js "turn" message → IwPage → Narrator (Android TextToSpeech)
```

Everything that knows IW's page is in one file, `app/src/main/assets/iw-bridge.js`. If IW changes its layout and the app stops finding the box, that is the file to fix, along with `assets/demo/index.html`, which the tests use as a stand-in.

### Why a WebView with native speech

- **IW has no public API that we know of,** so the options are the web page or reverse-engineering its private calls. The page is what the probe harness already drives reliably.
- **The browser speech API is not available in an Android WebView** ([Chromium issue 41172064](https://issues.chromium.org/41172064)), so recognition has to be native and the text passed in.
- **Sign-in works in a WebView** because IW uses its own email and password form. Google blocks its sign-in inside WebViews, so a Google-only site would have ruled this out.
- **Cheapest alternative:** Chrome plus the keyboard's own mic button. It already dictates into IW; what this app adds is sending, choosing, undoing and listening without touching the screen.

### What the bridge relies on

From the [probe harness UI map](../probes/harness/README.md) and the play form's layout as the site served it on 2026-12-23:

| Thing | How it is found |
|---|---|
| Action box | first visible `textarea` outside a dialog, while **Take action** is showing (the storyteller guidance box comes second) |
| Suggested actions | buttons with `i.fa-arrow-right` above the action box. **Next turn** has the same icon but sits below it |
| Story | text after the "world - character, Turn N" header, up to the first of Tracked Items, Hidden Tracked Items, Secret Info, the suggestions or the box. The last two panels are spoilers and are never read out |
| Dialog open | `.modal`, or the newer sheets with `role="alertdialog"` / `aria-modal="true"` |
| Turn finished | **Take action** went away or was pressed, then the story changed and stayed the same for three one-second checks with **Take action** back |

### Safety choices

- Nothing plays a turn except **Send**, "send it" and its synonyms, or your own taps on the page. "Option two" only fills the box, like a first tap on a suggestion.
- The bridge is injected only into `infiniteworlds.app` and the bundled demo. Links to other sites open in the browser.
- It never types into password fields, and does not press buttons in pop-ups.
- The app has no server and stores no audio. The phone's speech service does the recognition, and may send audio to its provider (usually Google).

## What has been tested

Tested on 2026-12-23:

- **Page bridge:** 8 tests in Chromium against the demo page, covering typing, undo, options, sending, dialogs, and spotting new turns.
- **Live site:** the bridge loads on the real `infiniteworlds.app` home page and correctly finds no play screen there. The play-screen selectors were checked against the layout the site serves, **but no real turn has been played through the app.** Getting further means accepting IW's terms as a player.
- **App logic:** 15 JVM tests. Ten of them run the real activity in Robolectric with a scripted recognizer and page: dictating, sending mid-phrase, stopping, silence, recognizer failures, and the hands-free loop.
- **On Android 14 (emulator):** the app installs, starts, lays out correctly, opens its menu and reports a failed page load.
- **Not tested:** a real microphone, a real text-to-speech voice, and the bridge inside a real Android WebView. The emulator available had no hardware acceleration, and its WebView crashed on any JavaScript, including a one-line test page without this app's code. The offline demo on a phone covers all three in about a minute.

## Next steps, roughly in order of value

1. Run the offline demo on a phone, then play a few real turns, and fix whatever the bridge gets wrong.
2. Custom vocabulary: bias recognition towards the character names in the current turn (`RecognizerIntent.EXTRA_BIASING_STRINGS`, Android 13+).
3. Handle pop-ups by voice ("okay", "cancel"), which hands-free play currently stops at.
4. Remove the recognizer's start chime between phrases, using segmented sessions (Android 13+) or an on-device Whisper model.
5. Story export downloads and file uploads, which a WebView ignores unless the app implements them.
6. Ask IW's developers whether they mind, before sharing the app with anyone else.
