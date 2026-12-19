package dev.axresearch.app.runtime

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.ContactsContract
import dev.axresearch.core.model.PeerFormat

/** FR-26 / AD-14: turns a conversation title into "Name · number(s)" via Contacts. Worker thread only. */
class PeerResolver(private val context: Context, private val log: DebugLog) {
    private class Entry(val value: String?, val at: Long)
    private val cache = object : LinkedHashMap<String, Entry>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Entry>?) = size > 200
    }
    private var warnedNoPermission = false

    fun resolve(pkg: String, rawTitle: String?): String? {
        val title = PeerFormat.plausibleTitle(rawTitle) ?: return null
        val key = "$pkg|$title"
        val now = System.currentTimeMillis()
        cache[key]?.let { if (now - it.at < 60_000) return it.value }
        val v = try { compute(pkg, title) } catch (t: Throwable) { log.e("peer", "lookup failed pkg=$pkg", t); title }
        cache[key] = Entry(v, now)
        return v
    }

    private fun compute(pkg: String, title: String): String? {
        val nameOnly = pkg in ObserverConfig.peerNameOnlyPackages
        val isNumber = PeerFormat.isPhoneNumber(title)
        if (nameOnly || !ObserverConfig.peerNumberLookup) return title
        if (!hasPermission()) {
            if (!warnedNoPermission) {
                warnedNoPermission = true
                log.w("peer", "READ_CONTACTS not granted: showing conversation titles only. Run: adb shell pm grant ${context.packageName} android.permission.READ_CONTACTS")
            }
            return title
        }
        return if (isNumber) PeerFormat.display(nameForNumber(title), listOf(title)) else PeerFormat.display(title, numbersForName(title))
    }

    private fun hasPermission() = context.checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED

    private fun numbersForName(name: String): List<String> {
        val out = ArrayList<String>()
        context.contentResolver.query(
            ContactsContract.CommonDataKinds.Phone.CONTENT_URI, arrayOf(ContactsContract.CommonDataKinds.Phone.NUMBER),
            "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} = ?", arrayOf(name), null,
        )?.use { c -> while (c.moveToNext() && out.size < 5) c.getString(0)?.let { out += it } }
        return out
    }

    private fun nameForNumber(number: String): String? {
        val uri = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(number))
        return context.contentResolver.query(uri, arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME), null, null, null)
            ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
    }
}
