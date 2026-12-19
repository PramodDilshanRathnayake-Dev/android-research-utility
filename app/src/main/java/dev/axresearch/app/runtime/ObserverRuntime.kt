package dev.axresearch.app.runtime

import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.os.SystemClock
import android.provider.Settings as AndroidSettings
import dev.axresearch.app.adapter.service.ObserverService
import dev.axresearch.app.adapter.storage.StorageGateway
import dev.axresearch.core.filter.EventSanitizer
import dev.axresearch.core.model.EventTypes
import dev.axresearch.core.model.RawEvent
import dev.axresearch.core.model.SafeText
import dev.axresearch.core.reconstruct.Reconstructor
import dev.axresearch.core.report.HtmlReport
import dev.axresearch.core.report.ReportMeta
import dev.axresearch.core.report.TxtReport
import dev.axresearch.core.session.SessionController
import dev.axresearch.core.session.SessionInfo
import dev.axresearch.core.session.SessionState
import dev.axresearch.core.store.Counters
import dev.axresearch.core.store.DropQueue
import dev.axresearch.core.store.ObservedEventCodec
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/** Single in-process wiring object (no DI framework). The router lives here: queue -> filter -> passive log / session log. */
class ObserverRuntime(private val app: Application) {
    val settings = Settings(app)
    val gateway = StorageGateway(app.filesDir)
    val counters = Counters()
    val queue = DropQueue<RawEvent>(512)
    val controller = SessionController(
        { SystemClock.elapsedRealtime() },
        { System.currentTimeMillis() },
        { UUID.randomUUID().toString() },
    )

    @Volatile var service: ObserverService? = null
        private set
    val connected: Boolean get() = service != null

    private val control = Executors.newSingleThreadExecutor()
    private val sessionIme = ConcurrentHashMap<String, MutableSet<String>>()
    private var lastDropped = 0L
    private var lastFlush = 0L
    private var lastSweepDay: LocalDate? = null
    private var imeCache = "unknown"
    private var imeCachedAt = 0L

    init {
        gateway.loadCounters()?.let { counters.load(it) }
        counters.markClean()
        controller.onEnded = { ended -> control.execute { finishSession(ended) } }
        Thread({ workerLoop() }, "ax-worker").also { it.isDaemon = true }.start()
    }

    // ---- service lifecycle -------------------------------------------------------------------------------------

    fun onServiceConnected(s: ObserverService) {
        service = s
        lifecycle("service_connected")
        control.execute { sweepNow() }
    }

    fun onServiceUnbound(s: ObserverService) {
        if (service === s) service = null
        lifecycle("service_unbound")
        controller.stop()
    }

    fun lifecycle(message: String) {
        gateway.appendLifecycle(ObservedEventCodec.lifecycle(System.currentTimeMillis(), message))
    }

    // ---- commands from the UI ----------------------------------------------------------------------------------

    fun startSession(target: String, ttlMs: Long, keyboardLabel: String): String? {
        if (!isServiceEnabled(app)) return "Enable the accessibility service first (Settings → Accessibility)."
        return when (val r = controller.start(target, ttlMs, keyboardLabel)) {
            is SessionController.StartResult.Rejected -> r.why
            is SessionController.StartResult.Started -> {
                settings.lastTarget = target
                settings.lastKeyboard = keyboardLabel
                settings.ttlMs = ttlMs
                lifecycle("session_started ${r.info.id} target=$target kb=$keyboardLabel ttlMs=$ttlMs")
                null
            }
        }
    }

    fun stopSession() { controller.stop() }

    /** FR-2 / AD-10: ends any session and disables the accessibility service itself. */
    fun stopAll() {
        controller.stop()
        lifecycle("stop_all")
        service?.disableSelf()
    }

    /** Builds an interim report for the active session without ending it. Runs on the control thread. */
    fun generateInterimReport(onDone: (String) -> Unit) {
        control.execute {
            val info = controller.activeInfo()
            if (info == null) { onDone("No active session. Reports are generated automatically when a session ends."); return@execute }
            val name = writeReports(info, System.currentTimeMillis(), "ACTIVE", interim = true)
            onDone("Interim report written: $name")
        }
    }

    fun securelyWipeAll(): Int {
        controller.stop()
        val n = gateway.wipeAll()
        counters.clear()
        return n
    }

    fun runSweepNow(onDone: (String) -> Unit) = control.execute {
        val r = sweepNow()
        onDone("Retention sweep: ${r.deleted} deleted, ${r.failed} failed")
    }

    // ---- worker ------------------------------------------------------------------------------------------------

    private fun workerLoop() {
        while (true) {
            try {
                val raw = queue.poll(1000)
                if (raw != null) process(raw)
                controller.state() // lazily applies TTL expiry
                housekeeping()
            } catch (_: Throwable) {
                counters.inc("workerErrors")
            }
        }
    }

