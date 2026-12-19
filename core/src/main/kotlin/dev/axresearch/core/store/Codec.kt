package dev.axresearch.core.store

import dev.axresearch.core.model.ObservedEvent
import dev.axresearch.core.model.SafeText
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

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

/** In-memory event counters (FR-7) and per-keyboard evidence counters (FR-5); summarized into the debug log. */
class Counters {
    private val map = ConcurrentHashMap<String, AtomicLong>()

    fun inc(key: String, n: Long = 1) { map.computeIfAbsent(key) { AtomicLong() }.addAndGet(n) }
    fun get(key: String): Long = map[key]?.get() ?: 0
    fun snapshot(): Map<String, Long> = map.mapValues { it.value.get() }.toSortedMap()

    /** `key=value` pairs, one line; contains ids and counts only, never text. */
    fun summary(): String = snapshot().entries.joinToString(" ") { "${it.key}=${it.value}" }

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
                is SafeText.Withheld -> inc("withheld.${t.reason.name.lowercase()}")
            }
            inc("$kb.ime.${e.imeHint}")
        }
    }
}
