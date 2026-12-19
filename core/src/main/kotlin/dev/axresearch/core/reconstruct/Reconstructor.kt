package dev.axresearch.core.reconstruct

import dev.axresearch.core.model.EditKind
import dev.axresearch.core.model.EditOp
import dev.axresearch.core.model.EventTypes
import dev.axresearch.core.model.ObservedEvent
import dev.axresearch.core.model.Provenance
import dev.axresearch.core.model.SafeText
import java.text.BreakIterator

/** One Unicode code point of the typing timeline; deleted cells stay so the original sequence is preserved. */
data class Cell(val text: String, val deleted: Boolean)

data class NodeResult(
    val nodeKey: String,
    val sourcePackage: String,
    val cells: List<Cell>,
    val finalText: String,
    val ops: List<EditOp>,
    val baselineInferred: Boolean,
)

data class Reconstruction(
    val nodes: List<NodeResult>,
    val withheldEvents: Int,
    val textEvents: Int,
) {
    val ops: List<EditOp> get() = nodes.flatMap { it.ops }.sortedBy { it.timestampMs }
    val opsByFields: Int get() = ops.count { it.provenance == Provenance.EVENT_FIELDS }
    val opsByDiff: Int get() = ops.count { it.provenance == Provenance.SNAPSHOT_DIFF }
}

object Graphemes {
    fun count(s: String): Int {
        if (s.isEmpty()) return 0
        val it = BreakIterator.getCharacterInstance()
        it.setText(s)
        var n = 0
        while (it.next() != BreakIterator.DONE) n++
        return n
    }
}

/**
 * AD-5: evidence-first reconstruction. Event fields (fromIndex/addedCount/removedCount) are preferred when they
 * reproduce the new text exactly; otherwise a code-point snapshot diff is used. Provenance is recorded per op.
 */
class Reconstructor {
    fun reconstruct(events: List<ObservedEvent>): Reconstruction {
        val states = LinkedHashMap<String, NodeState>()
        var withheld = 0
        var textEvents = 0
        for (e in events) {
            if (e.type != EventTypes.TEXT_CHANGED) continue
            val t = e.text
            if (t !is SafeText.Clear) { withheld++; continue }
            textEvents++
            states.getOrPut(e.nodeKey) { NodeState(e.nodeKey, e.sourcePackage) }.apply(e, t.value)
        }
        return Reconstruction(states.values.map { it.result() }, withheld, textEvents)
    }

}

internal class Edit(val cpIndex: Int, val removed: String, val inserted: String)

/** Per-field edit state. [seed] (text already in the field when a section starts) is kept as retained baseline. */
internal class NodeState(val key: String, val pkg: String, seed: String? = null) {
        val cells = ArrayList<Cell>()
        val ops = ArrayList<EditOp>()
        var initialized = false
        var baselineInferred = false

        init {
            if (seed != null) {
                initialized = true
                baselineInferred = seed.isNotEmpty()
                seed.codePoints().forEach { cells.add(Cell(String(Character.toChars(it)), false)) }
            }
        }

        fun opsByFields() = ops.count { it.provenance == Provenance.EVENT_FIELDS }
        fun opsByDiff() = ops.count { it.provenance == Provenance.SNAPSHOT_DIFF }

        /**
         * FR-25: true when one event clears >=2 code points, or replaces the whole text with content the event's own
         * fields do not explain (e.g. a spreadsheet editor committed a cell and was reused). Never a deletion.
         */
        fun isCommit(prev: String, newText: String, e: ObservedEvent): Boolean {
            val prevCp = prev.codePointCount(0, prev.length)
            if (prevCp < 2) return false
            if (newText.isEmpty()) return true
            val d = diffEdit(prev, newText)
            val whole = d.cpIndex == 0 && d.removed.codePointCount(0, d.removed.length) == prevCp &&
                d.inserted.codePointCount(0, d.inserted.length) == newText.codePointCount(0, newText.length)
            return whole && fieldsEdit(prev, newText, e) == null
        }

        fun visible(): String = StringBuilder().also { sb -> cells.forEach { if (!it.deleted) sb.append(it.text) } }.toString()

        fun result() = NodeResult(key, pkg, cells.toList(), visible(), ops.toList(), baselineInferred)

