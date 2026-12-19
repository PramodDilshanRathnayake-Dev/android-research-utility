package dev.axresearch.app.runtime

import dev.axresearch.app.adapter.storage.StorageGateway
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.concurrent.atomic.AtomicLong

/** AD-13: logs/debug-<date>.log. Never throws, never logs user text (ids, counts, classes, reasons only). */
class DebugLog(private val gateway: StorageGateway, private val min: ObserverConfig.Level) {
    private val fmt = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS").withZone(ZoneId.systemDefault())
    val failures = AtomicLong()

    fun e(tag: String, msg: String, t: Throwable? = null) = write(ObserverConfig.Level.ERROR, tag, msg, t)
    fun w(tag: String, msg: String, t: Throwable? = null) = write(ObserverConfig.Level.WARN, tag, msg, t)
    fun i(tag: String, msg: String) = write(ObserverConfig.Level.INFO, tag, msg, null)
    fun d(tag: String, msg: String) = write(ObserverConfig.Level.DEBUG, tag, msg, null)

    private fun write(level: ObserverConfig.Level, tag: String, msg: String, t: Throwable?) {
        if (level.ordinal > min.ordinal) return
        try {
            val now = System.currentTimeMillis()
            val sb = StringBuilder(fmt.format(Instant.ofEpochMilli(now))).append(' ').append(level.name.padEnd(5)).append(" [")
                .append(tag).append("] ").append(msg.replace('\n', ' '))
            if (t != null) {
                sb.append(" | ").append(t.javaClass.name)
                t.stackTrace.take(10).forEach { sb.append(" <- ").append(it.className.substringAfterLast('.')).append('.').append(it.methodName).append(':').append(it.lineNumber) }
            }
            gateway.appendLog(now, sb.toString())
        } catch (_: Throwable) {
            failures.incrementAndGet()
        }
    }
}
