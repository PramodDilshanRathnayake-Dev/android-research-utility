package dev.axresearch.app.runtime

import android.app.Application
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import dev.axresearch.app.adapter.ime.ImeResolver
import dev.axresearch.app.adapter.service.ObserverService
import dev.axresearch.app.adapter.storage.StorageGateway
import dev.axresearch.core.filter.EventSanitizer
import dev.axresearch.core.model.EventTypes
import dev.axresearch.core.model.RawEvent
import dev.axresearch.core.reconstruct.Section
import dev.axresearch.core.reconstruct.SectionTracker
import dev.axresearch.core.report.DailyHtml
import dev.axresearch.core.store.Counters
import dev.axresearch.core.store.DropQueue
import java.time.LocalDate
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/**
 * Single in-process wiring object. Router: queue -> filter -> counters + section tracker -> daily HTML report.
 * The "run" (session) is implicit: service connect -> service unbind (or TTL rollover when configured).
 */
class ObserverRuntime(private val app: Application) {
    val gateway = StorageGateway(app)
    val log = DebugLog(gateway, ObserverConfig.debugLevel)
    val counters = Counters()
    val queue = DropQueue<RawEvent>(ObserverConfig.queueCapacity)
    private val ime = ImeResolver(app)
    private val peers = PeerResolver(app, log)
    private val trackerLock = Any()
    private val tracker = SectionTracker(ObserverConfig.sectionIdleMs, ::writeSection) { log.d("section", it) }
    private val control = Executors.newSingleThreadExecutor()

    @Volatile private var service: ObserverService? = null
    @Volatile private var runId = "none"
    @Volatile private var runStartMono = 0L
    @Volatile private var runStartWall = 0L
    @Volatile private var lastEventMs = 0L
    private var lastDropped = 0L
    private var lastStats = 0L
    private var lastHeartbeat = 0L
    private var lastSweepDay: LocalDate? = null
    private val workerErrors = AtomicInteger()
    private var sinceStatsEvents = 0L

    init {
        log.i("process", "start pid=${android.os.Process.myPid()} v=${versionName()} android=${Build.VERSION.RELEASE}/api${Build.VERSION.SDK_INT} device=${Build.MANUFACTURER}/${Build.MODEL}")
        log.i("config", ObserverConfig.describe())
        if (!ObserverConfig.sensitiveFilterOn) log.w("config", "SENSITIVE FILTER IS OFF (AX_SENSITIVE_FILTER=OFF): password/auth/payment fields are being written to reports in clear text")
        log.i("storage", "root=${gateway.root.absolutePath} fallbackToInternal=${gateway.usedFallback}" +
            if (gateway.usedFallback) " (external app-specific dir unavailable)" else "")
        if (gateway.usedFallback) log.w("storage", "external storage not writable; using internal files dir, reports will not be under /Android/data")
        Thread({ workerLoop() }, "ax-worker").also { it.isDaemon = true }.start()
    }

    private fun versionName() = try { app.packageManager.getPackageInfo(app.packageName, 0).versionName } catch (_: Exception) { "?" }

    // ---- service lifecycle -------------------------------------------------------------------------------------

    fun onServiceConnected(s: ObserverService) {
        service = s
        beginRun("service_connected")
        control.execute { sweepNow("service_start") }
    }

    fun onServiceUnbound(s: ObserverService, why: String) {
        if (service === s) service = null
        endRun(why)
    }

    fun onServiceInterrupted() = log.w("service", "interrupted run=$runId (system asked the service to stop feedback)")

    private fun beginRun(reason: String) {
        runId = UUID.randomUUID().toString()
        runStartMono = SystemClock.elapsedRealtime()
        runStartWall = System.currentTimeMillis()
        val prev = gateway.readMeta(STATE_FILE)
        val bootCount = bootCount()
        log.i("lifecycle", "$reason run=$runId ttlMs=${ObserverConfig.sessionTtlMs} bootCount=$bootCount")
        if (prev != null) {
            val prevClean = Regex("\"cleanStop\":true").containsMatchIn(prev)
            val prevRun = Regex("\"runId\":\"([^\"]*)\"").find(prev)?.groupValues?.get(1) ?: "?"
            val hb = Regex("\"lastHeartbeat\":(\\d+)").find(prev)?.groupValues?.get(1)?.toLongOrNull()
            val prevBoot = Regex("\"bootCount\":(-?\\d+)").find(prev)?.groupValues?.get(1)?.toIntOrNull()
            if (!prevClean) {
                val gap = if (hb != null) "${(System.currentTimeMillis() - hb) / 1000}s ago" else "unknown"
                val rebooted = prevBoot != null && bootCount >= 0 && prevBoot != bootCount
                log.w("lifecycle", "previous run $prevRun ended uncleanly (last heartbeat $gap) cause=${if (rebooted) "device reboot" else "process killed/crashed or service disabled while device off"}")
            } else {
                log.i("lifecycle", "previous run $prevRun ended cleanly")
            }
            if (prevBoot != null && bootCount >= 0 && prevBoot != bootCount) log.i("lifecycle", "device reboot detected ($prevBoot -> $bootCount); service re-bound automatically")
        }
        writeState(cleanStop = false)
    }

    private fun endRun(why: String) {
        synchronized(trackerLock) { tracker.flushAll("SERVICE_STOP") }
        logStats("stop")
        val secs = (SystemClock.elapsedRealtime() - runStartMono) / 1000
        log.i("lifecycle", "$why run=$runId durationSec=$secs")
        writeState(cleanStop = true)
    }

