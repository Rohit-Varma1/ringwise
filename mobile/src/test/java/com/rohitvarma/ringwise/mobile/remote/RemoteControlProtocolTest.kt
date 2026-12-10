package com.rohitvarma.ringwise.mobile.remote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class RemoteControlProtocolTest {
    private val now = Instant.parse("2026-10-27T10:00:00Z")

    private fun data(overrides: Map<String, Any?> = emptyMap()): Map<String, Any?> = mapOf(
        "schemaVersion" to 1L,
        "action" to "moveLater",
        "alarmId" to "alarm-1",
        "occurrenceId" to "occ-1",
        "scheduledAt" to 1_793_100_000_000L,
        "revision" to 3L,
        "expectedUpdatedAt" to 0L,
        "expectedEffectiveAt" to 1_793_100_000_000L,
        "minutes" to 15L,
        "title" to "Meds",
        "status" to "pending",
        "createdAt" to now.minusSeconds(5),
    ) + overrides

    private fun command(overrides: Map<String, Any?> = emptyMap()) =
        requireNotNull(decodeRemoteCommand("cmd_0123456789abcdef", data(overrides)))

    @Test
    fun `decodes a complete command`() {
        val command = command()
        assertEquals(RemoteAction.MOVE_LATER, command.action)
        assertEquals(15, command.minutes)
        assertEquals(3L, command.revision)
        assertEquals(now.minusSeconds(5), command.createdAt)
    }

    @Test
    fun `refuses unknown actions, other schema versions and missing fields`() {
        assertNull(decodeRemoteCommand("id", data(mapOf("action" to "deleteAll"))))
        assertNull(decodeRemoteCommand("id", data(mapOf("schemaVersion" to 2L))))
        assertNull(decodeRemoteCommand("id", data() - "scheduledAt"))
        assertNull(decodeRemoteCommand("id", data(mapOf("revision" to "3"))))
    }

    @Test
    fun `a fresh complete command may run`() {
        assertEquals(RemoteCommandCheck.Ok, checkRemoteCommand(command(), now))
    }

    @Test
    fun `a command seen after three minutes expires and is never applied`() {
        val late = command(mapOf("createdAt" to now.minusSeconds(181)))
        val check = checkRemoteCommand(late, now) as RemoteCommandCheck.Refuse
        assertEquals(RemoteControlProtocol.STATUS_EXPIRED, check.status)
        assertEquals(RemoteCommandCheck.Ok,
            checkRemoteCommand(command(mapOf("createdAt" to now.minusSeconds(179))), now))
    }

    @Test
    fun `a command from the future or without a time is refused`() {
        val ahead = checkRemoteCommand(command(mapOf("createdAt" to now.plusSeconds(120))), now)
        assertEquals(RemoteControlProtocol.STATUS_FAILED, (ahead as RemoteCommandCheck.Refuse).status)
        assertEquals(RemoteCommandCheck.Ok,
            checkRemoteCommand(command(mapOf("createdAt" to now.plusSeconds(25))), now))
        assertTrue(checkRemoteCommand(command(mapOf("createdAt" to now.plusSeconds(40))), now) is RemoteCommandCheck.Refuse)
        val untimed = checkRemoteCommand(command(mapOf("createdAt" to null)), now)
        assertTrue(untimed is RemoteCommandCheck.Refuse)
    }

    @Test
    fun `moves must be one the phone offers and carry the time the page saw`() {
        assertTrue(checkRemoteCommand(command(mapOf("minutes" to 7L)), now) is RemoteCommandCheck.Refuse)
        assertTrue(checkRemoteCommand(command(mapOf("minutes" to 0L)), now) is RemoteCommandCheck.Refuse)
        assertEquals(RemoteCommandCheck.Ok, checkRemoteCommand(command(mapOf("minutes" to 720L)), now))
        assertTrue(checkRemoteCommand(command(mapOf("expectedEffectiveAt" to 0L)), now) is RemoteCommandCheck.Refuse)
    }

    @Test
    fun `alarm actions need the alarm, ringing actions need the occurrence`() {
        for (action in listOf("skip", "undoSkip", "restore", "delete")) {
            assertTrue(checkRemoteCommand(command(mapOf("action" to action, "alarmId" to "")), now) is RemoteCommandCheck.Refuse)
            assertTrue(checkRemoteCommand(command(mapOf("action" to action, "revision" to 0L)), now) is RemoteCommandCheck.Refuse)
            assertEquals(RemoteCommandCheck.Ok, checkRemoteCommand(command(mapOf("action" to action)), now))
        }
        for (action in listOf("dismiss", "done")) {
            assertTrue(checkRemoteCommand(command(mapOf("action" to action, "occurrenceId" to "")), now) is RemoteCommandCheck.Refuse)
            assertEquals(RemoteCommandCheck.Ok, checkRemoteCommand(command(mapOf("action" to action)), now))
        }
        assertEquals(RemoteCommandCheck.Ok,
            checkRemoteCommand(command(mapOf("action" to "ping", "alarmId" to "", "occurrenceId" to "")), now))
        assertTrue(checkRemoteCommand(command(mapOf("action" to "confirmAwake")), now) is RemoteCommandCheck.Refuse)
        assertEquals(RemoteCommandCheck.Ok,
            checkRemoteCommand(command(mapOf("action" to "confirmAwake", "expectedUpdatedAt" to 5L)), now))
    }

    @Test
    fun `delete decodes and needs the alarm and the revision the page saw`() {
        assertEquals(RemoteAction.DELETE, command(mapOf("action" to "delete")).action)
        assertTrue(checkRemoteCommand(command(mapOf("action" to "delete", "revision" to 0L)), now) is RemoteCommandCheck.Refuse)
        val late = checkRemoteCommand(command(mapOf("action" to "delete", "createdAt" to now.minusSeconds(181))), now)
        assertEquals(RemoteControlProtocol.STATUS_EXPIRED, (late as RemoteCommandCheck.Refuse).status)
    }

    @Test
    fun `snooze lengths are bounded`() {
        assertTrue(checkRemoteCommand(command(mapOf("action" to "snooze", "minutes" to 0L)), now) is RemoteCommandCheck.Refuse)
        assertEquals(RemoteCommandCheck.Ok, checkRemoteCommand(command(mapOf("action" to "snooze", "minutes" to 10L)), now))
        assertTrue(checkRemoteCommand(command(mapOf("action" to "snooze", "minutes" to 100_000L)), now) is RemoteCommandCheck.Refuse)
    }

    @Test
    fun `minute labels read naturally`() {
        assertEquals("15 min", remoteMinutesLabel(15))
        assertEquals("2 h", remoteMinutesLabel(120))
        assertEquals("1 h 30 min", remoteMinutesLabel(90))
    }

    // ai sets a one-time alarm before a plan reset runs out (2026-11-20)
    private fun create(at: Instant, title: String = "Claude weekly reset expires Thu") = command(mapOf(
        "action" to "create", "alarmId" to "", "occurrenceId" to "", "scheduledAt" to at.toEpochMilli(),
        "revision" to 0L, "expectedEffectiveAt" to 0L, "minutes" to 0L, "title" to title,
    ))

    @Test
    fun `a create command for a future time may run`() {
        val c = create(now.plusSeconds(2 * 86_400))
        assertEquals(RemoteAction.CREATE, c.action)
        assertEquals(RemoteCommandCheck.Ok, checkRemoteCommand(c, now))
    }

    @Test
    fun `a create command needs a name and a time ahead, within a year`() {
        val noName = checkRemoteCommand(create(now.plusSeconds(3600), title = "  "), now) as RemoteCommandCheck.Refuse
        assertEquals(RemoteControlProtocol.STATUS_FAILED, noName.status)
        val past = checkRemoteCommand(create(now.plusSeconds(30)), now) as RemoteCommandCheck.Refuse
        assertTrue(past.message.contains("already passed"))
        val far = checkRemoteCommand(create(now.plusSeconds(401L * 86_400)), now) as RemoteCommandCheck.Refuse
        assertTrue(far.message.contains("too far"))
    }
}