    private fun housekeeping() {
        val now = SystemClock.elapsedRealtime()
        val d = queue.dropped
        if (d > lastDropped) { counters.inc("dropped", d - lastDropped); lastDropped = d }
        if (counters.dirty && now - lastFlush > 10_000) {
            gateway.saveCounters(counters.toJson())
            counters.markClean()
            lastFlush = now
        }
        val today = LocalDate.now()
        if (lastSweepDay != today) { lastSweepDay = today; control.execute { sweepNow() } }
    }

    private fun process(raw: RawEvent) {
        if (raw.sourcePackage == app.packageName) return
        val info = controller.activeInfo()
        val label = info?.keyboardLabel ?: "unknown"
        val ime = currentIme()
        val ev = EventSanitizer.sanitize(raw, label, ime)
        counters.recordEvent(ev)
        val hasText = (ev.text as? SafeText.Clear)?.value?.isNotEmpty() == true
        if (ev.type != EventTypes.WINDOW_CONTENT || hasText) {
            gateway.appendDiag(ObservedEventCodec.encode(ev, PASSIVE_TEXT_CAP), ev.timestampMs)
        }
        if (info != null && ev.sourcePackage == info.target) {
            gateway.appendSession(info.id, ObservedEventCodec.encode(ev))
            sessionIme.getOrPut(info.id) { ConcurrentHashMap.newKeySet() }.add(ime)
        }
    }

    /** AD-9: default IME component, readable without a permission. Stored beside (never merged with) the owner label. */
    private fun currentIme(): String {
        val now = SystemClock.elapsedRealtime()
        if (now - imeCachedAt > 1000) {
            imeCache = try {
                AndroidSettings.Secure.getString(app.contentResolver, AndroidSettings.Secure.DEFAULT_INPUT_METHOD) ?: "unknown"
            } catch (_: Exception) { "unknown" }
            imeCachedAt = now
        }
        return imeCache
    }

    // ---- sessions end -> report --------------------------------------------------------------------------------

    private fun finishSession(e: SessionState.Ended) {
        val info = e.info
        try {
            writeReports(info, e.endedWallMs, e.reason.name, interim = false)
            val rec = Reconstructor().reconstruct(decode(info.id))
            val kb = "kb.${info.keyboardLabel}"
            counters.inc("$kb.sessions")
            counters.inc("$kb.opsEventFields", rec.opsByFields.toLong())
            counters.inc("$kb.opsSnapshotDiff", rec.opsByDiff.toLong())
            lifecycle("session_ended ${info.id} reason=${e.reason}")
        } catch (t: Throwable) {
            lifecycle("session_report_failed ${info.id} ${t.javaClass.simpleName}")
        } finally {
            // AD-7: raw per-keystroke data does not outlive the report.
            if (!gateway.deleteSession(info.id)) lifecycle("session_raw_delete_failed ${info.id}")
            sessionIme.remove(info.id)
            gateway.saveCounters(counters.toJson())
        }
    }

    private fun decode(id: String) = gateway.readSessionLines(id).mapNotNull { ObservedEventCodec.decode(it) }

    private fun writeReports(info: SessionInfo, endedMs: Long, reason: String, interim: Boolean): String {
        val rec = Reconstructor().reconstruct(decode(info.id))
        val meta = ReportMeta(
            sessionId = info.id, target = info.target, keyboardLabel = info.keyboardLabel,
            imeHints = sessionIme[info.id]?.toSet() ?: emptySet(), startedWallMs = info.startedWallMs, endedWallMs = endedMs,
            endReason = reason, interim = interim, droppedEvents = queue.dropped,
        )
        val stamp = DateTimeFormatter.ofPattern("yyyy-MM-dd_HHmmss").withZone(ZoneId.systemDefault()).format(Instant.ofEpochMilli(endedMs))
        val base = "${stamp}_${info.target}_${info.id.take(8)}" + if (interim) "_interim" else ""
        gateway.writeReport(base, "html", HtmlReport.session(meta, rec))
        gateway.writeReport(base, "txt", TxtReport.session(meta, rec))
        return base
    }

    private fun sweepNow(): StorageGateway.SweepResult {
        val r = gateway.sweep(settings.retentionDays, LocalDate.now(), controller.activeInfo()?.id)
        if (r.deleted > 0 || r.failed > 0) lifecycle("retention_sweep deleted=${r.deleted} failed=${r.failed}")
        return r
    }

    companion object {
        const val PASSIVE_TEXT_CAP = 2000

        fun isServiceEnabled(context: Context): Boolean {
            val cr = context.contentResolver
            if (AndroidSettings.Secure.getInt(cr, AndroidSettings.Secure.ACCESSIBILITY_ENABLED, 0) != 1) return false
            val list = AndroidSettings.Secure.getString(cr, AndroidSettings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
            val mine = ComponentName(context, ObserverService::class.java)
            return list.split(':').any { ComponentName.unflattenFromString(it) == mine }
        }
    }
}
