package dev.axresearch.app.ui

import android.widget.TextView
import dev.axresearch.core.store.Retention

class PrivacyActivity : BaseActivity() {
    override val screenTitle = "Privacy and Security Settings"
    private lateinit var status: TextView

    override fun build() {
        heading("Sensitive Field Filter")
        label(
            "ACTIVE — always on, fail-closed, no switch.\n" +
                "Never stored: password fields (isPassword / password input types), fields hinting authentication (password, PIN, OTP, login…) or payment (card, CVV, IBAN…), card-number patterns, short numeric codes in numeric fields, and any field that cannot be positively classified (including unlabeled WebView inputs and events without a node).",
        )
        heading("Local data")
        status = label()
        button("Set retention…") {
            choose("Keep archives for", Retention.PRESETS.map { "$it days" }) { rt.settings.retentionDays = Retention.PRESETS[it]; refresh() }
        }
        button("Run retention sweep now") { rt.runSweepNow { msg -> runOnUiThread { toast(msg) } } }
        button("Securely delete ALL data now") {
            confirm("Delete all data?", "Securely deletes every diagnostic, report, counter and lifecycle log. This cannot be undone.") {
                Thread { val n = rt.securelyWipeAll(); runOnUiThread { toast("$n items deleted") } }.start()
            }
        }
        heading("Where data lives and what leaves")
        label(
            "• App-private storage only; no INTERNET permission, no backup, no notifications or overlays.\n" +
                "• Data leaves only when you export through the Android file picker.\n" +
                "• Secure deletion overwrites with zeros then deletes; flash storage may keep old blocks (best effort).",
        )
        heading("Known limits (see DEVICE-TEST.md)")
        label(
            "• WebView password/sensitive metadata can be incomplete; such fields are withheld conservatively.\n" +
                "• The service sees the source app, not the active keyboard; keyboard identity = your label plus the system default-IME hint.\n" +
                "• Keyboards differ in which text/composition events they emit; that is what this tool measures.\n" +
                "• Android can disable the service (battery, updates, reboot); status screens show the real state.",
        )
    }

    override fun refresh() {
        status.text = "Retention: ${rt.settings.retentionDays} days\nStorage: ${rt.gateway.listDays().size} day(s) of archives"
    }
}
