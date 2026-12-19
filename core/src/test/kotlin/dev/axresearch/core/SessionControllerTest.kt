package dev.axresearch.core

import dev.axresearch.core.session.EndReason
import dev.axresearch.core.session.SessionController
import dev.axresearch.core.session.SessionState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

class SessionControllerTest {
    private var mono = 0L
    private var ids = 0
    private val ended = mutableListOf<SessionState.Ended>()
    private fun controller() = SessionController({ mono }, { 1_000_000 + mono }, { "s${ids++}" }).also { it.onEnded = { e -> ended += e } }

    @Test fun `ttl expiry ends the session once`() {
        val c = controller()
        assertIs<SessionController.StartResult.Started>(c.start("pkg", 60_000, "gboard"))
        mono = 59_999
        assertIs<SessionState.Active>(c.state())
        mono = 60_000
        val s = c.state()
        assertIs<SessionState.Ended>(s)
        assertEquals(EndReason.EXPIRED, s.reason)
        c.state(); c.state()
        assertEquals(1, ended.size)
    }

    @Test fun `stop ends immediately as stopped`() {
        val c = controller()
        c.start("pkg", 120_000, "unknown")
        mono = 10
        assertEquals(EndReason.STOPPED, c.stop()?.reason)
        assertNull(c.stop())
        assertEquals(1, ended.size)
    }

    @Test fun `only one session and bounded ttl and explicit target`() {
        val c = controller()
        assertIs<SessionController.StartResult.Rejected>(c.start("", 120_000, "x"))
        assertIs<SessionController.StartResult.Rejected>(c.start("pkg", 1_000, "x"))
        assertIs<SessionController.StartResult.Rejected>(c.start("pkg", 99_999_999, "x"))
        assertIs<SessionController.StartResult.Started>(c.start("pkg", 120_000, "x"))
        assertIs<SessionController.StartResult.Rejected>(c.start("other", 120_000, "x"))
    }

    @Test fun `can start again after expiry`() {
        val c = controller()
        c.start("pkg", 60_000, "x")
        mono = 70_000
        assertIs<SessionController.StartResult.Started>(c.start("pkg2", 60_000, "x"))
        assertEquals(1, ended.size)
    }
}
