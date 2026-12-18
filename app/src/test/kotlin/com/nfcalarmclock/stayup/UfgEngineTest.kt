/*
 * Up for Good 0.4.0: tests of what is set with the phone's alarm clock, of the
 * notifications and of the main screen's asking, on a simulated phone.
 * Added in 2026 to a fork of NFC Alarm Clock. GPL-3.0-or-later.
 */
package com.nfcalarmclock.stayup

import android.Manifest
import android.app.AlarmManager
import android.app.Application
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Looper
import android.provider.Settings
import android.view.View
import androidx.core.app.NotificationCompat
import com.nfcalarmclock.NacNfcAlarmClockApplication
import com.nfcalarmclock.R
import com.nfcalarmclock.alarm.activealarm.NacActiveAlarmNotification
import com.nfcalarmclock.alarm.db.NacAlarm
import com.nfcalarmclock.db.NacAlarmDatabase
import com.nfcalarmclock.system.NacCalendar.Day
import com.nfcalarmclock.system.getAlarm
import com.nfcalarmclock.system.scheduler.NacScheduler
import java.text.DateFormat
import java.util.Date
import java.util.EnumSet
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowAlarmManager
import org.robolectric.shadows.ShadowToast

/**
 * Robolectric's alarm clock never refuses, as Android 12 does without access:
 * this one can, for the alarm clock and for the nudge apart.
 */
@Implements(AlarmManager::class)
class UfgAlarmManagerShadow
	: ShadowAlarmManager()
{

	@Implementation
	override fun setAlarmClock(info: AlarmManager.AlarmClockInfo, operation: PendingIntent)
	{
		if (refuseClock)
		{
			throw SecurityException("refused by the test")
		}

		super.setAlarmClock(info, operation)
	}

	@Implementation
	override fun setExactAndAllowWhileIdle(type: Int, triggerAtMs: Long, operation: PendingIntent)
	{
		if (refuseExact)
		{
			throw SecurityException("refused by the test")
		}

		super.setExactAndAllowWhileIdle(type, triggerAtMs, operation)
	}

	companion object
	{
		@JvmStatic
		var refuseClock = false

		@JvmStatic
		var refuseExact = false
	}

}

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, shadows = [UfgAlarmManagerShadow::class, UfgNotificationShadow::class])
class UfgEngineTest
{

	private lateinit var app: Application
	private lateinit var store: StayUpStore
	private lateinit var notifications: NotificationManager

	private val inside = StayUpLogic.hash("inside")
	private val outside = StayUpLogic.hash("outside")

	@Before
	fun start()
	{
		app = RuntimeEnvironment.getApplication()
		store = StayUpStore(app)
		notifications = app.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
		forget()

		// Robolectric's own answer is no
		ShadowAlarmManager.setCanScheduleExactAlarms(true)
	}

	@After
	fun forget()
	{
		// These outlive a test: the process is the same
		NacAlarmDatabase.close(RuntimeEnvironment.getApplication())
		UfgAlarmManagerShadow.refuseClock = false
		UfgAlarmManagerShadow.refuseExact = false
		UfgNotificationShadow.allowed = true
		StayUp.isRinging = false
		StayUp.ringServiceUp = false
		StayUp.ringingAlarmId = 0
		StayUp.reRingWindow = 0
		StayUp.secondRing = null
		StayUp.typedStop = false
	}

	private fun alarm(hour: Int, on: Boolean = true, active: Boolean = false): NacAlarm
	{
		return NacAlarm.build().apply {
			this.hour = hour
			minute = 0
			days = EnumSet.allOf(Day::class.java)
			shouldRepeat = true
			name = "Work"
			isEnabled = on
			UfgAlarms.normalise(this)
			isActive = active
		}
	}

	private fun save(alarm: NacAlarm): NacAlarm
	{
		alarm.id = runBlocking { NacAlarmDatabase.getInstance(app).alarmDao().insert(alarm) }
		return alarm
	}

	private fun row(id: Long): NacAlarm? = runBlocking { NacAlarmDatabase.getInstance(app).alarmDao().findAlarm(id) }

	/** A window opened five minutes ago, with fifteen to go. */
	private fun openWindow(alarm: NacAlarm): StayUpWindow
	{
		val now = System.currentTimeMillis()

		store.window = StayUpWindow(openedAt = now - 5 * 60_000L, deadline = now + 15 * 60_000L, alarmId = alarm.id)
		return store.window
	}

