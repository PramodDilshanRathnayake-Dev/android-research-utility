package dev.axresearch.core.store

import java.time.LocalDate
import java.time.temporal.ChronoUnit

/** Retention rules for dated files (`log-report-yyyy-MM-dd.html`, `debug-yyyy-MM-dd.log`). */
object Retention {
    const val DEFAULT_DAYS = 365
    private val datePattern = Regex("""\d{4}-\d{2}-\d{2}""")

    fun dateFromName(name: String): LocalDate? {
        val m = datePattern.find(name) ?: return null
        return try { LocalDate.parse(m.value) } catch (_: Exception) { null }
    }

    fun isExpired(fileDate: LocalDate, today: LocalDate, retentionDays: Int): Boolean =
        ChronoUnit.DAYS.between(fileDate, today) > retentionDays
}