    private fun writeState(cleanStop: Boolean) {
        try {
            gateway.writeMeta(STATE_FILE, "{\"runId\":\"$runId\",\"startedAt\":$runStartWall,\"lastHeartbeat\":${System.currentTimeMillis()}," +
                "\"bootCount\":${bootCount()},\"cleanStop\":$cleanStop}")
        } catch (t: Throwable) {
            log.e("meta", "state write failed", t)
        }
    }

    private fun bootCount(): Int = try { Settings.Global.getInt(app.contentResolver, Settings.Global.BOOT_COUNT, -1) } catch (_: Throwable) { -1 }

    // ---- worker ------------------------------------------------------------------------------------------------

    private fun workerLoop() {
        while (true) {
            try {
                val raw = queue.poll(1000)
                if (raw != null) {
                    try { process(raw) } catch (t: Throwable) { onWorkerError("process", t) }
                }
                housekeeping()
            } catch (t: Throwable) {
                onWorkerError("loop", t)
            }
        }
    }

    private fun onWorkerError(where: String, t: Throwable) {
        counters.inc("workerErrors")
        val n = workerErrors.incrementAndGet()
        if (n <= 50 || n % 100 == 0) log.e("worker", "error #$n in $where run=$runId", t)
    }

    private fun housekeeping() {
        val mono = SystemClock.elapsedRealtime()
        val wall = System.currentTimeMillis()
        val d = queue.dropped
        if (d > lastDropped) {
            log.w("queue", "dropped ${d - lastDropped} events (queue full, total $d)")
            counters.inc("dropped", d - lastDropped); lastDropped = d
        }
        if (service == null) return
        synchronized(trackerLock) { tracker.flushIdle(wall) }
        val ttl = ObserverConfig.sessionTtlMs
        if (ttl > 0 && mono - runStartMono >= ttl) {
            synchronized(trackerLock) { tracker.flushAll("RUN_ROLLOVER") }
            log.i("lifecycle", "run ttl elapsed; rolling run $runId")
            runId = UUID.randomUUID().toString(); runStartMono = mono; runStartWall = wall
            log.i("lifecycle", "run_rolled run=$runId")
        }
        if (mono - lastHeartbeat >= ObserverConfig.heartbeatIntervalMs) { lastHeartbeat = mono; writeState(false) }
        if (mono - lastStats >= ObserverConfig.statsIntervalMs) { lastStats = mono; logStats("periodic") }
        val today = LocalDate.now()
        if (lastSweepDay != today) { lastSweepDay = today; control.execute { sweepNow("daily") } }
    }

    private fun process(raw: RawEvent) {
        if (!ObserverConfig.isCaptured(raw.sourcePackage, app.packageName)) { counters.inc("skippedByConfig"); return }
        val k = ime.current()
        val ev = EventSanitizer.sanitize(raw, k.label, k.hint, ObserverConfig.maxTextCodePoints, ObserverConfig.sensitiveFilterOn)
        counters.recordEvent(ev)
        val peer = if (ev.type == EventTypes.TEXT_CHANGED && raw.peerTitle != null) peers.resolve(raw.sourcePackage, raw.peerTitle) else null
        val tracked = if (peer != null) ev.copy(peer = peer) else ev
        lastEventMs = ev.timestampMs
        sinceStatsEvents++
        if (ev.type == EventTypes.TEXT_CHANGED) synchronized(trackerLock) { tracker.onEvent(tracked) }
    }

    private fun writeSection(s: Section) {
        try {
            val date = gateway.localDate(s.endMs)
            gateway.appendSection(date, DailyHtml.section(s))
            val kb = "kb.${s.keyboard}"
            counters.inc("sections"); counters.inc("$kb.sections")
            counters.inc("$kb.opsEventFields", s.opsByFields.toLong()); counters.inc("$kb.opsSnapshotDiff", s.opsByDiff.toLong())
            log.i("section", "written date=$date pkg=${s.pkg} field=${s.field} kb=${s.keyboard} ime=${s.imeHint} events=${s.eventCount} " +
                "ops=${s.opsByFields}/${s.opsByDiff}(fields/diff) finalChars=${s.finalText.length} reason=${s.endReason} baselineInferred=${s.baselineInferred} peer=${if (s.peer != null) "yes" else "no"}")
        } catch (t: Throwable) {
            counters.inc("reportWriteErrors")
            log.e("section", "FAILED to write section pkg=${s.pkg} field=${s.field} reason=${s.endReason} (section text lost)", t)
        }
    }

    private fun logStats(why: String) {
        val snap = counters.snapshot()
        val topPkgs = snap.filterKeys { it.startsWith("pkg.") }.entries.sortedByDescending { it.value }.take(15).joinToString(" ") { "${it.key}=${it.value}" }
        val rest = snap.filterKeys { !it.startsWith("pkg.") }.entries.joinToString(" ") { "${it.key}=${it.value}" }
        val (open, withheld) = synchronized(trackerLock) { tracker.openCount to tracker.withheldEvents }
        log.i("stats", "$why run=$runId openSections=$open withheldTextEvents=$withheld queue=${queue.size()} logFailures=${log.failures.get()} | $rest | topPkgs: $topPkgs")
        sinceStatsEvents = 0
    }

    private fun sweepNow(why: String) {
        try {
            val r = gateway.sweep(ObserverConfig.retentionDays, LocalDate.now())
            log.i("retention", "sweep($why) retentionDays=${ObserverConfig.retentionDays} deleted=${r.deleted} failed=${r.failed}")
            if (r.failed > 0) log.w("retention", "${r.failed} expired files could not be deleted")
        } catch (t: Throwable) {
            log.e("retention", "sweep($why) failed", t)
        }
    }

    companion object {
        const val STATE_FILE = "state.json"
    }
}
