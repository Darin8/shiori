package app.shiori.dict

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RecommendedDictionariesTest {
    private fun rec(identity: String) = RECOMMENDED_DICTIONARIES.first { it.identity == identity }

    @Test fun `order and identities`() {
        assertEquals(listOf("Jitendex.org", "JMdict", "JMnedict", "Jiten", "Kanjium Pitch Accents", "KANJIDIC", "KanjiVG"), RECOMMENDED_DICTIONARIES.map { it.identity })
    }

    @Test fun `dated titles match their dictionary`() {
        assertTrue(rec("Jitendex.org").matchesInstalled("Jitendex.org [2026-10-03]"))
        assertTrue(rec("JMdict").matchesInstalled("JMdict [2026-12-01]"))
        assertTrue(rec("JMnedict").matchesInstalled("JMnedict [2026-11-30]"))
        assertTrue(rec("Jiten").matchesInstalled("Jiten"))
    }

    @Test fun `JMdict and JMnedict do not match each other`() {
        assertFalse(rec("JMdict").matchesInstalled("JMnedict [2026-12-01]"))
        assertFalse(rec("JMnedict").matchesInstalled("JMdict [2026-12-01]"))
        assertFalse(rec("JMdict").matchesInstalled("JMdict_forms [2026-12-01]"))
    }

    @Test fun `other dictionaries and case differences do not match`() {
        assertFalse(rec("Jiten").matchesInstalled("JPDB Frequency"))
        assertFalse(rec("Jiten").matchesInstalled("jiten"))
        assertFalse(rec("Jitendex.org").matchesInstalled("Jitendex.org Extra [2026-10-03]"))
    }

    @Test fun `only a trailing stamp is removed`() {
        assertEquals("A [x] B", dictionaryIdentity("A [x] B [2026]"))
        assertEquals("Jitendex.org", dictionaryIdentity("Jitendex.org"))
    }

    @Test fun `installed ones drop out of the list`() {
        assertEquals(7, notInstalled(emptyList()).size)
        assertEquals(
            listOf("JMnedict", "Jiten", "Kanjium Pitch Accents", "KANJIDIC", "KanjiVG"),
            notInstalled(listOf("Jitendex.org [2026-10-03]", "JMdict [2026-12-01]")).map { it.identity },
        )
        assertTrue(notInstalled(listOf("Jitendex.org", "JMdict", "JMnedict", "Jiten", "Kanjium Pitch Accents", "KANJIDIC [2026-343]", "KanjiVG")).isEmpty())
    }

    @Test fun `progress formatting`() {
        assertEquals("12 / 39 MB", formatProgress(12_300_000, 38_200_000))
        assertEquals("0 / 8 MB", formatProgress(0, 8_000_000))
        assertEquals("12 MB", formatProgress(12_300_000, -1))
    }
}
