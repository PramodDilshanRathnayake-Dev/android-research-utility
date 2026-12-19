package dev.axresearch.app.ui

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import dev.axresearch.app.AxApp
import dev.axresearch.app.runtime.ObserverRuntime
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** Plain-Views screen scaffold. No EditText anywhere: inputs are buttons and pickers only. */
abstract class BaseActivity : AppCompatActivity() {
    protected val rt: ObserverRuntime get() = AxApp.runtime
    protected lateinit var root: LinearLayout
    private val handler = Handler(Looper.getMainLooper())
    private val ticker = object : Runnable {
        override fun run() { refresh(); handler.postDelayed(this, 1000) }
    }

    abstract val screenTitle: String
    abstract fun build()
    open fun refresh() {}

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = screenTitle
        val scroll = ScrollView(this)
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(24))
        }
        scroll.addView(root, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        setContentView(scroll)
        build()
    }

    override fun onResume() { super.onResume(); handler.post(ticker) }
    override fun onPause() { super.onPause(); handler.removeCallbacks(ticker) }

    protected fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    protected fun heading(s: String): TextView = TextView(this).apply {
        text = s; textSize = 17f; typeface = Typeface.DEFAULT_BOLD; setPadding(0, dp(14), 0, dp(4)); root.addView(this)
    }

    protected fun label(s: String = "", mono: Boolean = false): TextView = TextView(this).apply {
        text = s; textSize = 14f
        if (mono) { typeface = Typeface.MONOSPACE; textSize = 12f }
        setTextIsSelectable(true)
        root.addView(this)
    }

    protected fun button(s: String, onClick: () -> Unit): Button = Button(this).apply {
        text = s; isAllCaps = false; setOnClickListener { onClick() }; root.addView(this)
    }

    protected fun nav(s: String, target: Class<*>) = button(s) { startActivity(Intent(this, target)) }

    protected fun toast(s: String) = android.widget.Toast.makeText(this, s, android.widget.Toast.LENGTH_LONG).show()

    protected fun showText(title: String, body: String) {
        val tv = TextView(this).apply { text = body; textSize = 12f; typeface = Typeface.MONOSPACE; setPadding(dp(16), dp(8), dp(16), dp(8)); setTextIsSelectable(true) }
        AlertDialog.Builder(this).setTitle(title).setView(ScrollView(this).apply { addView(tv) }).setPositiveButton("Close", null).show()
    }

    protected fun choose(title: String, items: List<String>, onPick: (Int) -> Unit) {
        AlertDialog.Builder(this).setTitle(title).setItems(items.toTypedArray()) { _, i -> onPick(i) }.show()
    }

    protected fun confirm(title: String, msg: String, ok: () -> Unit) {
        AlertDialog.Builder(this).setTitle(title).setMessage(msg).setPositiveButton("Yes") { _, _ -> ok() }.setNegativeButton("Cancel", null).show()
    }

    /** Installed launchable apps, sorted by label: (label, package). */
    protected fun launchableApps(): List<Pair<String, String>> {
        val pm = packageManager
        val i = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return pm.queryIntentActivities(i, PackageManager.MATCH_ALL)
            .map { it.loadLabel(pm).toString() to it.activityInfo.packageName }
            .filter { it.second != packageName }
            .distinctBy { it.second }
            .sortedBy { it.first.lowercase() }
    }

    protected fun clock(ms: Long): String =
        DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(ZoneId.systemDefault()).format(Instant.ofEpochMilli(ms))

    protected fun mmss(ms: Long): String { val s = ms / 1000; return "%d:%02d".format(s / 60, s % 60) }

    protected fun ctx(): Context = this
}
