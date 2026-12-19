package dev.axresearch.app.ui

import android.content.Intent
import android.os.PowerManager
import android.provider.Settings
import android.widget.TextView
import dev.axresearch.app.runtime.ObserverRuntime
import dev.axresearch.core.session.SessionState

class DashboardActivity : BaseActivity() {
    override val screenTitle = "AX Research — Dashboard"
    private lateinit var status: TextView

    override fun build() {
        status = label()
        heading("Controls")
        button("Open Android Accessibility Settings") { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        button("STOP ALL (end session + disable service)") { rt.stopAll(); toast("Stopped. Re-enable the service in Accessibility Settings.") }
        heading("Screens")
        nav("Accessibility Service Status", ServiceStatusActivity::class.java)
        nav("Application Event Diagnostics", DiagnosticsActivity::class.java)
        nav("Keyboard Compatibility Summary", KeyboardSummaryActivity::class.java)
        nav("Background Capture Session Control", SessionControlActivity::class.java)
        nav("Log Archive Viewer", ArchiveActivity::class.java)
        nav("Privacy and Security Settings", PrivacyActivity::class.java)
    }

    override fun refresh() {
        val enabled = ObserverRuntime.isServiceEnabled(this)
        val s = rt.controller.state()
        val session = when (s) {
            is SessionState.Idle -> "none"
            is SessionState.Active -> "ACTIVE → ${s.info.target} (${s.info.keyboardLabel}), ${mmss(s.remainingMs)} left"
            is SessionState.Ended -> "last: ${s.reason} (${s.info.target}) at ${clock(s.endedWallMs)}"
        }
        val pm = getSystemService(PowerManager::class.java)
        val battery = if (pm.isIgnoringBatteryOptimizations(packageName)) "unrestricted" else "OPTIMIZED — may stop the service (see Service Status)"
        val c = rt.counters
        status.text = buildString {
            append("Service enabled in Android: ").append(if (enabled) "YES" else "NO").append('\n')
            append("Service connected: ").append(if (rt.connected) "YES" else "NO").append('\n')
            append("Capture session: ").append(session).append('\n')
            append("Sensitive Field Filter: ACTIVE (always on, fail-closed)\n")
            append("Events seen: ").append(c.snapshot().filterKeys { it.startsWith("type.") }.values.sum())
                .append("   dropped: ").append(c.get("dropped")).append('\n')
            append("Retention: ").append(rt.settings.retentionDays).append(" days\n")
            append("Battery: ").append(battery)
        }
    }
}
