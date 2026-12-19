package dev.axresearch.core.report

import dev.axresearch.core.json.Json
import dev.axresearch.core.json.long
import dev.axresearch.core.json.str
import dev.axresearch.core.reconstruct.Cell
import dev.axresearch.core.reconstruct.Reconstruction
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

data class ReportMeta(
    val sessionId: String,
    val target: String,
    val keyboardLabel: String,
    val imeHints: Set<String>,
    val startedWallMs: Long,
    val endedWallMs: Long,
    val endReason: String,
    val interim: Boolean,
    val droppedEvents: Long,
)

private val tsFmt: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS").withZone(ZoneId.systemDefault())
private fun fmt(ms: Long) = tsFmt.format(Instant.ofEpochMilli(ms))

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

/** Shows invisible characters so a reviewer can see exactly what was typed. */
internal fun visible(s: String): String = s.replace("\n", "⏎").replace("\t", "⇥").replace(" ", "␣")

object HtmlReport {
    private const val CSS = "body{font-family:sans-serif;margin:16px;line-height:1.5}" +
        ".del{color:#c62828;background:#ffebee;text-decoration:line-through}" +
        ".keep{color:#1b5e20;background:#e8f5e9}" +
        "pre{white-space:pre-wrap;word-break:break-word;background:#fafafa;border:1px solid #ddd;padding:8px}" +
        "table{border-collapse:collapse}td,th{border:1px solid #ccc;padding:2px 6px;font-size:13px}" +
        ".timeline{white-space:pre-wrap;word-break:break-word;font-size:18px}"

    fun session(meta: ReportMeta, rec: Reconstruction): String {
        val sb = StringBuilder()
        sb.append("<!DOCTYPE html><html><head><meta charset=\"utf-8\"><title>Capture session ").append(esc(meta.sessionId.take(8)))
            .append("</title><style>").append(CSS).append("</style></head><body>")
        sb.append("<h1>Capture session report").append(if (meta.interim) " (interim)" else "").append("</h1>")
        sb.append("<table>")
        row(sb, "Session", meta.sessionId)
        row(sb, "Target app", meta.target)
        row(sb, "Keyboard (owner label)", meta.keyboardLabel)
        row(sb, "Default IME hint(s)", meta.imeHints.sorted().joinToString(", ").ifEmpty { "unknown" })
        row(sb, "Started", fmt(meta.startedWallMs))
        row(sb, "Ended", fmt(meta.endedWallMs) + " (" + meta.endReason + ")")
        row(sb, "Text events", rec.textEvents.toString())
        row(sb, "Withheld events (sensitive/ambiguous)", rec.withheldEvents.toString())
        row(sb, "Ops from event fields / snapshot diff", "${rec.opsByFields} / ${rec.opsByDiff}")
        row(sb, "Dropped events (queue full)", meta.droppedEvents.toString())
        sb.append("</table>")
        if (rec.nodes.isEmpty()) sb.append("<p>No non-sensitive text-change events were captured for this session.</p>")
        for ((i, n) in rec.nodes.withIndex()) {
            sb.append("<h2>Field ").append(i + 1).append("</h2><p><code>").append(esc(n.nodeKey)).append("</code>")
            if (n.baselineInferred) sb.append(" — field already held text; baseline inferred from the first event")
            sb.append("</p><h3>Typing record <small>(deleted = red, retained = green)</small></h3><div class=\"timeline\">")
            sb.append(timeline(n.cells)).append("</div>")
            sb.append("<h3>Editing sequence</h3><table><tr><th>#</th><th>Time</th><th>Kind</th><th>Index</th><th>Inserted</th><th>Removed</th><th>Source</th></tr>")
            for ((j, op) in n.ops.withIndex()) {
                sb.append("<tr><td>").append(j + 1).append("</td><td>").append(fmt(op.timestampMs)).append("</td><td>").append(op.kind)
                    .append("</td><td>").append(op.index).append("</td><td class=\"keep\">").append(esc(visible(op.inserted)))
                    .append("</td><td class=\"del\">").append(esc(visible(op.removed))).append("</td><td>").append(op.provenance).append("</td></tr>")
            }
            sb.append("</table><h3>Final text</h3><pre>").append(esc(n.finalText)).append("</pre>")
        }
        sb.append("</body></html>")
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

    private fun row(sb: StringBuilder, k: String, v: String) {
        sb.append("<tr><th align=\"left\">").append(esc(k)).append("</th><td>").append(esc(v)).append("</td></tr>")
    }

    fun archive(date: String, lines: List<String>, maxRows: Int = 1500): String {
        val s = ArchiveSummary.of(lines)
        val sb = StringBuilder()
        sb.append("<!DOCTYPE html><html><head><meta charset=\"utf-8\"><title>Diagnostics ").append(esc(date))
            .append("</title><style>").append(CSS).append("</style></head><body><h1>Diagnostic archive ").append(esc(date)).append("</h1>")
        sb.append("<p>").append(s.total).append(" records</p><h2>By event type</h2><table>")
        s.byType.forEach { (k, v) -> row(sb, k, v.toString()) }
        sb.append("</table><h2>By package</h2><table>")
        s.byPackage.entries.sortedByDescending { it.value }.take(50).forEach { (k, v) -> row(sb, k, v.toString()) }
        sb.append("</table><h2>Records (latest ").append(maxRows).append(")</h2><table><tr><th>Time</th><th>Type</th><th>Package</th><th>Class</th><th>Field</th><th>Text</th></tr>")
        for (m in s.records.takeLast(maxRows)) {
            sb.append("<tr><td>").append(fmt(m.long("t") ?: 0)).append("</td><td>").append(esc(m.str("ty").orEmpty()))
                .append("</td><td>").append(esc(m.str("pkg").orEmpty())).append("</td><td>").append(esc(m.str("cls").orEmpty()))
                .append("</td><td>").append(esc(m.str("cl") ?: m.str("msg").orEmpty())).append("</td><td>")
                .append(esc(visible(m.str("tx").orEmpty()))).append("</td></tr>")
        }
        sb.append("</table></body></html>")
        return sb.toString()
    }
}

object TxtReport {
    fun session(meta: ReportMeta, rec: Reconstruction): String {
        val sb = StringBuilder()
        sb.append("CAPTURE SESSION REPORT").append(if (meta.interim) " (interim)" else "").append('\n')
        sb.append("Session: ").append(meta.sessionId).append('\n')
        sb.append("Target: ").append(meta.target).append('\n')
        sb.append("Keyboard (owner label): ").append(meta.keyboardLabel).append('\n')
        sb.append("Default IME hint(s): ").append(meta.imeHints.sorted().joinToString(", ").ifEmpty { "unknown" }).append('\n')
        sb.append("Started: ").append(fmt(meta.startedWallMs)).append('\n')
        sb.append("Ended: ").append(fmt(meta.endedWallMs)).append(" (").append(meta.endReason).append(")\n")
        sb.append("Text events: ").append(rec.textEvents).append(", withheld: ").append(rec.withheldEvents)
            .append(", ops by event fields/snapshot diff: ").append(rec.opsByFields).append('/').append(rec.opsByDiff)
            .append(", dropped: ").append(meta.droppedEvents).append("\n\n")
        for ((i, n) in rec.nodes.withIndex()) {
            sb.append("=== FIELD ").append(i + 1).append(": ").append(n.nodeKey).append(" ===\n")
            sb.append("FINAL TEXT:\n").append(n.finalText).append("\n\n")
            sb.append("EDIT SEQUENCE:\n")
            for ((j, op) in n.ops.withIndex()) {
                sb.append(j + 1).append(". ").append(op.kind).append(" @").append(op.index)
                if (op.inserted.isNotEmpty()) sb.append(" +[").append(visible(op.inserted)).append(']')
                if (op.removed.isNotEmpty()) sb.append(" -[").append(visible(op.removed)).append(']')
                sb.append(" (").append(op.provenance).append(")\n")
            }
            sb.append("\nDELETED CHARACTERS: ")
                .append(n.cells.filter { it.deleted }.joinToString("") { visible(it.text) }.ifEmpty { "(none)" }).append("\n\n")
        }
        if (rec.nodes.isEmpty()) sb.append("No non-sensitive text-change events were captured.\n")
        return sb.toString()
    }

