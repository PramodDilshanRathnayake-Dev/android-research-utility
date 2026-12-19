package dev.axresearch.app.adapter.saf

import android.app.Activity
import android.content.Intent
import android.net.Uri

/** Storage Access Framework export: the owner picks the destination; nothing else leaves the app. */
object SafExport {
    const val REQUEST = 4711

    class Pending(val fileName: String, val mime: String, val bytes: () -> ByteArray)

    fun launch(activity: Activity, fileName: String, mime: String) {
        val i = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = mime
            putExtra(Intent.EXTRA_TITLE, fileName)
        }
        @Suppress("DEPRECATION")
        activity.startActivityForResult(i, REQUEST)
    }

    fun write(activity: Activity, uri: Uri, bytes: ByteArray): Boolean = try {
        activity.contentResolver.openOutputStream(uri, "wt")?.use { it.write(bytes) } != null
    } catch (_: Exception) {
        false
    }
}