	private fun scheduled(): List<Intent>
	{
		val manager = app.getSystemService(Context.ALARM_SERVICE) as AlarmManager

		@Suppress("DEPRECATION")
		return shadowOf(manager).scheduledAlarms.mapNotNull { it.operation }.map { shadowOf(it).savedIntent }
	}

	private fun nudges(): Int = scheduled().count { it.component?.className == StayUpNudgeReceiver::class.java.name }
	private fun secondRings(): Int = scheduled().count { it.getBooleanExtra(StayUp.EXTRA_RERING, false) }
	private fun ordinaryRings(): Int = scheduled().size - nudges() - secondRings()

	// ------------------------------------------------------------ new alarms

	@Test
	fun aNewAlarmWithNoDayRingsOnce()
	{
		// gate 3: the default preference repeats, and normalise then gave it every day
		val once = runBlocking { UfgAlarms.newAlarm(app, hour = 6, minute = 30, days = EnumSet.noneOf(Day::class.java)) }
		val weekdays = runBlocking { UfgAlarms.newAlarm(app, hour = 6, minute = 30, days = Day.WEEKDAY) }

		assertTrue(once.days.isEmpty())
		assertFalse(once.shouldRepeat)
		assertEquals(Day.WEEKDAY, weekdays.days)
		assertTrue(weekdays.shouldRepeat)
	}

	// ------------------------------------------------------------ exact alarms

	@Test
	fun exactAlarmsGivenBackSetEveryAlarmAndTheOpenWindowAgain()
	{
		val first = save(alarm(6))

		save(alarm(8))
		save(alarm(10, on = false))
		openWindow(first)
		store.exactAlarmsRefused = true
		runBlocking { UfgExactAlarms.setAgain(app) }

		assertEquals(2, ordinaryRings())
		assertEquals(1, nudges())
		assertEquals(1, secondRings())
		assertFalse(store.exactAlarmsRefused)
	}

	@Test
	fun nothingIsSetAgainWhenNothingWasRefusedOrAccessIsStillMissing()
	{
		save(alarm(6))
		runBlocking { UfgExactAlarms.setAgain(app) }
		assertEquals(0, scheduled().size)

		store.exactAlarmsRefused = true
		ShadowAlarmManager.setCanScheduleExactAlarms(false)
		runBlocking { UfgExactAlarms.setAgain(app) }
		assertEquals(0, scheduled().size)
		assertTrue(store.exactAlarmsRefused)
	}

	@Test
	fun theMarkStaysWhileAnAlarmIsRefused()
	{
		save(alarm(6))
		store.exactAlarmsRefused = true
		UfgAlarmManagerShadow.refuseClock = true
		runBlocking { UfgExactAlarms.setAgain(app) }

		assertTrue(store.exactAlarmsRefused)
	}

	@Test
	fun theMarkStaysWhileOnlyTheNudgeIsRefused()
	{
		openWindow(save(alarm(6)))
		store.exactAlarmsRefused = true
		UfgAlarmManagerShadow.refuseExact = true
		runBlocking { UfgExactAlarms.setAgain(app) }

		assertTrue(store.exactAlarmsRefused)
	}

	@Test
	fun theAlarmRingingNowIsNotSetAgain()
	{
		// Not yet marked in its row: the ring writes that a moment after it starts
		val ringing = save(alarm(6))

		save(alarm(8))
		store.exactAlarmsRefused = true
		StayUp.isRinging = true
		StayUp.ringingAlarmId = ringing.id
		runBlocking { UfgExactAlarms.setAgain(app) }

		assertEquals(1, ordinaryRings())
	}

	@Test
	fun aRowOnlyMarkedRingingIsSetAgain()
	{
		// gate 3: a process that died while it rang leaves the mark, and no ring
		save(alarm(6, active = true))
		save(alarm(8))
		store.exactAlarmsRefused = true
		runBlocking { UfgExactAlarms.setAgain(app) }

		assertEquals(2, ordinaryRings())
	}

	@Test
	fun aOnceOnlyRowLeftRingingIsDismissedAndNotSetForTomorrow()
	{
		// gate 3: its ring had started, and died with the app
		val once = save(alarm(6, active = true).apply {
			days = EnumSet.noneOf(Day::class.java)
			shouldRepeat = false
			timeActive = 10 * 60_000L
		})

		store.exactAlarmsRefused = true
		runBlocking { UfgExactAlarms.setAgain(app) }

		val stored = requireNotNull(row(once.id))

		assertFalse(stored.isEnabled)
		assertFalse(stored.isActive)
		assertEquals(0L, stored.timeActive)
		assertEquals(0, ordinaryRings())
		assertFalse(store.exactAlarmsRefused)
	}