    fun archive(date: String, lines: List<String>, maxRows: Int = 1500): String {
        val s = ArchiveSummary.of(lines)
        val sb = StringBuilder("DIAGNOSTIC ARCHIVE ").append(date).append("\nRecords: ").append(s.total).append("\n\nBY TYPE\n")
        s.byType.forEach { (k, v) -> sb.append("  ").append(k).append(": ").append(v).append('\n') }
        sb.append("\nBY PACKAGE\n")
        s.byPackage.entries.sortedByDescending { it.value }.take(50).forEach { (k, v) -> sb.append("  ").append(k).append(": ").append(v).append('\n') }
        sb.append("\nRECORDS (latest ").append(maxRows).append(")\n")
        for (m in s.records.takeLast(maxRows)) {
            sb.append(fmt(m.long("t") ?: 0)).append(' ').append(m.str("ty")).append(' ').append(m.str("pkg") ?: "").append(' ')
                .append(m.str("cl") ?: m.str("msg") ?: "").append(' ').append(visible(m.str("tx").orEmpty())).append('\n')
        }
        return sb.toString()
    }
}

internal class ArchiveSummary(val total: Int, val byType: Map<String, Int>, val byPackage: Map<String, Int>, val records: List<Map<String, Any?>>) {
    companion object {
        fun of(lines: List<String>): ArchiveSummary {
            val recs = lines.mapNotNull { Json.parseObject(it) }
            val byType = HashMap<String, Int>()
            val byPkg = HashMap<String, Int>()
            for (m in recs) {
                byType.merge(m.str("ty") ?: "?", 1, Int::plus)
                m.str("pkg")?.let { byPkg.merge(it, 1, Int::plus) }
            }
            return ArchiveSummary(recs.size, byType.toSortedMap(), byPkg, recs)
        }
    }
}
