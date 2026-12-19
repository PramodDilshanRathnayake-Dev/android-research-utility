package dev.axresearch.core

import dev.axresearch.core.reconstruct.Section
import dev.axresearch.core.reconstruct.SectionTracker
import dev.axresearch.core.report.DailyHtml
import dev.axresearch.core.report.ReportFile
import dev.axresearch.core.store.Counters
import dev.axresearch.core.store.DropQueue
import dev.axresearch.core.store.Retention
import java.time.LocalDate
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ReportAndStoreTest {
    private fun sections(vararg e: dev.axresearch.core.model.ObservedEvent): List<Section> {
        val out = ArrayList<Section>()
        val t = SectionTracker(30_000, { out += it })
        e.forEach { t.onEvent(it) }
        t.flushAll("STOP")
        return out
    }

    @Test fun `section html follows the sheet layout and marks deleted red and retained green`() {
        val s = sections(textEvent("a<b", 0, 3, 0, 1), textEvent("a", 1, 0, 2, 2), textEvent("ak", 1, 1, 0, 3)).single()
        val html = DailyHtml.section(s, ZoneOffset.UTC)
        assertTrue(html.contains("<td>app.pkg</td><td>field1</td><td>gboard</td>"))
        assertTrue(html.contains("Typing text") && html.contains("Final Text"))
        assertTrue(html.contains("class=\"del\"") && html.contains("class=\"keep\""))
        assertTrue(html.contains("&lt;b") && !html.contains("a<b"))
        assertTrue(html.contains("txt keep\">ak</td>"))
        assertFalse(html.contains("Editing sequence"))
        assertTrue(html.contains("<td>3</td></tr>")) // three text events
    }

    @Test fun `field cell shows the peer on a second line and escapes it`() {
        val s = sections(textEvent("hello", 0, 5, 0, 1, peer = "A<b> · +94771234567")).single()
        val html = DailyHtml.section(s, ZoneOffset.UTC)
        assertTrue(html.contains("<td>field1<br><span class=\"peer\">A&lt;b&gt; · +94771234567</span></td>"))
        assertFalse(DailyHtml.section(sections(textEvent("x", 0, 1, 0, 1)).single(), ZoneOffset.UTC).contains("peer\""))
    }

    @Test fun `daily file is valid html at all times and has no external references`() {
        val doc = DailyHtml.header("2026-12-19") + DailyHtml.FOOTER
        assertTrue(doc.contains("charset=\"utf-8\"") && doc.endsWith("</html>\n"))
        assertFalse(doc.contains("http://") || doc.contains("https://") || doc.contains("<script"))
    }

    @Test fun `sinhala and emoji survive rendering`() {
        val t = "සිංහල 👍🏽"
        val s = sections(textEvent(t, 0, t.length, 0, 1)).single()
        val bytes = DailyHtml.section(s).toByteArray(Charsets.UTF_8)
        assertTrue(String(bytes, Charsets.UTF_8).contains(t))
    }

    @Test fun `queue drops and counts on overflow`() {
        val q = DropQueue<Int>(2)
        assertTrue(q.offer(1)); assertTrue(q.offer(2)); assertFalse(q.offer(3))
        assertEquals(1, q.dropped)
        assertEquals(1, q.poll(10))
    }

    @Test fun `retention expires only past the window and reads dates from new file names`() {
        val today = LocalDate.of(2026, 12, 18)
        assertFalse(Retention.isExpired(LocalDate.of(2025, 12, 18), today, 365))
        assertTrue(Retention.isExpired(LocalDate.of(2025, 12, 17), today, 365))
        assertEquals(LocalDate.of(2026, 1, 2), Retention.dateFromName("report-2026-01-02.html"))
        assertEquals(LocalDate.of(2026, 1, 2), Retention.dateFromName("debug-2026-01-02.log"))
        assertNull(Retention.dateFromName("state.json"))
    }

    @Test fun `counters record per keyboard evidence and summarize without text`() {
        val c = Counters()
        listOf(textEvent("a", 0, 1, 0, 1), textEvent("ab", 1, 1, 0, 2)).forEach { c.recordEvent(it) }
        assertEquals(2, c.get("kb.gboard.textChanged"))
        assertEquals(2, c.get("kb.gboard.fromIndexPresent"))
        assertTrue(c.summary().contains("kb.gboard.textChanged=2"))
    }
}

