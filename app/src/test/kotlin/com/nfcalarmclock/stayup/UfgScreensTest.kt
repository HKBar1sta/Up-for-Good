/*
 * Up for Good: pictures of the screens' layouts, drawn on a computer.
 * Added in 2026 to a fork of NFC Alarm Clock. GPL-3.0-or-later.
 */
package com.nfcalarmclock.stayup

import android.Manifest
import android.app.Activity
import android.app.Application
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Bundle
import android.os.Looper
import android.os.SystemClock
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.view.View
import android.widget.LinearLayout
import androidx.appcompat.app.AppCompatActivity
import com.nfcalarmclock.NacNfcAlarmClockApplication
import com.nfcalarmclock.R
import com.nfcalarmclock.alarm.activealarm.NacActiveAlarmLayoutHandler
import com.nfcalarmclock.alarm.db.NacAlarm
import com.nfcalarmclock.db.NacAlarmDatabase
import com.nfcalarmclock.system.NacCalendar.Day
import java.io.File
import java.util.Calendar
import java.util.Date
import java.util.EnumSet
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowAlarmManager
import org.robolectric.shadows.ShadowDialog
import org.robolectric.shadows.ShadowNotificationManager
import org.robolectric.shadows.ShadowSettings

/**
 * Robolectric has no switch for whether full-screen alarms are allowed.
 */
@Implements(NotificationManager::class)
class UfgNotificationShadow
	: ShadowNotificationManager()
{

	@Implementation
	fun canUseFullScreenIntent(): Boolean = allowed

	companion object
	{
		@JvmStatic
		var allowed = true
	}

}

/**
 * An empty screen in the app's theme, for the ringing screen: the real one
 * needs the alarm service behind it.
 */
class UfgBareActivity
	: AppCompatActivity()
{

	override fun onCreate(savedInstanceState: Bundle?)
	{
		setTheme(R.style.Theme_UpForGood)
		super.onCreate(savedInstanceState)
	}

}

