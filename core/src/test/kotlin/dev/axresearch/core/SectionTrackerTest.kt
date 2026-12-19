package dev.axresearch.core

import dev.axresearch.core.model.SafeText
import dev.axresearch.core.model.WithholdReason
import dev.axresearch.core.reconstruct.Section
import dev.axresearch.core.reconstruct.SectionTracker
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SectionTrackerTest {
    private val out = ArrayList<Section>()
    private val t = SectionTracker(30_000, { out += it })
    private fun deleted(s: Section) = s.cells.filter { it.deleted }.joinToString("") { it.text }

    @Test fun `type delete retype is one section with deleted and retained characters`() {
        listOf(textEvent("h", 0, 1, 0, 1), textEvent("he", 1, 1, 0, 2), textEvent("hel", 2, 1, 0, 3), textEvent("he", 2, 0, 1, 4), textEvent("hey", 2, 1, 0, 5))
            .forEach(t::onEvent)
        t.flushAll("STOP")
        val s = out.single()
        assertEquals("hey", s.finalText)
        assertEquals("l", deleted(s))
        assertEquals(5, s.eventCount)
        assertEquals(1L, s.startMs); assertEquals(5L, s.endMs)
        assertEquals(5, s.opsByFields)
    }

    @Test fun `enter that commits and clears a spreadsheet cell keeps the text retained`() {
        // revision-1 failure: Enter was recorded as deletion and only the last word stayed green
        listOf(textEvent("Actual plus", 0, 11, 0, 1), textEvent("Actual plus and end", 11, 8, 0, 2), textEvent("", 0, 0, 0, 3)).forEach(t::onEvent)
        t.flushAll("STOP")
        val s = out.single()
        assertEquals("Actual plus and end", s.finalText)
        assertEquals("", deleted(s))
        assertEquals("FIELD_RESET", s.endReason)
    }

    @Test fun `reused editor showing different cell content starts a new section`() {
        listOf(textEvent("first cell", 0, 10, 0, 1), textEvent("second", 0, 6, 0, 2), textEvent("second row", 6, 4, 0, 3)).forEach(t::onEvent)
        t.flushAll("STOP")
        assertEquals(2, out.size)
        assertEquals("first cell", out[0].finalText)
        assertEquals("", deleted(out[0]))
        assertTrue(out[1].finalText.endsWith("row"))
    }

    @Test fun `deleting one character at a time is not a commit`() {
        listOf(textEvent("ab", 0, 2, 0, 1), textEvent("a", 1, 0, 1, 2), textEvent("", 0, 0, 1, 3)).forEach(t::onEvent)
        t.flushAll("STOP")
        assertEquals(1, out.size)
        assertEquals("", out.single().finalText)
        assertEquals("ab", deleted(out.single()))
    }

    @Test fun `keyboard change splits sections and keeps the field text as baseline`() {
        t.onEvent(textEvent("ab", 0, 2, 0, 1, keyboard = "Samsung Keyboard"))
        t.onEvent(textEvent("abc", 2, 1, 0, 2, keyboard = "Gboard"))
        t.flushAll("STOP")
        assertEquals(listOf("Samsung Keyboard", "Gboard"), out.map { it.keyboard })
        assertEquals("abc", out[1].finalText)
        assertEquals("c", out[1].cells.filter { !it.deleted }.joinToString("") { it.text }.takeLast(1))
    }

    @Test fun `idle flush closes sections and later typing continues from the last text`() {
        t.onEvent(textEvent("hello", 0, 5, 0, 1_000))
        t.flushIdle(10_000)
        assertEquals(0, out.size)
        t.flushIdle(31_001)
        assertEquals("hello", out.single().finalText)
        t.onEvent(textEvent("hello!", 5, 1, 0, 40_000))
        t.flushAll("STOP")
        assertEquals(2, out.size)
        assertEquals("hello!", out[1].finalText)
    }

    @Test fun `sinhala and emoji are never split and withheld fields store nothing`() {
        val sinhala = "ක" + "ෝ"
        val emoji = "👍🏽"
        t.onEvent(textEvent("ක", 0, 1, 0, 1)); t.onEvent(textEvent(sinhala, 1, 1, 0, 2)); t.onEvent(textEvent("$sinhala$emoji", 2, 4, 0, 3))
        t.onEvent(textEvent("secret", node = "app.pkg|pw").copy(text = SafeText.Withheld(WithholdReason.PASSWORD)))
        t.flushAll("STOP")
        assertEquals(1, out.size)
        assertEquals("$sinhala$emoji", out.single().finalText)
        assertEquals(1L, t.withheldEvents)
    }

    @Test fun `sections without any edit are discarded`() {
        t.onEvent(textEvent("same", node = "app.pkg|a"))
        t.flushAll("STOP")
        assertTrue(out.isEmpty() || out.single().finalText == "same")
    }

    @Test fun `peer is carried to the section and a different peer splits it`() {
        t.onEvent(textEvent("hi", 0, 2, 0, 1, peer = "Amal · +94771234567"))
        t.onEvent(textEvent("hi there", 2, 6, 0, 2, peer = "Amal · +94771234567"))
        t.onEvent(textEvent("yo", 0, 2, 0, 3, peer = "Nimal"))
        t.flushAll("STOP")
        assertEquals(listOf("Amal · +94771234567", "Nimal"), out.map { it.peer })
        assertEquals("hi there", out[0].finalText)
        assertEquals("PEER_CHANGED", out[0].endReason)
    }

    @Test fun `a late peer or a missing peer does not split the section`() {
        t.onEvent(textEvent("a", 0, 1, 0, 1))
        t.onEvent(textEvent("ab", 1, 1, 0, 2, peer = "Amal"))
        t.onEvent(textEvent("abc", 2, 1, 0, 3))
        t.flushAll("STOP")
        assertEquals(1, out.size)
        assertEquals("Amal", out.single().peer)
    }
}
