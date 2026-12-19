package dev.axresearch.app.adapter.service

import android.accessibilityservice.AccessibilityService
import android.graphics.Rect
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import dev.axresearch.app.runtime.ObserverConfig
import dev.axresearch.core.model.PeerFormat

/**
 * FR-26 / AD-14: reads the conversation header title of a messaging app (best effort, heuristic).
 * Runs inside the service callback; bounded tree walk, cached 2 s per package. Returns the title only;
 * which view id supplied it is reported through [onSource] (ids only, never text) so the heuristic can be tuned.
 */
class PeerReader(private val onSource: (pkg: String, viewId: String?) -> Unit) {
    private var cachePkg: String? = null
    private var cacheAt = 0L
    private var cacheVal: String? = null
    private val lastSource = HashMap<String, String?>()

    private val hints = listOf("title", "name", "contact", "recipient", "header", "toolbar", "action_bar") + ObserverConfig.peerViewIds
    private val vetoes = listOf("subtitle", "status", "presence", "last_seen", "time", "date", "badge", "count", "unread", "typing", "label")

    fun read(service: AccessibilityService, pkg: String): String? {
        val now = SystemClock.elapsedRealtime()
        if (cachePkg == pkg && now - cacheAt < 2000) return cacheVal
        val root = service.rootInActiveWindow ?: return null
        try {
            if (root.packageName?.toString() != pkg) return null
            val v = findTitle(root, pkg)
            cachePkg = pkg; cacheAt = now; cacheVal = v
            return v
        } finally {
            @Suppress("DEPRECATION") root.recycle()
        }
    }

    @Suppress("DEPRECATION")
    private fun findTitle(root: AccessibilityNodeInfo, pkg: String): String? {
        val rb = Rect(); root.getBoundsInScreen(rb)
        val topLimit = rb.top + rb.height() * 0.30
        var best: String? = null
        var bestScore = 0
        var bestId: String? = null
        val seen = ArrayList<String>() // id|class|t(ext)/d(esc) of top-region nodes, for diagnostics (no text)
        val queue = ArrayDeque<Pair<AccessibilityNodeInfo, Int>>()
        for (i in 0 until root.childCount) root.getChild(i)?.let { queue.add(it to 1) }
        var visited = 0
        while (queue.isNotEmpty()) {
            val (n, depth) = queue.removeFirst()
            try {
                visited++
                if (visited > 800) continue
                val b = Rect(); n.getBoundsInScreen(b)
                val inTop = !b.isEmpty && b.centerY() <= topLimit
                if (inTop && !n.isEditable) {
                    val cls = n.className?.toString().orEmpty()
                    val isButton = cls.endsWith("Button") || cls.endsWith("ImageView") || n.isCheckable
                    val raw = n.text?.toString()?.takeIf { it.isNotBlank() }
                        ?: n.contentDescription?.toString()?.takeIf { it.isNotBlank() && !isButton }
                    val id = n.viewIdResourceName?.lowercase()
                    if (seen.size < 14) seen.add("${id?.substringAfter(':') ?: "-"}|${cls.substringAfterLast('.')}|${if (n.text.isNullOrBlank()) "" else "t"}${if (n.contentDescription.isNullOrBlank()) "" else "d"}")
                    val title = PeerFormat.plausibleTitle(raw)
                    if (title != null && !isButton) {
                        val isId = id != null && hints.any { id.contains(it) } && vetoes.none { id.contains(it) }
                        val vetoed = id != null && vetoes.any { id.contains(it) }
                        val score = (if (isId) 3 else 1) + (if (cls.endsWith("TextView")) 1 else 0) - (if (vetoed) 1 else 0)
                        // earlier (higher on screen) wins ties: BFS order is top-to-bottom, so strict > keeps the first
                        if (score > bestScore) { bestScore = score; best = title; bestId = n.viewIdResourceName }
                    }
                }
                if (depth < 14 && visited <= 800) for (i in 0 until n.childCount) n.getChild(i)?.let { queue.add(it to depth + 1) }
            } finally {
                // children enqueued above are new references; this node's own reference is released here
                n.recycle()
            }
        }
        val sig = if (best != null) bestId.orEmpty() else "NONE top=" + seen.joinToString(" ; ")
        if (lastSource[pkg] != sig) { lastSource[pkg] = sig; onSource(pkg, sig) }
        return best
    }
}
