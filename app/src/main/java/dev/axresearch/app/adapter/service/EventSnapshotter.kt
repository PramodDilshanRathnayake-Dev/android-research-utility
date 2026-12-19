package dev.axresearch.app.adapter.service

import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import dev.axresearch.core.model.EventTypes
import dev.axresearch.core.model.FieldSignals
import dev.axresearch.core.model.RawEvent

/**
 * The only code that touches AccessibilityEvent/AccessibilityNodeInfo (AD-3). Plain text leaves this class only
 * inside a [RawEvent], which is consumed solely by the sensitive-field filter (AD-1).
 */
@Suppress("DEPRECATION")
object EventSnapshotter {
    fun snapshot(event: AccessibilityEvent, peerTitle: (String) -> String? = { null }): RawEvent? {
        val type = when (event.eventType) {
            AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED -> EventTypes.TEXT_CHANGED
            AccessibilityEvent.TYPE_VIEW_TEXT_SELECTION_CHANGED -> EventTypes.SELECTION_CHANGED
            AccessibilityEvent.TYPE_VIEW_FOCUSED -> EventTypes.FOCUSED
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> EventTypes.WINDOW_STATE
            AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED -> EventTypes.WINDOW_CONTENT
            else -> EventTypes.OTHER
        }
        val pkg = event.packageName?.toString() ?: "unknown"
        val className = event.className?.toString()
        // Window-content bursts are metadata-only: no node IPC, no text (they are counted, never stored with text).
        val metadataOnly = type == EventTypes.WINDOW_CONTENT || type == EventTypes.OTHER
        val src: AccessibilityNodeInfo? = if (metadataOnly) null else event.source
        try {
            val viewId = src?.viewIdResourceName
            val label = src?.labeledBy?.let { n -> try { n.text?.toString() } finally { n.recycle() } }
            val signals = FieldSignals(
                isPassword = event.isPassword || (src?.isPassword == true),
                inputType = src?.inputType ?: 0,
                hint = src?.hintText?.toString(),
                contentDescription = src?.contentDescription?.toString(),
                label = label,
                errorText = src?.error?.toString(),
                viewId = viewId,
                className = className ?: src?.className?.toString(),
                isWebView = src != null && (src.isEditable || type != EventTypes.WINDOW_STATE) && isInWebView(src),
                isEditable = src?.isEditable ?: false,
                nodeAvailable = src != null,
            )
            val texts = event.text
            val text: CharSequence? = if (metadataOnly || texts.isNullOrEmpty()) null else if (texts.size == 1) texts[0] else texts.joinToString("")
            val selection = type == EventTypes.SELECTION_CHANGED
            return RawEvent(
                timestampMs = System.currentTimeMillis(),
                type = type,
                sourcePackage = pkg,
                className = className,
                nodeKey = "$pkg|${viewId ?: ((className ?: "?") + "@" + event.windowId)}",
                signals = signals,
                text = text,
                beforeText = event.beforeText,
                fromIndex = event.fromIndex,
                addedCount = event.addedCount,
                removedCount = event.removedCount,
                selStart = if (selection) event.fromIndex else -1,
                selEnd = if (selection) event.toIndex else -1,
                peerTitle = if (type == EventTypes.TEXT_CHANGED && signals.isEditable) peerTitle(pkg) else null,
            )
        } finally {
            src?.recycle()
        }
    }

    private fun isInWebView(node: AccessibilityNodeInfo): Boolean {
        if (node.className?.toString()?.contains("WebView") == true) return true
        var cur: AccessibilityNodeInfo? = node.parent
        var depth = 0
        while (cur != null && depth < 12) {
            val hit = cur.className?.toString()?.contains("WebView") == true
            val next = if (hit) null else cur.parent
            cur.recycle()
            if (hit) return true
            cur = next
            depth++
        }
        cur?.recycle()
        return false
    }
}