        fun apply(e: ObservedEvent, newText: String) {
            if (!initialized) { initialized = true; initBaseline(e, newText) }
            val prev = visible()
            if (prev == newText) return
            var prov = Provenance.EVENT_FIELDS
            var edit = fieldsEdit(prev, newText, e)
            if (edit == null) { prov = Provenance.SNAPSHOT_DIFF; edit = diffEdit(prev, newText) }
            if (edit.removed.isEmpty() && edit.inserted.isEmpty()) return
            val kind = when {
                edit.removed.isEmpty() && edit.inserted == "\n" -> EditKind.NEWLINE
                edit.removed.isEmpty() && Graphemes.count(edit.inserted) >= 3 -> EditKind.BLOCK_INSERT
                edit.removed.isEmpty() -> EditKind.INSERT
                edit.inserted.isEmpty() -> EditKind.DELETE
                else -> EditKind.REPLACE
            }
            ops += EditOp(kind, edit.cpIndex, edit.inserted, edit.removed, e.timestampMs, prov, key)
            applyToCells(edit)
        }

        /** The first event may reveal a field that already held text; assume the unchanged remainder was there. */
        private fun initBaseline(e: ObservedEvent, newText: String) {
            var base = ""
            if (e.fromIndex >= 0 && e.addedCount >= 0 && e.removedCount == 0 &&
                e.fromIndex + e.addedCount <= newText.length && newText.length > e.addedCount &&
                !splitsSurrogate(newText, e.fromIndex) && !splitsSurrogate(newText, e.fromIndex + e.addedCount)
            ) {
                base = newText.substring(0, e.fromIndex) + newText.substring(e.fromIndex + e.addedCount)
                baselineInferred = base.isNotEmpty()
            }
            base.codePoints().forEach { cells.add(Cell(String(Character.toChars(it)), false)) }
        }

        private fun fieldsEdit(prev: String, new: String, e: ObservedEvent): Edit? {
            val from = e.fromIndex
            val a = e.addedCount
            val r = e.removedCount
            if (from < 0 || a < 0 || r < 0) return null
            if (from > prev.length || from + r > prev.length || from + a > new.length) return null
            if (splitsSurrogate(prev, from) || splitsSurrogate(prev, from + r) || splitsSurrogate(new, from) || splitsSurrogate(new, from + a)) return null
            val removed = prev.substring(from, from + r)
            val inserted = new.substring(from, from + a)
            if (prev.substring(0, from) + inserted + prev.substring(from + r) != new) return null
            val trimmed = trim(prev.codePointCount(0, from), removed, inserted)
            return trimmed
        }

        private fun diffEdit(prev: String, new: String): Edit {
            val p = prev.codePoints().toArray()
            val n = new.codePoints().toArray()
            var pre = 0
            while (pre < p.size && pre < n.size && p[pre] == n[pre]) pre++
            var suf = 0
            while (suf < p.size - pre && suf < n.size - pre && p[p.size - 1 - suf] == n[n.size - 1 - suf]) suf++
            fun str(a: IntArray, from: Int, to: Int) = String(a, from, to - from)
            return Edit(pre, str(p, pre, p.size - suf), str(n, pre, n.size - suf))
        }

        private fun trim(cpIndex: Int, removed: String, inserted: String): Edit {
            val r = removed.codePoints().toArray()
            val i = inserted.codePoints().toArray()
            var pre = 0
            while (pre < r.size && pre < i.size && r[pre] == i[pre]) pre++
            var suf = 0
            while (suf < r.size - pre && suf < i.size - pre && r[r.size - 1 - suf] == i[i.size - 1 - suf]) suf++
            return Edit(cpIndex + pre, String(r, pre, r.size - pre - suf), String(i, pre, i.size - pre - suf))
        }

        private fun splitsSurrogate(s: String, idx: Int) =
            idx > 0 && idx < s.length && Character.isHighSurrogate(s[idx - 1]) && Character.isLowSurrogate(s[idx])

        private fun cellIndexOfVisible(v: Int): Int {
            var seen = 0
            for ((idx, c) in cells.withIndex()) {
                if (c.deleted) continue
                if (seen == v) return idx
                seen++
            }
            return cells.size
        }

