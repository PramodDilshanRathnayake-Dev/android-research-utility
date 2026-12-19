package dev.axresearch.core.store

import java.time.LocalDate
import java.time.temporal.ChronoUnit

/** Retention rules for dated archive files (names start with yyyy-MM-dd). */
object Retention {
    const val DEFAULT_DAYS = 365
    val PRESETS = listOf(30, 90, 180, 365, 730)

    fun dateFromName(name: String): LocalDate? {
        if (name.length < 10) return null
        return try { LocalDate.parse(name.substring(0, 10)) } catch (_: Exception) { null }
    }

    fun isExpired(fileDate: LocalDate, today: LocalDate, retentionDays: Int): Boolean =
        ChronoUnit.DAYS.between(fileDate, today) > retentionDays
}
