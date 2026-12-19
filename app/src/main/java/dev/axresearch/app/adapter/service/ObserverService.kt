package dev.axresearch.app.adapter.service

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.view.accessibility.AccessibilityEvent
import dev.axresearch.app.AxApp
import dev.axresearch.app.runtime.ObserverConfig

/** AD-3: the callback only snapshots and enqueues; filtering and everything after happens on the worker thread. */
class ObserverService : AccessibilityService() {
    private val peerReader by lazy {
        PeerReader { pkg, viewId -> AxApp.runtime.log.i("peer", "title source pkg=$pkg viewId=$viewId") }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        AxApp.runtime.onServiceConnected(this)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        val rt = AxApp.runtime
        val raw = try {
            EventSnapshotter.snapshot(event) { pkg -> if (pkg in ObserverConfig.peerPackages) peerReader.read(this, pkg) else null }
        } catch (t: Throwable) {
            rt.counters.inc("snapshotErrors")
            if (rt.counters.get("snapshotErrors") <= 20) rt.log.e("snapshot", "snapshot failed type=${event.eventType}", t)
            null
        } ?: return
        rt.queue.offer(raw)
    }

    override fun onInterrupt() {
        AxApp.runtime.onServiceInterrupted()
    }

    override fun onUnbind(intent: Intent?): Boolean {
        AxApp.runtime.onServiceUnbound(this, "service_unbound (disabled in settings or system unbind)")
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        AxApp.runtime.log.i("service", "destroyed")
        super.onDestroy()
    }
}
