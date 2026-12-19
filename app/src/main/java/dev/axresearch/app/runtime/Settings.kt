package dev.axresearch.app.runtime

import android.content.Context
import dev.axresearch.core.session.SessionController
import dev.axresearch.core.store.Retention

class Settings(context: Context) {
    private val p = context.getSharedPreferences("axr", Context.MODE_PRIVATE)

    var retentionDays: Int
        get() = p.getInt("retentionDays", Retention.DEFAULT_DAYS)
        set(v) = p.edit().putInt("retentionDays", v).apply()

    var ttlMs: Long
        get() = p.getLong("ttlMs", SessionController.DEFAULT_TTL_MS)
        set(v) = p.edit().putLong("ttlMs", v).apply()

    var lastTarget: String
        get() = p.getString("lastTarget", "") ?: ""
        set(v) = p.edit().putString("lastTarget", v).apply()

    var lastKeyboard: String
        get() = p.getString("lastKeyboard", "unknown") ?: "unknown"
        set(v) = p.edit().putString("lastKeyboard", v).apply()
}
