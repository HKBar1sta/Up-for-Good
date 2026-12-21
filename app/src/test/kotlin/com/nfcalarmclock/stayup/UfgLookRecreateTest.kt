/*
 * Up for Good 0.5.0, run 2a: screens made again by a change of look
 * (plan 9.1 "Unseen recreation", 10.3, 11.4, 11.5, 12.2): the main screen and
 * the window's screen made again while stopped, against an ordinary stop and
 * return; and the ringing screen made again mid-ring through the look's own
 * path, on the simulated phone with the app's own Hilt.
 * Added in 2026 to a fork of NFC Alarm Clock. GPL-3.0-or-later.
 */
package com.nfcalarmclock.stayup

import android.app.Activity
import android.app.AlarmManager
import android.app.UiModeManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Looper
import android.view.View
import android.widget.EditText
import androidx.appcompat.app.AppCompatDelegate
import androidx.media3.common.util.UnstableApi
import com.nfcalarmclock.NacNfcAlarmClockApplication
import com.nfcalarmclock.R
import com.nfcalarmclock.alarm.activealarm.NacActiveAlarmActivity
import com.nfcalarmclock.alarm.activealarm.NacActiveAlarmService
import com.nfcalarmclock.alarm.db.NacAlarm
import com.nfcalarmclock.db.NacAlarmDatabase
import com.nfcalarmclock.system.NacCalendar.Day
import com.nfcalarmclock.system.getAlarm
import java.io.File
import java.util.EnumSet
import kotlin.math.abs
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.android.controller.ServiceController
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlarmManager
import org.robolectric.shadows.ShadowDialog

@UnstableApi
@RunWith(RobolectricTestRunner::class)
@Config(application = NacNfcAlarmClockApplication::class,
	shadows = [UfgAlarmManagerShadow::class, UfgNotificationShadow::class])
class UfgLookRecreateTest
{

	private lateinit var app: NacNfcAlarmClockApplication

	private val opened = mutableListOf<ActivityController<*>>()
	private val services = mutableListOf<ServiceController<*>>()

	private val store get() = StayUpStore(app)
	private val dao get() = NacAlarmDatabase.getInstance(app).alarmDao()

	@Before
	fun begin()
	{
		app = RuntimeEnvironment.getApplication() as NacNfcAlarmClockApplication
		UfgLookTesting.forgetOtherScreens()
		UfgLookTesting.allowOwnReceivers(app)
		ShadowAlarmManager.setCanScheduleExactAlarms(true)
	}

