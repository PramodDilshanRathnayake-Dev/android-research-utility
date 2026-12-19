package dev.axresearch.app.adapter.service

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.view.accessibility.AccessibilityEvent
import dev.axresearch.app.AxApp

/** AD-3: the callback only snapshots and enqueues; filtering and everything after happens on the worker thread. */
class ObserverService : AccessibilityService() {
    override fun onServiceConnected() {
        super.onServiceConnected()
        AxApp.runtime.onServiceConnected(this)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        val rt = AxApp.runtime
        val raw = try {
            EventSnapshotter.snapshot(event)
        } catch (_: Throwable) {
            rt.counters.inc("snapshotErrors")
            null
        } ?: return
        rt.queue.offer(raw)
    }

    override fun onInterrupt() {
        AxApp.runtime.lifecycle("service_interrupted")
    }

    override fun onUnbind(intent: Intent?): Boolean {
        AxApp.runtime.onServiceUnbound(this)
        return super.onUnbind(intent)
    }
}