class ReportFileTest {
    private fun section(text: String) = SectionTracker(1000, { }).let {
        val out = ArrayList<Section>()
        val t = SectionTracker(1000, { s -> out += s })
        t.onEvent(textEvent(text, 0, text.length, 0, 1)); t.flushAll("STOP")
        DailyHtml.section(out.single(), ZoneOffset.UTC)
    }

    @Test fun `file from an older build is upgraded to the current colours on the next append`() {
        val f = java.io.File.createTempFile("report-2026-12-19", ".html")
        val old = "<!DOCTYPE html>\n<html><head><meta charset=\"utf-8\"><style>td{border:1px solid #000}</style></head><body>\n<table>\n" +
            "<tr><td>pkg</td><td>field</td></tr>\n<tr><td class=\"lbl\">Typing text</td><td>x</td></tr>\n" + DailyHtml.FOOTER
        f.writeText(old)
        ReportFile.append(f, "2026-12-19", section("new"))
        val html = f.readText()
        assertTrue(html.contains("tr.hd td{background:#e0e0e0}") && html.contains("td.lbl{width:1%;white-space:nowrap;background:#f5f5f5}") && !html.contains("tr.bd"))
        assertTrue(html.contains("<tr class=\"hd\"><td>pkg</td>") && html.contains("<tr><td class=\"lbl\">Typing text"))
        assertEquals(1, Regex("</html>").findAll(html).count())
        val again = f.readText(); ReportFile.append(f, "2026-12-19", section("more"))
        assertEquals(1, Regex("<style>").findAll(f.readText()).count()) // current file is not rewritten again
        assertTrue(f.readText().startsWith(again.substringBefore("</table>")))
        f.delete()
    }

    @Test fun `appends accumulate in one valid file and survive a new process`() {
        val f = java.io.File.createTempFile("report-2026-12-19", ".html")
        f.delete()
        ReportFile.append(f, "2026-12-19", section("one"))
        ReportFile.append(f, "2026-12-19", section("සිංහල 👍"))
        val html = f.readText(Charsets.UTF_8)
        assertEquals(1, Regex("<!DOCTYPE html>").findAll(html).count())
        assertEquals(1, Regex("</html>").findAll(html).count())
        assertTrue(html.endsWith(DailyHtml.FOOTER))
        assertEquals(2, Regex("Final Text").findAll(html).count())
        assertTrue(html.contains("සිංහල 👍") && html.indexOf(">one<") < html.indexOf("සිංහල"))
        f.delete()
    }

    @Test fun `a file whose footer was lost still receives appends`() {
        val f = java.io.File.createTempFile("report-2026-12-20", ".html")
        f.writeText("<html><body><table>", Charsets.UTF_8)
        ReportFile.append(f, "2026-12-20", section("x"))
        assertTrue(f.readText().endsWith(DailyHtml.FOOTER) && f.readText().contains("Final Text"))
        f.delete()
    }
}

class PeerFormatTest {
    @Test fun `phone numbers are told apart from names`() {
        assertTrue(dev.axresearch.core.model.PeerFormat.isPhoneNumber("+94 77 123 4567"))
        assertTrue(dev.axresearch.core.model.PeerFormat.isPhoneNumber("(077) 123-4567"))
        assertFalse(dev.axresearch.core.model.PeerFormat.isPhoneNumber("Amal Perera"))
        assertFalse(dev.axresearch.core.model.PeerFormat.isPhoneNumber("1234"))
    }

    @Test fun `display combines name and numbers`() {
        val f = dev.axresearch.core.model.PeerFormat
        assertEquals("Amal · +9477", f.display("Amal", listOf("+9477", "+9477")))
        assertEquals("Amal", f.display("Amal", emptyList()))
        assertEquals("+9477", f.display(null, listOf("+9477")))
        assertNull(f.display(" ", emptyList()))
        assertNull(f.plausibleTitle("x".repeat(80)))
    }
}