	@Test
	fun aRepeatingRowLeftRingingIsDismissedAndSetWithItsFullTime()
	{
		val repeating = save(alarm(6, active = true).apply { timeActive = 10 * 60_000L })

		store.exactAlarmsRefused = true
		runBlocking { UfgExactAlarms.setAgain(app) }

		val stored = requireNotNull(row(repeating.id))

		assertTrue(stored.isEnabled)
		assertFalse(stored.isActive)
		assertEquals(0L, stored.timeActive)
		assertEquals(1, ordinaryRings())
		assertEquals(0L, requireNotNull(scheduled().single().getAlarm()).timeActive)
	}

	@Test
	fun whileARingIsInHandARowMarkedRingingIsLeftAlone()
	{
		// gate 3: the alarm the ring in hand displaced keeps its mark, so that
		// it rings again once that ring is dismissed
		val displaced = save(alarm(6, active = true).apply { timeActive = 5 * 60_000L })
		val ringing = save(alarm(8, active = true))
		val before = requireNotNull(row(displaced.id))

		store.exactAlarmsRefused = true
		StayUp.isRinging = true
		StayUp.ringingAlarmId = ringing.id
		runBlocking { UfgExactAlarms.setAgain(app) }

		assertEquals(0, ordinaryRings())
		assertEquals(before, row(displaced.id))
		assertTrue(store.exactAlarmsRefused)
	}

	@Test
	fun whileTheRingServiceHandsOnARowMarkedRingingIsLeftAlone()
	{
		// gate 3: a dismissal has cleared the ringing state and has yet to ring
		// the alarm it displaced again. That alarm's row keeps its mark, or it
		// would never ring again
		val displaced = save(alarm(6, active = true).apply {
			days = EnumSet.noneOf(Day::class.java)
			shouldRepeat = false
			timeActive = 5 * 60_000L
		})
		val before = requireNotNull(row(displaced.id))

		store.exactAlarmsRefused = true
		StayUp.ringServiceUp = true
		runBlocking { UfgExactAlarms.setAgain(app) }

		val stored = requireNotNull(row(displaced.id))

		assertTrue(stored.isEnabled)
		assertTrue(stored.isActive)
		assertEquals(before, stored)
		assertEquals(0, ordinaryRings())
		assertTrue(store.exactAlarmsRefused)
	}

	@Test
	fun whileSomethingRingsTheWindowIsLeftAloneAndTheMarkStays()
	{
		openWindow(save(alarm(6)))
		store.exactAlarmsRefused = true
		StayUp.isRinging = true
		runBlocking { UfgExactAlarms.setAgain(app) }

		assertEquals(1, ordinaryRings())
		assertEquals(0, nudges() + secondRings())
		assertTrue(store.exactAlarmsRefused)
	}

	@Test
	fun theGrantIsHeardThoughNothingWasWrittenDown()
	{
		save(alarm(6))
		app.sendBroadcast(Intent(AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED)
			.setPackage(app.packageName))

		for (i in 0 until 100)
		{
			shadowOf(Looper.getMainLooper()).idle()

			if (ordinaryRings() == 1)
			{
				break
			}

			Thread.sleep(20)
		}

		assertEquals(1, ordinaryRings())
	}

	@Test
	fun aRefusedAlarmIsReportedAndWrittenDown()
	{
		val on = save(alarm(6))

		assertTrue(NacScheduler.update(app, on))
		assertFalse(store.exactAlarmsRefused)

		UfgAlarmManagerShadow.refuseClock = true
		assertTrue(NacScheduler.update(app, alarm(8, on = false)))
		assertFalse(store.exactAlarmsRefused)
		assertFalse(NacScheduler.update(app, on))
		assertTrue(store.exactAlarmsRefused)
	}

	@Test
	fun aRefusedNudgeDoesNotKeepTheSecondRingFromBeingSet()
	{
		val alarm = save(alarm(6))
		val window = openWindow(alarm)

		UfgAlarmManagerShadow.refuseExact = true
		assertFalse(StayUp.onBoot(app, listOf(alarm)))

		assertEquals(1, secondRings())
		assertEquals(window.deadline + StayUpLogic.NUDGE_LEAD_MS, StayUpLogic.secondRingFor(window, StayUp.secondRing))
		assertTrue(store.exactAlarmsRefused)
	}

