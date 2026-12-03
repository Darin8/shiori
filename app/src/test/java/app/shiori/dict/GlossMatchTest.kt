package app.shiori.dict

import org.junit.Assert.assertEquals
import org.junit.Test

class GlossMatchTest {
    private fun kind(line: String, query: String) = matchGlossLine(line, glossTokens(query)).kind

    @Test fun exactIgnoresLeadingToAndParentheses() {
        assertEquals(MatchKind.EXACT, kind("to eat", "eat"))
        assertEquals(MatchKind.EXACT, kind("eat", "to eat"))
        assertEquals(MatchKind.EXACT, kind("to eat", "to eat"))
        assertEquals(MatchKind.EXACT, kind("cat (esp. the domestic cat, Felis catus)", "cat"))
        assertEquals(MatchKind.EXACT, kind("(of a person) name", "name"))
        assertEquals(MatchKind.EXACT, kind("Cats", "cat"))
        assertEquals(MatchKind.EXACT, kind("dog (Canis (lupus) familiaris)", "dog"))
        assertEquals(MatchKind.EXACT, kind("to live (somewhere", "live"))
    }

    @Test fun wordAndLoose() {
        assertEquals(MatchKind.WORD, kind("to eat out", "eat"))
        assertEquals(MatchKind.EXACT, kind("to eat out", "eat out"))
        assertEquals(MatchKind.WORD, kind("to eat out loudly", "eat out"))
        assertEquals(MatchKind.WORD, kind("domestic cat", "cat"))
        assertEquals(MatchKind.WORD, kind("cat (esp. the domestic cat, Felis catus)", "domestic cat"))
        assertEquals(MatchKind.LOOSE, kind("to eat raw fish", "fish eat"))
        assertEquals(MatchKind.PREFIX, kind("catalog", "cat"))
        assertEquals(MatchKind.PREFIX, kind("to eat", "dog"))
    }

    @Test fun toIsKeptWhenItIsTheOnlyWord() {
        assertEquals(MatchKind.EXACT, kind("to", "to"))
        assertEquals(listOf("eat"), glossTokens("to eat"))
        assertEquals(listOf("to"), glossTokens("to"))
    }

    @Test fun matchingLineLengthIgnoresNotes() {
        assertEquals(3, matchGlossLine("to eat", glossTokens("eat")).length)
        assertEquals(3, matchGlossLine("eat (food)", glossTokens("eat")).length)
    }

    @Test fun stemming() {
        assertEquals("cat", stemWord("cats"))
        assertEquals("berry", stemWord("berries"))
        assertEquals("box", stemWord("boxes"))
        assertEquals("glass", stemWord("glass"))
        assertEquals("bus", stemWord("bus"))
    }

    @Test fun glossLevelsFollowThePositionInTheEntry() {
        assertEquals(0, glossLevel(MatchKind.EXACT, 1, 0))
        assertEquals(1, glossLevel(MatchKind.EXACT, 1, 3))
        assertEquals(2, glossLevel(MatchKind.EXACT, 3, 0))
        assertEquals(3, glossLevel(MatchKind.EXACT, 4, 0))
        assertEquals(4, glossLevel(MatchKind.WORD, 1, 0))
        assertEquals(5, glossLevel(MatchKind.WORD, 2, 0))
        assertEquals(6, glossLevel(MatchKind.LOOSE, 1, 0))
        assertEquals(7, glossLevel(MatchKind.PREFIX, 1, 0))
    }
}
