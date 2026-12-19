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
        val topLimit = rb.top + rb.height() * 0.25
        var best: String? = null
        var bestScore = 0
        var bestId: String? = null
        val queue = ArrayDeque<Pair<AccessibilityNodeInfo, Int>>()
        for (i in 0 until root.childCount) root.getChild(i)?.let { queue.add(it to 1) }
        var visited = 0
        while (queue.isNotEmpty()) {
            val (n, depth) = queue.removeFirst()
            try {
                visited++
                if (visited > 400) continue
                val text = n.text?.toString()
                if (!text.isNullOrBlank() && !n.isEditable && n.isVisibleToUser) {
                    val b = Rect(); n.getBoundsInScreen(b)
                    val title = PeerFormat.plausibleTitle(text)
                    if (title != null && b.centerY() <= topLimit) {
                        val id = n.viewIdResourceName?.lowercase()
                        val isId = id != null && hints.any { id.contains(it) } && vetoes.none { id.contains(it) }
                        val score = (if (isId) 3 else 1) + (if (n.className?.toString()?.endsWith("TextView") == true) 1 else 0)
                        if (score > bestScore) { bestScore = score; best = title; bestId = n.viewIdResourceName }
                    }
                }
                if (depth < 12 && visited <= 400) for (i in 0 until n.childCount) n.getChild(i)?.let { queue.add(it to depth + 1) }
            } finally {
                // children enqueued above are new references; this node's own reference is released here
                n.recycle()
            }
        }
        if (lastSource[pkg] != bestId) { lastSource[pkg] = bestId; onSource(pkg, bestId) }
        return best
    }
}