	@Test
	fun aSecondRingAlwaysGetsItsFullTime()
	{
		// gate 3: a row may carry the time an earlier ring was charged
		val alarm = save(alarm(6).apply { timeActive = 10 * 60_000L })

		openWindow(alarm)
		StayUp.onBoot(app, listOf(alarm))

		val ring = scheduled().single { it.getBooleanExtra(StayUp.EXTRA_RERING, false) }

		assertEquals(0L, requireNotNull(ring.getAlarm()).timeActive)
		assertEquals(10 * 60_000L, alarm.timeActive)
	}

	@Test
	fun aRefusedSecondRingDoesNotKeepTheNudgeFromBeingSet()
	{
		val alarm = save(alarm(6))
		val window = openWindow(alarm)

		UfgAlarmManagerShadow.refuseClock = true
		assertFalse(StayUp.onBoot(app, listOf(alarm)))

		assertEquals(1, nudges())
		assertEquals(StayUpLateLine.NONE, StayUpLogic.lateLine(window, StayUp.secondRing))
		assertTrue(store.exactAlarmsRefused)
	}

	// ------------------------------------------------------------ the window's typing mark

	@Test
	fun aDismissalOpensItsWindowWithoutAnotherRingsTyping()
	{
		// gate 3: the shared mark may be another ring's by the time the window opens
		val alarm = save(alarm(6))

		store.config = StayUpConfig(insideHash = inside, outsideHash = outside)
		StayUp.typedStop = true
		StayUp.onAlarmDismissed(app, alarm, false, StayUpGate.INSIDE, 0L)

		assertTrue(store.window.isOpen)
		assertFalse(store.window.typed)
	}

	@Test
	fun aDismissalByTypingOpensItsWindowAsTyped()
	{
		val alarm = save(alarm(6))

		store.config = StayUpConfig(insideHash = inside, outsideHash = outside)
		StayUp.onAlarmDismissed(app, alarm, false, StayUpGate.INSIDE, 0L, typed = true)

		assertTrue(store.window.isOpen)
		assertTrue(store.window.typed)
	}

	// ------------------------------------------------------------ notifications

	@Test
	fun noReminderAndNoDismissEarlyIsEverSet()
	{
		val alarm = save(alarm(6)).apply {
			shouldShowReminder = true
			timeToShowReminder = 5
			canDismissEarly = true
			shouldShowDismissEarlyNotification = true
			dismissEarlyTime = 30
		}

		NacScheduler.update(app, alarm)
		assertEquals(1, scheduled().size)
	}

	private fun text(notification: Notification): String =
		notification.extras.getCharSequence(NotificationCompat.EXTRA_TITLE).toString() + " / " +
			notification.extras.getCharSequence(NotificationCompat.EXTRA_TEXT).toString()

	/** The ringing notification as the service builds it for a ring accepted for this window (0: an ordinary alarm). */
	private fun ringing(reRing: Long): Notification =
		NacActiveAlarmNotification(app, alarm(6), StayUpLogic.asksFor(StayUp.gateFor(app, reRing))).build()

	@Test
	fun theRingingNotificationSaysWhatStopsThisRing()
	{
		val window = openWindow(save(alarm(6)))

		// The ring is told apart by what is handed over: the ring in hand is
		// not known yet when the notification is made
		assertEquals(0L, StayUp.reRingWindow)

		store.config = StayUpConfig(insideHash = inside, outsideHash = outside)
		assertEquals("The alarm is ringing / Scan the inside code to stop it.", text(ringing(0)))
		assertEquals("The alarm is ringing again / Scan the outside code to stop it.", text(ringing(window.openedAt)))

		store.config = StayUpConfig(insideHash = inside)
		assertEquals("The alarm is ringing / Type a sentence to stop it.", text(ringing(0)))

		store.config = StayUpConfig(outsideHash = outside)
		assertEquals("The alarm is ringing / Type a sentence to stop it.", text(ringing(0)))

		// An ordinary alarm that takes over a second ring in hand
		store.config = StayUpConfig(insideHash = inside, outsideHash = outside)
		StayUp.reRingWindow = window.openedAt
		assertEquals("The alarm is ringing / Scan the inside code to stop it.", text(ringing(0)))
	}

