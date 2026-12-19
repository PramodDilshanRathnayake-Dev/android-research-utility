package dev.axresearch.app.runtime

import dev.axresearch.app.BuildConfig

/** AD-12: the only reader of BuildConfig (compiled from config/ax-research.env). */
object ObserverConfig {
    enum class Level { ERROR, WARN, INFO, DEBUG }

    private fun csv(s: String): Set<String> = s.split(',').map { it.trim() }.filter { it.isNotEmpty() }.toSet()

    val serviceId: String = BuildConfig.AX_SERVICE_ID
    val retentionDays: Int = BuildConfig.AX_RETENTION_DAYS.toInt()
    val sessionTtlMs: Long = BuildConfig.AX_SESSION_TTL_MS
    val targetPackages: Set<String> = csv(BuildConfig.AX_TARGET_PACKAGES)
    val excludePackages: Set<String> = csv(BuildConfig.AX_EXCLUDE_PACKAGES)
    val sectionIdleMs: Long = BuildConfig.AX_SECTION_IDLE_MS
    val queueCapacity: Int = BuildConfig.AX_QUEUE_CAPACITY
    val statsIntervalMs: Long = BuildConfig.AX_STATS_INTERVAL_MS
    val heartbeatIntervalMs: Long = BuildConfig.AX_HEARTBEAT_INTERVAL_MS
    val debugLevel: Level = Level.valueOf(BuildConfig.AX_DEBUG_LEVEL)
    val reportDir: String = BuildConfig.AX_REPORT_DIR
    val logDir: String = BuildConfig.AX_LOG_DIR
    val metaDir: String = BuildConfig.AX_META_DIR
    val maxTextCodePoints: Int = BuildConfig.AX_MAX_TEXT_CODE_POINTS
    val sensitiveFilterOn: Boolean = BuildConfig.AX_SENSITIVE_FILTER_ON

    /** Non-secret, one line: logged at every service start so a log explains the build that produced it. */
    fun describe(): String =
        "serviceId=$serviceId retentionDays=$retentionDays sessionTtlMs=$sessionTtlMs targets=${if (targetPackages.isEmpty()) "ALL" else targetPackages.size.toString()} " +
            "excluded=${excludePackages.size} sectionIdleMs=$sectionIdleMs queue=$queueCapacity statsMs=$statsIntervalMs heartbeatMs=$heartbeatIntervalMs " +
            "level=$debugLevel dirs=$reportDir/$logDir/$metaDir maxText=$maxTextCodePoints sensitiveFilter=${if (sensitiveFilterOn) "ON" else "OFF"} debuggable=${BuildConfig.DEBUG}"

    fun isCaptured(pkg: String, own: String): Boolean =
        pkg != own && pkg !in excludePackages && (targetPackages.isEmpty() || pkg in targetPackages)
}
