package dev.axresearch.core.session

fun interface MonotonicClock { fun nowMs(): Long }
fun interface WallClock { fun nowMs(): Long }

enum class EndReason { STOPPED, EXPIRED }

data class SessionInfo(
    val id: String,
    val target: String,
    val keyboardLabel: String,
    val ttlMs: Long,
    val startedWallMs: Long,
    val startedMonoMs: Long,
)

sealed class SessionState {
    object Idle : SessionState()
    data class Active(val info: SessionInfo, val remainingMs: Long) : SessionState()
    data class Ended(val info: SessionInfo, val reason: EndReason, val endedWallMs: Long) : SessionState()
}

/** AD-4: the only owner of session state. At most one session; TTL measured on the monotonic clock. */
class SessionController(
    private val mono: MonotonicClock,
    private val wall: WallClock,
    private val newId: () -> String,
) {
    companion object {
        const val MIN_TTL_MS = 60_000L
        const val MAX_TTL_MS = 3_600_000L
        const val DEFAULT_TTL_MS = 600_000L
    }

    private var active: SessionInfo? = null
    private var last: SessionState.Ended? = null

    /** Called (outside the lock) exactly once for every ended session. */
    @Volatile
    var onEnded: ((SessionState.Ended) -> Unit)? = null

    sealed class StartResult {
        data class Started(val info: SessionInfo) : StartResult()
        data class Rejected(val why: String) : StartResult()
    }

    fun start(target: String, ttlMs: Long, keyboardLabel: String): StartResult {
        val expired: SessionState.Ended?
        val result: StartResult
        synchronized(this) {
            expired = expireLocked()
            result = when {
                active != null -> StartResult.Rejected("A session is already active")
                target.isBlank() -> StartResult.Rejected("Select a target app first")
                ttlMs !in MIN_TTL_MS..MAX_TTL_MS -> StartResult.Rejected("TTL must be 1–60 minutes")
                else -> {
                    val info = SessionInfo(newId(), target, keyboardLabel.ifBlank { "unknown" }, ttlMs, wall.nowMs(), mono.nowMs())
                    active = info
                    StartResult.Started(info)
                }
            }
        }
        notifyAfter(expired)
        return result
    }

    fun stop(): SessionState.Ended? {
        val ended: SessionState.Ended?
        synchronized(this) {
            val exp = expireLocked()
            val a = active
            ended = when {
                exp != null -> exp
                a != null -> SessionState.Ended(a, EndReason.STOPPED, wall.nowMs()).also { active = null; last = it }
                else -> null
            }
        }
        if (ended != null) onEnded?.invoke(ended)
        return ended
    }

    /** Evaluates expiry; returns the current state. */
    fun state(): SessionState {
        val expired: SessionState.Ended?
        val result: SessionState
        synchronized(this) {
            expired = expireLocked()
            val a = active
            result = when {
                a != null -> SessionState.Active(a, remaining(a))
                last != null -> last!!
                else -> SessionState.Idle
            }
        }
        notifyAfter(expired)
        return result
    }

    fun activeInfo(): SessionInfo? = (state() as? SessionState.Active)?.info

    private fun remaining(a: SessionInfo) = (a.ttlMs - (mono.nowMs() - a.startedMonoMs)).coerceAtLeast(0)

    private fun expireLocked(): SessionState.Ended? {
        val a = active ?: return null
        if (remaining(a) > 0) return null
        val ended = SessionState.Ended(a, EndReason.EXPIRED, wall.nowMs())
        active = null
        last = ended
        return ended
    }

    private fun notifyAfter(ended: SessionState.Ended?) {
        if (ended != null) onEnded?.invoke(ended)
    }
}
