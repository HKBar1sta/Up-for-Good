/*
 * Up for Good 0.4.0: tests of the alarm service's bookkeeping when it rings
 * and is dismissed, and of the editor's "Save" (gate 3), on a simulated phone
 * with the app's own Hilt.
 * Added in 2026 to a fork of NFC Alarm Clock. GPL-3.0-or-later.
 */
package com.nfcalarmclock.stayup

import android.app.AlarmManager
import android.content.Context
import android.content.Intent
import android.database.sqlite.SQLiteException
import android.os.Looper
import android.os.SystemClock
import android.view.View
import android.widget.TextView
import androidx.media3.common.util.UnstableApi
import com.nfcalarmclock.NacNfcAlarmClockApplication
import com.nfcalarmclock.R
import com.nfcalarmclock.alarm.activealarm.NacActiveAlarmService
import com.nfcalarmclock.alarm.activealarm.NacDismissErroneousActiveAlarmService
import com.nfcalarmclock.alarm.db.NacAlarm
import com.nfcalarmclock.db.NacAlarmDatabase
import com.nfcalarmclock.system.NacCalendar.Day
import com.nfcalarmclock.system.addAlarm
import com.nfcalarmclock.system.getAlarm
import com.nfcalarmclock.system.scheduler.NacScheduler
import java.util.Calendar
import java.util.EnumSet
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ServiceController
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlarmManager

@UnstableApi
@RunWith(RobolectricTestRunner::class)
@Config(application = NacNfcAlarmClockApplication::class,
	shadows = [UfgAlarmManagerShadow::class, UfgNotificationShadow::class])
class UfgServiceTest
{

	private lateinit var app: android.app.Application

	@Before
	fun start()
	{
		app = RuntimeEnvironment.getApplication()
	}

	@After
	fun forget()
	{
		NacAlarmDatabase.close(RuntimeEnvironment.getApplication())
		StayUp.isRinging = false
		StayUp.ringServiceUp = false
		StayUp.ringingAlarmId = 0
		StayUp.ringingSince = 0
		StayUp.reRingWindow = 0
		StayUp.secondRing = null
	}

	private val dao get() = NacAlarmDatabase.getInstance(app).alarmDao()

	private fun save(hour: Int): NacAlarm
	{
		val alarm = NacAlarm.build().apply {
			this.hour = hour
			minute = 0
			days = EnumSet.allOf(Day::class.java)
			shouldRepeat = true
			name = "Work"
			isEnabled = true
			UfgAlarms.normalise(this)
		}

		alarm.id = runBlocking { dao.insert(alarm) }
		return alarm
	}

	/** Run the main looper until the condition holds; Room answers from its own threads. */
	private fun settle(what: String, until: () -> Boolean)
	{
		for (i in 0 until 300)
		{
			shadowOf(Looper.getMainLooper()).idle()

			if (until())
			{
				return
			}

			Thread.sleep(10)
		}

		throw AssertionError("did not settle: $what")
	}

	/**
	 * Run the main looper for a while: what is left of a dismissal that was
	 * overtaken has nothing of its own to wait for.
	 */
	private fun drain()
	{
		for (i in 0 until 60)
		{
			shadowOf(Looper.getMainLooper()).idle()
			Thread.sleep(10)
		}
	}

	private fun ring(alarm: NacAlarm): ServiceController<NacActiveAlarmService>
	{
		return Robolectric.buildService(NacActiveAlarmService::class.java,
			NacActiveAlarmService.getStartIntent(app, alarm)).create().startCommand(0, 1)
	}

	private fun row(id: Long): NacAlarm? = runBlocking { dao.findAlarm(id) }

	private fun ordinaryRings(): Int = ordinaryRingsSet().size

	/** The ordinary rings set with the phone's alarm clock: no nudge, no second ring. */
	private fun ordinaryRingsSet(): List<ShadowAlarmManager.ScheduledAlarm>
	{
		val manager = app.getSystemService(Context.ALARM_SERVICE) as AlarmManager

		@Suppress("DEPRECATION")
		return shadowOf(manager).scheduledAlarms.filter { set ->
			val intent = set.operation?.let { shadowOf(it).savedIntent } ?: return@filter false

			!intent.getBooleanExtra(StayUp.EXTRA_RERING, false)
				&& (intent.component?.className != StayUpNudgeReceiver::class.java.name)
		}
	}

