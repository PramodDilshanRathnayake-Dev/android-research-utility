package dev.axresearch.app.ui

import android.widget.TextView
import dev.axresearch.core.model.Keyboards

class KeyboardSummaryActivity : BaseActivity() {
    override val screenTitle = "Keyboard Compatibility Summary"
    private lateinit var body: TextView

    override fun build() {
        label(
            "Statistics are grouped by the keyboard label you chose when starting a capture session (events outside sessions are 'unknown'). " +
                "'IME hint' is the system default input method at event time, shown beside the label, never merged with it.",
        )
        body = label(mono = true)
    }

    private fun pct(n: Long, d: Long) = if (d == 0L) "n/a" else "${n * 100 / d}%"

    override fun refresh() {
        val c = rt.counters
        val scores = ArrayList<Pair<String, Double>>()
        val sb = StringBuilder()
        for (kb in Keyboards.ALL) {
            val p = "kb.$kb"
            val tc = c.get("$p.textChanged")
            sb.append("== $kb ==\n")
            sb.append("sessions: ${c.get("$p.sessions")}  events: ${c.get("$p.events")}  text-changed: $tc\n")
            if (tc > 0) {
                sb.append("fromIndex present: ${pct(c.get("$p.fromIndexPresent"), tc)}   addedCount: ${pct(c.get("$p.addedCountPresent"), tc)}   removedCount: ${pct(c.get("$p.removedCountPresent"), tc)}\n")
                sb.append("beforeText present: ${pct(c.get("$p.beforeTextPresent"), tc)}   text populated: ${pct(c.get("$p.textPopulated"), tc)}   withheld: ${c.get("$p.withheld")}\n")
                val fields = c.get("$p.opsEventFields"); val diff = c.get("$p.opsSnapshotDiff")
                sb.append("reconstructed ops: ${fields} from event fields, ${diff} from snapshot diff\n")
                val ime = c.snapshot().filterKeys { it.startsWith("$p.ime.") }
                if (ime.isNotEmpty()) sb.append("IME hints: ").append(ime.entries.joinToString { "${it.key.removePrefix("$p.ime.")}×${it.value}" }).append('\n')
                if (kb != Keyboards.UNKNOWN && tc >= 5) {
                    val fieldsScore = (c.get("$p.fromIndexPresent") + c.get("$p.addedCountPresent") + c.get("$p.removedCountPresent") + c.get("$p.textPopulated")).toDouble() / (4.0 * tc)
                    scores += kb to fieldsScore
                }
            }
            sb.append('\n')
        }
        if (scores.size >= 2) {
            val s = scores.sortedByDescending { it.second }
            sb.append("RICHEST event data: ${s.first().first}\nLEAST event data: ${s.last().first}\n(score = share of text-change events exposing fromIndex, addedCount, removedCount and text)")
        } else {
            sb.append("Run labeled capture sessions with at least two keyboards (5+ text events each) for a comparison.")
        }
        body.text = sb.toString()
    }
}
