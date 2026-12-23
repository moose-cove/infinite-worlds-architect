package com.moosecove.iwvoice

/** What one finished utterance means: a command, or words to type. */
sealed interface Utterance {
    data class Dictate(val text: String) : Utterance
    data class Option(val number: Int) : Utterance
    data object Send : Utterance
    data object Scratch : Utterance
    data object Clear : Utterance
    data object ReadTurn : Utterance
    data object ReadOptions : Utterance
    data object StopListening : Utterance
}

private val COMMANDS: Map<String, Utterance> = buildMap {
    fun add(command: Utterance, vararg phrases: String) = phrases.forEach { put(it, command) }
    add(Utterance.Send, "send", "send it", "send that", "take action", "submit", "submit it")
    add(Utterance.Scratch, "scratch that", "undo that", "delete that")
    add(Utterance.Clear, "clear everything", "clear all", "clear the box")
    add(Utterance.ReadTurn, "read the turn", "read this turn", "read it again", "read that again")
    add(Utterance.ReadOptions, "read the options", "read options", "what are my options")
    add(Utterance.StopListening, "stop listening", "stop dictating", "stop dictation")
}

private val NUMBERS = mapOf(
    "one" to 1, "won" to 1, "two" to 2, "to" to 2, "too" to 2, "three" to 3, "four" to 4,
    "for" to 4, "five" to 5, "six" to 6,
)
private val OPTION = Regex("(?:choose |pick |take )?(?:option|choice) (?:number )?(\\w+)")

/**
 * A command only counts when it is the whole utterance, so "I send it to the queen" and
 * "I had no option" are still dictated as story text.
 */
fun interpret(heard: String): Utterance {
    val words = heard.lowercase().replace(Regex("[^\\p{L}\\p{N}\\s]"), "").trim()
        .replace(Regex("\\s+"), " ")
    COMMANDS[words]?.let { return it }
    OPTION.matchEntire(words)?.let { match ->
        val said = match.groupValues[1]
        (NUMBERS[said] ?: said.toIntOrNull())?.let { return Utterance.Option(it) }
    }
    return Utterance.Dictate(punctuate(heard.trim()))
}

private val SPOKEN_MARKS = listOf(
    Regex("\\s*\\bnew paragraph\\b[.,]?\\s*", RegexOption.IGNORE_CASE) to "\n\n",
    Regex("\\s*\\bnew line\\b[.,]?\\s*", RegexOption.IGNORE_CASE) to "\n",
    Regex("\\bopen quotes?\\b[.,]?\\s*", RegexOption.IGNORE_CASE) to "“",
    Regex("\\s*\\bclose quotes?\\b", RegexOption.IGNORE_CASE) to "”",
    Regex("\\s*\\bquestion mark\\b[.?]?", RegexOption.IGNORE_CASE) to "?",
    Regex("\\s*\\bexclamation (?:mark|point)\\b[.!]?", RegexOption.IGNORE_CASE) to "!",
    Regex("\\s*\\bcomma\\b,?", RegexOption.IGNORE_CASE) to ",",
    // "period" is an ordinary word mid-sentence, so only a final one is punctuation.
    Regex("\\s*\\b(?:period|full stop)\\.?$", RegexOption.IGNORE_CASE) to ".",
)

/** Spoken punctuation, for recognizers that return "comma" as a word. */
fun punctuate(text: String): String =
    SPOKEN_MARKS.fold(text) { acc, (pattern, mark) -> acc.replace(pattern, mark) }

/** Split text into pieces a TTS engine will accept, at sentence ends where possible. */
fun splitForSpeech(text: String, max: Int): List<String> {
    val pieces = mutableListOf<String>()
    for (line in text.lines().map { it.trim() }.filter { it.isNotEmpty() }) {
        var rest = line
        while (rest.length > max) {
            val head = rest.take(max)
            val cut = listOf(head.lastIndexOfAny(charArrayOf('.', '!', '?')) + 1, head.lastIndexOf(' '))
                .firstOrNull { it > 0 } ?: max
            pieces += rest.take(cut).trim()
            rest = rest.drop(cut).trim()
        }
        if (rest.isNotEmpty()) pieces += rest
    }
    return pieces
}