	@After
	fun end()
	{
		for (controller in opened.reversed())
		{
			if (!controller.get().isDestroyed)
			{
				controller.pause().stop().destroy()
			}
		}

		for (service in services)
		{
			service.destroy()
		}

		drain()

		// These outlive a test: the process is the same
		NacAlarmDatabase.close(app)
		StayUp.isRinging = false
		StayUp.ringServiceUp = false
		StayUp.ringingAlarmId = 0
		StayUp.ringingSince = 0
		StayUp.reRingWindow = 0
		StayUp.secondRing = null
		StayUp.typedStop = false
		UfgLook.forgetProcess(app)
		AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM)
	}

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

	/** Run the main looper for a while, for what has nothing of its own to wait for. */
	private fun drain()
	{
		for (i in 0 until 60)
		{
			shadowOf(Looper.getMainLooper()).idle()
			Thread.sleep(10)
		}
	}

	private fun <T : Activity> open(controller: ActivityController<T>): ActivityController<T> =
		controller.also { opened.add(it) }

	private val alarmManager get() = app.getSystemService(Context.ALARM_SERVICE) as AlarmManager

	// ------------------------------------------------------------ main and the window's screen

	/** What a run leaves behind, its times counted from its window's opening. */
	private data class Seen(
		val handOns: List<String>,
		val triggers: List<String>,
		val diaryLines: Int,
		val habitLines: Int,
		val store: Map<String, String>)

	private val filesDir: File get() = app.createDeviceProtectedStorageContext().filesDir

	private fun lines(name: String): Int = File(filesDir, name).takeIf { it.exists() }?.readLines()?.count { it.isNotBlank() } ?: 0

	/** Each screen started since last asked, by its role, with the window open as it was started. */
	private fun handOns(into: MutableList<String>, openedAt: Long)
	{
		while (true)
		{
			val started = shadowOf(app).nextStartedActivity ?: return
			val window = store.window

			into.add("${started.component?.shortClassName} for ${if (window.isOpen) window.openedAt - openedAt else "none"}")
		}
	}

	private fun relative(value: Any?, openedAt: Long): String =
		if ((value is Long) && (abs(value - openedAt) < 2 * DAY_MS)) "t${value - openedAt}" else value.toString()

	/** Wipe what a run left, so that the next starts from nothing. */
	private fun wipe()
	{
		@Suppress("DEPRECATION")
		for (set in shadowOf(alarmManager).scheduledAlarms)
		{
			set.operation?.let { alarmManager.cancel(it) }
		}

		runBlocking { dao.getAllAlarms().forEach { dao.delete(it) } }
		app.createDeviceProtectedStorageContext().getSharedPreferences("up_for_good", Context.MODE_PRIVATE)
			.edit().clear().commit()
		File(filesDir, "up_for_good_diary.tsv").delete()
		File(filesDir, "up_for_good_habits.tsv").delete()

		while (shadowOf(app).nextStartedActivity != null)
		{
			// Let go of what the last run started
		}
	}

	/**
	 * One morning: an alarm, both codes, a window open five minutes ago,
	 * already scheduled or to be recovered, and yesterday's list ended, so
	 * that a diary line is due. The main screen opens, then the window's
	 * screen over it; both are stopped (Settings in front); made again, or
	 * not; then the window's screen returns, and after it the main screen.
	 */
	private fun run(scheduled: Boolean, recreate: Boolean): Seen
	{
		wipe()

		val now = System.currentTimeMillis()
		val alarm = save(6)
		val window = StayUpWindow(openedAt = now - 5 * 60_000L, deadline = now + 15 * 60_000L, alarmId = alarm.id)
		val seen = mutableListOf<String>()

		store.config = StayUpConfig(insideHash = StayUpLogic.hash("inside"), outsideHash = StayUpLogic.hash("outside"))
		assertEquals(null, store.addHabit("Water"))
		assertTrue(store.startMorning(now - DAY_MS))

		// Ticked yesterday, so that its line is written once the list is settled
		val habit = store.habits.single()

		store.changeMorning { list -> StayUpHabitLogic.tick(list, requireNotNull(list).openedAt, habit.id, now - DAY_MS) }
		store.window = window

		if (scheduled)
		{
			store.exactAlarmsRefused = true
			runBlocking { UfgExactAlarms.setAgain(app) }

			// The window's own triggers are set before any screen opens
			@Suppress("DEPRECATION")
			val set = shadowOf(alarmManager).scheduledAlarms.mapNotNull { it.operation?.let { op -> shadowOf(op).savedIntent } }

			assertTrue(set.any { it.component?.className == StayUpNudgeReceiver::class.java.name })
		}
		else
		{
			@Suppress("DEPRECATION")
			assertTrue(shadowOf(alarmManager).scheduledAlarms.isEmpty())
		}

		assertEquals(0, lines("up_for_good_habits.tsv"))

		val main = Robolectric.buildActivity(UfgMainActivity::class.java).setup()

		drain()
		handOns(seen, window.openedAt)
		main.pause()

		val windowScreen = Robolectric.buildActivity(StayUpWindowActivity::class.java, StayUpWindowActivity.intent(app))
			.setup()

		main.stop()
		drain()

		// Settings in front of both
		windowScreen.pause().stop()
		handOns(seen, window.openedAt)

		// 0.5.0, gate 3, finding 12: each seed as it is meant to be just before
		// the screens are made again (or not). Main recovered the window's
		// triggers when it opened, so in the seed to recover they are taken
		// away again here, while both screens are stopped, with the record of
		// the second ring set, as a force stop leaves them
		if (!scheduled)
		{
			StayUp.secondRing = null

			@Suppress("DEPRECATION")
			for (set in shadowOf(alarmManager).scheduledAlarms)
			{
				val intent = set.operation?.let { shadowOf(it).savedIntent }

				if ((intent?.component?.className == StayUpNudgeReceiver::class.java.name)
					|| (intent?.getBooleanExtra(StayUp.EXTRA_RERING, false) == true))
				{
					set.operation?.let { alarmManager.cancel(it) }
				}
			}
		}

		// The window's own triggers, worked out from the seed alone (gate 3's
		// check, point 3): what every run must end with, made again or not
		val windowTriggers = listOf("nudge at t${window.deadline - window.openedAt} for window t0",
			"second ring at t${window.deadline + StayUpLogic.NUDGE_LEAD_MS - window.openedAt} for window t0, " +
			"the run's alarm")

		assertEquals("the window just before the screens are made again", window, store.window)
		assertEquals("the seed just before the screens are made again",
			if (scheduled) windowTriggers else emptyList(),
			triggers(window, alarm).filter { !it.startsWith("ring") })
		assertEquals("the second ring's record just before", scheduled,
			StayUpLogic.secondRingFor(store.window, StayUp.secondRing) != null)

		if (recreate)
		{
			RuntimeEnvironment.setQualifiers("+night")
			main.recreate()
			windowScreen.recreate()
			drain()
			assertTrue(ufgIsNight(main.get()))
			handOns(seen, window.openedAt)
		}

		windowScreen.restart().start().resume()
		drain()
		handOns(seen, window.openedAt)
		windowScreen.pause().stop()
		main.restart().start().resume()
		drain()
		handOns(seen, window.openedAt)

		val triggers = triggers(window, alarm)

		assertEquals("the window's triggers after the run", windowTriggers, triggers.filter { !it.startsWith("ring") })
		assertEquals("the window after the run", window, store.window)

		val prefs = app.createDeviceProtectedStorageContext().getSharedPreferences("up_for_good", Context.MODE_PRIVATE)
		// The alarm's row is new in each run, and so is its id
		val kept = prefs.all.toSortedMap().mapValues { (key, value) ->
			if ((key == "window_alarm_id") && (value == alarm.id)) "the run's alarm" else relative(value, window.openedAt)
		}

		opened.add(windowScreen)
		opened.add(main)
		windowScreen.destroy()
		main.pause().stop().destroy()
		opened.remove(windowScreen)
		opened.remove(main)
		RuntimeEnvironment.setQualifiers("+notnight")

		return Seen(seen, triggers, lines("up_for_good_diary.tsv"), lines("up_for_good_habits.tsv"), kept)
	}

	/**
	 * What is set with the phone's alarm clock: each trigger's kind, its time
	 * (a window's counted from its opening) and whom it is for (0.5.0, gate 3,
	 * finding 12): the window it carries and the alarm, the run's or another.
	 */
	private fun triggers(window: StayUpWindow, alarm: NacAlarm): List<String>
	{
		@Suppress("DEPRECATION")
		return shadowOf(alarmManager).scheduledAlarms.map { set ->
			val intent = set.operation?.let { shadowOf(it).savedIntent }
			val kind = when
			{
				intent?.component?.className == StayUpNudgeReceiver::class.java.name -> "nudge"
				intent?.getBooleanExtra(StayUp.EXTRA_RERING, false) == true -> "second ring"
				else -> "ring"
			}
			val forWindow = intent?.takeIf { it.hasExtra(StayUp.EXTRA_WINDOW) }
				?.let { " for window ${relative(it.getLongExtra(StayUp.EXTRA_WINDOW, 0L), window.openedAt)}" } ?: ""
			val forAlarm = intent?.getAlarm()?.id
				?.let { if (it == alarm.id) ", the run's alarm" else ", alarm $it" } ?: ""

			// An ordinary ring is at its alarm's own time, not the window's
			if (kind == "ring") "$kind at ${set.triggerAtMs}$forWindow$forAlarm"
			else "$kind at ${relative(set.triggerAtMs, window.openedAt)}$forWindow$forAlarm"
		}.sorted()
	}

	private fun assertLikeAnOrdinaryReturn(scheduled: Boolean)
	{
		val ordinary = run(scheduled, recreate = false)
		val madeAgain = run(scheduled, recreate = true)

		println("Made again while stopped (${if (scheduled) "scheduled" else "to recover"}): $madeAgain")
		assertEquals(1, ordinary.handOns.count { it.startsWith(StayUpWindowActivity::class.java.name) })
		assertEquals(1, ordinary.habitLines)
		assertTrue(ordinary.triggers.any { it.startsWith("nudge") })
		assertTrue(ordinary.triggers.any { it.startsWith("second ring") })
		assertEquals(ordinary.handOns, madeAgain.handOns)
		assertEquals(ordinary.triggers, madeAgain.triggers)
		assertEquals(ordinary.diaryLines, madeAgain.diaryLines)
		assertEquals(ordinary.habitLines, madeAgain.habitLines)
		assertEquals(ordinary.store, madeAgain.store)
	}

	@Test
	@Config(sdk = [36])
	fun mainAndTheWindowMadeAgainWhileStoppedWithTheWindowScheduledAreAsAfterAnOrdinaryReturn()
	{
		assertLikeAnOrdinaryReturn(scheduled = true)
	}

	@Test
	@Config(sdk = [36])
	fun mainAndTheWindowMadeAgainWhileStoppedWithTheWindowToRecoverAreAsAfterAnOrdinaryReturn()
	{
		assertLikeAnOrdinaryReturn(scheduled = false)
	}

	// ------------------------------------------------------------ the ringing screen

	private fun ringService(alarm: NacAlarm, reRing: Long = 0L): ServiceController<NacActiveAlarmService>
	{
		val intent = NacActiveAlarmService.getStartIntent(app, alarm)

		if (reRing != 0L)
		{
			intent.putExtra(StayUp.EXTRA_RERING, true).putExtra(StayUp.EXTRA_WINDOW, reRing)
		}

		val service = Robolectric.buildService(NacActiveAlarmService::class.java, intent).create().startCommand(0, 1)

		services.add(service)
		settle("the ring is in hand") { StayUp.isRinging && (StayUp.ringingAlarmId == alarm.id) &&
			(StayUp.reRingWindow == reRing) }

		// The ringing screen binds to this service
		shadowOf(app).setComponentNameAndServiceForBindService(ComponentName(app, NacActiveAlarmService::class.java),
			service.get().onBind(Intent()))
		return service
	}

	private fun ringScreen(alarm: NacAlarm): ActivityController<NacActiveAlarmActivity> =
		open(Robolectric.buildActivity(NacActiveAlarmActivity::class.java,
			NacActiveAlarmActivity.getStartIntent(app, alarm)).setup())

	/**
	 * The look changed while the screen rings, through the look's own path.
	 * Below Android 12 AppCompat makes the screen again itself; from Android
	 * 12 the platform does, which the simulated phone does not: there the
	 * test makes it again, as the phone would, in dark.
	 */
	private fun changeLook(screen: ActivityController<NacActiveAlarmActivity>): NacActiveAlarmActivity
	{
		val before = screen.get()

		UfgLook.apply(app, UfgLook.Choice.DARK)
		shadowOf(Looper.getMainLooper()).idle()

		if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S)
		{
			assertTrue("AppCompat did not make the ringing screen again", screen.get() !== before)
		}
		else
		{
			assertEquals(UiModeManager.MODE_NIGHT_YES,
				shadowOf(app.getSystemService(UiModeManager::class.java)).applicationNightMode)
			RuntimeEnvironment.setQualifiers("+night")
			screen.recreate()
		}

		shadowOf(Looper.getMainLooper()).idle()

		val after = screen.get()

		assertTrue(after !== before)
		assertTrue(ufgIsNight(after))
		return after
	}

	/** The results sent to the service since last asked. */
	private fun dismissals(): List<Intent>
	{
		val sent = mutableListOf<Intent>()

		while (true)
		{
			val started = shadowOf(app).nextStartedService ?: return sent

			if (started.action == NacActiveAlarmService.ACTION_DISMISS_ALARM_WITH_CODE)
			{
				sent.add(started)
			}
		}
	}

	private fun scanResult(mode: String): Intent = Intent().putExtra(StayUpScanActivity.EXTRA_MODE, mode)

	@Test
	@Config(sdk = [30, 36])
	fun aTypedPromptIsOpenAgainAfterTheLookChangesMidRing()
	{
		val alarm = save(6)

		ringService(alarm)

		val screen = ringScreen(alarm)

		// No code is paired: the key asks for the sentence
		screen.get().findViewById<View>(R.id.ufg_ring_button).performClick()
		shadowOf(Looper.getMainLooper()).idle()
		val before = ShadowDialog.getLatestDialog()

		before.findViewById<EditText>(R.id.ufg_typing_field).setText("Feet on the fl")

		changeLook(screen)

		// The prompt is the screen's own: made again with it, and the old one
		// closed with its screen (0.5.0, gate 3, finding 18), so one is shown
		val again = ShadowDialog.getLatestDialog()

		assertTrue(again !== before)
		assertTrue(again.isShowing)
		assertFalse("the old prompt is left open", before.isShowing)
		assertEquals(1, ShadowDialog.getShownDialogs().count { it.isShowing })
		assertEquals("Feet on the fl", again.findViewById<EditText>(R.id.ufg_typing_field).text.toString())

		// Closing the old one sent nothing: the ring goes on
		drain()
		assertTrue(StayUp.isRinging)
		assertTrue(dismissals().isEmpty())
	}

	/**
	 * The scanner opened over the ringing screen and cancelled: the same
	 * screen comes back to the front, not made again, and Back still does not
	 * leave it while the alarm rings (0.5.0, gate 3, finding 11).
	 */
	@Test
	@Config(sdk = [30, 36])
	fun backAfterTheScannerIsCancelledDoesNotLeaveTheRingingScreen()
	{
		store.config = StayUpConfig(insideHash = StayUpLogic.hash("inside"), outsideHash = StayUpLogic.hash("outside"))

		val alarm = save(6)

		ringService(alarm)

		val screen = ringScreen(alarm)
		val ringing = screen.get()

		ringing.findViewById<View>(R.id.ufg_ring_button).performClick()

		val request = shadowOf(ringing).nextStartedActivityForResult

		assertEquals(StayUpScanActivity::class.java.name, request.intent.component?.className)

		// The scanner in front, then cancelled
		screen.pause().stop()
		screen.restart().start()
		ringing.activityResultRegistry.dispatchResult(request.requestCode, Activity.RESULT_CANCELED, null)
		screen.resume()
		shadowOf(Looper.getMainLooper()).idle()

		assertTrue("the screen was made again", screen.get() === ringing)
		ringing.onBackPressedDispatcher.onBackPressed()
		shadowOf(Looper.getMainLooper()).idle()

		assertFalse("Back left the ringing screen", ringing.isFinishing)
		assertTrue(StayUp.isRinging)
		assertTrue(dismissals().isEmpty())
	}

	@Test
	@Config(sdk = [30, 36])
	fun aScanResultAfterTheLookChangesStopsThatRingOnce()
	{
		store.config = StayUpConfig(insideHash = StayUpLogic.hash("inside"), outsideHash = StayUpLogic.hash("outside"))

		val alarm = save(6)
		val service = ringService(alarm)
		val screen = ringScreen(alarm)

		screen.get().findViewById<View>(R.id.ufg_ring_button).performClick()

		val request = shadowOf(screen.get()).nextStartedActivityForResult

		assertEquals(StayUpScanActivity::class.java.name, request.intent.component?.className)

		val after = changeLook(screen)
		val inside = scanResult(StayUpScanActivity.MODE_INSIDE)

		after.activityResultRegistry.dispatchResult(request.requestCode, Activity.RESULT_OK, inside)
		shadowOf(Looper.getMainLooper()).idle()

		val sent = dismissals()

		assertEquals(1, sent.size)
		assertEquals(0L, sent.single().getLongExtra(StayUp.EXTRA_WINDOW, -1L))

		// 0.5.0, gate 3, finding 13: the command delivered to the service, then
		// again while the first dismissal waits on the database, then once more
		// after it has finished. One dismissal counts
		service.get().onStartCommand(sent.single(), 0, 2)
		service.get().onStartCommand(sent.single(), 0, 3)
		settle("the window opens") { store.window.isOpen }
		settle("the ring stops") { !StayUp.isRinging }
		settle("the service stops") { shadowOf(service.get()).isStoppedBySelf }

		// Gate 3's check, point 2: the stop, and the end of the foreground
		// state, asserted here, before the command after the finish
		assertTrue(shadowOf(service.get()).isForegroundStopped)
		assertFalse(StayUp.isRinging)

		val window = store.window

		// A command after the finish: here it reaches the same service object,
		// where on a phone a new one would take it. What the service then does
		// with its notification is finding 2's path (an idle service), put in
		// 0.5.1 by the owner, and is not asserted: only that it counts no
		// second dismissal and leaves the window and its triggers as they were
		service.get().onStartCommand(sent.single(), 0, 4)
		drain()

		@Suppress("DEPRECATION")
		val triggers = shadowOf(alarmManager).scheduledAlarms.mapNotNull { it.operation?.let { op -> shadowOf(op).savedIntent } }
		val nudges = triggers.filter { it.component?.className == StayUpNudgeReceiver::class.java.name }
		val secondRings = triggers.filter { it.getBooleanExtra(StayUp.EXTRA_RERING, false) }
		val ordinary = triggers - nudges.toSet() - secondRings.toSet()

		assertEquals(1L, runBlocking { NacAlarmDatabase.getInstance(app).alarmDismissedStatisticDao().count() })
		assertEquals(window, store.window)
		assertEquals(alarm.id, window.alarmId)
		assertEquals(listOf(window.openedAt), nudges.map { it.getLongExtra(StayUp.EXTRA_WINDOW, 0L) })
		assertEquals(listOf(window.openedAt), secondRings.map { it.getLongExtra(StayUp.EXTRA_WINDOW, 0L) })
		assertEquals(listOf(alarm.id), secondRings.map { it.getAlarm()?.id })
		assertEquals(listOf(alarm.id), ordinary.map { it.getAlarm()?.id })
		assertFalse(StayUp.isRinging)

		// The same result again at the screen stops nothing more
		after.activityResultRegistry.dispatchResult(request.requestCode, Activity.RESULT_OK, inside)
		shadowOf(Looper.getMainLooper()).idle()
		assertTrue(dismissals().isEmpty())
	}

	@Test
	@Config(sdk = [30, 36])
	fun anOutsideScanForAnEarlierWindowStopsNoLaterSecondRing()
	{
		store.config = StayUpConfig(insideHash = StayUpLogic.hash("inside"), outsideHash = StayUpLogic.hash("outside"))

		val alarm = save(6)
		val now = System.currentTimeMillis()
		val earlier = StayUpWindow(openedAt = now - 40 * 60_000L, deadline = now - 20 * 60_000L, alarmId = alarm.id)

		// The second ring of the earlier window: its screen asks for the
		// outside code, and the scanner is opened for that window
		store.window = earlier

		val first = ringService(alarm, reRing = earlier.openedAt)
		val screen = ringScreen(alarm)

		screen.get().findViewById<View>(R.id.ufg_ring_button).performClick()

		val request = shadowOf(screen.get()).nextStartedActivityForResult

		// That ring ends; a later window's second ring is in hand
		first.destroy()
		services.remove(first)
		drain()

		val later = StayUpWindow(openedAt = now - 25 * 60_000L, deadline = now - 3 * 60_000L, alarmId = alarm.id)

		store.window = later

		val second = ringService(alarm, reRing = later.openedAt)
		val after = changeLook(screen)

		after.activityResultRegistry.dispatchResult(request.requestCode, Activity.RESULT_OK,
			scanResult(StayUpScanActivity.MODE_OUTSIDE))
		shadowOf(Looper.getMainLooper()).idle()

		val sent = dismissals()

		assertEquals(1, sent.size)
		assertEquals(earlier.openedAt, sent.single().getLongExtra(StayUp.EXTRA_WINDOW, 0L))
		second.get().onStartCommand(sent.single(), 0, 2)
		drain()

		assertTrue(StayUp.isRinging)
		assertEquals(later.openedAt, StayUp.reRingWindow)
		assertEquals(later, store.window)
		assertFalse(shadowOf(second.get()).isStoppedBySelf)
	}

	private companion object
	{
		const val DAY_MS = 24 * 60 * 60_000L
	}

}
