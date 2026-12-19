package dev.axresearch.app.adapter.storage

import dev.axresearch.core.store.Retention
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * AD-6: the single gateway for app-private persistence. UTF-8 JSONL, append-only; all methods are synchronized
 * so there is effectively one writer at a time.
 */
class StorageGateway(root: File) {
    private val diagDir = File(root, "diagnostics").also { it.mkdirs() }
    private val sessionDir = File(root, "sessions").also { it.mkdirs() }
    private val reportDir = File(root, "reports").also { it.mkdirs() }
    private val lifecycleFile = File(root, "lifecycle.jsonl")
    private val countersFile = File(root, "counters.json")
    private val zone: ZoneId get() = ZoneId.systemDefault()
    private val dateFmt = DateTimeFormatter.ISO_LOCAL_DATE

    private var diagDate: String? = null
    private var diagOut: FileOutputStream? = null
    private val sessionOuts = HashMap<String, FileOutputStream>()
    private val closedSessions = HashSet<String>()

    data class Day(val date: String, val diag: File?, val reports: List<File>)
    data class SweepResult(val deleted: Int, val failed: Int)

    fun localDate(ms: Long): String = dateFmt.format(Instant.ofEpochMilli(ms).atZone(zone).toLocalDate())

    @Synchronized
    fun appendDiag(line: String, nowMs: Long) {
        val d = localDate(nowMs)
        if (d != diagDate) {
            diagOut?.close()
            diagOut = FileOutputStream(File(diagDir, "$d.jsonl"), true)
            diagDate = d
        }
        diagOut!!.write((line + "\n").toByteArray(Charsets.UTF_8))
    }

    @Synchronized
    fun appendSession(id: String, line: String) {
        if (id in closedSessions) return // a late event must not recreate a deleted raw log
        val out = sessionOuts.getOrPut(id) { FileOutputStream(File(sessionDir, "$id.jsonl"), true) }
        out.write((line + "\n").toByteArray(Charsets.UTF_8))
    }

    @Synchronized
    fun readSessionLines(id: String): List<String> {
        sessionOuts[id]?.flush()
        val f = File(sessionDir, "$id.jsonl")
        return if (f.exists()) f.readLines(Charsets.UTF_8) else emptyList()
    }

    @Synchronized
    fun closeSession(id: String) {
        sessionOuts.remove(id)?.close()
    }

    @Synchronized
    fun deleteSession(id: String): Boolean {
        closeSession(id)
        closedSessions.add(id)
        val f = File(sessionDir, "$id.jsonl")
        return !f.exists() || secureDelete(f)
    }

    @Synchronized
    fun writeReport(baseName: String, ext: String, content: String): File {
        val f = File(reportDir, "$baseName.$ext")
        f.writeText(content, Charsets.UTF_8)
        return f
    }

    @Synchronized
    fun listReports(limit: Int = 20): List<File> =
        (reportDir.listFiles()?.toList() ?: emptyList()).sortedByDescending { it.name }.take(limit)

    @Synchronized
    fun listDays(): List<Day> {
        val diags = (diagDir.listFiles()?.toList() ?: emptyList()).associateBy { it.name.substringBefore('.') }
        val reports = (reportDir.listFiles()?.toList() ?: emptyList()).groupBy { it.name.take(10) }
        return (diags.keys + reports.keys).filter { Retention.dateFromName(it) != null }.sortedDescending()
            .map { Day(it, diags[it], (reports[it] ?: emptyList()).sortedBy { f -> f.name }) }
    }

    @Synchronized
    fun readDiagLines(date: String): List<String> {
        if (date == diagDate) diagOut?.flush()
        val f = File(diagDir, "$date.jsonl")
        return if (f.exists()) f.readLines(Charsets.UTF_8) else emptyList()
    }

    @Synchronized
    fun tailDiag(date: String, n: Int): List<String> = readDiagLines(date).takeLast(n)

    @Synchronized
    fun readFile(f: File): String = f.readText(Charsets.UTF_8)

    @Synchronized
    fun deleteDay(date: String): Int {
        if (date == diagDate) { diagOut?.close(); diagOut = null; diagDate = null }
        var n = 0
        File(diagDir, "$date.jsonl").takeIf { it.exists() }?.let { if (secureDelete(it)) n++ }
        reportDir.listFiles()?.filter { it.name.startsWith(date) }?.forEach { if (secureDelete(it)) n++ }
        return n
    }

    @Synchronized
    fun deleteFile(f: File): Boolean = secureDelete(f)

    @Synchronized
    fun appendLifecycle(line: String) {
        lifecycleFile.appendText(line + "\n", Charsets.UTF_8)
        val lines = lifecycleFile.readLines(Charsets.UTF_8)
        if (lines.size > 600) lifecycleFile.writeText(lines.takeLast(400).joinToString("\n") + "\n", Charsets.UTF_8)
    }

    @Synchronized
    fun readLifecycle(n: Int): List<String> =
        if (lifecycleFile.exists()) lifecycleFile.readLines(Charsets.UTF_8).takeLast(n) else emptyList()

    @Synchronized
    fun saveCounters(json: String) { countersFile.writeText(json, Charsets.UTF_8) }

    @Synchronized
    fun loadCounters(): String? = if (countersFile.exists()) countersFile.readText(Charsets.UTF_8) else null

    /** FR-19: delete dated archives past retention; orphaned session raw logs older than a day. */
    @Synchronized
    fun sweep(retentionDays: Int, today: LocalDate, activeSessionId: String?): SweepResult {
        var deleted = 0
        var failed = 0
        fun tryDelete(f: File) { if (secureDelete(f)) deleted++ else failed++ }
        for (dir in listOf(diagDir, reportDir)) {
            dir.listFiles()?.forEach { f ->
                val d = Retention.dateFromName(f.name)
                if (d != null && Retention.isExpired(d, today, retentionDays)) tryDelete(f)
            }
        }
        val dayAgo = System.currentTimeMillis() - 24L * 3600 * 1000
        sessionDir.listFiles()?.forEach { f ->
            if (f.nameWithoutExtension != activeSessionId && f.lastModified() < dayAgo) tryDelete(f)
        }
        return SweepResult(deleted, failed)
    }

    @Synchronized
    fun wipeAll(): Int {
        diagOut?.close(); diagOut = null; diagDate = null
        sessionOuts.values.forEach { it.close() }; sessionOuts.clear()
        var n = 0
        for (dir in listOf(diagDir, sessionDir, reportDir)) dir.listFiles()?.forEach { if (secureDelete(it)) n++ }
        for (f in listOf(lifecycleFile, countersFile)) if (f.exists() && secureDelete(f)) n++
        return n
    }

    /** Best-effort: overwrite with zeros, sync, delete. Flash wear-levelling may keep old blocks (documented limitation). */
    private fun secureDelete(f: File): Boolean = try {
        if (f.isFile) {
            RandomAccessFile(f, "rws").use { raf ->
                val len = raf.length()
                val zeros = ByteArray(8192)
                var written = 0L
                raf.seek(0)
                while (written < len) {
                    val n = minOf(zeros.size.toLong(), len - written).toInt()
                    raf.write(zeros, 0, n)
                    written += n
                }
                raf.fd.sync()
            }
        }
        f.delete()
    } catch (_: Exception) {
        false
    }
}
