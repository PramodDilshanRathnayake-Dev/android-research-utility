package dev.axresearch.core

import dev.axresearch.core.filter.EventSanitizer
import dev.axresearch.core.model.EventTypes
import dev.axresearch.core.model.SafeText
import dev.axresearch.core.model.WithholdReason
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class FilterTest {
    private fun run(r: dev.axresearch.core.model.RawEvent) = EventSanitizer.sanitize(r, "gboard", "ime/x")

    @Test fun `password flag is withheld and has no text`() {
        val e = run(raw("hunter2", signals(isPassword = true)))
        assertEquals(SafeText.Withheld(WithholdReason.PASSWORD), e.text)
        assertFalse(e.toString().contains("hunter2"))
        assertEquals(null, e.text.clearOrNull())
    }

    @Test fun `password input types are withheld`() {
        for (t in listOf(0x81, 0x91, 0xe1, 0x12)) {
            assertEquals(SafeText.Withheld(WithholdReason.PASSWORD), run(raw("x", signals(inputType = t))).text, "inputType $t")
        }
    }

    @Test fun `auth and payment hints are withheld`() {
        assertEquals(SafeText.Withheld(WithholdReason.AUTH_HINT), run(raw("123456", signals(hint = "Enter OTP"))).text)
        assertEquals(SafeText.Withheld(WithholdReason.AUTH_HINT), run(raw("abc", signals(hint = null, viewId = "com.x:id/pin_input"))).text)
        assertEquals(SafeText.Withheld(WithholdReason.PAYMENT_HINT), run(raw("abc", signals(hint = "Card number"))).text)
    }

    @Test fun `hint words do not match inside unrelated words`() {
        assertIs<SafeText.Clear>(run(raw("hi", signals(hint = "Shipping notes", viewId = "spinner_view"))).text)
    }

    @Test fun `card numbers and numeric codes are withheld`() {
        assertEquals(SafeText.Withheld(WithholdReason.PAYMENT_PATTERN), run(raw("4111 1111 1111 1111")).text)
        assertIs<SafeText.Clear>(run(raw("4111 1111 1111 1112")).text)
        assertEquals(SafeText.Withheld(WithholdReason.NUMERIC_CODE), run(raw("123456", signals(inputType = 2))).text)
    }

    @Test fun `digit only codes and otp sentences are withheld in any field`() {
        assertEquals(SafeText.Withheld(WithholdReason.NUMERIC_CODE), run(raw("123456")).text)
        assertEquals(SafeText.Withheld(WithholdReason.NUMERIC_CODE), run(raw("Your OTP is 483920, do not share", signals(editable = false), EventTypes.WINDOW_STATE)).text)
        assertIs<SafeText.Clear>(run(raw("call me at 5")).text)
        assertIs<SafeText.Clear>(run(raw("1234567890123")).text)
    }

    @Test fun `unlabeled webview input and missing node are ambiguous`() {
        assertEquals(SafeText.Withheld(WithholdReason.AMBIGUOUS), run(raw("abc", signals(webView = true, inputType = 0, hint = null))).text)
        assertEquals(SafeText.Withheld(WithholdReason.AMBIGUOUS), run(raw("abc", signals(node = false, hint = null))).text)
    }

    @Test fun `labeled native field is clear and keeps unicode`() {
        val e = run(raw("සිංහල 👍🏽"))
        assertEquals("සිංහල 👍🏽", (e.text as SafeText.Clear).value)
    }

    @Test fun `non text events from nodeless windows stay clear`() {
        val e = run(raw("Settings", signals(node = false, editable = false), EventTypes.WINDOW_STATE))
        assertIs<SafeText.Clear>(e.text)
    }

    @Test fun `filter off research switch lets password text through but default is on`() {
        val r = raw("hunter2", signals(isPassword = true))
        assertEquals(SafeText.Withheld(WithholdReason.PASSWORD), EventSanitizer.sanitize(r, "k", "i").text)
        assertEquals("hunter2", (EventSanitizer.sanitize(r, "k", "i", filterOn = false).text as SafeText.Clear).value)
    }
}
