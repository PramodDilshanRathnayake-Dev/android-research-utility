package dev.axresearch.core.report

import dev.axresearch.core.reconstruct.Cell
import dev.axresearch.core.reconstruct.Section
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val tsFmt: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS")

internal fun esc(s: String): String {
    val sb = StringBuilder(s.length + 16)
    for (c in s) when (c) {
        '&' -> sb.append("&amp;")
        '<' -> sb.append("&lt;")
        '>' -> sb.append("&gt;")
        '"' -> sb.append("&quot;")
        '\'' -> sb.append("&#39;")
        else -> sb.append(c)
    }
    return sb.toString()
}

/**
 * FR-15: the daily HTML log report. [header] starts a day's file; [section] rows are appended before [FOOTER]
 * (the writer rewrites the footer on each append, so the file is always valid HTML). Layout follows the owner's sheet:
 * a header row (app, field, keyboard, start, end, event count), then "Typing text" and "Final Text" rows.
 */
object DailyHtml {
    const val FOOTER = "</table>\n</body></html>\n"

    const val CSS_MARK = "tr.hd td{background:#e0e0e0}"
    private const val CSS = "body{font-family:sans-serif;margin:12px}" +
        "table{border-collapse:collapse;width:100%}td{border:1px solid #000;padding:3px 6px;vertical-align:top;font-size:15px}" +
        "tr.hd td{background:#e0e0e0}tr.bd td{background:#f5f5f5}td.lbl{width:1%;white-space:nowrap}.txt{white-space:pre-wrap;word-break:break-word}" +
        ".peer{font-size:13px;color:#555}.del{color:#d32f2f;text-decoration:line-through}.keep{color:#2e7d32}"

    /**
     * Brings a report file written by an older build up to the current look: swaps in the current stylesheet and adds the
     * header/body row classes to old rows. Returns null when the file is already current. Report text is HTML-escaped,
     * so a literal `<tr>` only ever appears as markup.
     */
    fun upgrade(html: String): String? {
        val a = html.indexOf("<style>")
        val b = html.indexOf("</style>")
        if (a < 0 || b < a || html.substring(a + 7, b) == CSS) return null
        return (html.substring(0, a + 7) + CSS + html.substring(b))
            .replace("<tr><td class=\"lbl\">", "<tr class=\"bd\"><td class=\"lbl\">")
            .replace("<tr><td>", "<tr class=\"hd\"><td>")
    }

    fun header(date: String, filterOn: Boolean = true): String =
        "<!DOCTYPE html>\n<html><head><meta charset=\"utf-8\"><title>report-" + esc(date) + "</title><style>" + CSS +
            "</style></head><body>\n<h2>log report " + esc(date) + " &mdash; typing text: <span class=\"keep\">retained</span> / " +
            "<span class=\"del\">deleted</span></h2>\n" +
            (if (filterOn) "" else "<p class=\"del\"><b>SENSITIVE FILTER OFF (research build): password-like fields may appear below in clear text.</b></p>\n") +
            "<table>\n"

    fun section(s: Section, zone: ZoneId = ZoneId.systemDefault()): String {
        fun t(ms: Long) = tsFmt.format(Instant.ofEpochMilli(ms).atZone(zone))
        val sb = StringBuilder()
        sb.append("<tr class=\"hd\"><td>").append(esc(s.pkg)).append("</td><td>").append(esc(s.field))
            .append(if (s.peer.isNullOrBlank()) "" else "<br><span class=\"peer\">" + esc(s.peer) + "</span>").append("</td><td>").append(esc(s.keyboard))
            .append("</td><td>").append(t(s.startMs)).append("</td><td>").append(t(s.endMs)).append("</td><td>").append(s.eventCount).append("</td></tr>\n")
        sb.append("<tr class=\"bd\"><td class=\"lbl\">Typing text</td><td colspan=\"5\" class=\"txt\">").append(timeline(s.cells)).append("</td></tr>\n")
        sb.append("<tr class=\"bd\"><td class=\"lbl\">Final Text</td><td colspan=\"5\" class=\"txt keep\">").append(esc(s.finalText)).append("</td></tr>\n")
        return sb.toString()
    }

    /** Merges consecutive cells with the same status into one span so combining marks are not split needlessly. */
    internal fun timeline(cells: List<Cell>): String {
        val sb = StringBuilder()
        var i = 0
        while (i < cells.size) {
            val del = cells[i].deleted
            val run = StringBuilder()
            while (i < cells.size && cells[i].deleted == del) { run.append(cells[i].text); i++ }
            sb.append("<span class=\"").append(if (del) "del" else "keep").append("\">").append(esc(run.toString())).append("</span>")
        }
        return sb.toString()
    }
}
