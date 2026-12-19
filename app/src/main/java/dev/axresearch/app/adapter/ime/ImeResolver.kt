package dev.axresearch.app.adapter.ime

import android.content.ComponentName
import android.content.Context
import android.os.SystemClock
import android.provider.Settings
import java.util.concurrent.ConcurrentHashMap

/**
 * AD-9: resolves the system default input method to (display name, component id). Cached for 1 s.
 * Readable without a permission; assumes the default IME is the active one (verify per keyboard).
 */
class ImeResolver(private val context: Context) {
    data class Ime(val label: String, val hint: String)

    private val labels = ConcurrentHashMap<String, String>()
    @Volatile private var cached = Ime("unknown", "unknown")
    @Volatile private var cachedAt = 0L

    fun current(): Ime {
        val now = SystemClock.elapsedRealtime()
        if (now - cachedAt <= 1000 && cachedAt != 0L) return cached
        val id = try { Settings.Secure.getString(context.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD) } catch (_: Exception) { null }
        cached = if (id.isNullOrBlank()) Ime("unknown", "unknown") else Ime(labels.getOrPut(id) { labelOf(id) }, id)
        cachedAt = now
        return cached
    }

    private fun labelOf(componentId: String): String {
        val pkg = ComponentName.unflattenFromString(componentId)?.packageName ?: return componentId
        return try {
            val pm = context.packageManager
            pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString().ifBlank { pkg }
        } catch (_: Exception) {
            pkg
        }
    }
}