	@Test
	fun theRingingNotificationKeepsItsChannelAndHasNoKeys()
	{
		val notification = ringing(0)
		val channel = notifications.getNotificationChannel("NacNotiChannelActiveAlarm")

		assertEquals("NacNotiChannelActiveAlarm", notification.channelId)
		assertEquals("Alarm ringing", channel.name.toString())
		assertEquals(NotificationManager.IMPORTANCE_HIGH, channel.importance)
		assertNull(channel.sound)
		assertNotNull(notification.fullScreenIntent)
		assertNull(notification.actions)
		assertTrue((notification.flags and Notification.FLAG_ONGOING_EVENT) != 0)
	}

	@Test
	fun theNudgeNamesTheTimeOrWhatClosesTheWindow()
	{
		val window = openWindow(save(alarm(6)))
		val at = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(window.deadline + 2 * 60_000L))

		StayUp.showNudgeNotification(app, window)
		assertEquals("The window has run out / The alarm rings again at $at.",
			text(shadowOf(notifications).allNotifications.last()))

		StayUp.secondRing = StayUpSecondRing(window.openedAt, 0L, refused = true)
		StayUp.showNudgeNotification(app, window)
		assertEquals("The window has run out / The outside code closes the window.",
			text(shadowOf(notifications).allNotifications.last()))
	}

	private fun channel(id: String, importance: Int = NotificationManager.IMPORTANCE_HIGH)
	{
		notifications.createNotificationChannel(NotificationChannel(id, id, importance))
	}

	@Test
	fun onlyTheChannelsNothingUsesAreDeleted()
	{
		val unused = listOf("NacNotiChannelMissed", "NacNotiChannelSkipAlarm", "NacNotiChannelActiveTimer")
		val kept = listOf("NacNotiChannelActiveAlarm", "NacNotiChannelUpcoming", "NacNotiChannelDismissEarly",
			"up_for_good_window", "up_for_good_nudge")

		(unused + kept).forEach { channel(it) }
		StayUp.deleteUnusedChannels(app)

		assertEquals(kept.toSet(), shadowOf(notifications).notificationChannels
			.map { (it as NotificationChannel).id }.toSet())
	}

	@Test
	fun aChannelSwitchedOffIsFoundAndOneNotMadeYetIsNot()
	{
		assertNull(StayUp.blockedChannel(app))
		channel("NacNotiChannelActiveAlarm")
		channel("NacNotiChannelUpcoming", NotificationManager.IMPORTANCE_NONE)
		assertNull(StayUp.blockedChannel(app))
		channel("up_for_good_nudge", NotificationManager.IMPORTANCE_NONE)
		assertEquals("up_for_good_nudge", StayUp.blockedChannel(app))
	}

	// ------------------------------------------------------------ the main screen's asking

	@Test
	fun aKindSeenAllowedIsPutAwayNoLonger()
	{
		store.noticesPutAway = setOf(UfgNoticeKind.NOTIFICATIONS, UfgNoticeKind.OVERLAY)

		assertEquals(setOf(UfgNoticeKind.OVERLAY),
			store.keepNoticesPutAway(listOf(UfgNoticeKind.EXACT_ALARMS, UfgNoticeKind.OVERLAY)))
		assertEquals(setOf(UfgNoticeKind.OVERLAY), StayUpStore(app).noticesPutAway)

		store.clearNoticesPutAway()
		assertTrue(store.noticesPutAway.isEmpty())
	}

	@Test
	@Config(application = NacNfcAlarmClockApplication::class)
	fun notificationsAreAskedForOnlyOnAllowAndThenInTheSettings()
	{
		shadowOf(app).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
		shadowOf(notifications).setNotificationsEnabled(false)

		val main = Robolectric.buildActivity(UfgMainActivity::class.java).setup().get()
		val allow = main.findViewById<View>(R.id.ufg_main_notice_allow)

		shadowOf(Looper.getMainLooper()).idle()
		assertNull(shadowOf(main).lastRequestedPermission)
		assertFalse(store.notificationsAsked)

		allow.performClick()
		assertEquals(listOf(Manifest.permission.POST_NOTIFICATIONS),
			shadowOf(main).lastRequestedPermission.requestedPermissions.toList())
		assertTrue(store.notificationsAsked)

		while (shadowOf(main).nextStartedActivity != null)
		{
			// The request itself is one, on the simulated phone
		}

		allow.performClick()
		assertEquals(Settings.ACTION_APP_NOTIFICATION_SETTINGS, shadowOf(main).nextStartedActivity.action)

		// No page of the phone's settings opens
		shadowOf(app).checkActivities(true)
		allow.performClick()
		assertEquals(app.getString(R.string.ufg_notice_no_page), ShadowToast.getTextOfLatestToast())
	}

}