	/** Another alarm delivered to the service that is ringing. */
	private fun ring(service: ServiceController<NacActiveAlarmService>, alarm: NacAlarm, startId: Int)
	{
		service.get().onStartCommand(NacActiveAlarmService.getStartIntent(app, alarm), 0, startId)
	}

	/** Let the clock run on a little, as a ring does, without running anything that is due. */
	private fun timePasses()
	{
		Thread.sleep(20)
		SystemClock.sleep(20)
	}

	// ------------------------------------------------------------ gate 3, finding 2

	@Test
	fun anAlarmDeletedWhileItRingsIsNotSetAgainWhenDismissed()
	{
		val alarm = save(6)
		val service = ring(alarm)

		settle("the ring is written") { row(alarm.id)?.isActive == true }
		runBlocking { dao.delete(alarm) }
		service.get().dismiss()
		settle("the service stops") { shadowOf(service.get()).isStoppedBySelf }

		assertNull(row(alarm.id))
		assertEquals(0, ordinaryRings())
	}

	@Test
	fun anAlarmSwitchedOffWhileItRingsStaysOffWhenDismissed()
	{
		val alarm = save(6)
		val service = ring(alarm)

		settle("the ring is written") { row(alarm.id)?.isActive == true }
		runBlocking { dao.update(requireNotNull(row(alarm.id)).apply { isEnabled = false }) }
		service.get().dismiss()
		settle("the service stops") { shadowOf(service.get()).isStoppedBySelf }

		assertFalse(requireNotNull(row(alarm.id)).isEnabled)
		assertEquals(0, ordinaryRings())
	}

	@Test
	fun aRingDeliveredForAnAlarmSwitchedOffRingsAndLeavesItOff()
	{
		val alarm = save(6)

		runBlocking { dao.update(requireNotNull(row(alarm.id)).apply { isEnabled = false }) }

		// The delivery was on its way: its parcel still says on
		ring(alarm)
		settle("the ring is written") { row(alarm.id)?.isActive == true }

		assertTrue(StayUp.isRinging)
		assertEquals(alarm.id, StayUp.ringingAlarmId)
		assertFalse(requireNotNull(row(alarm.id)).isEnabled)
	}

	@Test
	fun anAlarmMovedWhileItRingsKeepsItsNewTimeWhenDismissed()
	{
		val alarm = save(6)
		val service = ring(alarm)

		settle("the ring is written") { row(alarm.id)?.isActive == true }
		runBlocking { dao.update(requireNotNull(row(alarm.id)).apply { hour = 9; minute = 30 }) }
		service.get().dismiss()
		settle("the service stops") { shadowOf(service.get()).isStoppedBySelf }

		// The service is let go as Android lets it go once it has stopped
		service.destroy()
		drain()

		val stored = requireNotNull(row(alarm.id))
		val set = ordinaryRingsSet().single()
		val at = Calendar.getInstance().apply { timeInMillis = set.triggerAtMs }

		assertEquals(9, stored.hour)
		assertEquals(30, stored.minute)
		assertFalse(stored.isActive)
		assertEquals(9, at.get(Calendar.HOUR_OF_DAY))
		assertEquals(30, at.get(Calendar.MINUTE))
		@Suppress("DEPRECATION")
		val operation = requireNotNull(set.operation)

		assertEquals(9, requireNotNull(shadowOf(operation).savedIntent.getAlarm()).hour)
	}

	@Test
	fun anAlarmEditedWhileItRingsKeepsTheEditWhenTheServiceIsStopped()
	{
		val alarm = save(6)
		val service = ring(alarm)

		settle("the ring is written") { row(alarm.id)?.isActive == true }
		runBlocking { dao.update(requireNotNull(row(alarm.id)).apply { hour = 9 }) }
		service.destroy()
		settle("the ring is let go") { row(alarm.id)?.isActive == false }
		drain()

		assertEquals(9, requireNotNull(row(alarm.id)).hour)
	}

