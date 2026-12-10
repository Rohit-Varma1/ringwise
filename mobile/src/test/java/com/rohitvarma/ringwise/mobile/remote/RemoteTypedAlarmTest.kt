package com.rohitvarma.ringwise.mobile.remote

import com.rohitvarma.ringwise.core.RecurrenceRule
import com.rohitvarma.ringwise.mobile.remote.RemoteTypedAlarm.Reading
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime

class RemoteTypedAlarmTest {
    private val zone = ZoneId.of("America/Chicago")
    private val later = ZonedDateTime.now(zone).plusDays(1).withHour(15).withMinute(0).withSecond(20).withNano(0)
    private val readAt: Instant = later.toInstant()

    private fun read(text: String, answers: List<String> = emptyList(), at: Instant = readAt, inZone: ZoneId = zone) =
        RemoteTypedAlarm.read(text, answers, at, inZone)

    private fun understood(text: String, answers: List<String> = emptyList()) = read(text, answers) as Reading.Understood

    private fun request(text: String, reading: Reading.Understood, answers: List<String> = emptyList()) =
        RemoteAlarmRequest(text, answers, "key_0123456789abcdef", readAt.toEpochMilli(), reading.fingerprint, emptyList())

    @Test
    fun `a one-time line is read and its ring shown`() {
        val reading = understood("tomorrow 7 am gym")
        val alarm = reading.alarms.single()
        assertEquals("Gym", alarm.label)
        assertTrue(alarm.schedule.rule is RecurrenceRule.Once)
        assertEquals(listOf(later.plusDays(1).withHour(7).withSecond(0).toInstant()), reading.rings.single())
        val item = (RemoteTypedAlarm.previewReply(reading, readAt, zone)["items"] as List<*>).single() as Map<*, *>
        assertEquals("", item["repeat"])
    }

    @Test
    fun `a repeat shows its next three rings`() {
        val reading = understood("every 2nd saturday of the month 9 am laundry")
        assertTrue(reading.alarms.single().schedule.rule is RecurrenceRule.Monthly)
        assertEquals(3, reading.rings.single().size)
        reading.rings.single().forEach { ring ->
            val at = ring.atZone(zone)
            assertEquals(java.time.DayOfWeek.SATURDAY, at.dayOfWeek)
            assertTrue(at.dayOfMonth in 8..14)
            assertEquals(9, at.hour)
        }
        val item = (RemoteTypedAlarm.previewReply(reading, readAt, zone)["items"] as List<*>).single() as Map<*, *>
        assertEquals("Monthly · second saturday", item["repeat"])
    }

    @Test
    fun `a missing AM or PM is asked, and the answer completes it`() {
        assertEquals("6:30 AM or PM?", (read("gym tomorrow 6:30") as Reading.Ask).question)
        val answered = understood("gym tomorrow 6:30", listOf("pm"))
        assertEquals(18, answered.rings.single().single().atZone(zone).hour)
    }

    @Test
    fun `three useless answers end in a refusal, not another question`() {
        assertTrue(read("gym tomorrow 6:30", listOf("x", "y", "z")) is Reading.Refused)
    }

    @Test
    fun `the examples on the page are read`() {
        assertEquals("Gym", understood("tomorrow 7 am gym").alarms.single().label)
        val oven = understood("in 45 minutes check the oven")
        assertEquals("Check the oven", oven.alarms.single().label)
        assertTrue(oven.rings.single().single() in readAt.plusSeconds(2700)..readAt.plusSeconds(2760))
        val trash = understood("every Monday 8 pm take out trash")
        assertEquals("Take out trash", trash.alarms.single().label)
        val item = (RemoteTypedAlarm.previewReply(trash, readAt, zone)["items"] as List<*>).single() as Map<*, *>
        assertEquals("Weekly · Mon", item["repeat"])
        assertTrue(trash.rings.single().all { it.atZone(zone).dayOfWeek == java.time.DayOfWeek.MONDAY && it.atZone(zone).hour == 20 })
    }

    @Test
    fun `refusals are worded for typing`() {
        val refused = read("gym at 29:70") as Reading.Refused
        assertTrue(refused.message, refused.message.startsWith("Please type"))
    }

    @Test
    fun `in 20 minutes keeps the time that was shown when set five minutes later`() {
        val reading = understood("in 20 minutes tea")
        val set = read("in 20 minutes tea") // the phone reads it again at the same moment
        assertNull(RemoteTypedAlarm.refuseSet(request("in 20 minutes tea", reading), set, readAt.plusSeconds(300)))
        assertEquals(reading.rings, (set as Reading.Understood).rings)
    }

