package dev.axresearch.core.model

/** Why a field's text was not kept. */
enum class WithholdReason { PASSWORD, AUTH_HINT, PAYMENT_HINT, PAYMENT_PATTERN, NUMERIC_CODE, AMBIGUOUS, FILTER_ERROR }

/**
 * AD-1: the only text type storage, reconstruction and reports accept.
 * [Clear] can only be created inside :core (by the filter or the codec).
 */
sealed class SafeText {
    class Clear internal constructor(val value: String) : SafeText() {
        override fun equals(other: Any?) = other is Clear && other.value == value
        override fun hashCode() = value.hashCode()
        override fun toString() = "Clear(len=${value.length})"
    }

    class Withheld(val reason: WithholdReason) : SafeText() {
        override fun equals(other: Any?) = other is Withheld && other.reason == reason
        override fun hashCode() = reason.hashCode()
        override fun toString() = "Withheld($reason)"
    }

    fun clearOrNull(): String? = (this as? Clear)?.value
    val fieldClass: String
        get() = when (this) {
            is Clear -> "clear"
            is Withheld -> reason.name.lowercase()
        }
}

object EventTypes {
    const val TEXT_CHANGED = "TEXT_CHANGED"
    const val SELECTION_CHANGED = "SELECTION_CHANGED"
    const val FOCUSED = "FOCUSED"
    const val WINDOW_STATE = "WINDOW_STATE"
    const val WINDOW_CONTENT = "WINDOW_CONTENT"
    const val OTHER = "OTHER"
}

/** Facts the adapter reads from the node/event. Used only for classification, never persisted. */
class FieldSignals(
    val isPassword: Boolean,
    val inputType: Int,
    val hint: String?,
    val contentDescription: String?,
    val label: String?,
    val errorText: String?,
    val viewId: String?,
    val className: String?,
    val isWebView: Boolean,
    val isEditable: Boolean,
    val nodeAvailable: Boolean,
)

/** The ONLY type that carries plain text. Produced by the service adapter, consumed only by [dev.axresearch.core.filter.EventSanitizer]. */
class RawEvent(
    val timestampMs: Long,
    val type: String,
    val sourcePackage: String,
    val className: String?,
    val nodeKey: String,
    val signals: FieldSignals,
    val text: CharSequence?,
    val beforeText: CharSequence?,
    val fromIndex: Int,
    val addedCount: Int,
    val removedCount: Int,
    val selStart: Int,
    val selEnd: Int,
    /** Conversation header title read by the adapter for messaging apps (FR-26); metadata, not typed text. */
    val peerTitle: String? = null,
)

/** A filtered event; safe to persist. */
data class ObservedEvent(
    val timestampMs: Long,
    val type: String,
    val sourcePackage: String,
    val className: String?,
    val viewId: String?,
    val nodeKey: String,
    val editable: Boolean,
    val text: SafeText,
    val beforeText: SafeText,
    val fromIndex: Int,
    val addedCount: Int,
    val removedCount: Int,
    val selStart: Int,
    val selEnd: Int,
    val keyboardLabel: String,
    val imeHint: String,
    /** Resolved conversation contact for the report's field cell (FR-26); never logged. */
    val peer: String? = null,
)

enum class EditKind { INSERT, DELETE, REPLACE, NEWLINE, BLOCK_INSERT }
enum class Provenance { EVENT_FIELDS, SNAPSHOT_DIFF }

/** Indices are Unicode code-point indices into the visible text before the op. */
data class EditOp(
    val kind: EditKind,
    val index: Int,
    val inserted: String,
    val removed: String,
    val timestampMs: Long,
    val provenance: Provenance,
    val nodeKey: String,
)
