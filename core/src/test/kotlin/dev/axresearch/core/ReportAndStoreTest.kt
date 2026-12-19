package dev.axresearch.core

import dev.axresearch.core.json.Json
import dev.axresearch.core.model.SafeText
import dev.axresearch.core.model.WithholdReason
import dev.axresearch.core.reconstruct.Reconstructor
import dev.axresearch.core.report.HtmlReport
import dev.axresearch.core.report.ReportMeta
import dev.axresearch.core.report.TxtReport
import dev.axresearch.core.store.Counters
import dev.axresearch.core.store.DropQueue
import dev.axresearch.core.store.ObservedEventCodec
import dev.axresearch.core.store.Retention
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ReportAndStoreTest {
    private val meta = ReportMeta("sess-1", "app.pkg", "gboard", setOf("ime/x"), 0, 1000, "STOPPED", false, 0)
    private val events = listOf(textEvent("a<b", 0, 3, 0, 1), textEvent("a", 1, 0, 2, 2), textEvent("ak", 1, 1, 0, 3))

    @Test fun `html shows deleted red retained green final text and escapes`() {
        val html = HtmlReport.session(meta, Reconstructor().reconstruct(events))
        assertTrue(html.contains("class=\"del\"") && html.contains("class=\"keep\""))
        assertTrue(html.contains("&lt;b") && !html.contains("a<b"))
        assertTrue(html.contains("<h3>Final text</h3><pre>ak</pre>"))
        assertTrue(html.contains("charset=\"utf-8\"") && !html.contains("http://") && !html.contains("https://"))
    }

    @Test fun `txt export has final text and sinhala round trips`() {
        val rec = Reconstructor().reconstruct(listOf(textEvent("සිංහල 👍", 0, "සිංහල 👍".length, 0, 1)))
        val txt = TxtReport.session(meta, rec)
        assertTrue(txt.contains("FINAL TEXT:\nසිංහල 👍"))
        assertEquals(txt, String(txt.toByteArray(Charsets.UTF_8), Charsets.UTF_8))
    }

    @Test fun `trace replay reproduces the reconstruction from a raw log`() {
        val lines = events.map { ObservedEventCodec.encode(it) }
        val replay = Reconstructor().reconstruct(lines.mapNotNull { ObservedEventCodec.decode(it) })
        assertEquals(Reconstructor().reconstruct(events).nodes.single().finalText, replay.nodes.single().finalText)
        assertEquals("ak", replay.nodes.single().finalText)
    }

    @Test fun `codec never writes withheld text`() {
        val e = textEvent("secret").copy(text = SafeText.Withheld(WithholdReason.AMBIGUOUS), beforeText = SafeText.Withheld(WithholdReason.AMBIGUOUS))
        val line = ObservedEventCodec.encode(e)
        assertFalse(line.contains("secret"))
        val back = ObservedEventCodec.decode(line)
        assertNotNull(back)
        assertEquals(SafeText.Withheld(WithholdReason.AMBIGUOUS), back.text)
    }

    @Test fun `passive records are capped`() {
        val e = textEvent("x".repeat(5000))
        val m = Json.parseObject(ObservedEventCodec.encode(e, 2000))!!
        assertEquals(2000, (m["tx"] as String).length)
        assertEquals(true, m["trunc"])
    }

    @Test fun `queue drops and counts on overflow`() {
        val q = DropQueue<Int>(2)
        assertTrue(q.offer(1)); assertTrue(q.offer(2)); assertFalse(q.offer(3))
        assertEquals(1, q.dropped)
        assertEquals(1, q.poll(10))
    }

    @Test fun `retention expires only past the window`() {
        val today = LocalDate.of(2026, 12, 18)
        assertFalse(Retention.isExpired(LocalDate.of(2025, 12, 18), today, 365))
        assertTrue(Retention.isExpired(LocalDate.of(2025, 12, 17), today, 365))
        assertEquals(LocalDate.of(2026, 1, 2), Retention.dateFromName("2026-01-02_x.html"))
        assertNull(Retention.dateFromName("lifecycle.jsonl"))
    }

    @Test fun `counters record per keyboard evidence and survive json`() {
        val c = Counters()
        events.forEach { c.recordEvent(it) }
        assertEquals(3, c.get("kb.gboard.textChanged"))
        assertEquals(3, c.get("kb.gboard.fromIndexPresent"))
        val c2 = Counters().also { it.load(c.toJson()) }
        assertEquals(3, c2.get("kb.gboard.textChanged"))
    }

    @Test fun `json round trip handles unicode and control characters`() {
        val m = linkedMapOf("a" to "q\"\\\n\tසිං👍", "n" to 5L, "b" to true, "z" to null)
        assertEquals(m, Json.parseObject(Json.encode(m)))
    }

    @Test fun `archive renderers handle lines`() {
        val lines = events.map { ObservedEventCodec.encode(it) } + ObservedEventCodec.lifecycle(5, "service_connected")
        assertTrue(HtmlReport.archive("2026-12-18", lines).contains("4 records"))
        assertTrue(TxtReport.archive("2026-12-18", lines).contains("Records: 4"))
    }
}