	@Test
	fun aRingDisplacedByAnotherKeepsAMoveMadeWhileItRangAndIsChargedItsTime()
	{
		val alarm = save(6)
		val other = save(7)
		val service = ring(alarm)

		settle("the ring is written") { row(alarm.id)?.isActive == true }
		runBlocking { dao.update(requireNotNull(row(alarm.id)).apply { hour = 9; minute = 30 }) }
		timePasses()
		ring(service, other, startId = 2)
		settle("the other alarm is written") { row(other.id)?.isActive == true }
		settle("its time is charged") { (row(alarm.id)?.timeActive ?: 0L) > 0L }
		drain()

		val stored = requireNotNull(row(alarm.id))

		assertEquals(9, stored.hour)
		assertEquals(30, stored.minute)
		assertTrue(stored.isActive)
		assertTrue(stored.timeActive > 0L)
	}

	@Test
	fun aRingDisplacedByAnotherKeepsASwitchOffMadeWhileItRangAndIsChargedItsTime()
	{
		val alarm = save(6)
		val other = save(7)
		val service = ring(alarm)

		settle("the ring is written") { row(alarm.id)?.isActive == true }
		runBlocking { dao.update(requireNotNull(row(alarm.id)).apply { isEnabled = false }) }
		timePasses()
		ring(service, other, startId = 2)
		settle("the other alarm is written") { row(other.id)?.isActive == true }
		settle("its time is charged") { (row(alarm.id)?.timeActive ?: 0L) > 0L }
		drain()

		val stored = requireNotNull(row(alarm.id))

		assertFalse(stored.isEnabled)
		assertTrue(stored.timeActive > 0L)
	}

	@Test
	fun aRowWithAnHourlyRepeatFromAnEarlierVersionIsDismissedOnTheWeeklyCadence()
	{
		// gate 3: upstream's units, as a row from before 0.2.0 may still hold
		val alarm = NacAlarm.build().apply {
			hour = 6
			minute = 30
			days = EnumSet.allOf(Day::class.java)
			shouldRepeat = true
			repeatFrequency = 3
			repeatFrequencyUnits = 2
			name = "Work"
			isEnabled = true
			isActive = true
		}

		alarm.id = runBlocking { dao.insert(alarm) }

		val found = runBlocking { UfgAlarmRows.dismissRow(app, alarm.id, onlyIfActive = false) }
		val stored = requireNotNull(row(alarm.id))

		assertEquals(6, stored.hour)
		assertEquals(30, stored.minute)
		assertEquals(4, stored.repeatFrequencyUnits)
		assertEquals(1, stored.repeatFrequency)
		assertFalse(stored.isActive)

		NacScheduler.update(app, (found as UfgAlarmRow.Found).alarm)

		val set = ordinaryRingsSet().single()
		val at = Calendar.getInstance().apply { timeInMillis = set.triggerAtMs }

		assertEquals(6, at.get(Calendar.HOUR_OF_DAY))
		assertEquals(30, at.get(Calendar.MINUTE))
		assertTrue(set.triggerAtMs - System.currentTimeMillis() <= DAY_MS)
	}

	@Test
	fun aFallbackWriteGivesTheRowsWritten()
	{
		assertEquals(0, runBlocking { UfgAlarmRows.fallbackWrite(1) { 0 } })
		assertEquals(1, runBlocking { UfgAlarmRows.fallbackWrite(1) { 1 } })
	}

	@Test
	fun aFallbackWriteThatFailsIsReportedAndDoesNotThrow()
	{
		assertNull(runBlocking { UfgAlarmRows.fallbackWrite(1) { throw SQLiteException("locked") } })
		assertNull(runBlocking { UfgAlarmRows.fallbackWrite(1) { throw IllegalStateException("closed") } })
	}

	@Test(expected = CancellationException::class)
	fun aCancelledFallbackWriteIsNotTakenForAFailure()
	{
		runBlocking { UfgAlarmRows.fallbackWrite(1) { throw CancellationException("cancelled") } }
	}

	// ------------------------------------------------------------ gate 3, finding 3