    @Test
    fun `a ring already past, an old preview or a changed reading is not set`() {
        val tea = understood("in 20 minutes tea")
        assertNotNull(RemoteTypedAlarm.refuseSet(request("in 20 minutes tea", tea), tea, tea.rings[0][0]))
        assertNotNull(RemoteTypedAlarm.refuseSet(request("in 20 minutes tea", tea), tea, tea.rings[0][0].minusSeconds(9)))
        assertNull(RemoteTypedAlarm.refuseSet(request("in 20 minutes tea", tea), tea, tea.rings[0][0].minusSeconds(11)))
        val gym = understood("tomorrow 7 am gym")
        assertNotNull(RemoteTypedAlarm.refuseSet(request("tomorrow 7 am gym", gym), gym, readAt.plusSeconds(3601)))
        assertNull(RemoteTypedAlarm.refuseSet(request("tomorrow 7 am gym", gym), gym, readAt.plusSeconds(3600)))
        val elsewhere = read("tomorrow 7 am gym", inZone = ZoneId.of("Asia/Kolkata"))
        assertNotNull(RemoteTypedAlarm.refuseSet(request("tomorrow 7 am gym", gym), elsewhere, readAt.plusSeconds(5)))
        val other = understood("tomorrow 8 am gym")
        assertNotNull(RemoteTypedAlarm.refuseSet(request("tomorrow 7 am gym", gym), other, readAt.plusSeconds(5)))
        assertNotNull(RemoteTypedAlarm.refuseSet(request("x", gym), read("gym at 29:70"), readAt.plusSeconds(5)))
    }

    @Test
    fun `names over the zone and the clock change stay on the local time`() {
        val day = ZonedDateTime.of(2027, 3, 13, 20, 0, 0, 0, zone).toInstant() // clocks go forward that night
        val reading = read("tomorrow 7 am gym", at = day) as Reading.Understood
        assertEquals(7, reading.rings.single().single().atZone(zone).hour)
        assertEquals(14, reading.rings.single().single().atZone(zone).dayOfMonth)
    }

    @Test
    fun `just before midnight, tomorrow is the day after`() {
        val night = ZonedDateTime.of(2027, 5, 4, 23, 59, 58, 0, zone).toInstant()
        val reading = read("tomorrow 7 am gym", at = night) as Reading.Understood
        assertEquals(5, reading.rings.single().single().atZone(zone).dayOfMonth)
    }

    @Test
    fun `two times make two alarms with their own ids, the same on every retry`() {
        val reading = understood("tomorrow 11 am and 6 pm call mom")
        assertEquals(2, reading.alarms.size)
        val first = RemoteTypedAlarm.withIds(reading.alarms, "key_0123456789abcdef", readAt)
        val again = RemoteTypedAlarm.withIds(understood("tomorrow 11 am and 6 pm call mom").alarms, "key_0123456789abcdef", readAt)
        assertEquals(first.map { it.id }, again.map { it.id })
        assertNotEquals(first[0].id, first[1].id)
        assertNotEquals(first.map { it.id },
            RemoteTypedAlarm.withIds(reading.alarms, "key_fedcba9876543210", readAt).map { it.id })
    }

    @Test
    fun `set and undo need a key and a recent tap, draft needs words`() {
        val now = Instant.parse("2026-12-01T10:00:00Z")
        fun command(action: String, request: Map<String, Any?>?, tapped: Instant? = now.minusSeconds(5)) = requireNotNull(
            decodeRemoteCommand("cmd_0123456789abcdef", mapOf(
                "schemaVersion" to 1L, "action" to action, "alarmId" to "", "occurrenceId" to "", "scheduledAt" to 0L,
                "revision" to 0L, "expectedUpdatedAt" to 0L, "expectedEffectiveAt" to 0L, "minutes" to 0L, "title" to "",
                "createdAt" to now.minusSeconds(2), "confirmedAt" to tapped, "request" to request)))
        val full = mapOf("text" to "tomorrow 7 am gym", "answers" to emptyList<String>(), "key" to "key_0123456789abcdef",
            "readAt" to 1L, "fingerprint" to "f", "revisions" to listOf(1L))
        for (action in listOf("draftAlarm", "setAlarm", "undoAlarm")) {
            assertEquals(action, RemoteCommandCheck.Ok, checkRemoteCommand(command(action, full), now))
            assertTrue(action, checkRemoteCommand(command(action, null), now) is RemoteCommandCheck.Refuse)
        }
        for (action in listOf("setAlarm", "undoAlarm")) {
            assertTrue(checkRemoteCommand(command(action, full, tapped = null), now) is RemoteCommandCheck.Refuse)
            assertTrue(checkRemoteCommand(command(action, full + ("key" to "short")), now) is RemoteCommandCheck.Refuse)
            val late = checkRemoteCommand(command(action, full, tapped = now.minusSeconds(181)), now) as RemoteCommandCheck.Refuse
            assertEquals(RemoteControlProtocol.STATUS_EXPIRED, late.status)
        }
        assertTrue(checkRemoteCommand(command("setAlarm", full + ("fingerprint" to "")), now) is RemoteCommandCheck.Refuse)
        assertTrue(checkRemoteCommand(command("undoAlarm", full + ("revisions" to emptyList<Long>())), now) is RemoteCommandCheck.Refuse)
        assertTrue(checkRemoteCommand(command("draftAlarm", full + ("text" to "x".repeat(301))), now) is RemoteCommandCheck.Refuse)
        assertTrue(checkRemoteCommand(command("draftAlarm", full + ("answers" to listOf("a", "b", "c", "d"))), now) is RemoteCommandCheck.Refuse)
    }
}