/**
 * Draws the screens on a computer, in light and in dark.
 *
 * `drawEveryLayout` draws each `ufg_*` layout as it is written, into
 * `app/src/test/screenshots/`: the empty layouts, which show colours and
 * spacing. They are not built the way a screen builds them (no AppCompat), so
 * a font can differ from the phone's: in 0.2.2 they drew the serif where the
 * app itself drew none. For fonts, look at the filled pictures.
 *
 * `drawEveryScreenFilled` opens each screen itself, with sample alarms, codes,
 * a plan, morning habits (one with a made code), a morning list and a diary
 * stored first, and draws what the screen then shows, into
 * `app/src/test/screenshots/filled/`. The ringing screen is the layout filled
 * by the app's own code, without the alarm service; the scanner is drawn
 * without a camera picture. Nothing here rings, schedules or scans.
 *
 * Pictures are written only when the build is run with
 * `-Pufg.screens.record=true`.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = android.app.Application::class)
class UfgScreensTest
{

	private val layouts = mapOf(
		"main" to R.layout.ufg_main,
		"alarm" to R.layout.ufg_alarm,
		"code" to R.layout.ufg_code,
		"make" to R.layout.ufg_make,
		"ring" to R.layout.ufg_ring,
		"window" to R.layout.ufg_window,
		"scan" to R.layout.ufg_scan,
		"diary" to R.layout.ufg_diary,
		"plan" to R.layout.ufg_plan,
		"about" to R.layout.ufg_about)

	@Test
	fun drawEveryLayout()
	{
		for (night in listOf("notnight" to "light", "night" to "dark"))
		{
			RuntimeEnvironment.setQualifiers("w360dp-h780dp-${night.first}-xxhdpi")

			val context = ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.Theme_UpForGood)

			for ((name, layout) in layouts)
			{
				val view = LayoutInflater.from(context).inflate(layout, null)

				view.measure(View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY),
					View.MeasureSpec.makeMeasureSpec(2340, View.MeasureSpec.EXACTLY))
				view.layout(0, 0, 1080, 2340)

				if (System.getProperty("ufg.screens.record") == "true")
				{
					val bitmap = Bitmap.createBitmap(1080, 2340, Bitmap.Config.ARGB_8888)

					view.draw(Canvas(bitmap))
					File("src/test/screenshots").mkdirs()
					File("src/test/screenshots/$name-${night.second}.png").outputStream().use {
						bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
					}
				}
			}
		}
	}

	/**
	 * Wait for what a screen reads in the background, then lay it out.
	 */
	private fun settle(until: () -> Boolean = { true })
	{
		for (i in 0 until 100)
		{
			shadowOf(Looper.getMainLooper()).idle()

			if ((i >= 4) && until())
			{
				return
			}

			Thread.sleep(50)
		}
	}

	private fun save(view: View, name: String, wide: Int, high: Int)
	{
		view.measure(wide, high)
		view.layout(0, 0, view.measuredWidth, view.measuredHeight)

		if (System.getProperty("ufg.screens.record") == "true")
		{
			val bitmap = Bitmap.createBitmap(view.measuredWidth, view.measuredHeight, Bitmap.Config.ARGB_8888)

			view.draw(Canvas(bitmap))
			File("src/test/screenshots/filled").mkdirs()
			File("src/test/screenshots/filled/$name.png").outputStream().use {
				bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
			}
		}
	}

	private fun snap(activity: Activity, name: String)
	{
		save(activity.window.decorView, name,
			View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY),
			View.MeasureSpec.makeMeasureSpec(2340, View.MeasureSpec.EXACTLY))
	}

	/**
	 * The dialog that is open, alone: on a phone it lies over its screen.
	 */
	private fun snapDialog(name: String)
	{
		settle()

		val dialog = ShadowDialog.getLatestDialog()

		assertNotNull("no dialog for $name", dialog)
		save(dialog.window!!.decorView, name,
			View.MeasureSpec.makeMeasureSpec(960, View.MeasureSpec.EXACTLY),
			View.MeasureSpec.makeMeasureSpec(2340, View.MeasureSpec.AT_MOST))
		dialog.dismiss()
		settle()
	}

	private fun <T : Activity> open(type: Class<T>, intent: Intent? = null, until: (T) -> Boolean = { true }): T
	{
		val controller = Robolectric.buildActivity(type, intent).setup()
		val activity = controller.get()

		settle { until(activity) }

		return activity
	}

	private fun alarm(hour: Int, minute: Int, days: EnumSet<Day>, name: String, on: Boolean): NacAlarm
	{
		return NacAlarm.build().apply {
			this.hour = hour
			this.minute = minute
			this.days = days
			this.shouldRepeat = true
			this.name = name
			this.isEnabled = on
			this.shouldVibrate = true
			UfgAlarms.normalise(this)
		}
	}

	@Test
	@Config(application = NacNfcAlarmClockApplication::class, shadows = [UfgNotificationShadow::class])
	fun drawEveryScreenFilled()
	{
		val app = RuntimeEnvironment.getApplication() as Application
		val now = Date().time

		// The app's clock and the computer's are to agree
		SystemClock.setCurrentTimeMillis(now)

		// Nothing stands in the way of an alarm, as on a phone that is set up
		fun allow(yes: Boolean)
		{
			val notifications = app.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

			ShadowSettings.setCanDrawOverlays(yes)
			ShadowAlarmManager.setCanScheduleExactAlarms(yes)
			shadowOf(notifications).setNotificationsEnabled(yes)
			UfgNotificationShadow.allowed = yes
		}

		shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS, Manifest.permission.CAMERA)
		allow(true)

		// Sample alarms
		val dao = NacAlarmDatabase.getInstance(app).alarmDao()
		val alarms = listOf(
			alarm(6, 30, EnumSet.of(Day.MONDAY, Day.TUESDAY, Day.WEDNESDAY, Day.THURSDAY, Day.FRIDAY), "Work", true),
			alarm(8, 30, EnumSet.of(Day.SATURDAY, Day.SUNDAY), "Weekend", true),
			// Two figures for the hour: on a 12-hour clock its time is the widest
			alarm(10, 15, EnumSet.of(Day.WEDNESDAY), "", false))

		runBlocking {
			for (alarm in alarms)
			{
				alarm.id = dao.insert(alarm)
			}
		}

		// Sample codes: two made in the app, and a backup the person already had
		val store = StayUpStore(app)
		val insideText = StayUpLogic.payload("Bathroom mirror", StayUpLogic.kindLine(StayUpSlot.INSIDE, "K7M2"))
		val outsideText = StayUpLogic.payload("Letterbox", StayUpLogic.kindLine(StayUpSlot.OUTSIDE, "P4T9"))

		assertEquals(null, UfgCodes.pair(app, StayUpSlot.INSIDE, StayUpLogic.hash(insideText), insideText))
		assertEquals(null, UfgCodes.pair(app, StayUpSlot.OUTSIDE, StayUpLogic.hash(outsideText), outsideText))
		assertEquals(null, UfgCodes.pair(app, StayUpSlot.BACKUP, StayUpLogic.hash("4006381333931"), "4006381333931"))
		store.config = store.config
			.with(StayUpSlot.BACKUP, store.config.backupHash, "Bus stop timetable", "")
			.copy(wantedThing = "Coffee on the balcony", firstStep = "Feet on the floor")
		store.setMinutesFor(alarms[1].id, 45)

		// Sample habits: four, one of them ticked by a code made in the app
		for (name in listOf("A glass of water", "A walk outside", "Daylight", "Breakfast"))
		{
			assertEquals(null, store.addHabit(name))
		}

		val habits = store.habits
		val walkText = StayUpLogic.payload("A walk outside", StayUpHabitLogic.habitKindLine("W3RK"))

		assertEquals(null, UfgCodes.pairHabit(app, habits[1].id, StayUpLogic.hash(walkText), walkText))

		// A sample diary: this week up to today, one morning of each kind
		val day = Calendar.getInstance().apply {
			set(Calendar.HOUR_OF_DAY, 6)
			set(Calendar.MINUTE, 31)
			set(Calendar.SECOND, 0)
			set(Calendar.MILLISECOND, 0)
		}
		val today = day.timeInMillis

		while (day.get(Calendar.DAY_OF_WEEK) != day.firstDayOfWeek)
		{
			day.add(Calendar.DAY_OF_MONTH, -1)
		}

		val kinds = listOf(
			StayUpOutcome.SCANNED_OUTSIDE to false,
			StayUpOutcome.SCANNED_OUTSIDE to true,
			StayUpOutcome.NOT_TODAY to false,
			StayUpOutcome.RANG_UNANSWERED to false,
			StayUpOutcome.ALARM_UNANSWERED to false,
			StayUpOutcome.LEFT_OPEN to false,
			StayUpOutcome.SCANNED_OUTSIDE to false)

		for ((outcome, typed) in kinds)
		{
			if (day.timeInMillis > today)
			{
				break
			}

			store.addEntry(StayUpEntry(day.timeInMillis, day.timeInMillis + 17 * 60_000L, outcome, typed))

			// The habits done on the mornings the outside code was scanned
			if (outcome == StayUpOutcome.SCANNED_OUTSIDE)
			{
				val at = day.timeInMillis + 17 * 60_000L
				var list = StayUpHabitLogic.openMorning(store.habits, at, 120)!!

				for (habit in if (typed) habits.take(1) else listOf(habits[2], habits[0], habits[1]))
				{
					list = StayUpHabitLogic.tick(list, at, habit.id, at + 60_000L, store.habits.first {
						it.id == habit.id }.hash)!!
				}

				store.changeMorning { list }
				store.settleMorning(at, force = true)
			}

			day.add(Calendar.DAY_OF_MONTH, 1)
		}

		/**
		 * Store this morning's list, opened ten minutes ago, with these habits
		 * ticked (by hand, or by their code).
		 */
		fun morningList(ticked: List<Habit>)
		{
			val at = Date().time - 10 * 60_000L
			var list = StayUpHabitLogic.openMorning(store.habits, at, 120)!!

			for (habit in ticked)
			{
				list = StayUpHabitLogic.tick(list, at, habit.id, at + 60_000L, habit.hash)!!
			}

			store.settleMorning(force = true)
			store.changeMorning { list }
		}

		for (night in listOf("notnight" to "light", "night" to "dark"))
		{
			val mode = night.second

			RuntimeEnvironment.setQualifiers("w360dp-h780dp-${night.first}-xxhdpi")

			// The main screen, with nothing in the way
			store.window = StayUpWindow()
			allow(true)
			snap(open(UfgMainActivity::class.java) {
				it.findViewById<LinearLayout>(R.id.ufg_main_alarms).childCount == alarms.size
			}, "main-$mode")

			// This morning's list, with one habit ticked: as a card on the main
			// screen, and on its own screen; then with every habit ticked
			val coded = store.habits

			morningList(coded.take(1))
			snap(open(UfgMainActivity::class.java) {
				it.findViewById<LinearLayout>(R.id.ufg_main_alarms).childCount == alarms.size
			}, "main-morning-$mode")
			snap(open(UfgMorningActivity::class.java), "morning-$mode")
			morningList(coded)
			snap(open(UfgMorningActivity::class.java), "morning-done-$mode")
			store.settleMorning(force = true)

			// The habits page, empty and filled, the add dialog, and one habit
			// ticked by hand and one by its code
			store.changeHabits { HabitResult(emptyList()) }
			snap(open(UfgHabitsActivity::class.java), "habits-empty-$mode")
			store.changeHabits { HabitResult(coded) }

			val habitsPage = open(UfgHabitsActivity::class.java)

			snap(habitsPage, "habits-$mode")
			habitsPage.findViewById<View>(R.id.ufg_habits_add).performClick()
			snapDialog("dialog-add-habit-$mode")
			snap(open(UfgHabitActivity::class.java, UfgHabitActivity.intent(app, coded[0].id)), "habit-hand-$mode")
			snap(open(UfgHabitActivity::class.java, UfgHabitActivity.intent(app, coded[1].id)), "habit-code-$mode")
			snap(open(UfgMakeCodeActivity::class.java, UfgMakeCodeActivity.habitIntent(app, coded[1].id)),
				"make-habit-$mode")

			// One alarm
			snap(open(UfgAlarmActivity::class.java, UfgAlarmActivity.intent(app, alarms[0].id)), "alarm-$mode")

			// The codes' pages, and a code being made
			snap(open(UfgCodeActivity::class.java, UfgCodeActivity.intent(app, StayUpSlot.INSIDE)), "code-inside-$mode")
			snap(open(UfgCodeActivity::class.java, UfgCodeActivity.intent(app, StayUpSlot.OUTSIDE)), "code-outside-$mode")
			snap(open(UfgMakeCodeActivity::class.java, UfgMakeCodeActivity.intent(app, StayUpSlot.INSIDE)), "make-$mode")

			// The diary, the plan, About
			snap(open(StayUpDiaryActivity::class.java), "diary-$mode")
			snap(open(UfgPlanActivity::class.java), "plan-$mode")
			snap(open(UfgAboutActivity::class.java), "about-$mode")

			// Trying a code out: the answer in the camera's place
			val scan = open(StayUpScanActivity::class.java,
				StayUpScanActivity.intent(app, StayUpScanActivity.MODE_TEST))

			StayUpScanActivity::class.java.getDeclaredMethod("showTestAnswer", Int::class.javaPrimitiveType)
				.apply { isAccessible = true }
				.invoke(scan, R.string.ufg_scan_test_outside)
			settle()
			snap(scan, "scan-answer-$mode")

			// The first ring, while typing is not yet offered, and once it is
			val listener = object : NacActiveAlarmLayoutHandler.OnAlarmActionListener
			{
				override fun onSnooze(alarm: NacAlarm) {}
				override fun onDismiss(alarm: NacAlarm) {}
			}

			fun ring(gate: StayUpGate, name: String, then: (UfgBareActivity) -> Unit = {})
			{
				val activity = open(UfgBareActivity::class.java)

				activity.setContentView(R.layout.ufg_ring)
				StayUpRingLayoutHandler(activity, alarms[0], listener, gate, {}, {}, {}).setup(activity)
				settle()
				snap(activity, name)
				then(activity)
			}

			StayUp.ringingSince = SystemClock.elapsedRealtime()
			ring(StayUpGate.INSIDE, "ring-$mode")
			StayUp.ringingSince = SystemClock.elapsedRealtime() - 11 * 60_000L
			ring(StayUpGate.INSIDE, "ring-typing-$mode") {
				it.findViewById<View>(R.id.ufg_ring_type).performClick()
				snapDialog("dialog-words-$mode")
			}
			StayUp.ringingSince = 0

			// The window, open for eight minutes of twenty
			store.window = StayUpWindow(openedAt = Date().time - 8 * 60_000L,
				deadline = Date().time + 12 * 60_000L, alarmId = alarms[0].id)

			val window = open(StayUpWindowActivity::class.java)

			snap(window, "window-$mode")
			window.findViewById<View>(R.id.ufg_window_not_today).performClick()
			snapDialog("dialog-not-today-$mode")

			// The second ring, after the window ran out
			ring(StayUpGate.OUTSIDE, "ring-again-$mode")

			// The main screen and a code's page while the window is open, with
			// everything an alarm needs refused
			allow(false)
			snap(open(UfgMainActivity::class.java) {
				it.findViewById<LinearLayout>(R.id.ufg_main_alarms).childCount == alarms.size
			}, "main-notices-$mode")
			snap(open(UfgCodeActivity::class.java, UfgCodeActivity.intent(app, StayUpSlot.INSIDE)), "code-locked-$mode")
		}

		store.window = StayUpWindow()
		store.settleMorning(force = true)
	}

}