	@Test
	fun aDismissalOvertakenByTheNextAlarmLeavesThatAlarmRinging()
	{
		val first = save(6)
		val next = save(7)
		val service = ring(first)

		settle("the first ring is written") { row(first.id)?.isActive == true }

		// The dismissal waits on the database; the next alarm comes in meanwhile
		service.get().dismiss()
		ring(service, next, startId = 2)
		drain()

		assertTrue(StayUp.isRinging)
		assertEquals(next.id, StayUp.ringingAlarmId)
		assertFalse(shadowOf(service.get()).isStoppedBySelf)
		assertTrue(requireNotNull(row(next.id)).isActive)

		// The first alarm's own bookkeeping was still done
		assertFalse(requireNotNull(row(first.id)).isActive)
	}

	// ------------------------------------------------------------ gate 3, finding 4

	@Test
	fun aRowLeftMarkedRingingIsPutRightAndSetAgain()
	{
		val alarm = save(6)

		runBlocking { dao.update(requireNotNull(row(alarm.id)).apply { isActive = true }) }

		val service = Robolectric.buildService(NacDismissErroneousActiveAlarmService::class.java,
			Intent(Intent.ACTION_DEFAULT, null, app, NacDismissErroneousActiveAlarmService::class.java)
				.addAlarm(row(alarm.id))).create().startCommand(0, 1)

		settle("the service stops") { shadowOf(service.get()).isStoppedBySelf }

		assertFalse(requireNotNull(row(alarm.id)).isActive)
		assertEquals(1, ordinaryRings())
	}

	@Test
	fun theCleanUpKeepsARowSwitchedOffThoughItsCopySaysOn()
	{
		val alarm = save(6)

		// The main screen's copy says on; the row was switched off since
		val parcel = requireNotNull(row(alarm.id)).apply { isActive = true }

		runBlocking { dao.update(requireNotNull(row(alarm.id)).apply { isActive = true; isEnabled = false }) }

		val service = Robolectric.buildService(NacDismissErroneousActiveAlarmService::class.java,
			Intent(Intent.ACTION_DEFAULT, null, app, NacDismissErroneousActiveAlarmService::class.java)
				.addAlarm(parcel)).create().startCommand(0, 1)

		settle("the service stops") { shadowOf(service.get()).isStoppedBySelf }

		val stored = requireNotNull(row(alarm.id))

		assertFalse(stored.isEnabled)
		assertFalse(stored.isActive)
		assertEquals(0, ordinaryRings())
	}

	@Test
	fun theCleanUpLeavesARowAloneWhileTheRingServiceHandsOn()
	{
		// gate 3: a dismissal has cleared the ringing state and has yet to ring
		// the alarm it displaced again
		val alarm = save(6)

		runBlocking {
			dao.update(requireNotNull(row(alarm.id)).apply {
				days = EnumSet.noneOf(Day::class.java)
				shouldRepeat = false
				isActive = true
			})
		}

		val before = requireNotNull(row(alarm.id))

		StayUp.ringServiceUp = true

		val service = Robolectric.buildService(NacDismissErroneousActiveAlarmService::class.java,
			Intent(Intent.ACTION_DEFAULT, null, app, NacDismissErroneousActiveAlarmService::class.java)
				.addAlarm(before)).create().startCommand(0, 1)

		settle("the service stops") { shadowOf(service.get()).isStoppedBySelf }
		drain()

		val stored = requireNotNull(row(alarm.id))

		assertTrue(stored.isEnabled)
		assertTrue(stored.isActive)
		assertEquals(before, stored)
		assertEquals(0, ordinaryRings())
	}

	// ------------------------------------------------------------ gate 3, finding 5

	@Test
	fun aSecondRingTakenOverWritesNothingToItsAlarm()
	{
		val alarm = save(6)
		val other = save(7)
		val now = System.currentTimeMillis()
		val store = StayUpStore(app)

		store.config = StayUpConfig(insideHash = StayUpLogic.hash("inside"), outsideHash = StayUpLogic.hash("outside"))
		store.window = StayUpWindow(openedAt = now - 25 * 60_000L, deadline = now - 2 * 60_000L, alarmId = alarm.id)

		val service = Robolectric.buildService(NacActiveAlarmService::class.java,
			NacActiveAlarmService.getStartIntent(app, alarm)
				.putExtra(StayUp.EXTRA_RERING, true)
				.putExtra(StayUp.EXTRA_WINDOW, store.window.openedAt)).create().startCommand(0, 1)

		settle("the second ring is in hand") { StayUp.reRingWindow == store.window.openedAt }

		val before = requireNotNull(row(alarm.id))

		timePasses()
		ring(service, other, startId = 2)
		settle("the other alarm is written") { row(other.id)?.isActive == true }

		val after = requireNotNull(row(alarm.id))

		assertEquals(0L, after.timeActive)
		assertEquals(before, after)
	}

