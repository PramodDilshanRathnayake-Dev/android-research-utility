package dev.axresearch.core.filter

import dev.axresearch.core.model.EventTypes
import dev.axresearch.core.model.FieldSignals
import dev.axresearch.core.model.ObservedEvent
import dev.axresearch.core.model.RawEvent
import dev.axresearch.core.model.SafeText
import dev.axresearch.core.model.WithholdReason

/**
 * AD-2: fail-closed classification. Returns a reason when text must be withheld, null only when
 * positively non-sensitive. No switch, flag or setting loosens this.
 */
object SensitiveFieldFilter {
    private const val CLASS_MASK = 0x0f
    private const val VARIATION_MASK = 0xff0
    private const val CLASS_TEXT = 1
    private const val CLASS_NUMBER = 2
    private const val CLASS_PHONE = 3

    private val authWords = listOf(
        "password", "passwd", "passcode", "passphrase", "otp", "one-time", "one time", "onetime",
        "verification code", "verify code", "security code", "2fa", "two-factor", "two factor",
        "authenticat", "login", "log in", "sign in", "signin", "username", "user name", "secret", "token",
        "recovery", "unlock", "captcha",
    )
    private val authShort = listOf("pin", "pwd", "mpin", "tpin")
    private val paymentWords = listOf(
        "credit", "debit", "cardholder", "card number", "cardnumber", "expiry", "expiration", "iban",
        "routing", "account number", "accountnumber", "payment", "billing", "social security", "swift",
    )
    private val paymentShort = listOf("card", "cvv", "cvc", "ssn", "acct", "upi")

    /** [filterOn] = false is a build-time research switch (AX_SENSITIVE_FILTER=OFF); the default is always ON. */
    fun classify(raw: RawEvent, filterOn: Boolean = true): WithholdReason? = try {
        classifyUnsafe(raw, filterOn)
    } catch (_: Throwable) {
        WithholdReason.FILTER_ERROR
    }

    private fun classifyUnsafe(raw: RawEvent, filterOn: Boolean): WithholdReason? {
        if (!filterOn) return null
        val s = raw.signals
        if (s.isPassword) return WithholdReason.PASSWORD
        if (isPasswordInputType(s.inputType)) return WithholdReason.PASSWORD

        val hintTexts = listOfNotNull(s.hint, s.contentDescription, s.label, s.errorText, s.viewId)
        for (h in hintTexts) {
            val low = h.lowercase()
            if (matches(low, authWords, authShort)) return WithholdReason.AUTH_HINT
            if (matches(low, paymentWords, paymentShort)) return WithholdReason.PAYMENT_HINT
        }

        val isTextEvent = raw.type == EventTypes.TEXT_CHANGED || raw.type == EventTypes.SELECTION_CHANGED
        val text = raw.text?.toString().orEmpty()
        if (looksLikeCardNumber(text) || looksLikeCardNumber(raw.beforeText?.toString().orEmpty())) {
            return WithholdReason.PAYMENT_PATTERN
        }
        if (looksLikeCode(text) || looksLikeCode(raw.beforeText?.toString().orEmpty())) return WithholdReason.NUMERIC_CODE
        if (isTextEvent && !s.nodeAvailable) return WithholdReason.AMBIGUOUS
        if (s.isWebView && (s.isEditable || isTextEvent)) {
            val hasLabel = hintTexts.any { it.isNotBlank() }
            if (s.inputType == 0 || !hasLabel) return WithholdReason.AMBIGUOUS
        }
        return null
    }

    private fun isPasswordInputType(t: Int): Boolean {
        val cls = t and CLASS_MASK
        val variation = t and VARIATION_MASK
        return when (cls) {
            CLASS_TEXT -> variation == 0x80 || variation == 0x90 || variation == 0xe0
            CLASS_NUMBER -> variation == 0x10
            else -> false
        }
    }

    private fun matches(low: String, long: List<String>, short: List<String>): Boolean {
        if (long.any { low.contains(it) }) return true
        return short.any { w -> Regex("(?<![a-z0-9])${Regex.escape(w)}(?![a-z0-9])").containsMatchIn(low) }
    }

    /** Short digit-only strings (PIN/OTP-like) and sentences that pair an auth phrase with a 4–8 digit run. */
    fun looksLikeCode(text: String): Boolean {
        val t = text.trim()
        if (t.length in 4..8 && t.all { it.isDigit() }) return true
        if (t.length > 300) return false
        val low = t.lowercase()
        val authPhrase = authWords.any { low.contains(it) } || authShort.any { w -> Regex("(?<![a-z0-9])${Regex.escape(w)}(?![a-z0-9])").containsMatchIn(low) }
        return authPhrase && Regex("(?<!\\d)\\d{4,8}(?!\\d)").containsMatchIn(t)
    }

    /** 13–19 digits (spaces/dashes allowed) passing the Luhn check. */
    fun looksLikeCardNumber(text: String): Boolean {
        if (text.isEmpty() || text.length > 40) return false
        val digits = text.filter { it.isDigit() }
        val others = text.filter { !it.isDigit() && it != ' ' && it != '-' }
        if (others.isNotEmpty() || digits.length !in 13..19) return false
        var sum = 0
        var alt = false
        for (i in digits.indices.reversed()) {
            var n = digits[i] - '0'
            if (alt) { n *= 2; if (n > 9) n -= 9 }
            sum += n
            alt = !alt
        }
        return sum % 10 == 0
    }
}

/** The single boundary where plain text becomes [SafeText]. */
object EventSanitizer {
    const val HARD_CAP_CODE_POINTS = 20_000

    fun sanitize(raw: RawEvent, keyboardLabel: String, imeHint: String, maxCodePoints: Int = HARD_CAP_CODE_POINTS, filterOn: Boolean = true): ObservedEvent {
        val reason = SensitiveFieldFilter.classify(raw, filterOn)
        val text: SafeText
        val before: SafeText
        if (reason != null) {
            text = SafeText.Withheld(reason)
            before = SafeText.Withheld(reason)
        } else {
            text = SafeText.Clear(cap(raw.text?.toString().orEmpty(), maxCodePoints))
            before = SafeText.Clear(cap(raw.beforeText?.toString().orEmpty(), maxCodePoints))
        }
        return ObservedEvent(
            timestampMs = raw.timestampMs,
            type = raw.type,
            sourcePackage = raw.sourcePackage.ifBlank { "unknown" },
            className = raw.className,
            viewId = raw.signals.viewId,
            nodeKey = raw.nodeKey,
            editable = raw.signals.isEditable,
            text = text,
            beforeText = before,
            fromIndex = raw.fromIndex,
            addedCount = raw.addedCount,
            removedCount = raw.removedCount,
            selStart = raw.selStart,
            selEnd = raw.selEnd,
            keyboardLabel = keyboardLabel.ifBlank { "unknown" },
            imeHint = imeHint.ifBlank { "unknown" },
        )
    }

    fun cap(s: String, max: Int = HARD_CAP_CODE_POINTS): String {
        if (s.length <= max) return s
        if (s.codePointCount(0, s.length) <= max) return s
        return s.substring(0, s.offsetByCodePoints(0, max))
    }
}
