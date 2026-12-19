package dev.axresearch.core.store

import dev.axresearch.core.filter.EventSanitizer
import dev.axresearch.core.json.Json
import dev.axresearch.core.json.bool
import dev.axresearch.core.json.int
import dev.axresearch.core.json.long
import dev.axresearch.core.json.str
import dev.axresearch.core.model.ObservedEvent
import dev.axresearch.core.model.SafeText
import dev.axresearch.core.model.WithholdReason
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/** JSONL codec for [ObservedEvent]. Withheld text has no text field to leak (AD-1). */
object ObservedEventCodec {
    fun encode(e: ObservedEvent, textCapCodePoints: Int = EventSanitizer.HARD_CAP_CODE_POINTS): String {
        val m = LinkedHashMap<String, Any?>()
        m["t"] = e.timestampMs
        m["ty"] = e.type
        m["pkg"] = e.sourcePackage
        m["cls"] = e.className
        m["vid"] = e.viewId
        m["nk"] = e.nodeKey
        m["ed"] = e.editable
        m["cl"] = e.text.fieldClass
        val tx = e.text.clearOrNull()
        if (tx != null) {
            val capped = EventSanitizer.cap(tx, textCapCodePoints)
            m["tx"] = capped
            if (capped.length != tx.length) m["trunc"] = true
        }
        val bt = e.beforeText.clearOrNull()
        if (!bt.isNullOrEmpty()) m["bt"] = EventSanitizer.cap(bt, textCapCodePoints)
        m["fi"] = e.fromIndex
        m["ac"] = e.addedCount
        m["rc"] = e.removedCount
        m["ss"] = e.selStart
        m["se"] = e.selEnd
        m["kb"] = e.keyboardLabel
        m["ime"] = e.imeHint
        return Json.encode(m)
    }

    fun decode(line: String): ObservedEvent? {
        val m = Json.parseObject(line) ?: return null
        val type = m.str("ty") ?: return null
        if (type == "LIFECYCLE") return null
        val cl = m.str("cl") ?: return null
        val text: SafeText
        val before: SafeText
        if (cl == "clear") {
            text = SafeText.Clear(m.str("tx").orEmpty())
            before = SafeText.Clear(m.str("bt").orEmpty())
        } else {
            val reason = WithholdReason.values().firstOrNull { it.name.lowercase() == cl } ?: WithholdReason.AMBIGUOUS
            text = SafeText.Withheld(reason)
            before = SafeText.Withheld(reason)
        }
        return ObservedEvent(
            timestampMs = m.long("t") ?: 0,
            type = type,
            sourcePackage = m.str("pkg") ?: "unknown",
            className = m.str("cls"),
            viewId = m.str("vid"),
            nodeKey = m.str("nk") ?: "unknown",
            editable = m.bool("ed") ?: false,
            text = text,
            beforeText = before,
            fromIndex = m.int("fi") ?: -1,
            addedCount = m.int("ac") ?: -1,
            removedCount = m.int("rc") ?: -1,
            selStart = m.int("ss") ?: -1,
            selEnd = m.int("se") ?: -1,
            keyboardLabel = m.str("kb") ?: "unknown",
            imeHint = m.str("ime") ?: "unknown",
        )
    }

    fun lifecycle(timestampMs: Long, message: String): String =
        Json.encode(linkedMapOf("t" to timestampMs, "ty" to "LIFECYCLE", "msg" to message))
}

/** Bounded queue that drops (and counts) instead of blocking the accessibility callback (AD-3). */
class DropQueue<T : Any>(capacity: Int) {
    private val q = ArrayBlockingQueue<T>(capacity)
    private val droppedCount = AtomicLong()
    val dropped: Long get() = droppedCount.get()
    fun offer(item: T): Boolean {
        val ok = q.offer(item)
        if (!ok) droppedCount.incrementAndGet()
        return ok
    }
    fun poll(timeoutMs: Long): T? = q.poll(timeoutMs, TimeUnit.MILLISECONDS)
    fun size() = q.size
}

/** Persisted event counters (FR-7) and per-keyboard evidence counters (FR-5). */
class Counters {
    private val map = ConcurrentHashMap<String, AtomicLong>()
    @Volatile var dirty = false
        private set

    fun inc(key: String, n: Long = 1) {
        map.computeIfAbsent(key) { AtomicLong() }.addAndGet(n)
        dirty = true
    }

    fun get(key: String): Long = map[key]?.get() ?: 0

    fun snapshot(): Map<String, Long> = map.mapValues { it.value.get() }.toSortedMap()

    fun markClean() { dirty = false }

    fun load(json: String) {
        val m = Json.parseObject(json) ?: return
        for ((k, v) in m) (v as? Number)?.let { map.computeIfAbsent(k) { AtomicLong() }.set(it.toLong()) }
    }

    fun toJson(): String = Json.encode(snapshot())

    fun clear() { map.clear(); dirty = true }

    fun recordEvent(e: ObservedEvent) {
        inc("type.${e.type}")
        inc("pkg.${e.sourcePackage}")
        val kb = "kb.${e.keyboardLabel}"
        inc("$kb.events")
        if (e.type == "TEXT_CHANGED") {
            inc("$kb.textChanged")
            if (e.fromIndex >= 0) inc("$kb.fromIndexPresent")
            if (e.addedCount >= 0) inc("$kb.addedCountPresent")
            if (e.removedCount >= 0) inc("$kb.removedCountPresent")
            if (!e.beforeText.clearOrNull().isNullOrEmpty()) inc("$kb.beforeTextPresent")
            when (val t = e.text) {
                is SafeText.Clear -> if (t.value.isNotEmpty()) inc("$kb.textPopulated")
                is SafeText.Withheld -> inc("$kb.withheld")
            }
            if (e.keyboardLabel != "unknown") inc("$kb.ime.${e.imeHint}")
        }
    }
}
