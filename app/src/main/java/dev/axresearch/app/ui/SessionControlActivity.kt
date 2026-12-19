package dev.axresearch.app.ui

import android.widget.TextView
import dev.axresearch.core.model.Keyboards
import dev.axresearch.core.session.SessionController
import dev.axresearch.core.session.SessionState

/** Screen 6: may only start/stop, pick target, show TTL/status/filter status, trigger a report, and stop immediately. */
class SessionControlActivity : BaseActivity() {
    override val screenTitle = "Background Capture Session Control"
    private var target = ""
    private var keyboard = "unknown"
    private var ttlMs = SessionController.DEFAULT_TTL_MS
    private lateinit var status: TextView
    private lateinit var selection: TextView
    private lateinit var filter: TextView
    private lateinit var reports: TextView
    private val ttlOptions = listOf(1, 5, 10, 30, 60)
    private val kbNames = mapOf(
        Keyboards.SAMSUNG to "Samsung Keyboard", Keyboards.GBOARD to "Gboard", Keyboards.HELAKURU to "Helakuru", Keyboards.UNKNOWN to "Unknown / not labeled",
    )

    override fun build() {
        target = rt.settings.lastTarget
        keyboard = rt.settings.lastKeyboard
        ttlMs = rt.settings.ttlMs
        status = label()
        heading("Session setup")
        selection = label()
        button("Select target app…") {
            val apps = launchableApps()
            choose("Target app (the only app captured)", apps.map { "${it.first}  (${it.second})" }) { target = apps[it].second; refresh() }
        }
        button("Select keyboard label…") {
            val keys = Keyboards.ALL
            choose("Keyboard you will type with", keys.map { kbNames[it] ?: it }) { keyboard = keys[it]; refresh() }
        }
        button("Select TTL…") {
            choose("Session length", ttlOptions.map { "$it min" }) { ttlMs = ttlOptions[it] * 60_000L; refresh() }
        }
        button("START capture session") {
            val err = rt.startSession(target, ttlMs, keyboard)
            if (err != null) toast(err) else toast("Session started. Open the target app and type; come back here to stop.")
            refresh()
        }
        heading("Active session")
        button("Generate report now (interim)") { rt.generateInterimReport { msg -> runOnUiThread { toast(msg); refresh() } } }
        button("STOP NOW") { rt.stopSession(); toast("Session stopped; report is being generated."); refresh() }
        heading("Redaction and filter status")
        filter = label()
        heading("Latest reports")
        reports = label(mono = true)
        label("Reports are in Log Archive Viewer (view / export). Raw per-keystroke session data is securely deleted once the report exists.")
    }

    override fun refresh() {
        val s = rt.controller.state()
        status.text = when (s) {
            is SessionState.Idle -> "No session. Status: IDLE"
            is SessionState.Active -> "ACTIVE\nTarget: ${s.info.target}\nKeyboard label: ${s.info.keyboardLabel}\nTTL remaining: ${mmss(s.remainingMs)} of ${mmss(s.info.ttlMs)}"
            is SessionState.Ended -> "Last session ${s.reason} at ${clock(s.endedWallMs)} (${s.info.target}). Status: IDLE"
        }
        selection.text = "Target: ${target.ifEmpty { "(none selected)" }}\nKeyboard: ${kbNames[keyboard] ?: keyboard}\nTTL: ${ttlMs / 60_000} min"
        val c = rt.counters
        val withheld = c.snapshot().filterKeys { it.startsWith("kb.") && it.endsWith(".withheld") }.values.sum()
        filter.text = "Sensitive Field Filter: ACTIVE (fail-closed, cannot be disabled)\n" +
            "Password / authentication / payment / ambiguous fields are never stored.\n" +
            "Text-change events withheld so far: $withheld   dropped events: ${c.get("dropped")}"
        reports.text = rt.gateway.listReports(6).joinToString("\n") { it.name }.ifEmpty { "(none yet)" }
    }
}