	// ------------------------------------------------------------ gate 3, finding 6

	@Test
	fun aNewAlarmSavedAsTheEditorIsMadeAgainIsStoredOnce()
	{
		val editor = Robolectric.buildActivity(UfgAlarmActivity::class.java,
			UfgAlarmActivity.intent(app, 0)).setup()

		settle("the new alarm is shown") {
			editor.get().findViewById<TextView>(R.id.ufg_alarm_time_text).text.isNotEmpty()
		}

		// The screen turns as the alarm is stored. The editor made again waits
		// for that save and closes: a second "Save" would store it again, or
		// fail on its ID
		editor.get().findViewById<View>(R.id.ufg_alarm_save).performClick()
		editor.recreate()
		editor.get().findViewById<View>(R.id.ufg_alarm_save).performClick()
		drain()

		assertTrue(editor.get().isFinishing)
		assertEquals(1, runBlocking { dao.getAllAlarms() }.size)
	}

	// ------------------------------------------------------------ 0.5.0, gate 3, finding 1

	/** A row with what the main screen's upkeep puts right: a time rung left from a ring, and a hidden option. */
	private fun saveUntidy(hour: Int): NacAlarm
	{
		val alarm = save(hour)

		runBlocking { dao.update(requireNotNull(row(alarm.id)).apply { timeActive = 30_000L; shouldUseFlashlight = true }) }
		return requireNotNull(row(alarm.id))
	}

	@Test
	fun anAlarmSwitchedOffAfterTheUpkeepReadItStaysOffAndIsNotSet()
	{
		val read = saveUntidy(6)

		// Switched off, and renamed, between the main screen's read and its write
		runBlocking { dao.update(requireNotNull(row(read.id)).apply { isEnabled = false; name = "Weekend" }) }

		val written = runBlocking { UfgAlarms.upkeep(app, read, System.currentTimeMillis()) }
		val stored = requireNotNull(row(read.id))

		assertFalse(stored.isEnabled)
		assertEquals("Weekend", stored.name)
		assertEquals(0L, stored.timeActive)
		assertFalse(stored.shouldUseFlashlight)
		assertEquals(stored, written)
		assertEquals(0, ordinaryRings())
	}

	@Test
	fun theUpkeepSetsTheRowAsWrittenAndOnlyARowItWrote()
	{
		// Moved between the read and the write: set at its new time
		val read = saveUntidy(6)

		runBlocking { dao.update(requireNotNull(row(read.id)).apply { hour = 9; minute = 30 }) }
		assertEquals(9, runBlocking { UfgAlarms.upkeep(app, read, System.currentTimeMillis()) }?.hour)

		val at = Calendar.getInstance().apply { timeInMillis = ordinaryRingsSet().single().triggerAtMs }

		assertEquals(9, at.get(Calendar.HOUR_OF_DAY))
		assertEquals(30, at.get(Calendar.MINUTE))

		// Nothing to put right: nothing written, nothing set
		val tidy = requireNotNull(row(save(7).id))

		assertNull(runBlocking { UfgAlarms.upkeep(app, tidy, System.currentTimeMillis()) })
		assertEquals(1, ordinaryRings())
	}

	@Test
	fun theUpkeepLeavesARowAloneWhileAnAlarmRingsOrItIsMarkedRinging()
	{
		val read = saveUntidy(6)

		StayUp.isRinging = true
		assertNull(runBlocking { UfgAlarms.upkeep(app, read, System.currentTimeMillis()) })
		StayUp.isRinging = false

		// Marked ringing since it was read
		runBlocking { dao.update(requireNotNull(row(read.id)).apply { isActive = true }) }

		val before = requireNotNull(row(read.id))

		assertNull(runBlocking { UfgAlarms.upkeep(app, read, System.currentTimeMillis()) })
		assertEquals(before, row(read.id))
		assertEquals(0, ordinaryRings())
	}

	private companion object
	{
		const val DAY_MS = 24 * 60 * 60_000L
	}

}
