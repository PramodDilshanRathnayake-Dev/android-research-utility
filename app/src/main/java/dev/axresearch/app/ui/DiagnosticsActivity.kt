package dev.axresearch.app.ui

import android.widget.TextView
import dev.axresearch.core.json.Json
import dev.axresearch.core.json.long
import dev.axresearch.core.json.str

class DiagnosticsActivity : BaseActivity() {
    override val screenTitle = "Application Event Diagnostics"
    private var pkgFilter: String? = null
    private var typeFilter: String? = null
    private lateinit var summary: TextView
    private lateinit var records: TextView

    override fun build() {
        label("Counts are persisted across restarts. Records below are the latest persisted events for today.")
        button("Filter by package…") {
            val pkgs = rt.counters.snapshot().keys.filter { it.startsWith("pkg.") }.map { it.removePrefix("pkg.") }
            choose("Package", listOf("(all)") + pkgs) { pkgFilter = if (it == 0) null else pkgs[it - 1]; refresh() }
        }
        button("Filter by event type…") {
            val types = rt.counters.snapshot().keys.filter { it.startsWith("type.") }.map { it.removePrefix("type.") }
            choose("Event type", listOf("(all)") + types) { typeFilter = if (it == 0) null else types[it - 1]; refresh() }
        }
        summary = label(mono = true)
        heading("Recent records")
        records = label(mono = true)
    }

    override fun refresh() {
        val snap = rt.counters.snapshot()
        val byType = snap.filterKeys { it.startsWith("type.") && (typeFilter == null || it == "type.$typeFilter") }
        val byPkg = snap.filterKeys { it.startsWith("pkg.") && (pkgFilter == null || it == "pkg.$pkgFilter") }
        summary.text = buildString {
            append("Filter: package=${pkgFilter ?: "all"} type=${typeFilter ?: "all"}\n")
            append("dropped=${snap["dropped"] ?: 0}  workerErrors=${snap["workerErrors"] ?: 0}  snapshotErrors=${snap["snapshotErrors"] ?: 0}\n\nBY TYPE\n")
            byType.forEach { (k, v) -> append("  ${k.removePrefix("type.")}: $v\n") }
            append("\nBY PACKAGE (top 25)\n")
            byPkg.entries.sortedByDescending { it.value }.take(25).forEach { (k, v) -> append("  ${k.removePrefix("pkg.")}: $v\n") }
        }
        val today = rt.gateway.localDate(System.currentTimeMillis())
        val lines = rt.gateway.tailDiag(today, 400).mapNotNull { Json.parseObject(it) }
            .filter { (pkgFilter == null || it.str("pkg") == pkgFilter) && (typeFilter == null || it.str("ty") == typeFilter) }
            .takeLast(60).reversed()
        records.text = lines.joinToString("\n") { m ->
            val tx = (m.str("tx") ?: "").replace("\n", "⏎").take(50)
            "${clock(m.long("t") ?: 0).takeLast(8)} ${m.str("ty")} ${m.str("pkg")} [${m.str("cl")}] $tx"
        }.ifEmpty { "(no records yet)" }
    }
}
