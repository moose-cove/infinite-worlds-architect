package com.moosecove.iwvoice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeechTest {
    private fun dictated(text: String) = (interpret(text) as Utterance.Dictate).text

    @Test fun commandsMatchDespiteCaseAndPunctuation() {
        assertEquals(Utterance.Send, interpret("Send it."))
        assertEquals(Utterance.Send, interpret(" take  action"))
        assertEquals(Utterance.Scratch, interpret("Scratch that!"))
        assertEquals(Utterance.StopListening, interpret("Stop listening"))
    }

    @Test fun commandWordsInsideASentenceStayStoryText() {
        assertEquals("I send it to the queen", dictated("I send it to the queen"))
        assertEquals("take action against the guards", dictated("take action against the guards"))
        assertEquals("I have no option", dictated("I have no option"))
    }

    @Test fun optionsAcceptWordsDigitsAndHomophones() {
        assertEquals(Utterance.Option(2), interpret("option two"))
        assertEquals(Utterance.Option(2), interpret("Option to"))
        assertEquals(Utterance.Option(3), interpret("Choose option number 3."))
        assertEquals("option trading", dictated("option trading"))
    }

    @Test fun spokenPunctuation() {
        assertEquals(
            "I say, “Who goes there?”",
            dictated("I say comma open quote Who goes there question mark close quote"),
        )
        assertEquals("I wait.", dictated("I wait period"))
        assertEquals("a period of calm", dictated("a period of calm"))
        assertEquals("I wait\n\nThen I run", dictated("I wait new paragraph Then I run"))
    }

    @Test fun speechIsSplitAtSentencesWithinTheLimitAndLosesNothing() {
        assertEquals(
            listOf("One two.", "Three four.", "Five"),
            splitForSpeech("One two. Three four.\n\nFive", 12),
        )
        val long = "x".repeat(25)
        val pieces = splitForSpeech(long, 10)
        assertTrue(pieces.all { it.length <= 10 })
        assertEquals(long, pieces.joinToString(""))
    }
}
