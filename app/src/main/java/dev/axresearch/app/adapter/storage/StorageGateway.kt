package dev.axresearch.app.adapter.storage

import android.content.Context
import dev.axresearch.app.runtime.ObserverConfig
import dev.axresearch.core.report.ReportFile
import dev.axresearch.core.store.Retention
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * AD-6: the single writer (synchronized). Root is /Android/data/<service id> (external app-specific storage);
 * falls back to internal files only if that is unavailable. Never writes to the device root or shared storage.
 */
class StorageGateway(context: Context) {
    val root: File
    val usedFallback: Boolean
    val reportDir: File
    val logDir: File
    val metaDir: File

    init {
        val external = try { context.getExternalFilesDir(null)?.parentFile } catch (_: Exception) { null }
        var chosen: File? = null
        if (external != null) {
            val ok = try {
                File(external, ObserverConfig.reportDir).mkdirs()
                File(external, ObserverConfig.logDir).mkdirs()
                File(external, ObserverConfig.metaDir).mkdirs()
                File(external, ObserverConfig.reportDir).isDirectory && File(external, ObserverConfig.logDir).isDirectory &&
                    File(external, ObserverConfig.metaDir).isDirectory && external.canWrite()
            } catch (_: Exception) { false }
            if (ok) chosen = external
        }
        usedFallback = chosen == null
        root = chosen ?: context.filesDir
        reportDir = File(root, ObserverConfig.reportDir).also { it.mkdirs() }
        logDir = File(root, ObserverConfig.logDir).also { it.mkdirs() }
        metaDir = File(root, ObserverConfig.metaDir).also { it.mkdirs() }
    }

    private val zone: ZoneId get() = ZoneId.systemDefault()
    private val dateFmt = DateTimeFormatter.ISO_LOCAL_DATE
    private var logDate: String? = null
    private var logOut: FileOutputStream? = null

    data class SweepResult(val deleted: Int, val failed: Int)

    fun localDate(ms: Long): String = dateFmt.format(Instant.ofEpochMilli(ms).atZone(zone).toLocalDate())

    fun reportFile(date: String) = File(reportDir, "log-report-$date.html")
    fun logFile(date: String) = File(logDir, "debug-$date.log")

    /** FR-15: appends rows to the day's report, keeping the file valid HTML (see [ReportFile]). */
    @Synchronized
    fun appendSection(date: String, rowsHtml: String) = ReportFile.append(reportFile(date), date, rowsHtml, ObserverConfig.sensitiveFilterOn)

    /** FR-23: one debug log per day, append-only. */
    @Synchronized
    fun appendLog(nowMs: Long, line: String) {
        val d = localDate(nowMs)
        if (d != logDate) {
            logOut?.close()
            logOut = FileOutputStream(logFile(d), true)
            logDate = d
        }
        logOut!!.write((line + "\n").toByteArray(Charsets.UTF_8))
    }

    @Synchronized
    fun writeMeta(name: String, text: String) {
        val f = File(metaDir, name)
        val tmp = File(metaDir, "$name.tmp")
        tmp.writeText(text, Charsets.UTF_8)
        if (!tmp.renameTo(f)) { f.writeText(text, Charsets.UTF_8); tmp.delete() }
    }

    @Synchronized
    fun readMeta(name: String): String? = File(metaDir, name).takeIf { it.exists() }?.readText(Charsets.UTF_8)

    /** FR-19: delete dated reports/logs older than the retention window (never today's files). */
    @Synchronized
    fun sweep(retentionDays: Int, today: LocalDate): SweepResult {
        var deleted = 0
        var failed = 0
        for (dir in listOf(reportDir, logDir)) {
            dir.listFiles()?.forEach { f ->
                val d = Retention.dateFromName(f.name)
                if (d != null && Retention.isExpired(d, today, retentionDays)) {
                    if (f.name == logFile(logDate ?: "").name) { logOut?.close(); logOut = null; logDate = null }
                    if (secureDelete(f)) deleted++ else failed++
                }
            }
        }
        return SweepResult(deleted, failed)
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
