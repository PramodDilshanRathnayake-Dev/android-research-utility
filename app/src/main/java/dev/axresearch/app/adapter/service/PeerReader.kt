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
        val seen = ArrayList<String>() // text-bearing nodes only: id|class|flags (t=text d=desc e=editable h=under header x=empty bounds); never the text
        // (node, depth, underHeader): anything below a toolbar/title/header container counts as header even if its bounds are odd
        val queue = ArrayDeque<Triple<AccessibilityNodeInfo, Int, Boolean>>()
        for (i in 0 until root.childCount) root.getChild(i)?.let { queue.add(Triple(it, 1, false)) }
        var visited = 0
        while (queue.isNotEmpty()) {
            val (n, depth, inHeader) = queue.removeFirst()
            var header = inHeader
            try {
                visited++
                if (visited > 1000) continue
                val id = n.viewIdResourceName?.lowercase()
                if (id != null && headerContainers.any { id.contains(it) }) header = true
                val b = Rect(); n.getBoundsInScreen(b)
                val inTop = header || (!b.isEmpty && b.centerY() <= topLimit)
                val cls = n.className?.toString().orEmpty()
                val editable = n.isEditable
                // an editable field only counts when it is the recipient / "to" field of a composer
                val recipientField = editable && id != null && recipientHints.any { id.contains(it) }
                if (inTop && (!editable || recipientField)) {
                    val isButton = cls.endsWith("Button") || cls.endsWith("ImageView") || n.isCheckable
                    val raw = n.text?.toString()?.takeIf { it.isNotBlank() }
                        ?: n.contentDescription?.toString()?.takeIf { it.isNotBlank() && !isButton }
                    if (raw != null && seen.size < 24) seen.add("${id?.substringAfter(':') ?: "-"}|${cls.substringAfterLast('.')}|${if (n.text.isNullOrBlank()) "" else "t"}${if (n.contentDescription.isNullOrBlank()) "" else "d"}${if (editable) "e" else ""}${if (header) "h" else ""}${if (b.isEmpty) "x" else ""}")
                    val title = PeerFormat.plausibleTitle(if (recipientField) raw?.let { cleanRecipients(it) } else raw)
                    if (title != null && !isButton) {
                        val isId = id != null && hints.any { id.contains(it) } && vetoes.none { id.contains(it) }
                        val vetoed = id != null && vetoes.any { id.contains(it) }
                        val score = (if (isId) 3 else 1) + (if (header) 1 else 0) + (if (cls.endsWith("TextView")) 1 else 0) +
                            (if (recipientField) 3 else 0) - (if (vetoed) 1 else 0)
                        // BFS order is top-to-bottom, so strict > keeps the earliest of equal scores
                        if (score > bestScore) { bestScore = score; best = title; bestId = n.viewIdResourceName }
                    }
                }
                if (depth < 16 && visited <= 1000) for (i in 0 until n.childCount) n.getChild(i)?.let { queue.add(Triple(it, depth + 1, header)) }
            } finally {
                // children enqueued above are new references; this node's own reference is released here
                n.recycle()
            }
        }
        val sig = if (best != null) bestId.orEmpty() else "NONE top=" + seen.joinToString(" ; ")
        if (lastSource[pkg] != sig) { lastSource[pkg] = sig; onSource(pkg, sig) }
        return best
    }

    /** "Dil, " / "Dil;Sam" / "Dil <0717…>," -> "Dil" / "Dil, Sam" / "Dil". Placeholder hints like "Recipients" are rejected. */
    private fun cleanRecipients(raw: String): String? {
        val parts = raw.split(',', ';').map { it.substringBefore('<').trim() }.filter { it.isNotEmpty() }
        if (parts.isEmpty()) return null
        val joined = parts.joinToString(", ")
        return if (joined.lowercase() in placeholders) null else joined
    }

    private val headerContainers = listOf("toolbar", "title", "header", "action_bar", "actionbar", "recipient")
    private val recipientHints = listOf("recipient", "to_field", "address", "contact")
    private val placeholders = setOf("recipients", "to", "enter recipients", "enter name or number", "type a name or number")
}
