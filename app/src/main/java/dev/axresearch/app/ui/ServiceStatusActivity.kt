package dev.axresearch.app.ui

import android.content.Intent
import android.os.PowerManager
import android.provider.Settings
import android.widget.TextView
import dev.axresearch.app.runtime.ObserverRuntime
import dev.axresearch.core.json.Json
import dev.axresearch.core.json.long
import dev.axresearch.core.json.str

class ServiceStatusActivity : BaseActivity() {
    override val screenTitle = "Accessibility Service Status"
    private lateinit var status: TextView
    private lateinit var log: TextView

    override fun build() {
        status = label()
        button("Open Accessibility Settings (enable / disable service)") { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        button("Open battery optimization settings") { startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
        button("STOP ALL (disable service now)") { rt.stopAll(); toast("Service disabled.") }
        heading("Samsung settings required for reliable background use")
        label(
            "• Settings → Apps → AX Research → Battery → Unrestricted.\n" +
                "• Settings → Battery and device care → Battery → Background usage limits: remove AX Research from 'Sleeping apps' / 'Deep sleeping apps' and turn off 'Put unused apps to sleep'.\n" +
                "• Android may switch the service off after updates or reboots; this screen shows the real state.",
        )
        heading("Lifecycle events (latest 40)")
        log = label(mono = true)
    }

    override fun refresh() {
        val enabled = ObserverRuntime.isServiceEnabled(this)
        val pm = getSystemService(PowerManager::class.java)
        status.text = "Enabled in Android: ${if (enabled) "YES" else "NO"}\n" +
            "Connected to this app: ${if (rt.connected) "YES" else "NO"}\n" +
            "Battery unrestricted: ${if (pm.isIgnoringBatteryOptimizations(packageName)) "YES" else "NO (service may be throttled)"}"
        log.text = rt.gateway.readLifecycle(40).reversed().joinToString("\n") { line ->
            val m = Json.parseObject(line)
            if (m == null) line else "${clock(m.long("t") ?: 0)}  ${m.str("msg")}"
        }.ifEmpty { "(none yet)" }
    }
}
