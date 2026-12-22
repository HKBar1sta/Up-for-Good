/*
 * Up for Good: what the screens do since 0.5.0's part B, on a simulated phone.
 * Added in 2026 to a fork of NFC Alarm Clock. GPL-3.0-or-later.
 */
package com.nfcalarmclock.stayup

import android.Manifest
import android.app.Activity
import android.app.Application
import android.content.Intent
import android.os.Bundle
import android.os.Looper
import android.os.SystemClock
import android.print.PrintAttributes
import android.print.PrintDocumentAdapter
import android.print.PrintJob
import android.print.PrintManager
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.widget.NestedScrollView
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.nfcalarmclock.NacNfcAlarmClockApplication
import com.nfcalarmclock.R
import com.nfcalarmclock.alarm.activealarm.NacActiveAlarmLayoutHandler
import com.nfcalarmclock.alarm.db.NacAlarm
import com.nfcalarmclock.db.NacAlarmDatabase
import com.nfcalarmclock.system.NacCalendar.Day
import java.time.Duration
import java.util.Date
import java.util.EnumSet
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowAlarmManager
import org.robolectric.shadows.ShadowDialog
import org.robolectric.shadows.ShadowSettings

/** A phone on which no print screen can be opened. */
@Implements(PrintManager::class)
class UfgNoPrintShadow
{

	@Implementation
	fun print(name: String, adapter: PrintDocumentAdapter, attributes: PrintAttributes?): PrintJob
	{
		tried++
		throw IllegalStateException("no print screen for $name")
	}

	companion object
	{
		@JvmStatic
		var tried = 0
	}

}

