package dev.axresearch.core

import dev.axresearch.core.model.EventTypes
import dev.axresearch.core.model.FieldSignals
import dev.axresearch.core.model.ObservedEvent
import dev.axresearch.core.model.RawEvent
import dev.axresearch.core.model.SafeText

fun textEvent(
    text: String,
    from: Int = -1,
    added: Int = -1,
    removed: Int = -1,
    ts: Long = 0,
    node: String = "app.pkg|field1",
    pkg: String = "app.pkg",
    keyboard: String = "gboard",
    peer: String? = null,
): ObservedEvent = ObservedEvent(
    timestampMs = ts, type = EventTypes.TEXT_CHANGED, sourcePackage = pkg, className = "android.widget.EditText",
    viewId = "field1", nodeKey = node, editable = true, text = SafeText.Clear(text), beforeText = SafeText.Clear(""),
    fromIndex = from, addedCount = added, removedCount = removed, selStart = -1, selEnd = -1,
    keyboardLabel = keyboard, imeHint = "ime/x", peer = peer,
)

fun signals(
    isPassword: Boolean = false,
    inputType: Int = 1,
    hint: String? = "Notes",
    label: String? = null,
    viewId: String? = "field1",
    webView: Boolean = false,
    editable: Boolean = true,
    node: Boolean = true,
) = FieldSignals(isPassword, inputType, hint, null, label, null, viewId, "android.widget.EditText", webView, editable, node)

fun raw(text: String, s: FieldSignals = signals(), type: String = EventTypes.TEXT_CHANGED) = RawEvent(
    timestampMs = 1, type = type, sourcePackage = "app.pkg", className = "android.widget.EditText", nodeKey = "app.pkg|field1",
    signals = s, text = text, beforeText = "", fromIndex = 0, addedCount = text.length, removedCount = 0, selStart = -1, selEnd = -1,
)
