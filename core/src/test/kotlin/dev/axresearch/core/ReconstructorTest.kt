package dev.axresearch.core

import dev.axresearch.core.model.EditKind
import dev.axresearch.core.model.Provenance
import dev.axresearch.core.model.SafeText
import dev.axresearch.core.model.WithholdReason
import dev.axresearch.core.reconstruct.Reconstructor
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ReconstructorTest {
    private val r = Reconstructor()

    @Test fun `type delete retype uses event fields`() {
        val rec = r.reconstruct(
            listOf(
                textEvent("h", 0, 1, 0, 1),
                textEvent("he", 1, 1, 0, 2),
                textEvent("hel", 2, 1, 0, 3),
                textEvent("he", 2, 0, 1, 4),
                textEvent("hey", 2, 1, 0, 5),
            ),
        )
        val n = rec.nodes.single()
        assertEquals("hey", n.finalText)
        assertEquals(5, n.ops.size)
        assertTrue(n.ops.all { it.provenance == Provenance.EVENT_FIELDS })
        assertEquals(EditKind.DELETE, n.ops[3].kind)
        assertEquals("l", n.cells.filter { it.deleted }.joinToString("") { it.text })
        assertEquals("hel" + "y", n.cells.joinToString("") { it.text }) // original sequence preserved incl. deleted
    }

    @Test fun `missing fields fall back to snapshot diff`() {
        val rec = r.reconstruct(listOf(textEvent("ab", ts = 1), textEvent("abc", ts = 2), textEvent("ac", ts = 3)))
        val n = rec.nodes.single()
        assertEquals("ac", n.finalText)
        assertTrue(n.ops.all { it.provenance == Provenance.SNAPSHOT_DIFF })
        assertEquals("b", n.cells.filter { it.deleted }.joinToString("") { it.text })
    }

    @Test fun `inconsistent fields are rejected in favour of the diff`() {
        val rec = r.reconstruct(listOf(textEvent("abc", 0, 1, 0, 1), textEvent("abcd", 0, 1, 0, 2)))
        val ops = rec.nodes.single().ops
        assertEquals(Provenance.SNAPSHOT_DIFF, ops.last().provenance)
        assertEquals("abcd", rec.nodes.single().finalText)
    }

    @Test fun `replacement by autocorrect is a replace op`() {
        val rec = r.reconstruct(listOf(textEvent("teh", ts = 1), textEvent("the", 0, 3, 3, 2)))
        val op = rec.nodes.single().ops.last()
        assertEquals(EditKind.REPLACE, op.kind)
        assertEquals("the", rec.nodes.single().finalText)
    }

    @Test fun `sinhala sequences and emoji are never split`() {
        val sinhala = "ක" + "ෝ" // letter + vowel sign (2 code points)
        val emoji = "👍🏽" // 2 code points, 4 UTF-16 units
        val rec = r.reconstruct(listOf(textEvent("ක", 0, 1, 0, 1), textEvent(sinhala, 1, 1, 0, 2), textEvent("$sinhala$emoji", 2, 4, 0, 3)))
        val n = rec.nodes.single()
        assertEquals("$sinhala$emoji", n.finalText)
        assertEquals(sinhala + emoji, n.cells.joinToString("") { it.text })
        assertEquals(emoji, n.ops.last().inserted)
    }

    @Test fun `deleting an emoji by surrogate unit falls back safely`() {
        val rec = r.reconstruct(listOf(textEvent("a👍", 0, 3, 0, 1), textEvent("a", 1, 0, 2, 2)))
        assertEquals("a", rec.nodes.single().finalText)
        assertEquals("👍", rec.nodes.single().cells.filter { it.deleted }.joinToString("") { it.text })
    }

    @Test fun `enter key and block insert are observed`() {
        val rec = r.reconstruct(listOf(textEvent("ab", 0, 2, 0, 1), textEvent("ab\n", 2, 1, 0, 2), textEvent("ab\npasted text", 3, 11, 0, 3)))
        val kinds = rec.nodes.single().ops.map { it.kind }
        assertEquals(listOf(EditKind.INSERT, EditKind.NEWLINE, EditKind.BLOCK_INSERT), kinds)
    }

    @Test fun `first event on a field that already had text infers a baseline`() {
        val rec = r.reconstruct(listOf(textEvent("hello!", 5, 1, 0, 1)))
        val n = rec.nodes.single()
        assertTrue(n.baselineInferred)
        assertEquals(1, n.ops.size)
        assertEquals("!", n.ops[0].inserted)
        assertEquals("hello!", n.finalText)
    }

    @Test fun `withheld text is skipped and counted`() {
        val withheld = textEvent("x").copy(text = SafeText.Withheld(WithholdReason.PASSWORD))
        val rec = r.reconstruct(listOf(withheld, textEvent("ok", 0, 2, 0, 2)))
        assertEquals(1, rec.withheldEvents)
        assertEquals("ok", rec.nodes.single().finalText)
    }

    @Test fun `separate fields are tracked separately`() {
        val rec = r.reconstruct(listOf(textEvent("a", 0, 1, 0, 1, node = "p|1"), textEvent("b", 0, 1, 0, 2, node = "p|2")))
        assertEquals(listOf("a", "b"), rec.nodes.map { it.finalText })
    }
}