/**
 * The first mending round of 0.5.0's part B: what each page says is true as
 * things stand, and what a key cannot do now it shows beforehand.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = NacNfcAlarmClockApplication::class, shadows = [UfgNotificationShadow::class])
class UfgPartBTest
{

	private val app: Application
		get() = RuntimeEnvironment.getApplication()

	private lateinit var store: StayUpStore

	private val insideText = StayUpLogic.payload("Bathroom mirror", StayUpLogic.kindLine(StayUpSlot.INSIDE, "K7M2"))
	private val outsideText = StayUpLogic.payload("Letterbox", StayUpLogic.kindLine(StayUpSlot.OUTSIDE, "P4T9"))

	@Before
	fun aPhoneSetUp()
	{
		SystemClock.setCurrentTimeMillis(Date().time)
		RuntimeEnvironment.setQualifiers("w360dp-h800dp-port-notnight-xhdpi")
		shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS, Manifest.permission.CAMERA)
		ShadowSettings.setCanDrawOverlays(true)
		ShadowAlarmManager.setCanScheduleExactAlarms(true)
		UfgNotificationShadow.allowed = true
		store = StayUpStore(app)
	}

	@After
	fun forget()
	{
		// These outlive a test: the process is the same
		NacAlarmDatabase.close(app)
		StayUp.isRinging = false
		StayUp.ringingSince = 0
		store.window = StayUpWindow()
		RuntimeEnvironment.setFontScale(1f)
	}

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

		throw AssertionError("what the test waited for did not come within 5 s")
	}

	private fun <T : Activity> start(type: Class<T>, intent: Intent? = null): ActivityController<T> =
		Robolectric.buildActivity(type, intent).setup().also { settle() }

	private fun pairBoth()
	{
		assertNull(UfgCodes.pair(app, StayUpSlot.INSIDE, StayUpLogic.hash(insideText), insideText))
		assertNull(UfgCodes.pair(app, StayUpSlot.OUTSIDE, StayUpLogic.hash(outsideText), outsideText))
	}

	private fun windowOpenNow(): StayUpWindow
	{
		val opened = Date().time - 5 * 60_000L

		return StayUpWindow(openedAt = opened, deadline = opened + 20 * 60_000L)
	}

	private fun keepAlarm(name: String, sound: String = "content://settings/system/alarm_alert",
		vibrates: Boolean = true): NacAlarm
	{
		val alarm = NacAlarm.build().apply {
			hour = 6
			minute = 30
			days = EnumSet.of(Day.MONDAY)
			shouldRepeat = true
			this.name = name
			isEnabled = true
			mediaPath = sound
			UfgAlarms.normalise(this)
			shouldVibrate = vibrates
		}

		runBlocking {
			val dao = NacAlarmDatabase.getInstance(app).alarmDao()

			alarm.id = dao.insert(alarm)
		}

		return alarm
	}

	private fun View.isShown(id: Int): Boolean = findViewById<View>(id).visibility == View.VISIBLE
	private fun Activity.isShown(id: Int): Boolean = findViewById<View>(id).visibility == View.VISIBLE
	private fun Activity.isOn(id: Int): Boolean = findViewById<View>(id).isEnabled
	private fun Activity.says(id: Int): String = findViewById<TextView>(id).text.toString()

	/** Hand a screen a method's result as the page it opened would, with nothing chosen. */
	private fun cancelled(activity: androidx.activity.ComponentActivity)
	{
		val request = shadowOf(activity).nextStartedActivityForResult

		assertEquals(StayUpScanActivity::class.java.name, request.intent.component?.className)
		activity.activityResultRegistry.dispatchResult(request.requestCode, Activity.RESULT_CANCELED, null)
		settle()
	}

	// R3

	@Test
	fun pairAgainIsUnavailableWhileItsPageWouldRefuseIt()
	{
		pairBoth()
		store.insidePairedAt = 0

		for (back in 3 downTo 1)
		{
			val at = Date().time - back * 24 * 60 * 60_000L

			store.addEntry(StayUpEntry(at, at + 15 * 60_000L, StayUpOutcome.SCANNED_OUTSIDE, true))
		}

		val controller = start(UfgMainActivity::class.java)
		val main = controller.get()
		val pair = main.findViewById<View>(R.id.ufg_main_typed_pair)

		assertTrue("the notice does not show", main.isShown(R.id.ufg_main_typed))
		assertTrue(pair.isEnabled)

		// A window opening, and closing, with the screen in front
		store.window = windowOpenNow()
		settle { !pair.isEnabled }
		store.window = StayUpWindow()
		settle { pair.isEnabled }

		// An alarm ringing, once the screen is seen again
		StayUp.isRinging = true
		controller.pause().resume()
		settle { !pair.isEnabled }
		StayUp.isRinging = false
		controller.pause().resume()
		settle { pair.isEnabled }

		// One that began since the key was drawn: checked again at the press
		StayUp.isRinging = true
		pair.callOnClick()
		settle()
		assertNull("the code's page opened while an alarm rings", shadowOf(main).nextStartedActivity)
		assertFalse(pair.isEnabled)
		StayUp.isRinging = false
		pair.callOnClick()
		settle()
		assertEquals(UfgCodeActivity::class.java.name, shadowOf(main).nextStartedActivity.component?.className)
	}

	// R4

	@Test
	fun anAlarmRowSaysNoStayUpTimeUntilAnOutsideCodeIsPaired()
	{
		keepAlarm("Work")
		keepAlarm("")
		assertNull(UfgCodes.pair(app, StayUpSlot.INSIDE, StayUpLogic.hash(insideText), insideText))

		fun rows(): List<Pair<String, String>>
		{
			val main = start(UfgMainActivity::class.java).get()
			val list = main.findViewById<LinearLayout>(R.id.ufg_main_alarms)

			settle { list.childCount == 2 }

			return (0 until 2).map { list.getChildAt(it) }.map { row ->
				val label = row.findViewById<TextView>(R.id.ufg_row_label)

				(if (label.visibility == View.VISIBLE) label.text.toString() else "") to
					row.contentDescription.toString()
			}
		}

		val without = rows()

		assertEquals(setOf("Work", ""), without.map { it.first }.toSet())

		for ((_, spoken) in without)
		{
			assertFalse("\"$spoken\" promises a window", spoken.contains("tay up"))
			assertFalse("\"$spoken\" ends in nothing", spoken.trim().endsWith(","))
		}

		assertNull(UfgCodes.pair(app, StayUpSlot.OUTSIDE, StayUpLogic.hash(outsideText), outsideText))

		val with = rows()

		assertEquals(setOf("Work, stay up 20\u00A0min", "Stay up 20\u00A0min"), with.map { it.first }.toSet())
		assertTrue(with.all { (label, spoken) -> spoken.endsWith(label) })
	}

	// R6

	@Test
	fun withNoSoundTheVibrationIsOnAndUnavailableAndTheChoiceIsKept()
	{
		val alarm = keepAlarm("Work", vibrates = false)
		val page = start(UfgAlarmActivity::class.java, UfgAlarmActivity.intent(app, alarm.id)).get()

		settle { page.findViewById<View>(R.id.ufg_alarm_vibrate_row).hasOnClickListeners() }

		val row = page.findViewById<View>(R.id.ufg_alarm_vibrate_row)
		val switch = page.findViewById<UfgSwitchView>(R.id.ufg_alarm_vibrate)
		val held = UfgAlarmActivity::class.java.getDeclaredField("alarm").apply { isAccessible = true }
			.get(page) as NacAlarm

		fun heard(): Pair<Boolean, Boolean>
		{
			@Suppress("DEPRECATION")
			val info = AccessibilityNodeInfo.obtain()

			row.onInitializeAccessibilityNodeInfo(info)
			@Suppress("DEPRECATION")
			return info.isChecked to info.isEnabled
		}

		fun sound(path: String)
		{
			held.mediaPath = path
			UfgAlarmActivity::class.java.getDeclaredMethod("show").apply { isAccessible = true }.invoke(page)
			settle()
		}

		assertEquals(false to true, heard())
		assertFalse(switch.isChecked)

		sound("")
		assertEquals(page.getString(R.string.ufg_alarm_sound_none), page.says(R.id.ufg_alarm_sound))
		assertTrue(switch.isChecked)
		assertFalse(switch.isEnabled)
		assertEquals("spoken: on, and disabled", true to false, heard())
		row.callOnClick()
		settle()
		assertFalse("the choice was written", held.shouldVibrate)
		assertTrue(switch.isChecked)

		// A sound again: the person's own choice stands, and can be changed
		sound("content://settings/system/alarm_alert")
		assertFalse(switch.isChecked)
		assertEquals(false to true, heard())
		row.performClick()
		settle()
		assertTrue(held.shouldVibrate && switch.isChecked)
	}

	// R8 and R21

	private fun makeController(): ActivityController<UfgMakeCodeActivity> =
		start(UfgMakeCodeActivity::class.java, UfgMakeCodeActivity.intent(app, StayUpSlot.INSIDE))

	@Test
	fun aScanGivenUpLeavesTheCodeOnPaperAsItWas()
	{
		store.setDraft(StayUpSlot.INSIDE, insideText)

		val controller = makeController()
		val page = controller.get()
		val again = page.getString(R.string.ufg_make_print_again)

		assertEquals(again, page.says(R.id.ufg_make_first))
		page.findViewById<View>(R.id.ufg_make_new).performClick()
		settle()

		val tag = page.says(R.id.ufg_make_reads_2)

		assertNotEquals(StayUpLogic.kindLine(StayUpSlot.INSIDE, "K7M2"), tag)
		page.findViewById<View>(R.id.ufg_make_first).performClick()
		settle()
		cancelled(page)
		assertEquals("the scan given up changed what is kept", insideText, store.draft(StayUpSlot.INSIDE))
		assertNotEquals(again, page.says(R.id.ufg_make_first))

		// Over a turn the page keeps the new code, and what is kept stays
		controller.recreate()
		settle()
		assertEquals(tag, controller.get().says(R.id.ufg_make_reads_2))
		assertNotEquals(again, controller.get().says(R.id.ufg_make_first))
		assertEquals(insideText, store.draft(StayUpSlot.INSIDE))
	}

	@Test
	@Config(shadows = [UfgNotificationShadow::class, UfgNoPrintShadow::class])
	fun aPrintScreenThatDoesNotOpenLeavesTheCodeAsItWas()
	{
		store.setDraft(StayUpSlot.INSIDE, insideText)
		UfgNoPrintShadow.tried = 0

		val controller = makeController()
		val page = controller.get()

		page.findViewById<View>(R.id.ufg_make_new).performClick()
		settle()
		assertEquals(page.getString(R.string.ufg_make_print), page.says(R.id.ufg_make_second))
		page.findViewById<View>(R.id.ufg_make_second).performClick()
		settle()
		assertEquals("the print screen was not asked for", 1, UfgNoPrintShadow.tried)
		assertEquals(insideText, store.draft(StayUpSlot.INSIDE))
		assertEquals(page.getString(R.string.ufg_make_print), page.says(R.id.ufg_make_second))
		controller.recreate()
		settle()
		assertEquals(page.getString(R.string.ufg_make_print), controller.get().says(R.id.ufg_make_second))
		assertEquals(insideText, store.draft(StayUpSlot.INSIDE))
	}

	@Test
	fun withNoSubtitleTheKeysAreUnavailableAndTheLineSaysWhy()
	{
		store.setDraft(StayUpSlot.INSIDE, insideText)

		val page = makeController().get()
		val field = page.findViewById<EditText>(R.id.ufg_make_subtitle)

		assertTrue(page.isOn(R.id.ufg_make_first) && page.isOn(R.id.ufg_make_second))
		assertFalse(page.isShown(R.id.ufg_make_need))
		field.setText("   ")
		settle()
		assertFalse(page.isOn(R.id.ufg_make_first) || page.isOn(R.id.ufg_make_second))
		assertTrue(page.isShown(R.id.ufg_make_need))
		assertEquals(page.getString(R.string.ufg_make_need_subtitle), page.says(R.id.ufg_make_need))
		field.setText("Fridge")
		settle()
		assertTrue(page.isOn(R.id.ufg_make_first) && page.isOn(R.id.ufg_make_second))
		assertFalse(page.isShown(R.id.ufg_make_need))
	}

	// R9, R20 and R22

	@Test
	fun theCodesPagesSayWhatIsTrueAndNameWhereTheyReturn()
	{
		assertNull(UfgCodes.pair(app, StayUpSlot.INSIDE, StayUpLogic.hash(insideText), insideText))

		fun page(slot: StayUpSlot) = start(UfgCodeActivity::class.java, UfgCodeActivity.intent(app, slot)).get()
		fun hint(slot: StayUpSlot) = page(slot).findViewById<EditText>(R.id.ufg_code_where_field).hint.toString()

		assertEquals(app.getString(R.string.ufg_ring_note_no_outside), page(StayUpSlot.INSIDE).says(R.id.ufg_code_does))
		assertNull(UfgCodes.pair(app, StayUpSlot.OUTSIDE, StayUpLogic.hash(outsideText), outsideText))
		assertEquals(app.getString(R.string.ufg_code_inside_does), page(StayUpSlot.INSIDE).says(R.id.ufg_code_does))

		assertEquals(app.getString(R.string.ufg_code_outside), page(StayUpSlot.BACKUP).says(R.id.ufg_code_back))
		assertEquals(app.getString(R.string.ufg_back_home), page(StayUpSlot.OUTSIDE).says(R.id.ufg_code_back))

		assertEquals(app.getString(R.string.ufg_code_where_hint_inside), hint(StayUpSlot.INSIDE))
		assertEquals(app.getString(R.string.ufg_code_where_hint), hint(StayUpSlot.OUTSIDE))
		assertEquals(app.getString(R.string.ufg_code_where_hint_inside),
			makeController().get().findViewById<EditText>(R.id.ufg_make_subtitle).hint.toString())
	}

	// R15

	@Test
	fun removeIsAsWideAsItsWordsAndLeavesTheRestOfItsRowEmpty()
	{
		pairBoth()

		for (scale in listOf(1f, 2f))
		{
			RuntimeEnvironment.setFontScale(scale)

			val page = start(UfgCodeActivity::class.java, UfgCodeActivity.intent(app, StayUpSlot.INSIDE)).get()
			val root = page.window.decorView

			root.measure(View.MeasureSpec.makeMeasureSpec(720, View.MeasureSpec.EXACTLY),
				View.MeasureSpec.makeMeasureSpec(1600, View.MeasureSpec.EXACTLY))
			root.layout(0, 0, 720, 1600)
			settle()

			val remove = page.findViewById<TextView>(R.id.ufg_code_remove)
			val room = page.findViewById<View>(R.id.ufg_code_remove_room)
			val words = (0 until remove.layout.lineCount).maxOf { remove.layout.getLineWidth(it) }

			println("R15 at ${scale * 100}%: ${remove.width} px for words of $words px, in ${room.width} px")
			assertTrue("under 120 dp", remove.width >= 240)
			assertTrue("wider than its room", remove.width <= room.width)
			assertFalse("the empty room can be tapped", room.isClickable)

			if (scale == 1f)
			{
				assertTrue("wider than its words: ${remove.width} px for $words px",
					remove.width <= maxOf(240f, words + 2))
				assertTrue("nothing is left empty beside it", remove.width < room.width)
			}
		}
	}

	// R10

	@Test
	fun aHabitRemovedComesBackWithTheNameJustTyped()
	{
		for (name in listOf("A glass of water", "Daylight"))
		{
			assertNull(store.addHabit(name))
		}

		val (water, daylight) = store.habits

		fun removeWith(typed: String)
		{
			val page = start(UfgHabitActivity::class.java, UfgHabitActivity.intent(app, water.id)).get()

			page.findViewById<EditText>(R.id.ufg_habit_name).setText(typed)
			page.findViewById<View>(R.id.ufg_habit_remove).performClick()
			settle()
			assertTrue(page.isFinishing)
			assertEquals(listOf(daylight), store.habits)

			val habits = start(UfgHabitsActivity::class.java).get()

			UfgHabitsActivity::class.java.getDeclaredMethod("onHabitPageClosed",
				androidx.activity.result.ActivityResult::class.java)
				.apply { isAccessible = true }
				.invoke(habits, androidx.activity.result.ActivityResult(shadowOf(page).resultCode,
					shadowOf(page).resultIntent))
			settle()
			habits.findViewById<View>(R.id.ufg_undo_key).performClick()
			settle()
		}

		removeWith("Two glasses of water")
		assertEquals(listOf("Two glasses of water", "Daylight"), store.habits.map { it.name })

		// A name another habit has is refused, and does not keep the habit
		removeWith("Daylight")
		assertEquals(listOf("Two glasses of water", "Daylight"), store.habits.map { it.name })
	}

	// R12

	private fun plan(): ActivityController<UfgPlanActivity> = start(UfgPlanActivity::class.java)

	private fun later(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))

	@Test
	fun thePlanIsKeptOnceTypingStops()
	{
		val controller = plan()
		val wanted = controller.get().findViewById<EditText>(R.id.ufg_plan_wanted)
		val step = controller.get().findViewById<EditText>(R.id.ufg_plan_first_step)

		wanted.setText("Coffee")
		later(300)
		wanted.setText("Coffee on the balcony ")
		later(300)
		assertEquals("kept while still being typed", "", store.config.wantedThing)
		later(300)
		assertEquals("Coffee on the balcony", store.config.wantedThing)
		step.setText("Feet on the floor")
		later(600)
		assertEquals("Feet on the floor", store.config.firstStep)

		// Left before the moment is over: kept at once, and nothing comes after
		wanted.setText("Tea")
		controller.pause()
		assertEquals("Tea", store.config.wantedThing)
		store.config = store.config.copy(wantedThing = "Written elsewhere")
		controller.stop().destroy()
		later(2000)
		assertEquals("Written elsewhere", store.config.wantedThing)
	}

	@Test
	fun thePlanInUseIsNotWrittenOver()
	{
		store.config = store.config.copy(wantedThing = "Coffee")

		val controller = plan()
		val wanted = controller.get().findViewById<EditText>(R.id.ufg_plan_wanted)

		// Typed, and an alarm begins to ring before the moment is over
		wanted.setText("Tea")
		StayUp.isRinging = true
		later(2000)
		assertEquals("Coffee", store.config.wantedThing)
		controller.pause()
		assertEquals("Coffee", store.config.wantedThing)
	}

	// R13

	@Test
	fun aHabitWithNoNameCannotBeAdded()
	{
		val page = start(UfgHabitsActivity::class.java).get()

		UfgHabitsActivity::class.java.getDeclaredMethod("askName").apply { isAccessible = true }.invoke(page)
		settle()

		val sheet = ShadowDialog.getLatestDialog()
		val field = sheet.findViewById<EditText>(R.id.ufg_habit_name_field)
		val add = sheet.findViewById<View>(R.id.ufg_habit_name_add)

		assertFalse("\"Add\" with nothing written", add.isEnabled)
		field.setText("  ")
		assertFalse("\"Add\" with only spaces", add.isEnabled)
		field.onEditorAction(EditorInfo.IME_ACTION_DONE)
		settle()
		assertTrue("the sheet went", sheet.isShowing)
		assertFalse("a complaint on an empty name", sheet.window!!.decorView.isShown(R.id.ufg_habit_name_problem))
		field.setText("Stretch")
		assertTrue(add.isEnabled)
		field.onEditorAction(EditorInfo.IME_ACTION_DONE)
		settle()
		assertEquals(listOf("Stretch"), store.habits.map { it.name })
		assertFalse(sheet.isShowing)
	}

	// R14

	@Test
	fun theGroupsAreHeadings()
	{
		assertNull(store.addHabit("Daylight"))

		fun headings(activity: Activity): Set<String>
		{
			fun all(view: View): List<View> = listOf(view) + ((view as? ViewGroup)?.let { group ->
				(0 until group.childCount).flatMap { all(group.getChildAt(it)) } } ?: emptyList())

			return all(activity.window.decorView).filter { it.isAccessibilityHeading }
				.mapNotNull { (it as? TextView)?.text?.toString() }.toSet()
		}

		val settings = headings(start(UfgSettingsActivity::class.java).get())
		val make = headings(makeController().get())
		val habit = headings(start(UfgHabitActivity::class.java,
			UfgHabitActivity.intent(app, store.habits.first().id)).get())

		println("headings: $settings; $make; $habit")
		assertTrue(settings.size >= 5)
		assertTrue(make.size >= 3)
		assertTrue(habit.size >= 2)
	}

	// R17

	@Test
	fun aWrongCodeIsSaidInPlaceOfTheScannersOwnLine()
	{
		StayUp.ringingSince = SystemClock.elapsedRealtime()

		val controller = start(StayUpScanActivity::class.java,
			StayUpScanActivity.intent(app, StayUpScanActivity.MODE_INSIDE))

		fun scan(method: String, vararg values: Int)
		{
			StayUpScanActivity::class.java
				.getDeclaredMethod(method, *Array(values.size) { Int::class.javaPrimitiveType })
				.apply { isAccessible = true }
				.invoke(controller.get(), *values.toTypedArray())
			settle()
		}

		// The simulated phone has no camera: put its square back, as on a phone
		StayUpScanActivity::class.java.getDeclaredField("noCamera").apply { isAccessible = true }
			.setInt(controller.get(), 0)
		scan("showCamera")
		assertTrue(controller.get().isShown(R.id.ufg_scan_note))
		scan("showWrong", R.string.ufg_scan_wrong_inside)
		assertTrue(controller.get().isShown(R.id.ufg_scan_wrong))
		assertFalse("two lines at once", controller.get().isShown(R.id.ufg_scan_note))

		// Turned: still the one line, whether or not a camera is there to start again
		controller.recreate()
		settle()
		assertFalse("two lines at once after a turn",
			controller.get().isShown(R.id.ufg_scan_note) && controller.get().isShown(R.id.ufg_scan_wrong))

		// Scanning again: the refusal goes, and the scanner's own line is back.
		// Read at once: the simulated phone's missing camera then says its own
		StayUpScanActivity::class.java.getDeclaredField("noCamera").apply { isAccessible = true }
			.setInt(controller.get(), 0)
		scan("showCamera")
		scan("showWrong", R.string.ufg_scan_wrong_inside)
		StayUpScanActivity::class.java.getDeclaredMethod("startScanning").apply { isAccessible = true }
			.invoke(controller.get())
		assertFalse(controller.get().isShown(R.id.ufg_scan_wrong))
		assertTrue("the scanner's line did not come back", controller.get().isShown(R.id.ufg_scan_note))
		assertEquals(app.getString(R.string.ufg_scan_stops), controller.get().says(R.id.ufg_scan_note))
	}

	// R19

	private fun ring(gate: StayUpGate): Activity
	{
		val activity = start(UfgBareActivity::class.java).get()
		val listener = object : NacActiveAlarmLayoutHandler.OnAlarmActionListener
		{
			override fun onSnooze(alarm: NacAlarm) {}
			override fun onDismiss(alarm: NacAlarm) {}
		}

		ufgEdgeToEdge(activity)
		activity.setContentView(ufgRingLayout(activity))
		StayUpRingLayoutHandler(activity, NacAlarm.build(), listener, gate, {}, {}, {}, { _, _ -> }).setup(activity)
		settle()
		return activity
	}

	@Test
	fun aCodeNotScannedYetIsSaidAloud()
	{
		pairBoth()

		val yet = app.getString(R.string.ufg_not_scanned_yet)
		fun spoken(activity: Activity, id: Int) = activity.findViewById<View>(id).contentDescription.toString()

		ring(StayUpGate.INSIDE).let {
			assertEquals("Inside code, Bathroom mirror, $yet", spoken(it, R.id.ufg_ring_inside))
			assertEquals("Outside code, Letterbox, $yet", spoken(it, R.id.ufg_ring_outside))
		}

		store.window = windowOpenNow()

		ring(StayUpGate.OUTSIDE).let {
			assertFalse(spoken(it, R.id.ufg_ring_inside).contains(yet))
			assertTrue(spoken(it, R.id.ufg_ring_outside).endsWith(yet))
		}
		start(StayUpWindowActivity::class.java).get().let {
			assertFalse(spoken(it, R.id.ufg_window_inside).contains(yet))
			assertEquals("Outside code, Letterbox, $yet", spoken(it, R.id.ufg_window_outside))
		}
		store.window = StayUpWindow()

		// Not paired: its own line says so, and there is nothing to scan
		store.config = store.config.with(StayUpSlot.OUTSIDE, "", "", "")
		assertFalse(spoken(ring(StayUpGate.NONE), R.id.ufg_ring_outside).contains(yet))
	}

	// R1

	@Test
	fun theWholePlanStandsOnTheWindowsDoorAtTheLargestText()
	{
		pairBoth()
		store.config = store.config.copy(wantedThing = LONGEST_PLAN)
		assertEquals("the longest plan the page takes", 120, LONGEST_PLAN.length)
		store.window = windowOpenNow()
		RuntimeEnvironment.setFontScale(2f)

		val window = start(StayUpWindowActivity::class.java).get()
		val root = window.window.decorView

		assertThePlanStandsWhole(root, window.findViewById(R.id.ufg_window_wanted))
	}

	@Test
	fun theWholePlanStandsOnTheRingingDoorAtTheLargestText()
	{
		pairBoth()
		store.config = store.config.copy(wantedThing = LONGEST_PLAN, firstStep = "Feet on the floor")
		RuntimeEnvironment.setFontScale(2f)

		val ringing = ring(StayUpGate.INSIDE)

		assertThePlanStandsWhole(ringing.window.decorView, ringing.findViewById(R.id.ufg_ring_wanted))
	}

	/** Laid out at 360 by 800 dp, the longest plan stands whole on the door's leaf. */
	private fun assertThePlanStandsWhole(root: View, plan: TextView)
	{
		root.measure(View.MeasureSpec.makeMeasureSpec(720, View.MeasureSpec.EXACTLY),
			View.MeasureSpec.makeMeasureSpec(1600, View.MeasureSpec.EXACTLY))
		root.layout(0, 0, 720, 1600)
		settle()

		val leaf = root.findViewById<View>(R.id.ufg_door_leaf)
		var foot = plan.height
		var view: View = plan

		while (view !== leaf)
		{
			foot += view.top
			view = view.parent as View
		}

		println("the plan at 200%: ${plan.lineCount} lines, ${plan.layout.height} in ${plan.height} px, " +
			"its foot at $foot of the leaf's ${leaf.height}")
		assertEquals(LONGEST_PLAN, plan.text.toString())
		assertTrue("the plan is cut", plan.layout.height <= plan.height - plan.paddingTop - plan.paddingBottom)
		assertEquals("cut with an ellipsis", 0, plan.layout.getEllipsisCount(plan.lineCount - 1))
		assertTrue("the plan runs off the door", foot <= leaf.height - leaf.paddingBottom)
	}

	// R23

	@Test
	fun aLicenceOpensAsASheetWithItsKeyAlwaysInSight()
	{
		for (scale in listOf(1f, 2f))
		{
			RuntimeEnvironment.setFontScale(scale)

			val about = start(UfgAboutActivity::class.java).get()

			about.findViewById<View>(R.id.ufg_about_gpl).performClick()
			settle()

			val sheet = ShadowDialog.getLatestDialog()

			assertTrue("the licence is not on a sheet of the app's own", sheet is BottomSheetDialog)

			val root = sheet.window!!.decorView

			root.measure(View.MeasureSpec.makeMeasureSpec(720, View.MeasureSpec.EXACTLY),
				View.MeasureSpec.makeMeasureSpec(1600, View.MeasureSpec.EXACTLY))
			root.layout(0, 0, 720, 1600)
			settle()

			val text = sheet.findViewById<TextView>(R.id.ufg_licence_text)!!
			val scroll = sheet.findViewById<NestedScrollView>(R.id.ufg_licence_scroll)!!
			val close = sheet.findViewById<View>(R.id.ufg_licence_close)!!
			val at = IntArray(2)

			assertTrue(text.text.contains("GNU GENERAL PUBLIC LICENSE") && text.text.contains("END OF TERMS"))
			assertTrue(text.isTextSelectable)
			assertTrue("the licence does not scroll", scroll.getChildAt(0).height > scroll.height)
			assertEquals("it opens at its top", 0, scroll.scrollY)

			for (y in listOf(0, scroll.getChildAt(0).height))
			{
				scroll.scrollTo(0, y)
				close.getLocationInWindow(at)
				assertTrue("\"Close\" at ${at[1]} px at ${scale * 100}%",
					(at[1] > 0) && (at[1] + close.height <= 1600))
			}

			close.performClick()
			settle()
			assertFalse(sheet.isShowing)
		}
	}

	@Test
	fun aLicenceKeepsEveryWordWithoutTheFilesLineBreaks()
	{
		for (file in listOf("GPL-3.0.txt", "Apache-2.0.txt", "instrument-serif-OFL.txt", "jost-OFL.txt"))
		{
			val packed = app.assets.open("licenses/$file").bufferedReader().use { it.readText() }
			val shown = ufgLicenceText(packed)

			fun words(text: String) = text.split(Regex("\\s+")).filter { it.isNotEmpty() }

			assertEquals(file, words(packed), words(shown))
			assertTrue("$file keeps its paragraphs", shown.contains("\n\n"))
			assertTrue("$file is still broken as in the file", shown.lines().size < packed.lines().size / 2 + 1)
		}
	}

}
