package dev.axresearch.app.ui

import android.content.Intent
import android.webkit.WebView
import android.widget.LinearLayout
import androidx.appcompat.app.AlertDialog
import dev.axresearch.app.adapter.saf.SafExport
import dev.axresearch.core.report.HtmlReport
import dev.axresearch.core.report.TxtReport
import java.io.File

class ArchiveActivity : BaseActivity() {
    override val screenTitle = "Log Archive Viewer"
    private var pending: SafExport.Pending? = null

    override fun build() {
        label("Daily archives: diagnostics/YYYY-MM-DD.jsonl plus timestamped session reports, stored privately in this app. Export uses the Android file picker.")
        render()
    }

    override fun onResume() { super.onResume(); render() }

    private var lastSig = ""

    private fun render() {
        val days = rt.gateway.listDays()
        val sig = days.joinToString { "${it.date}:${it.diag?.length()}:${it.reports.size}" }
        if (sig == lastSig && root.childCount > 1) return
        lastSig = sig
        while (root.childCount > 1) root.removeViewAt(1)
        if (days.isEmpty()) label("(no archives yet)")
        for (day in days) {
            heading(day.date)
            day.diag?.let { f ->
                label("Diagnostics: ${f.length() / 1024} KB")
                row(
                    "View" to { showText("Diagnostics ${day.date}", TxtReport.archive(day.date, rt.gateway.readDiagLines(day.date), 300)) },
                    "Export TXT" to { export("diagnostics-${day.date}.txt", "text/plain") { TxtReport.archive(day.date, rt.gateway.readDiagLines(day.date)).toByteArray(Charsets.UTF_8) } },
                    "Export HTML" to { export("diagnostics-${day.date}.html", "text/html") { HtmlReport.archive(day.date, rt.gateway.readDiagLines(day.date)).toByteArray(Charsets.UTF_8) } },
                )
                row("Export raw JSONL" to { export("diagnostics-${day.date}.jsonl", "application/json") { f.readBytes() } })
            }
            for (r in day.reports) {
                label(r.name, mono = true)
                val isHtml = r.extension == "html"
                row(
                    "View" to { if (isHtml) showHtml(r) else showText(r.name, rt.gateway.readFile(r)) },
                    "Export" to { export(r.name, if (isHtml) "text/html" else "text/plain") { r.readBytes() } },
                    "Delete" to { confirm("Delete report?", "Securely deletes ${r.name}. This cannot be undone.") { rt.gateway.deleteFile(r); render() } },
                )
            }
            button("Securely delete everything from ${day.date}") {
                confirm("Delete ${day.date}?", "Securely deletes this day's diagnostics and reports. This cannot be undone.") { rt.gateway.deleteDay(day.date); render() }
            }
        }
    }

    private fun row(vararg items: Pair<String, () -> Unit>) {
        val l = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for ((name, action) in items) {
            val b = android.widget.Button(this).apply {
                text = name; isAllCaps = false; textSize = 12f; setOnClickListener { action() }
            }
            l.addView(b, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        }
        root.addView(l)
    }

    private fun showHtml(f: File) {
        val wv = WebView(this)
        wv.settings.javaScriptEnabled = false
        wv.settings.allowFileAccess = false
        wv.loadDataWithBaseURL(null, rt.gateway.readFile(f), "text/html", "utf-8", null)
        AlertDialog.Builder(this).setTitle(f.name).setView(wv).setPositiveButton("Close", null).show()
    }

    private fun export(name: String, mime: String, bytes: () -> ByteArray) {
        pending = SafExport.Pending(name, mime, bytes)
        SafExport.launch(this, name, mime)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != SafExport.REQUEST) return
        val p = pending ?: return
        pending = null
        val uri = data?.data
        if (resultCode != RESULT_OK || uri == null) return
        Thread {
            val ok = SafExport.write(this, uri, p.bytes())
            runOnUiThread { toast(if (ok) "Exported ${p.fileName}" else "Export failed") }
        }.start()
    }

}