        private fun applyToCells(edit: Edit) {
            val removedCount = edit.removed.codePointCount(0, edit.removed.length)
            var cellIdx = cellIndexOfVisible(edit.cpIndex)
            var remaining = removedCount
            var k = cellIdx
            while (remaining > 0 && k < cells.size) {
                if (!cells[k].deleted) { cells[k] = cells[k].copy(deleted = true); remaining-- }
                k++
            }
            // Insert before the first retained cell after the deleted run so typing reads chronologically.
            val insertAt = if (removedCount > 0) k else cellIdx
            val newCells = edit.inserted.codePoints().toArray().map { Cell(String(Character.toChars(it)), false) }
            cells.addAll(insertAt, newCells)
        }
    }

/** One closed editing episode: one field, one keyboard, one app (the unit of the daily HTML report). */
data class Section(
    val pkg: String,
    val field: String,
    val keyboard: String,
    val imeHint: String,
    val startMs: Long,
    val endMs: Long,
    val eventCount: Int,
    val cells: List<Cell>,
    val finalText: String,
    val opsByFields: Int,
    val opsByDiff: Int,
    val endReason: String,
    val baselineInferred: Boolean,
    val peer: String? = null,
)

/**
 * AD-5: live reconstruction. One open section per field node; a section closes on idle, keyboard change, field
 * commit/reset (FR-25), withheld field, or [flushAll]. Sections without edits are discarded.
 */
class SectionTracker(
    private val idleMs: Long,
    private val onClose: (Section) -> Unit,
    private val trace: (String) -> Unit = {},
) {
    private class Open(val e: ObservedEvent, val state: NodeState) {
        var peer: String? = e.peer
        var lastMs = e.timestampMs
        var count = 0
    }

    private val open = LinkedHashMap<String, Open>()
    private val lastText = HashMap<String, String>()
    var textEvents = 0L
        private set
    var withheldEvents = 0L
        private set
    var sectionsClosed = 0L
        private set
    val openCount: Int get() = open.size

    fun onEvent(e: ObservedEvent) {
        if (e.type != EventTypes.TEXT_CHANGED) return
        val key = e.nodeKey
        val text = (e.text as? SafeText.Clear)?.value
        if (text == null) {
            withheldEvents++
            open[key]?.let { close(it, "WITHHELD_FIELD") }
            lastText.remove(key)
            return
        }
        textEvents++
        var o = open[key]
        if (o != null && o.e.keyboardLabel != e.keyboardLabel) { close(o, "KEYBOARD_CHANGED"); o = null }
        if (o != null && e.peer != null) {
            if (o.peer == null) o.peer = e.peer
            else if (o.peer != e.peer) { close(o, "PEER_CHANGED"); lastText.remove(key); o = null } // another conversation
        }
        if (o != null) {
            val prev = o.state.visible()
            if (prev != text && o.state.isCommit(prev, text, e)) {
                close(o, "FIELD_RESET")
                lastText[key] = text
                if (text.isNotEmpty()) {
                    val n = Open(e, NodeState(key, e.sourcePackage, text))
                    n.count = 1
                    open[key] = n
                }
                return
            }
        }
        if (o == null) {
            o = Open(e, NodeState(key, e.sourcePackage, lastText[key]))
            open[key] = o
        }
        o.state.apply(e, text)
        o.count++
        o.lastMs = e.timestampMs
        lastText[key] = o.state.visible()
    }

    fun flushIdle(nowMs: Long) {
        open.values.filter { nowMs - it.lastMs >= idleMs }.forEach { close(it, "IDLE") }
    }

    fun flushAll(reason: String) {
        open.values.toList().forEach { close(it, reason) }
    }

    private fun close(o: Open, reason: String) {
        open.remove(o.e.nodeKey)
        val st = o.state
        lastText[o.e.nodeKey] = st.visible()
        if (st.ops.isEmpty()) { trace("section_discarded field=${o.e.nodeKey.substringAfter('|')} reason=$reason (no edits)"); return }
        sectionsClosed++
        onClose(
            Section(
                pkg = o.e.sourcePackage, field = o.e.nodeKey.substringAfter('|'), keyboard = o.e.keyboardLabel, imeHint = o.e.imeHint,
                startMs = o.e.timestampMs, endMs = o.lastMs, eventCount = o.count, cells = st.cells.toList(), finalText = st.visible(),
                opsByFields = st.opsByFields(), opsByDiff = st.opsByDiff(), endReason = reason, baselineInferred = st.baselineInferred, peer = o.peer,
            ),
        )
    }
}
