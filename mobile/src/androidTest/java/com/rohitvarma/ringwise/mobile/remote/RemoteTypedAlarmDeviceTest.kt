package com.rohitvarma.ringwise.mobile.remote

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.rohitvarma.ringwise.mobile.data.AlarmEntityMapper
import com.rohitvarma.ringwise.mobile.runtime.AlarmRuntime
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Instant
import java.util.UUID

/**
 * A typed alarm through the phone's real executor and database: read, set, set again, undone.
 * Its alarms are days ahead and removed again. Opt in with `-e typedAlarm true`.
 */
@RunWith(AndroidJUnit4::class)
class RemoteTypedAlarmDeviceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val executor = RemoteCommandExecutor(context)

    private fun command(action: RemoteAction, request: RemoteAlarmRequest) = RemoteCommand(
        id = "w${UUID.randomUUID()}", action = action, alarmId = "", occurrenceId = "", scheduledAt = 0, revision = 0,
        expectedUpdatedAt = 0, expectedEffectiveAt = 0, minutes = 0, title = "", createdAt = Instant.now(),
        confirmedAt = Instant.now(), request = request,
    )

    private suspend fun all() = AlarmRuntime.database(context).alarmDao().getAll().map(AlarmEntityMapper::toDomain)

    private suspend fun planned(id: String) =
        AlarmRuntime.upcomingAlarmController(context).load(200).filter { it.occurrence.alarmId == id }

    private suspend fun preview(text: String, answers: List<String> = emptyList()): RemoteAlarmRequest {
        val asked = RemoteAlarmRequest(text, answers, "", 0, "", emptyList())
        val before = all().size
        val outcome = executor.execute(command(RemoteAction.DRAFT_ALARM, asked))
        assertEquals(outcome.message, RemoteControlProtocol.STATUS_DONE, outcome.status)
        assertEquals("looking saves nothing", before, all().size)
        val reply = requireNotNull(outcome.reply)
        return asked.copy(key = "w" + UUID.randomUUID().toString().replace("-", ""),
            readAt = reply["readAt"] as Long, fingerprint = reply["fingerprint"] as String)
    }

    private suspend fun set(request: RemoteAlarmRequest) = executor.execute(command(RemoteAction.SET_ALARM, request))

    @Suppress("UNCHECKED_CAST")
    private fun revisions(outcome: RemoteCommandOutcome) = requireNotNull(outcome.reply)["revisions"] as List<Long>

    @Test
    fun setOnceHoweverOftenSentAndUndone() = runBlocking {
        assumeTrue(InstrumentationRegistry.getArguments().getString("typedAlarm") == "true")
        val before = all().map { it.id }.toSet()
        val request = preview("in 3 days at 4:17 pm zz web test one")
        val first = set(request)
        assertEquals(first.message, RemoteControlProtocol.STATUS_DONE, first.status)
        val made = all().filter { it.id !in before }
        assertEquals(1, made.size)
        assertEquals(RemoteTypedAlarm.alarmId(request.key, 0), made.single().id)
        assertEquals("scheduled", 1, planned(made.single().id).size)
        // Sent again, and found interrupted after saving: the same alarm, no second one.
        assertEquals(RemoteControlProtocol.STATUS_DONE, set(request).status)
        assertEquals(RemoteControlProtocol.STATUS_DONE,
            requireNotNull(executor.settleInterrupted(command(RemoteAction.SET_ALARM, request))).status)
        assertEquals(before.size + 1, all().size)
        // Undo, twice; then a stray retry of the Set must not bring it back.
        val undo = request.copy(revisions = revisions(first))
        assertEquals(RemoteControlProtocol.STATUS_DONE, executor.execute(command(RemoteAction.UNDO_ALARM, undo)).status)
        assertEquals(before, all().map { it.id }.toSet())
        assertTrue(planned(made.single().id).isEmpty())
        assertEquals(RemoteControlProtocol.STATUS_DONE, executor.execute(command(RemoteAction.UNDO_ALARM, undo)).status)
        val stray = set(request)
        assertEquals(RemoteControlProtocol.STATUS_FAILED, stray.status)
        assertTrue(stray.message, "deleted since" in stray.message)
        assertEquals(before, all().map { it.id }.toSet())
    }

    @Test
    fun twoAlarmsOneDeletedSinceAndOneEdited() = runBlocking {
        assumeTrue(InstrumentationRegistry.getArguments().getString("typedAlarm") == "true")
        val before = all().map { it.id }.toSet()
        val request = preview("tomorrow 11:13 am and 6:13 pm zz web test two")
        val repository = AlarmRuntime.repository(context)
        val ids = (0..1).map { RemoteTypedAlarm.alarmId(request.key, it) }
        try {
            assertEquals(2, revisions(set(request)).size)
            assertEquals(before + ids, all().map { it.id }.toSet())
            // The first deleted on the phone, the second edited: Undo leaves the edited one and says so.
            repository.delete(ids[0])
            assertEquals(listOf(0L, 1L), revisions(set(request)))
            val second = requireNotNull(repository.alarm(ids[1]))
            repository.save(second.copy(label = "zz edited", revision = second.revision + 1, updatedAt = Instant.now()))
            val undone = executor.execute(command(RemoteAction.UNDO_ALARM, request.copy(revisions = listOf(1L, 1L))))
            assertEquals(RemoteControlProtocol.STATUS_FAILED, undone.status)
            assertTrue(undone.message, "was changed on the phone" in undone.message)
            assertEquals("zz edited", repository.alarm(ids[1])?.label)
        } finally {
            ids.forEach { repository.delete(it) }
            AlarmRuntime.reconciler(context).reconcile()
        }
        assertEquals(before, all().map { it.id }.toSet())
    }

    @Test
    fun repeatsQuestionsAndRefusals() = runBlocking {
        assumeTrue(InstrumentationRegistry.getArguments().getString("typedAlarm") == "true")
        val before = all().map { it.id }.toSet()
        // A question, answered.
        val asked = executor.execute(command(RemoteAction.DRAFT_ALARM,
            RemoteAlarmRequest("zz web test tomorrow 6:30", emptyList(), "", 0, "", emptyList())))
        assertEquals("ask", asked.reply?.get("kind"))
        val answered = preview("zz web test tomorrow 6:30", listOf("PM"))
        // A wrong fingerprint, a stale preview, and an interrupted Set that saved nothing: nothing saved.
        assertEquals(RemoteControlProtocol.STATUS_FAILED, set(answered.copy(fingerprint = "0".repeat(64))).status)
        assertEquals(RemoteControlProtocol.STATUS_FAILED, set(answered.copy(readAt = answered.readAt - 7_200_000)).status)
        val interrupted = requireNotNull(executor.settleInterrupted(command(RemoteAction.SET_ALARM, answered)))
        assertEquals(RemoteControlProtocol.STATUS_FAILED, interrupted.status)
        assertEquals(before, all().map { it.id }.toSet())
        assertNull(RemoteTypedAlarm.decode("x"))
        // A repeat.
        val weekly = preview("every monday 5:43 am zz web test weekly")
        val outcome = set(weekly)
        val id = RemoteTypedAlarm.alarmId(weekly.key, 0)
        assertTrue(planned(id).isNotEmpty())
        assertEquals(RemoteControlProtocol.STATUS_DONE,
            executor.execute(command(RemoteAction.UNDO_ALARM, weekly.copy(revisions = revisions(outcome)))).status)
        assertEquals(before, all().map { it.id }.toSet())
    }
}
