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
import android.graphics.Color
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.graphics.Insets
import androidx.core.widget.NestedScrollView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.activity.result.ActivityResult
import androidx.appcompat.app.AppCompatActivity
import com.nfcalarmclock.NacNfcAlarmClockApplication
import com.nfcalarmclock.R
import com.nfcalarmclock.alarm.activealarm.NacActiveAlarmLayoutHandler
import com.nfcalarmclock.alarm.db.NacAlarm
import com.nfcalarmclock.db.NacAlarmDatabase
import com.nfcalarmclock.system.NacCalendar.Day
import java.io.File
import java.time.Duration
import java.util.Calendar
import java.util.Date
import java.util.EnumSet
import java.util.Locale
import java.util.TimeZone
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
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
import org.robolectric.shadows.ShadowToast

/**
 * The phone a picture is drawn on (0.4.0): its size in pixels, its density,
 * its text size, and the room the system takes in dp: the status bar at the
 * top, the navigation bar at the foot (or the side), and the keyboard.
 */
data class Viewport(
	val size: String,
	val width: Int,
	val height: Int,
	val fontScale: Float = 1f,
	val top: Int = 24,
	val bottom: Int = 0,
	val right: Int = 0,
	val keyboard: Int = 0,
	val dpi: String = "xhdpi")
{

	/** Robolectric's qualifiers, in the order Android reads them. */
	fun qualifiers(night: String): String = "$size-$night-$dpi"

	companion object
	{
		/** 360 by 800 dp at 2x, as the mockups' pictures. A gesture bar leaves no inset in the mockups. */
		val STANDARD = Viewport("w360dp-h800dp-port", 720, 1600)

		/** A phone turned on its side, or a short wide window: 800 by 480 dp, three buttons at the side. */
		val WIDE = Viewport("w800dp-h480dp-land", 1600, 960, right = 48)

		/** A phone turned on its side, 800 by 360 dp: the 24 dp status bar, three buttons at the side (A2). */
		val WIDE_LOW = Viewport("w800dp-h360dp-land", 1600, 720, right = 48)

		/** A smaller phone turned on its side, 640 by 360 dp, three buttons at the side: the group is narrow (A2). */
		val WIDE_NARROW = Viewport("w640dp-h360dp-land", 1280, 720, right = 48)

		/** The keyboard's height on a phone turned on its side, in dp: assumed, from memory, not checked. */
		const val KEYBOARD_TURNED = 180

		/**
		 * The owner's phone's size, 1080 by 2404 px, at the density 2.625: 411
		 * by 916 dp (0.5.0, run 1a). 2.625 is a density to test at, not the
		 * phone's known one.
		 */
		val OWNER = Viewport("w411dp-h916dp-port", 1080, 2404, dpi = "420dpi")

		/** The same density turned on its side, as [WIDE] and [WIDE_LOW]. */
		val OWNER_WIDE = Viewport("w800dp-h480dp-land", 2100, 1260, right = 48, dpi = "420dpi")
		val OWNER_WIDE_LOW = Viewport("w800dp-h360dp-land", 2100, 945, right = 48, dpi = "420dpi")
	}

}

/** A plan of 120 characters, the most the page takes. */
const val LONGEST_PLAN = "Coffee on the balcony, then the long walk down to the river and back before the bus, " +
	"with loaves from the corner bakery."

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
		"about" to R.layout.ufg_about,
		"habits" to R.layout.ufg_habits,
		"habit" to R.layout.ufg_habit,
		"morning" to R.layout.ufg_morning)

	/**
	 * What outlives a test, as the process is the same (0.5.0, run 1a: two
	 * tests here now store alarms): the database, the ringing and the second
	 * ring, the text size and the clock.
	 */
	@After
	fun forget()
	{
		NacAlarmDatabase.close(RuntimeEnvironment.getApplication())
		StayUp.ringingSince = 0
		StayUp.secondRing = null
		RuntimeEnvironment.setFontScale(1f)
		ShadowSettings.set24HourTimeFormat(false)
		viewport = Viewport.STANDARD
		UfgMainClock.now = System::currentTimeMillis
		TimeZone.setDefault(zoneKept)
	}

	/** The zone the tests started in: one test moves it, and puts it back. */
	private val zoneKept: TimeZone = TimeZone.getDefault()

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
	 * Wait for what a screen reads in the background, then lay it out. A wait
	 * that runs out fails the test (0.5.0, gate 3): what was waited for never
	 * came.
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

		throw AssertionError("what the test waited for did not come within 5 s")
	}

	private fun save(view: View, name: String, wide: Int, high: Int)
	{
		view.measure(wide, high)
		view.layout(0, 0, view.measuredWidth, view.measuredHeight)

		if (System.getProperty("ufg.screens.record") == "true")
		{
			val bitmap = Bitmap.createBitmap(view.measuredWidth, view.measuredHeight, Bitmap.Config.ARGB_8888)

			view.draw(Canvas(bitmap))
			write(bitmap, name)
		}
	}

	private fun write(bitmap: Bitmap, name: String)
	{
		File("src/test/screenshots/filled").mkdirs()
		File("src/test/screenshots/filled/$name.png").outputStream().use {
			bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
		}
	}

	/** The phone the pictures are drawn on: 360 by 800 dp at 2x, as the mockups' pictures. */
	private var viewport = Viewport.STANDARD

	/**
	 * Give a screen the room the system takes, as a phone would: the status
	 * bar, the navigation bar (gestures, or three buttons) and the keyboard.
	 */
	private fun insets(activity: Activity)
	{
		val root = activity.findViewById<ViewGroup>(android.R.id.content).getChildAt(0) ?: return
		val density = activity.resources.displayMetrics.density
		val px = { dp: Int -> (dp * density).roundToInt() }
		val bars = Insets.of(0, px(viewport.top), px(viewport.right), px(viewport.bottom))
		val keyboard = Insets.of(0, 0, 0, px(viewport.keyboard))
		val insets = WindowInsetsCompat.Builder()
			.setInsets(WindowInsetsCompat.Type.systemBars(), bars)
			.setInsets(WindowInsetsCompat.Type.ime(), keyboard)
			.setVisible(WindowInsetsCompat.Type.ime(), viewport.keyboard > 0)
			.build()

		ViewCompat.dispatchApplyWindowInsets(root, insets)
	}

	/**
	 * Draw a screen. A screen that scrolls is drawn at its top, and as
	 * "-end" scrolled to its end as well, where asked.
	 */
	private fun snap(activity: Activity, name: String, end: String? = null)
	{
		insets(activity)
		settle()
		measure(activity)
		settle()
		save(activity.window.decorView, name,
			View.MeasureSpec.makeMeasureSpec(viewport.width, View.MeasureSpec.EXACTLY),
			View.MeasureSpec.makeMeasureSpec(viewport.height, View.MeasureSpec.EXACTLY))

		if (end != null)
		{
			val scroll = findScroll(activity.window.decorView)

			assertNotNull("no scroll on $end", scroll)
			scroll!!.scrollTo(0, Int.MAX_VALUE / 2)
			scroll.scrollTo(0, (scroll.getChildAt(0).height - scroll.height).coerceAtLeast(0))
			save(activity.window.decorView, end,
				View.MeasureSpec.makeMeasureSpec(viewport.width, View.MeasureSpec.EXACTLY),
				View.MeasureSpec.makeMeasureSpec(viewport.height, View.MeasureSpec.EXACTLY))
			scroll.scrollTo(0, 0)
		}

		checkInk(activity, name)
	}

	/** What the large times' ink check found lost over a test: asserted at its end ([assertNoInkLost]). */
	private val inkLost = mutableListOf<String>()

	/** The strings every large time is tried with (0.5.0, run 1a): the time, and its AM or PM. */
	private val inkStrings = listOf("08:45" to "", "00:00" to "", "10:48" to "", "12:24" to "PM")

	/** The large serif times a screen can show, each with its AM or PM: the doors' times. */
	private val doorTimes = listOf(
		R.id.ufg_main_time to R.id.ufg_main_ampm,
		R.id.ufg_alarm_time_text to R.id.ufg_alarm_ampm,
		R.id.ufg_guide_time_text to R.id.ufg_guide_ampm,
		R.id.ufg_plan_time to R.id.ufg_plan_ampm,
		R.id.ufg_ring_time to R.id.ufg_ring_ampm,
		R.id.ufg_window_time to R.id.ufg_window_ampm)

	/**
	 * Every large serif time a screen shows keeps all its ink ([UfgInk]), as
	 * drawn and with each of [inkStrings]: the doors' times and the alarm
	 * rows' times on the main screen, each time and its AM or PM apart, as
	 * they are separate views. A time out of sight in its scroll is scrolled
	 * into it first. What is lost is printed and kept in [inkLost]. The
	 * screen is left showing what it showed, laid out again. Answers how many
	 * views were measured.
	 */
	private fun checkInk(screen: Activity, name: String): Int
	{
		val root = screen.window.decorView
		val list = screen.findViewById<LinearLayout>(R.id.ufg_main_alarms)
		val rows = list?.let { (0 until it.childCount).map(it::getChildAt) } ?: emptyList()
		val pairs = (doorTimes.mapNotNull { (time, ampm) ->
			screen.findViewById<TextView>(time)?.let { it to screen.findViewById<TextView>(ampm) }
		} + rows.mapNotNull { row ->
			row.findViewById<TextView>(R.id.ufg_row_time)?.let { it to row.findViewById<TextView>(R.id.ufg_row_ampm) }
		}).filter { it.first.isShown }

		if (pairs.isEmpty())
		{
			return 0
		}

		var measured = 0
		val kept = pairs.map { (time, ampm) -> Triple(time.text, ampm.text, ampm.visibility) }

		fun look(what: String)
		{
			for ((time, ampm) in pairs)
			{
				for (view in listOf(time, ampm).filter { it.isShown && it.text.isNotEmpty() })
				{
					val scrolled = intoView(view, root)
					val result = UfgInk.measure(view, root)

					scrolled()
					measured++

					// Printed, not asserted: a door's time wider than its row stands
					// past the row's end, which no clip may cut but the eye may see
					(view.parent as? UfgTimeRow)?.takeIf { view === time && view.right > it.width }?.let { row ->
						println("Wider than its row: $name, \"${view.text}\" ($what) ends ${view.right - row.width} px " +
							"(${(view.right - row.width) / screen.resources.displayMetrics.density} dp) past its row")
					}

					if (!result.whole)
					{
						val line = "$name, ${screen.resources.getResourceEntryName(view.id)} \"${view.text}\" ($what): " +
							"${result.lost} of ${result.solid} px lost, in columns ${result.lostFrom} to ${result.lostTo}; " +
							"the ink should start at ${result.shouldStart}, was drawn from ${result.drawnStart}"

						println("Ink lost: $line")
						inkLost.add(line)
					}
				}
			}
		}

		// The rows' time column is as wide as the widest time in the list
		fun layOutAgain()
		{
			if ((list != null) && rows.isNotEmpty())
			{
				screen.javaClass.getDeclaredMethod("alignTimes", LinearLayout::class.java)
					.apply { isAccessible = true }
					.invoke(screen, list)
			}

			measure(screen)
		}

		look("as drawn")

		for ((time, ampm) in inkStrings)
		{
			for ((timeView, ampmView) in pairs)
			{
				timeView.text = time
				ampmView.text = ampm
				ampmView.visibility = if (ampm.isEmpty()) View.GONE else View.VISIBLE
			}

			layOutAgain()
			look("tried")
		}

		pairs.forEachIndexed { i, (time, ampm) ->
			time.text = kept[i].first
			ampm.text = kept[i].second
			ampm.visibility = kept[i].third
		}

		layOutAgain()

		return measured
	}

	/**
	 * Scroll [view] to the middle of what the scroll it stands in shows (its
	 * padding cut off, where it cuts there), if it reaches below that middle
	 * or above the top; the answer scrolls back. Low on a screen a view may be
	 * under a bar pinned over the scroll (the main screen's key), which the
	 * scroll cannot know; a page's foot is padded so that its last row can be
	 * scrolled clear of the bar.
	 */
	private fun intoView(view: View, root: View): () -> Unit
	{
		var at = view.parent

		while ((at is View) && (at !is ScrollView) && (at !is NestedScrollView))
		{
			at = at.parent
		}

		val scroll = at as? ViewGroup ?: return {}
		val top = topIn(view, scroll)
		val shownTop = if (scroll.clipToPadding) scroll.paddingTop else 0
		val shownBottom = scroll.height - if (scroll.clipToPadding) scroll.paddingBottom else 0

		if ((top >= shownTop) && (top + view.height <= (shownTop + shownBottom) / 2))
		{
			return {}
		}

		val was = scroll.scrollY

		scroll.scrollTo(0, (was + top - shownTop - max(0, (shownBottom - shownTop - view.height) / 2)).coerceAtLeast(0))

		return { scroll.scrollTo(0, was) }
	}

	/**
	 * A wide time on the ringing or window door keeps clear (0.5.0, plan
	 * section 14, the owner's "Shrink to fit"): tried with "00:00" and
	 * "08:45" on a 24-hour clock, and with "12:24 PM", "10:48 PM" and
	 * "3:14 PM" on a 12-hour one (the lead's mend: AM or PM beside the time
	 * keeps clear too), its drawn ink, the time's and AM's each (measured as
	 * in run 1a's section 8: the screen drawn with the text and with it
	 * transparent), ends at or before the leaf's face edge, and, where the
	 * pull's box overlaps the ink's rows, 8 dp short of the pull. Each is
	 * printed as a line of the table in the run's report. The screen is left
	 * showing what it showed.
	 */
	private val notClear = mutableListOf<String>()

	private fun assertTimeClear(screen: Activity, name: String, timeId: Int, ampmId: Int)
	{
		val root = screen.window.decorView
		val density = screen.resources.displayMetrics.density
		val door = screen.findViewById<UfgDoorView>(R.id.ufg_door)
		val time = screen.findViewById<TextView>(timeId)
		val ampm = screen.findViewById<TextView>(ampmId)
		val kept = Triple(time.text, ampm.text, ampm.visibility)
		val dp = { px: Float -> "%.1f".format(Locale.ROOT, px / density) }

		for ((text, suffix) in listOf("00:00" to "", "08:45" to "", "12:24" to "PM", "10:48" to "PM", "3:14" to "PM"))
		{
			time.text = text
			ampm.text = ufgInkFromStart(ampm, suffix)
			ampm.visibility = if (suffix.isEmpty()) View.GONE else View.VISIBLE
			measure(screen)

			for (view in if (suffix.isEmpty()) listOf(time) else listOf(time, ampm))
			{
				val scrolled = intoView(view, root)
				val ink = UfgInk.measure(view, root)
				val doorLeft = leftIn(door, root)
				val doorTop = topIn(door, root)

				scrolled()

				val face = doorLeft + door.faceEdge
				val pullTop = doorTop + door.pullSpan.start
				val pullFoot = doorTop + door.pullSpan.endInclusive
				val pullLeft = doorLeft + door.pullStart
				val inkEnd = (ink.drawnEnd + 1).toFloat()
				val overlaps = (ink.drawnTop < pullFoot) && (ink.drawnBottom + 1 > pullTop)
				val what = if (view === time) "\"$text\"" else "\"$text $suffix\"'s $suffix" +
					if (ampm.left < time.right) " (under)" else " (beside)"
				val line = "Clearance: $name $what at ${"%.1f".format(Locale.ROOT, view.textSize /
					screen.resources.displayMetrics.scaledDensity)} sp; the ink against the face edge ${dp(inkEnd - face)} dp; " +
					"the ink's foot to the pull's top ${dp(pullTop - (ink.drawnBottom + 1))} dp; " +
					"against the pull's left ${dp(inkEnd - pullLeft)} dp${if (overlaps) " (the pull beside it)" else ""}"

				println(line)
				assertTrue(line, ink.drawnEnd >= 0)
				assertTrue("$line: nothing to measure the ink against", ink.solid > 0)

				// Kept, and asserted at the test's end, so that every case is seen.
				// 0.5.0, gate 3, finding 16: ink cut off would only seem clearer
				if (!ink.whole) notClear.add("$line: its ink cut, ${ink.lost} of ${ink.solid} pixels lost")
				if (inkEnd > face + 0.5f) notClear.add("$line: past the face edge")
				if (overlaps && (inkEnd > pullLeft - 8 * density + 0.5f)) notClear.add("$line: within 8 dp of the pull")
			}
		}

		time.text = kept.first
		ampm.text = kept.second
		ampm.visibility = kept.third
		measure(screen)
	}

	/** Nothing a large time drew was lost over the test ([checkInk]). */
	private fun assertNoInkLost()
	{
		assertTrue("Large times lost ink, ${inkLost.size} times:\n${inkLost.joinToString("\n")}", inkLost.isEmpty())
	}

	/** Lay a screen out at the viewport's size, so that what waits for its size has it. */
	private fun measure(activity: Activity)
	{
		val decor = activity.window.decorView

		decor.measure(View.MeasureSpec.makeMeasureSpec(viewport.width, View.MeasureSpec.EXACTLY),
			View.MeasureSpec.makeMeasureSpec(viewport.height, View.MeasureSpec.EXACTLY))
		decor.layout(0, 0, viewport.width, viewport.height)
	}

	private fun findScroll(view: View): ScrollView?
	{
		if ((view is ScrollView) && (view.visibility == View.VISIBLE))
		{
			return view
		}

		if (view is ViewGroup)
		{
			for (i in 0 until view.childCount)
			{
				findScroll(view.getChildAt(i))?.let { return it }
			}
		}

		return null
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
			View.MeasureSpec.makeMeasureSpec(viewport.width * 9 / 10, View.MeasureSpec.EXACTLY),
			View.MeasureSpec.makeMeasureSpec(viewport.height, View.MeasureSpec.AT_MOST))
		dialog.dismiss()
		settle()
	}

	/**
	 * A typing prompt as it stands on the phone: in front of its screen, the
	 * room dimmed behind it, at the foot of the screen or over the keyboard,
	 * and clear of a navigation bar at the side (a dialog's window is not drawn
	 * under the bars: from memory, not checked). With [inView], the words to
	 * copy, the field and the keys are checked to show together
	 * ([assertTypingInView]).
	 */
	private fun snapSheet(activity: Activity, name: String, typed: String? = null, dismiss: Boolean = true,
		inView: Boolean = false)
	{
		settle()

		val dialog = ShadowDialog.getLatestDialog()

		assertNotNull("no dialog for $name", dialog)

		val window = dialog.window!!

		typed?.let { window.decorView.findViewById<android.widget.EditText>(R.id.ufg_typing_field).setText(it) }
		settle()

		// The screen behind
		insets(activity)
		measure(activity)

		val bitmap = Bitmap.createBitmap(viewport.width, viewport.height, Bitmap.Config.ARGB_8888)
		val canvas = Canvas(bitmap)

		activity.window.decorView.draw(canvas)
		canvas.drawColor(Color.argb((255 * window.attributes.dimAmount).roundToInt(), 0, 0, 0))

		// The keyboard, as a block in its place, and the sheet above it and
		// above the navigation bar
		val density = activity.resources.displayMetrics.density
		val keyboard = (viewport.keyboard * density).roundToInt()
		val below = maxOf(keyboard, (viewport.bottom * density).roundToInt())
		val sheet = window.decorView

		val side = (viewport.right * density).roundToInt()

		sheet.measure(View.MeasureSpec.makeMeasureSpec(viewport.width - side, View.MeasureSpec.EXACTLY),
			View.MeasureSpec.makeMeasureSpec(viewport.height - below - (viewport.top * density).roundToInt(),
				View.MeasureSpec.AT_MOST))
		sheet.layout(0, 0, sheet.measuredWidth, sheet.measuredHeight)

		if (inView)
		{
			assertTypingInView(sheet, name)
		}

		// Turned: where the words, the field and the line under it stand in what shows
		if ((viewport.width > viewport.height) && (sheet.findViewById<ScrollView?>(R.id.ufg_typing_scroll) != null))
		{
			val shown = sheet.findViewById<ScrollView>(R.id.ufg_typing_scroll)
			val words = sheet.findViewById<View>(R.id.ufg_typing_sentence)
			val field = sheet.findViewById<View>(R.id.ufg_typing_field)
			val hint = sheet.findViewById<View>(R.id.ufg_typing_state)
			val top = topIn(shown, sheet)

			println("$name: the sheet ${sheet.measuredHeight / density} dp; shows ${shown.height / density} from " +
				"${top / density}, scrolled to ${shown.scrollY / density}; the words from ${(topIn(words, sheet) - top) / density}, " +
				"the field to ${(topIn(field, sheet) + field.height - top) / density}, the line under it to " +
				"${(topIn(hint, sheet) + hint.height - top) / density} dp (of ${shown.height / density} shown)")
		}

		if (keyboard > 0)
		{
			val paint = android.graphics.Paint().apply { color = Color.rgb(0x5A, 0x5A, 0x5E) }

			canvas.drawRect(0f, (viewport.height - keyboard).toFloat(), viewport.width.toFloat(),
				viewport.height.toFloat(), paint)
		}

		canvas.save()
		canvas.translate(0f, (viewport.height - below - sheet.measuredHeight).toFloat())
		sheet.draw(canvas)
		canvas.restore()

		if (System.getProperty("ufg.screens.record") == "true")
		{
			write(bitmap, name)
		}

		if (dismiss)
		{
			dialog.dismiss()
			settle()
		}
	}

	/**
	 * The typing prompt turned with the keyboard up (A2): the keys stand
	 * beside the words; the words to copy and the field lie whole inside the
	 * part of the sheet that shows, and the keys too; the sheet's content is
	 * centred. Then a few letters are typed, the sheet is laid out again, and
	 * the words must still show. Prints where each stands.
	 */
	private fun assertTypingInView(sheet: View, name: String)
	{
		val layout = sheet.findViewById<View>(R.id.ufg_typing_keys).parent as UfgTypingSheetLayout
		val scroll = sheet.findViewById<ScrollView>(R.id.ufg_typing_scroll)
		val words = sheet.findViewById<View>(R.id.ufg_typing_sentence)
		val field = sheet.findViewById<android.widget.EditText>(R.id.ufg_typing_field)
		val keys = sheet.findViewById<View>(R.id.ufg_typing_keys)
		val density = sheet.resources.displayMetrics.density
		val margin = sheet.resources.getDimensionPixelSize(R.dimen.ufg_margin)

		fun check(moment: String)
		{
			val shownTop = topIn(scroll, sheet)
			val shownBottom = shownTop + scroll.height
			val wordsTop = topIn(words, sheet)
			val fieldBottom = topIn(field, sheet) + field.height
			val keysTop = topIn(keys, sheet)
			val left = leftIn(scroll, sheet)
			val right = sheet.width - (leftIn(keys, sheet) + keys.width - keys.paddingRight + margin)
			val shownKeys = (0 until (keys as ViewGroup).childCount).map(keys::getChildAt)
				.filter { it.visibility == View.VISIBLE }

			println("$name ($moment): the sheet ${sheet.width / density} by ${sheet.height / density} dp; the words from " +
				"${wordsTop / density}, the field to ${fieldBottom / density}, of ${shownTop / density} to " +
				"${shownBottom / density} shown; the keys ${keys.width / density} wide from ${keysTop / density} to " +
				"${(keysTop + keys.height) / density}; ${left / density} dp at the left, ${right / density} at the right")
			assertTrue("$name: the keys are not beside the words", layout.beside)
			assertTrue("$name ($moment): the words start at $wordsTop px, above what shows from $shownTop px",
				wordsTop >= shownTop)
			assertTrue("$name ($moment): the field ends at $fieldBottom px, under what shows to $shownBottom px",
				fieldBottom <= shownBottom)
			assertTrue("$name ($moment): the keys do not stand whole in the sheet",
				(keysTop >= 0) && (keysTop + keys.height <= sheet.height))

			// Each key inside its column's padding, which a ViewGroup clips its children to
			for (key in shownKeys)
			{
				assertTrue("$name ($moment): a key (${key.left}, ${key.top}, ${key.right}, ${key.bottom}) is cut by its " +
					"column's padding (${keys.paddingLeft}, ${keys.paddingTop}, ${keys.width - keys.paddingRight}, " +
					"${keys.height - keys.paddingBottom})",
					(key.left >= keys.paddingLeft) && (key.top >= keys.paddingTop) &&
						(key.right <= keys.width - keys.paddingRight) && (key.bottom <= keys.height - keys.paddingBottom))
			}
			assertTrue("$name ($moment): the sheet's content is not centred ($left and $right px)",
				kotlin.math.abs(left - right) <= 2)
		}

		check("as it opens")
		field.requestFocus()
		field.setText("silver hon")
		field.setSelection(field.text.length)
		sheet.measure(View.MeasureSpec.makeMeasureSpec(sheet.width, View.MeasureSpec.EXACTLY),
			View.MeasureSpec.makeMeasureSpec(sheet.height, View.MeasureSpec.AT_MOST))
		sheet.layout(0, 0, sheet.measuredWidth, sheet.measuredHeight)
		check("while typing")
		field.setText("")
		sheet.measure(View.MeasureSpec.makeMeasureSpec(sheet.width, View.MeasureSpec.EXACTLY),
			View.MeasureSpec.makeMeasureSpec(sheet.height, View.MeasureSpec.AT_MOST))
		sheet.layout(0, 0, sheet.measuredWidth, sheet.measuredHeight)
	}

	/**
	 * A sheet that fills its own window (the notices' sheet), over its
	 * screen: the screen, dimmed, and the sheet's window drawn on top.
	 */
	private fun snapOver(activity: Activity, name: String, typed: String? = null, end: String? = null)
	{
		settle()

		val dialog = ShadowDialog.getLatestDialog()

		assertNotNull("no dialog for $name", dialog)
		insets(activity)
		measure(activity)

		val bitmap = Bitmap.createBitmap(viewport.width, viewport.height, Bitmap.Config.ARGB_8888)
		val canvas = Canvas(bitmap)
		val sheet = dialog.window!!.decorView

		// With the keyboard up the sheet's window is resized above it
		// (adjustResize), as the phone does; the keyboard is a block in its place
		val keyboard = (viewport.keyboard * activity.resources.displayMetrics.density).roundToInt()
		val height = viewport.height - keyboard

		typed?.let { sheet.findViewById<android.widget.EditText>(R.id.ufg_habit_name_field).setText(it) }
		activity.window.decorView.draw(canvas)
		canvas.drawColor(Color.argb((255 * dialog.window!!.attributes.dimAmount).roundToInt(), 0, 0, 0))
		sheet.measure(View.MeasureSpec.makeMeasureSpec(viewport.width, View.MeasureSpec.EXACTLY),
			View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
		sheet.layout(0, 0, viewport.width, height)
		settle()
		sheet.draw(canvas)

		if (keyboard > 0)
		{
			val paint = android.graphics.Paint().apply { color = Color.rgb(0x5A, 0x5A, 0x5E) }

			canvas.drawRect(0f, height.toFloat(), viewport.width.toFloat(), viewport.height.toFloat(), paint)
		}

		if (System.getProperty("ufg.screens.record") == "true")
		{
			write(bitmap, name)
		}

		// 0.5.0: the sheet's list scrolled to its end, over the same screen
		if (end != null)
		{
			fun scrollIn(view: View): NestedScrollView? = (view as? NestedScrollView)
				?: (view as? ViewGroup)?.let { group ->
					(0 until group.childCount).firstNotNullOfOrNull { scrollIn(group.getChildAt(it)) }
				}

			val list = scrollIn(sheet)

			assertNotNull("no scroll in the sheet for $end", list)
			list!!.scrollTo(0, (list.getChildAt(0).height - list.height).coerceAtLeast(0))
			activity.window.decorView.draw(canvas)
			canvas.drawColor(Color.argb((255 * dialog.window!!.attributes.dimAmount).roundToInt(), 0, 0, 0))
			sheet.draw(canvas)

			if (System.getProperty("ufg.screens.record") == "true")
			{
				write(bitmap, end)
			}
		}

		dialog.dismiss()
		settle()
	}

	/** A pairing refused, as the scanner's answer leaves it: the page's line, drawn again. */
	private fun refuse(activity: Activity, words: Int, redraw: String)
	{
		activity.javaClass.getDeclaredField("problem").apply { isAccessible = true }.setInt(activity, words)
		activity.javaClass.getDeclaredMethod(redraw).apply { isAccessible = true }.invoke(activity)
		settle()
	}

	/** Hand a page's result to the screen that opened it, as the phone would on its return. */
	private fun deliver(from: Activity, to: Activity, method: String)
	{
		to.javaClass.getDeclaredMethod(method, ActivityResult::class.java)
			.apply { isAccessible = true }
			.invoke(to, ActivityResult(shadowOf(from).resultCode, shadowOf(from).resultIntent))
		settle()
	}

	/** Call a screen's own method with one whole number, as a person's action would lead to. */
	/**
	 * The simulated phone has no camera, so the scanner reports that it could
	 * not start one: put its camera square back, as on a phone.
	 */
	private fun cameraShown(scan: Activity): Activity
	{
		scan.javaClass.getDeclaredField("noCamera").apply { isAccessible = true }.setInt(scan, 0)
		scan.javaClass.getDeclaredMethod("showCamera").apply { isAccessible = true }.invoke(scan)
		settle()
		return scan
	}

	private fun call(activity: Activity, method: String, value: Int)
	{
		activity.javaClass.getDeclaredMethod(method, Int::class.javaPrimitiveType)
			.apply { isAccessible = true }
			.invoke(activity, value)
		settle()
	}

	private fun <T : Activity> open(type: Class<T>, intent: Intent? = null, until: (T) -> Boolean = { true }): T
	{
		val controller = Robolectric.buildActivity(type, intent).setup()
		val activity = controller.get()

		settle { until(activity) }

		return activity
	}

	/**
	 * Every time of day the phone's clock could show, in its own format,
	 * fits the width of each time shown in the diary, on one line.
	 */
	private fun assertDiaryTimesFit(diary: Activity, hours: Int)
	{
		val shown = mutableListOf<TextView>()

		fun walk(view: View)
		{
			if ((view.id == R.id.ufg_row_time) && view.isShown)
			{
				shown.add(view as TextView)
			}

			(view as? ViewGroup)?.let { group -> for (i in 0 until group.childCount) walk(group.getChildAt(i)) }
		}

		walk(diary.window.decorView)
		assertTrue("no time is shown in the diary", shown.isNotEmpty())

		for (view in shown)
		{
			val room = view.width - view.totalPaddingLeft - view.totalPaddingRight

			for (hour in 0 until 24)
			{
				for (minute in 0 until 60)
				{
					val text = ufgTimeParts(diary, hour, minute).first

					assertTrue("\"$text\" ($hours-hour clock) is wider than its column ($room px)",
						view.paint.measureText(text) <= room)
				}
			}
		}
	}

	/**
	 * The time on a door, at its widest on a 12-hour and on a 24-hour clock
	 * ("12:00 PM", "22:22"), stands whole on one line, AM or PM beside it, and
	 * (on the main screen, where it stands level with the pull) 8 dp clear of
	 * the door's pull. The screen is not drawn afterwards: its time is left as
	 * tried.
	 */
	private fun assertDoorTimeFits(screen: Activity, rowId: Int, timeId: Int, ampmId: Int, clearOfPull: Boolean)
	{
		val door = screen.findViewById<UfgDoorView>(R.id.ufg_door)
		val row = screen.findViewById<UfgTimeRow>(rowId)
		val time = screen.findViewById<TextView>(timeId)
		val ampm = screen.findViewById<TextView>(ampmId)
		val clear = 8 * screen.resources.displayMetrics.density

		for ((hours, hour, minute) in listOf(Triple(12, 12, 0), Triple(24, 22, 22)))
		{
			ShadowSettings.set24HourTimeFormat(hours == 24)
			row.show(screen, Calendar.getInstance().apply {
				set(Calendar.HOUR_OF_DAY, hour)
				set(Calendar.MINUTE, minute)
			}.timeInMillis)
			measure(screen)

			var left = 0
			var at: View = row

			while (at !== door)
			{
				left += at.left
				at = at.parent as View
			}

			val text = time.text.toString()
			val shown = "$text ${if (ampm.visibility == View.VISIBLE) ampm.text else ""}".trim()
			val end = left + if (ampm.visibility == View.VISIBLE) ampm.right else time.right

			assertTrue("\"$text\" ($hours-hour clock) is cut", time.paint.measureText(text) <= time.width)
			assertTrue("\"$shown\" ($hours-hour clock) is not on one line",
				(ampm.visibility != View.VISIBLE) || (ampm.left >= time.right))
			assertTrue("\"$shown\" ($hours-hour clock) reaches $end px, under 8 dp from the pull at ${door.pullStart} px",
				!clearOfPull || (end <= door.pullStart - clear))
		}

		ShadowSettings.set24HourTimeFormat(false)
	}

	/**
	 * A ringing or window door gives way on a short screen so that both code
	 * rows stand whole above the pinned bar, and keeps its drawn height where
	 * there is room (part B's third mending round). Read as laid out by [snap].
	 */
	private fun assertRowsAboveBar(screen: Activity, name: String, barId: Int, rowIds: List<Int>, drawnHeight: Boolean)
	{
		val root = screen.window.decorView
		val door = screen.findViewById<UfgDoorView>(R.id.ufg_door)
		val density = screen.resources.displayMetrics.density
		val barTop = topIn(screen.findViewById(barId), root)
		val bottoms = rowIds.map { id -> screen.findViewById<View>(id).let { topIn(it, root) + it.height } }

		println("$name: door ${door.height / density} dp, rows end at ${bottoms.map { it / density }} dp, " +
			"bar's top at ${barTop / density} dp")

		// As the screen counts it: a row may reach 4 dp into the bar's padding, above its key
		val slack = 4 * density

		for (bottom in bottoms)
		{
			assertTrue("$name: a code row ends at $bottom px, under the bar's top at $barTop px", bottom <= barTop + slack)
		}

		if (drawnHeight)
		{
			assertEquals("$name: the door is not at its drawn height",
				screen.resources.getDimensionPixelSize(R.dimen.ufg_door_ring_h), door.height)
		}
	}

	/**
	 * The ringing screen turned (A2): laid out across the floor, nothing
	 * scrolls at normal text, the key and the last code row stand whole above
	 * the window's foot, the time is at 96 or more; and the contrast of every
	 * text and ring on its drawn pixels ([assertContrast]). Prints the
	 * measurements. Read as laid out by [snap].
	 */
	private fun assertRingTurned(screen: Activity, name: String)
	{
		assertTurned(screen, name, R.id.ufg_ring_column, R.id.ufg_ring_scroll, R.id.ufg_ring_button,
			R.id.ufg_ring_keys, R.id.ufg_ring_outside, R.id.ufg_ring_time)

		// The footnote's height, worked out for the column that keeps room for it, is
		// the height the note itself takes
		val group = screen.findViewById<UfgRingWideLayout>(R.id.ufg_ring_column)
		val note = screen.findViewById<TextView>(R.id.ufg_ring_type_note)
		val wait = group.typingNote

		if ((wait != null) && (note.visibility == View.VISIBLE))
		{
			assertEquals("$name: the footnote's worked-out height", note.height, group.noteHeight(note, wait, note.width))
		}
	}

	/**
	 * The ringing screen turned stands the same whether the footnote or the
	 * text key is under the key: the door, the key and the key's column's
	 * foot are where they were (the review's A2).
	 */
	private fun assertStandsAsBefore(before: Activity, after: Activity, name: String)
	{
		val groupBefore = before.findViewById<UfgRingWideLayout>(R.id.ufg_ring_column)
		val groupAfter = after.findViewById<UfgRingWideLayout>(R.id.ufg_ring_column)
		val keyBefore = before.findViewById<View>(R.id.ufg_ring_button)
		val keyAfter = after.findViewById<View>(R.id.ufg_ring_button)
		val rowsBefore = before.findViewById<View>(R.id.ufg_ring_rows)
		val rowsAfter = after.findViewById<View>(R.id.ufg_ring_rows)

		assertEquals("$name: the door moved", groupBefore.bandHeight, groupAfter.bandHeight)
		assertEquals("$name: the key moved", topIn(keyBefore, before.window.decorView),
			topIn(keyAfter, after.window.decorView))
		assertEquals("$name: the rows moved", topIn(rowsBefore, before.window.decorView),
			topIn(rowsAfter, after.window.decorView))
	}

	/** 12:24 today in the phone's zone: a two-figure hour. */
	private fun twelveTwentyFour(): Long = Calendar.getInstance().apply {
		set(Calendar.HOUR_OF_DAY, 12)
		set(Calendar.MINUTE, 24)
		set(Calendar.SECOND, 0)
		set(Calendar.MILLISECOND, 0)
	}.timeInMillis

	/** A screen's time row, showing [millis] in place of the moment of the run. */
	private fun showTimeAt(screen: Activity, rowId: Int, millis: Long)
	{
		screen.findViewById<UfgTimeRow>(rowId).show(screen, millis)
		settle()
	}

	/** Where a time on a turned door stands: AM or PM beside it or under, and how far it ends from the pull. Printed. */
	private fun describeTime(screen: Activity, name: String, rowId: Int, timeId: Int, ampmId: Int)
	{
		measure(screen)

		val door = screen.findViewById<UfgDoorView>(R.id.ufg_door)
		val row = screen.findViewById<UfgTimeRow>(rowId)
		val time = screen.findViewById<TextView>(timeId)
		val ampm = screen.findViewById<TextView>(ampmId)
		val density = screen.resources.displayMetrics.density
		val left = leftIn(row, door)
		val ends = left + (if ((ampm.visibility == View.VISIBLE) && (ampm.left >= time.right)) ampm.right else time.right)
		val under = (ampm.visibility == View.VISIBLE) && (ampm.left < time.right)
		val low = (if (under) left + maxOf(time.right, ampm.right) else ends)

		println("$name: \"${time.text} ${ampm.text}\", AM or PM ${if (ampm.visibility != View.VISIBLE) "not shown" else if (under) "under the time" else "beside the time"}; " +
			"the time ends at ${(left + time.right) / density} dp across the door, the pull starts at ${door.pullStart / density}; " +
			"the pull's clear space ${(door.pullStart - (left + time.right)) / density} dp from the time, " +
			"${(door.pullStart - low) / density} dp from the lowest line")
	}

	/**
	 * What a turned screen at a large text size takes of the window: whether
	 * its scroll has more than the window shows, and where its key and the last
	 * key under it end. Printed, not asserted.
	 */
	private fun reportTurned(screen: Activity, name: String, scrollId: Int, keyId: Int, keysId: Int)
	{
		val root = screen.window.decorView
		val density = screen.resources.displayMetrics.density
		val scroll = screen.findViewById<ScrollView>(scrollId)
		val key = screen.findViewById<View>(keyId)
		val keys = screen.findViewById<ViewGroup>(keysId)
		val last = (keys.childCount - 1 downTo 0).map(keys::getChildAt).first { it.visibility == View.VISIBLE }
		val foot = viewport.height - (viewport.bottom * density).roundToInt()

		println("$name: the scroll holds ${scroll.getChildAt(0).height / density} dp, shows ${scroll.height / density}; " +
			"the key ends at ${(topIn(key, root) + key.height) / density}, the last key at " +
			"${(topIn(last, root) + last.height) / density} (${(last as? TextView)?.text ?: "the key"}), " +
			"the window's foot at ${foot / density} dp")
	}

	/**
	 * The window turned (A2, following "Across the floor"): as the ringing
	 * screen ([assertTurned]), the middle column (the rows, or once time is up
	 * the lines in their place) and the ruler whole above the window's foot,
	 * and the ruler's marks and labels measured too ([assertContrast]).
	 */
	private fun assertWindowTurned(screen: Activity, name: String)
	{
		val root = screen.window.decorView
		val density = screen.resources.displayMetrics.density
		val ruler = screen.findViewById<View>(R.id.ufg_window_ruler)
		val door = screen.findViewById<UfgDoorView>(R.id.ufg_door)
		val rulerTop = topIn(ruler, root)
		val foot = viewport.height - (viewport.bottom * density).roundToInt()

		println("$name: the ruler ${ruler.width / density} by ${ruler.height / density} dp, from " +
			"${leftIn(ruler, root) / density} across and ${rulerTop / density} down " +
			"(${if (rulerTop + ruler.height <= door.height) "on the wall" else "on the floor"})")
		assertTrue("$name: the ruler ends at ${rulerTop + ruler.height} px, under the window's foot at $foot px",
			rulerTop + ruler.height <= foot)
		assertTurned(screen, name, R.id.ufg_window_column, R.id.ufg_window_scroll, R.id.ufg_window_scan,
			R.id.ufg_window_keys, R.id.ufg_window_middle, R.id.ufg_window_time)
	}

	/**
	 * A screen turned across the floor (A2): its group is the turned one;
	 * nothing scrolls at normal text; the key, its column and the middle
	 * column (its last part, [middleEndId]) end above the window's foot; a time
	 * shown is at 96 or more, or, where the pull stands beside its line, under
	 * 96 and 8 dp clear of the pull; and the contrast holds ([assertContrast]).
	 */
	private fun assertTurned(screen: Activity, name: String, groupId: Int, scrollId: Int, keyId: Int, keysId: Int,
		middleEndId: Int, timeId: Int)
	{
		val root = screen.window.decorView
		val density = screen.resources.displayMetrics.density
		val group = screen.findViewById<View>(groupId)

		assertTrue("$name is not laid out across the floor", group is UfgRingWideLayout)

		val wide = group as UfgRingWideLayout
		val c = wide.columns!!
		val door = screen.findViewById<UfgDoorView>(R.id.ufg_door)
		val scroll = screen.findViewById<ScrollView>(scrollId)
		val key = screen.findViewById<View>(keyId)
		val keys = screen.findViewById<ViewGroup>(keysId)
		val last = (keys.childCount - 1 downTo 0).map(keys::getChildAt).first { it.visibility == View.VISIBLE }
		val middleEnd = screen.findViewById<View>(middleEndId)
		val time = screen.findViewById<TextView>(timeId)
		val foot = viewport.height - (viewport.bottom * density).roundToInt()
		val keyEnd = topIn(key, root) + key.height
		val keysEnd = topIn(last, root) + last.height
		val rowEnd = topIn(middleEnd, root) + middleEnd.height
		val dp = { px: Int -> px / density }

		println("$name: ${if (c.narrow) "narrow" else "three columns"}; door ${dp(door.height - door.topInset)} dp " +
			"below the status bar (${dp(door.width)} wide, from ${dp(c.doorStart)}); step ${dp(c.stepWidth)}, " +
			"rows ${dp(c.rowsWidth)} from ${dp(c.rowsStart)}, key ${dp(c.keyWidth)} from ${dp(c.keyStart)}; " +
			"walls ${dp(c.leftWallWidth)} and ${dp(c.rightWallWidth)}; the key ends at ${dp(keyEnd)}, its column at " +
			"${dp(keysEnd)}, the last row at ${dp(rowEnd)}, the window's foot at ${dp(foot)} dp; " +
			"the time at ${if (time.isShown) "${time.textSize / screen.resources.displayMetrics.scaledDensity} sp"
				else "none (time is up)"}")

		assertTrue("$name scrolls", scroll.getChildAt(0).height <= scroll.height)
		assertTrue("$name: the key's column ends at $keysEnd px, under the window's foot at $foot px", keysEnd <= foot)
		assertTrue("$name: the last row ends at $rowEnd px, under the window's foot at $foot px", rowEnd <= foot)
		// Under 96 only where the pull stands beside the time's line, and then 8 dp clear of it sideways
		val under96 = time.isShown && (time.textSize / screen.resources.displayMetrics.scaledDensity < 96f - 0.01f)

		if (under96)
		{
			val row = time.parent as UfgTimeRow
			val lineFoot = topIn(time, root) + time.height - row.trim - topIn(door, root)
			val pullTop = door.pullTopMeasuring ?: Float.MAX_VALUE
			val clear = door.pullStart - (leftIn(time, root) - leftIn(door, root) + time.width)

			println("$name: the time under 96, the pull's top ${dp(pullTop.toInt())} dp into the door, the line's foot " +
				"${dp(lineFoot)}; ${dp(clear.toInt())} dp clear of the pull")
			assertTrue("$name: the time is under 96 with the pull under its line", pullTop < lineFoot)
			assertTrue("$name: the time under 96 is ${dp(clear.toInt())} dp from the pull", clear >= 8 * density - 1)
		}

		assertContrast(screen, name)
	}

	/**
	 * Contrast on the drawn pixels (DESIGN.md, section 3): each text shown,
	 * against every ground pixel inside its lines, the screen drawn again with
	 * all text hidden; each knob's ring against the ground in its square, drawn
	 * with the knobs hidden. Text under 24 sp holds 4.5 to 1, larger text and
	 * rings 3 to 1. Prints the lowest of each, and where.
	 */
	private fun assertContrast(screen: Activity, name: String)
	{
		val decor = screen.window.decorView
		val scaled = screen.resources.displayMetrics.scaledDensity
		val texts = mutableListOf<TextView>()
		val knobs = mutableListOf<UfgKnobView>()
		val rulers = mutableListOf<UfgRulerView>()

		fun walk(view: View)
		{
			if (!view.isShown)
			{
				return
			}

			when (view)
			{
				is UfgKnobView -> knobs.add(view)
				is UfgRulerView -> rulers.add(view)
				is TextView -> if (view.text.isNotBlank()) texts.add(view)
				is ViewGroup -> for (i in 0 until view.childCount) walk(view.getChildAt(i))
			}
		}

		walk(decor)

		val colors = texts.associateWith { it.textColors }
		val ground = Bitmap.createBitmap(viewport.width, viewport.height, Bitmap.Config.ARGB_8888)

		texts.forEach { it.setTextColor(Color.TRANSPARENT) }
		knobs.forEach { it.visibility = View.INVISIBLE }
		rulers.forEach { it.visibility = View.INVISIBLE }
		decor.draw(Canvas(ground))
		texts.forEach { it.setTextColor(colors.getValue(it)) }
		knobs.forEach { it.visibility = View.VISIBLE }
		rulers.forEach { it.visibility = View.VISIBLE }

		fun luminance(color: Int): Double
		{
			fun channel(c: Int): Double = (c / 255.0).let { if (it <= 0.03928) it / 12.92 else Math.pow((it + 0.055) / 1.055, 2.4) }
			return 0.2126 * channel(Color.red(color)) + 0.7152 * channel(Color.green(color)) + 0.0722 * channel(Color.blue(color))
		}

		fun ratio(a: Int, b: Int): Double
		{
			val la = luminance(a)
			val lb = luminance(b)
			return (max(la, lb) + 0.05) / (min(la, lb) + 0.05)
		}

		fun lowest(color: Int, left: Int, top: Int, right: Int, bottom: Int): Double
		{
			var low = Double.MAX_VALUE

			for (y in top.coerceAtLeast(0) until bottom.coerceAtMost(ground.height))
			{
				for (x in left.coerceAtLeast(0) until right.coerceAtMost(ground.width))
				{
					low = min(low, ratio(color, ground.getPixel(x, y)))
				}
			}

			return low
		}

		var smallLow = Double.MAX_VALUE to ""
		var largeLow = Double.MAX_VALUE to ""
		var ringLow = Double.MAX_VALUE to ""

		for (text in texts)
		{
			val layout = text.layout ?: continue
			val color = colors.getValue(text).getColorForState(text.drawableState, text.currentTextColor)
			val top = topIn(text, decor) + text.totalPaddingTop
			val left = leftIn(text, decor) + text.totalPaddingLeft
			var low = Double.MAX_VALUE

			// A time's figures stand in the design's line, which its row keeps
			// (the font's own box reaches past it above and below, over what
			// stands clear of the figures, such as a door's pull under them)
			val row = (text.parent as? UfgTimeRow)?.takeIf { it.getChildAt(0) === text }
			val rowTop = row?.let { topIn(text, decor) + it.trim } ?: Int.MIN_VALUE
			val rowBottom = row?.let { topIn(text, decor) + text.height - it.trim } ?: Int.MAX_VALUE

			for (line in 0 until layout.lineCount)
			{
				low = min(low, lowest(color, left + layout.getLineLeft(line).toInt(), max(rowTop, top + layout.getLineTop(line)),
					left + ceil(layout.getLineRight(line).toDouble()).toInt(), min(rowBottom, top + layout.getLineBottom(line))))
			}

			val what = "\"${text.text.toString().take(28)}\""

			if (text.textSize / scaled >= 24f)
			{
				if (low < largeLow.first) largeLow = low to what
			}
			else if (low < smallLow.first)
			{
				smallLow = low to what
			}
		}

		for (knob in knobs)
		{
			val color = ufgColor(screen, if (knob.isChecked) R.color.ufg_ink else R.color.ufg_ctl)
			val top = topIn(knob, decor)
			val left = leftIn(knob, decor)
			val low = lowest(color, left, top, left + knob.width, top + knob.height)

			if (low < ringLow.first) ringLow = low to "a knob at ${top / screen.resources.displayMetrics.density} dp"
		}

		// The ruler (the window): its labels are small text, in ink, measured
		// against the whole band they stand in; its ticks and the "Now" mark
		// are marks, against the whole of their bands; the mark's words against
		// the mark's own fill
		var markLow = Double.MAX_VALUE to ""
		val density = screen.resources.displayMetrics.density
		val ink = ufgColor(screen, R.color.ufg_ink)
		val key = ufgColor(screen, R.color.ufg_key)

		for (ruler in rulers)
		{
			val top = topIn(ruler, decor)
			val left = leftIn(ruler, decor)
			val right = left + ruler.width
			val pill = (20 * scaled).roundToInt()
			val ticks = pill + (20 * density).roundToInt()
			val labels = ticks + (4 * density).roundToInt()
			val labelsLow = lowest(ink, left, top + labels, right, top + labels + (16 * scaled).roundToInt())
			val ticksLow = lowest(ink, left, top + pill, right, top + ticks)
			val pillLow = lowest(key, left, top, right, top + pill)
			val pillWords = ratio(ufgColor(screen, R.color.ufg_key_text), key)

			if (labelsLow < smallLow.first) smallLow = labelsLow to "the ruler's labels"
			if (pillWords < smallLow.first) smallLow = pillWords to "the ruler's \"Now\""
			if (ticksLow < markLow.first) markLow = ticksLow to "the ruler's ticks"
			if (pillLow < markLow.first) markLow = pillLow to "the ruler's mark"
		}

		val show = { low: Pair<Double, String> -> if (low.first == Double.MAX_VALUE) "none" else
			"%.2f, %s".format(low.first, low.second) }

		println("$name: contrast: text under 24 sp ${show(smallLow)}; text of 24 sp and over ${show(largeLow)}; " +
			"rings ${show(ringLow)}${if (rulers.isEmpty()) "" else "; the ruler's marks ${show(markLow)}"}")
		assertTrue("$name: text under 4.5 to 1: ${show(smallLow)}", smallLow.first >= 4.5)
		assertTrue("$name: large text under 3 to 1: ${show(largeLow)}", largeLow.first >= 3.0)
		assertTrue("$name: a ring under 3 to 1: ${show(ringLow)}", ringLow.first >= 3.0)
		assertTrue("$name: a mark under 3 to 1: ${show(markLow)}", markLow.first >= 3.0)
	}

	/** Where a view's left edge stands in [root], as laid out and scrolled. */
	private fun leftIn(view: View, root: View): Int
	{
		var left = 0
		var at = view

		while (at !== root)
		{
			val parent = at.parent as View

			left += at.left - parent.scrollX
			at = parent
		}

		return left
	}

	/** Where a view's top stands in [root], as laid out and scrolled. */
	private fun topIn(view: View, root: View): Int
	{
		var top = 0
		var at = view

		while (at !== root)
		{
			val parent = at.parent as View

			top += at.top - parent.scrollY
			at = parent
		}

		return top
	}

	/** A row mark on a door ends 8 dp clear of the door's pull. */
	private fun assertMarkClearOfPull(screen: Activity, markId: Int)
	{
		val door = screen.findViewById<UfgDoorView>(R.id.ufg_door)
		val mark = screen.findViewById<View>(markId)
		var left = 0
		var at: View = mark

		measure(screen)

		while (at !== door)
		{
			left += at.left
			at = at.parent as View
		}

		val end = left + mark.width
		val clear = 8 * screen.resources.displayMetrics.density

		assertTrue("The row mark reaches $end px, under 8 dp from the pull at ${door.pullStart} px",
			end <= door.pullStart - clear)
	}

	/** The main screen's time on its door: see [assertDoorTimeFits]. */
	private fun assertMainTimeFits(main: Activity) = assertDoorTimeFits(main, R.id.ufg_main_time_row,
		R.id.ufg_main_time, R.id.ufg_main_ampm, clearOfPull = true)

	/** The first-run guide at one of its steps. */
	private fun guide(step: Int): UfgGuideActivity
	{
		val guide = open(UfgGuideActivity::class.java)

		if (step != 1)
		{
			call(guide, "showStep", step)
		}

		return guide
	}

	/**
	 * The notice of several typed mornings (0.5.0, plan 4G): "Pair again"
	 * stands under the whole sentence, 8 dp below it, at the panel's right,
	 * with [top] and [bottom] dp inside the panel above and below.
	 */
	private fun assertPairUnderItsSentence(main: Activity, top: Int, bottom: Int)
	{
		insets(main)
		measure(main)

		val panel = main.findViewById<ViewGroup>(R.id.ufg_main_typed)
		val sentence = panel.getChildAt(0)
		val pair = main.findViewById<View>(R.id.ufg_main_typed_pair)
		val dp = main.resources.displayMetrics.density

		assertEquals("the sentence takes the panel's width", panel.width - panel.paddingLeft - panel.paddingRight,
			sentence.width)
		assertEquals("8 dp between the sentence and \"Pair again\"", (8 * dp).roundToInt(), pair.top - sentence.bottom)
		assertEquals("\"Pair again\" at the right", panel.width - panel.paddingRight, pair.right)
		assertEquals((top * dp).roundToInt(), panel.paddingTop)
		assertEquals((bottom * dp).roundToInt(), panel.paddingBottom)
	}

	/**
	 * The guide at [step] (2 or 3), left for the maker by its main key, the
	 * step's code paired meanwhile by [pair] as the maker would, and back
	 * (0.5.0, plan 4F): it has gone on to the next step by itself.
	 */
	private fun guideBackFromPairing(step: Int, pair: () -> Unit): UfgGuideActivity
	{
		val guide = guide(step)

		guide.findViewById<View>(R.id.ufg_guide_key).performClick()
		settle()

		val request = shadowOf(guide).nextStartedActivityForResult

		assertEquals(UfgMakeCodeActivity::class.java.name, request.intent.component?.className)
		pair()
		guide.activityResultRegistry.dispatchResult(request.requestCode, Activity.RESULT_OK, Intent())
		settle()

		return guide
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
			// The phone's own tone, as a new alarm has on a phone (0.5.0, part B)
			this.mediaPath = "content://settings/system/alarm_alert"
			this.mediaTitle = ""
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

		// The main screen at first use, before anything is set (0.4.0)
		for (night in listOf("notnight" to "light", "night" to "dark"))
		{
			viewport = Viewport.STANDARD
			RuntimeEnvironment.setQualifiers(viewport.qualifiers(night.first))
			snap(open(UfgMainActivity::class.java), "main-empty-${night.second}")
		}

		// The first-run guide on a phone with nothing set up (0.4.0): the two
		// codes, the inside code, and a first alarm with no inside code paired
		for (night in listOf("notnight" to "light", "night" to "dark"))
		{
			RuntimeEnvironment.setQualifiers(viewport.qualifiers(night.first))
			snap(guide(1), "firstrun-1-${night.second}")
			snap(guide(2), "firstrun-2-${night.second}")
			snap(guide(4), "firstrun-4-typed-${night.second}")
		}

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

		// The guide with the inside code paired and no outside code, as drawn
		// (0.4.0): its own step says so; the outside code's step; the first alarm
		val insidePaired = store.config

		for (night in listOf("notnight" to "light", "night" to "dark"))
		{
			RuntimeEnvironment.setQualifiers(viewport.qualifiers(night.first))
			snap(guide(2), "firstrun-2-paired-${night.second}")
			snap(guide(3), "firstrun-3-${night.second}")
			snap(guide(4), "firstrun-4-${night.second}")

			// 0.5.0: back from pairing a code, the next step says so at its head
			store.config = insidePaired.with(StayUpSlot.INSIDE, "", "", "")
			snap(guideBackFromPairing(2) { store.config = insidePaired }, "firstrun-3-paired-${night.second}")
			snap(guideBackFromPairing(3) {
				store.config = insidePaired.with(StayUpSlot.OUTSIDE, StayUpLogic.hash(outsideText), "Letterbox",
					outsideText)
			}, "firstrun-4-paired-${night.second}")
			store.config = insidePaired
		}

		// The guide's time, with "Rings at" and the row mark now (0.4.0, part
		// B), still stands whole on one line in its narrow door
		assertDoorTimeFits(guide(4), R.id.ufg_guide_time_row, R.id.ufg_guide_time_text, R.id.ufg_guide_ampm,
			clearOfPull = false)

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

		val listener = object : NacActiveAlarmLayoutHandler.OnAlarmActionListener
		{
			override fun onSnooze(alarm: NacAlarm) {}
			override fun onDismiss(alarm: NacAlarm) {}
		}

		/** The ringing screen as the app fills it, for this gate. */
		fun ring(gate: StayUpGate): UfgBareActivity
		{
			val activity = open(UfgBareActivity::class.java)

			ufgEdgeToEdge(activity)
			activity.setContentView(ufgRingLayout(activity))
			StayUpRingLayoutHandler(activity, alarms[0], listener, gate, {}, {}, {}, { _, _ -> }).setup(activity)
			settle()

			return activity
		}

		/** The codes as paired above, to put back after a picture without one of them. */
		val paired = store.config

		/** A window open for eight minutes of twenty, or one whose time ran out two minutes ago. */
		fun openWindow(late: Boolean, typed: Boolean = false)
		{
			// Late: a minute past the deadline, a minute before the second ring,
			// as drawn ("rings again"; once it has rung, "rang again", 0.4.0, part B)
			val opened = Date().time - (if (late) 21 else 8) * 60_000L

			store.window = StayUpWindow(openedAt = opened, deadline = opened + 20 * 60_000L, alarmId = alarms[0].id,
				typed = typed)
			StayUp.secondRing = StayUpSecondRing(opened, opened + 22 * 60_000L)
		}

		/** The main screen, once its alarms are drawn. */
		fun main(): UfgMainActivity = open(UfgMainActivity::class.java) {
			it.findViewById<LinearLayout>(R.id.ufg_main_alarms).childCount == alarms.size
		}

		for (night in listOf("notnight" to "light", "night" to "dark"))
		{
			val mode = night.second

			viewport = Viewport.STANDARD
			RuntimeEnvironment.setQualifiers(viewport.qualifiers(night.first))

			// The main screen, with nothing in the way
			store.window = StayUpWindow()
			allow(true)
			snap(main(), "main-$mode", end = "main-end-$mode")
			assertMainTimeFits(main())

			// 0.5.0: an alarm row held pressed, and a code's row (the press shade)
			main().let { pressed ->
				pressed.findViewById<LinearLayout>(R.id.ufg_main_alarms).getChildAt(0).isPressed = true
				snap(pressed, "main-pressed-$mode")
			}
			main().let { pressed ->
				pressed.findViewById<LinearLayout>(R.id.ufg_main_codes).getChildAt(0).isPressed = true
				snap(pressed, "main-pressed-code-$mode")
			}

			// 0.5.0: one notice with the door shut (notifications off, nothing
			// else to allow); the time now at a two-figure hour, and on a
			// 24-hour clock, at the drawings' moments (Wed 9 Dec 2026) by the
			// main screen's clock seam
			shadowOf(app.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager)
				.setNotificationsEnabled(false)
			snap(main(), "main-notice-$mode")
			allow(true)

			fun wednesday(hour: Int, minute: Int) = Calendar.getInstance().apply {
				clear()
				set(2026, Calendar.DECEMBER, 9, hour, minute)
			}.timeInMillis

			UfgMainClock.now = { wednesday(12, 24) }
			snap(main(), "main-noon-$mode")
			ShadowSettings.set24HourTimeFormat(true)
			UfgMainClock.now = { wednesday(8, 45) }
			snap(main(), "main-24h-$mode")
			ShadowSettings.set24HourTimeFormat(false)
			UfgMainClock.now = System::currentTimeMillis

			// 0.5.0, part B: every alarm switched off ("No alarm set"), and a
			// window open with nothing to allow, as drawn (`main-no-alarm`,
			// `main-window`); each put back after
			runBlocking {
				for (alarm in alarms) dao.update(dao.findAlarm(alarm.id)!!.apply { isEnabled = false })
			}
			snap(main(), "main-no-alarm-$mode")
			runBlocking {
				for (alarm in alarms) dao.update(dao.findAlarm(alarm.id)!!.apply { isEnabled = alarm.isEnabled })
			}
			openWindow(late = false)
			snap(main(), "main-window-$mode")

			// The same once the deadline has passed: "Time is up" (0.5.0, part B, round 2)
			openWindow(late = true)
			snap(main(), "main-window-late-$mode")
			store.window = StayUpWindow()
			StayUp.secondRing = null

			// An alarm deleted on its page (the 10:15, which is off): the main
			// screen leaves it out and offers "Undo" at its foot. Undone, it is
			// there as it was: nothing was deleted
			val deleting = open(UfgAlarmActivity::class.java, UfgAlarmActivity.intent(app, alarms[2].id))

			deleting.findViewById<View>(R.id.ufg_alarm_delete).performClick()
			settle { deleting.isFinishing }

			val undoMain = main()

			deliver(deleting, undoMain, "onAlarmPageClosed")
			snap(undoMain, "main-undo-$mode")
			assertEquals(alarms.size - 1, undoMain.findViewById<LinearLayout>(R.id.ufg_main_alarms).childCount)
			undoMain.findViewById<View>(R.id.ufg_undo_key).performClick()
			settle { undoMain.findViewById<LinearLayout>(R.id.ufg_main_alarms).childCount == alarms.size }
			assertEquals(alarms.size, undoMain.findViewById<LinearLayout>(R.id.ufg_main_alarms).childCount)
			assertEquals(alarms.size, runBlocking { dao.getAllAlarms().size })

			// This morning's list, with one habit ticked: in the open doorway on
			// the main screen, and on its own screen; then with every habit ticked
			val coded = store.habits

			morningList(coded.take(1))
			snap(main(), "main-morning-top-$mode", end = "main-morning-end-$mode")
			snap(open(UfgMorningActivity::class.java), "morning-$mode")
			morningList(coded)
			snap(open(UfgMorningActivity::class.java), "morning-done-$mode")
			store.settleMorning(force = true)

			// The habits page, empty and filled, the two sheets for adding one,
			// and one habit ticked by hand and one by its code
			store.changeHabits { HabitResult(emptyList()) }
			snap(open(UfgHabitsActivity::class.java), "habits-empty-$mode")
			store.changeHabits { HabitResult(coded) }

			val habitsPage = open(UfgHabitsActivity::class.java)

			snap(habitsPage, "habits-$mode")
			habitsPage.findViewById<View>(R.id.ufg_habits_add).performClick()
			snapOver(habitsPage, "dialog-add-habit-$mode")
			habitsPage.findViewById<View>(R.id.ufg_habits_add).performClick()
			settle()
			ShadowDialog.getLatestDialog().window!!.decorView.findViewById<LinearLayout>(R.id.ufg_habit_add_list)
				.let { it.getChildAt(it.childCount - 1).performClick() }
			viewport = Viewport.STANDARD.copy(keyboard = 264)
			snapOver(habitsPage, "dialog-habit-name-$mode", typed = "Stretch")

			// 0.5.0, part B: a name that is on the list already, refused
			habitsPage.findViewById<View>(R.id.ufg_habits_add).performClick()
			settle()
			ShadowDialog.getLatestDialog().window!!.decorView.findViewById<LinearLayout>(R.id.ufg_habit_add_list)
				.let { it.getChildAt(it.childCount - 1).performClick() }
			settle()
			ShadowDialog.getLatestDialog().window!!.decorView.let { sheet ->
				sheet.findViewById<android.widget.EditText>(R.id.ufg_habit_name_field).apply {
					setText(coded[2].name)
					setSelection(text.length)
				}
				sheet.findViewById<View>(R.id.ufg_habit_name_add).performClick()
			}
			snapOver(habitsPage, "dialog-habit-name-taken-$mode")
			viewport = Viewport.STANDARD
			snap(open(UfgHabitActivity::class.java, UfgHabitActivity.intent(app, coded[0].id)), "habit-hand-$mode")
			snap(open(UfgHabitActivity::class.java, UfgHabitActivity.intent(app, coded[1].id)), "habit-code-$mode")

			// "Tick by hand" for the habit with a code: unpaired at once, with
			// "Undo" at the page's foot. Undone, its code is back
			val unpairing = open(UfgHabitActivity::class.java, UfgHabitActivity.intent(app, coded[1].id))

			unpairing.findViewById<View>(R.id.ufg_habit_by_hand).performClick()
			settle()
			snap(unpairing, "habit-undo-$mode")
			assertEquals("", store.habits[1].hash)
			unpairing.findViewById<View>(R.id.ufg_undo_key).performClick()
			settle()
			assertEquals(coded, store.habits)

			// "Remove this habit": its page closes, and the habits page offers
			// "Undo". Undone, the habit is back at its place
			val removingHabit = open(UfgHabitActivity::class.java, UfgHabitActivity.intent(app, coded[2].id))

			removingHabit.findViewById<View>(R.id.ufg_habit_remove).performClick()
			settle()

			val undoHabits = open(UfgHabitsActivity::class.java)

			deliver(removingHabit, undoHabits, "onHabitPageClosed")
			snap(undoHabits, "habits-undo-$mode")
			assertEquals(coded.size - 1, store.habits.size)
			undoHabits.findViewById<View>(R.id.ufg_undo_key).performClick()
			settle()
			assertEquals(coded, store.habits)

			// A code already in use elsewhere, refused for a habit ticked by hand
			val inUse = open(UfgHabitActivity::class.java, UfgHabitActivity.intent(app, coded[0].id))

			inUse.findViewById<View>(R.id.ufg_habit_by_code).performClick()
			refuse(inUse, R.string.ufg_setup_same_code, "refresh")
			snap(inUse, "code-in-use-$mode")

			// 0.5.0, part B: "Scan a code" chosen with nothing paired yet, and a
			// code the person already had, which has no sheet
			val noCodeYet = open(UfgHabitActivity::class.java, UfgHabitActivity.intent(app, coded[0].id))

			noCodeYet.findViewById<View>(R.id.ufg_habit_by_code).performClick()
			settle()
			snap(noCodeYet, "habit-code-none-$mode")
			assertEquals(null, UfgCodes.pairHabit(app, coded[0].id, StayUpLogic.hash("4902778913925"), "4902778913925"))
			snap(open(UfgHabitActivity::class.java, UfgHabitActivity.intent(app, coded[0].id)), "habit-code-had-$mode")
			store.changeHabits { HabitResult(coded) }

			// Eight habits, the most: the page, and this morning's list
			for (name in listOf("Some movement", "A line of plan for the day", "Stretch by the window", "Make the bed"))
			{
				store.addHabit(name)
			}

			snap(open(UfgHabitsActivity::class.java), "habits-full-top-$mode", end = "habits-full-end-$mode")
			morningList(store.habits.filterIndexed { i, _ -> i == 0 || i == 2 })
			snap(open(UfgMorningActivity::class.java), "morning-full-top-$mode", end = "morning-full-end-$mode")
			store.settleMorning(force = true)
			store.changeHabits { HabitResult(coded) }
			snap(open(UfgMakeCodeActivity::class.java, UfgMakeCodeActivity.habitIntent(app, coded[1].id)),
				"make-habit-$mode")

			// One alarm
			snap(open(UfgAlarmActivity::class.java, UfgAlarmActivity.intent(app, alarms[0].id)), "alarm-$mode")

			// 0.5.0, part B: a key with a keyboard's focus
			open(UfgAlarmActivity::class.java, UfgAlarmActivity.intent(app, alarms[0].id)).let { page ->
				assertTrue(page.findViewById<View>(R.id.ufg_alarm_more).requestFocusFromTouch())
				snap(page, "alarm-focus-$mode")
			}

			// Change the alarm an alarm's page holds, and draw the page again
			fun change(page: UfgAlarmActivity, how: NacAlarm.() -> Unit): UfgAlarmActivity
			{
				(UfgAlarmActivity::class.java.getDeclaredField("alarm").apply { isAccessible = true }
					.get(page) as NacAlarm).how()
				UfgAlarmActivity::class.java.getDeclaredMethod("show").apply { isAccessible = true }.invoke(page)
				settle()
				return page
			}

			// A new alarm has the phone's own tone; the simulated phone has none to give it
			snap(change(open(UfgAlarmActivity::class.java, UfgAlarmActivity.intent(app, 0))) {
				mediaPath = alarms[0].mediaPath
			}, "alarm-new-$mode")

			// 0.5.0, part B: an alarm with no sound; it vibrates, whatever was chosen
			snap(change(open(UfgAlarmActivity::class.java, UfgAlarmActivity.intent(app, alarms[0].id))) {
				mediaPath = ""
				shouldVibrate = false
			}, "alarm-no-sound-$mode")

			// The codes' pages: paired, not yet paired, a code the person had,
			// and a sheet made for another code refused
			snap(open(UfgCodeActivity::class.java, UfgCodeActivity.intent(app, StayUpSlot.INSIDE)), "code-inside-$mode")

			// "Remove this code": the page with nothing paired, and "Undo" at its
			// foot. Undone, the code is back as it was
			val removing = open(UfgCodeActivity::class.java, UfgCodeActivity.intent(app, StayUpSlot.INSIDE))

			removing.findViewById<View>(R.id.ufg_code_remove).performClick()
			settle()
			snap(removing, "code-undo-$mode")
			assertEquals("", store.config.insideHash)
			removing.findViewById<View>(R.id.ufg_undo_key).performClick()
			settle()
			assertEquals(paired, store.config)
			snap(open(UfgCodeActivity::class.java, UfgCodeActivity.intent(app, StayUpSlot.OUTSIDE)), "code-outside-$mode")
			snap(open(UfgCodeActivity::class.java, UfgCodeActivity.intent(app, StayUpSlot.BACKUP)), "code-backup-$mode")
			store.config = paired.with(StayUpSlot.INSIDE, "", "", "")
			snap(open(UfgCodeActivity::class.java, UfgCodeActivity.intent(app, StayUpSlot.INSIDE)), "code-unpaired-$mode")
			store.config = paired.with(StayUpSlot.INSIDE, StayUpLogic.hash("5000112637922"), "Kitchen cupboard", "")
			snap(open(UfgCodeActivity::class.java, UfgCodeActivity.intent(app, StayUpSlot.INSIDE)), "code-had-$mode")
			store.config = paired

			val wrongKind = open(UfgCodeActivity::class.java, UfgCodeActivity.intent(app, StayUpSlot.OUTSIDE))

			refuse(wrongKind, R.string.ufg_code_wrong_kind, "refresh")
			snap(wrongKind, "code-wrong-kind-$mode")

			// A code being made: at first, back from printing, paired (on the
			// code's own page), and the wrong sheet scanned
			snap(open(UfgMakeCodeActivity::class.java, UfgMakeCodeActivity.intent(app, StayUpSlot.INSIDE)), "make-$mode")
			store.setDraft(StayUpSlot.INSIDE, insideText)
			snap(open(UfgMakeCodeActivity::class.java, UfgMakeCodeActivity.intent(app, StayUpSlot.INSIDE)),
				"make-printed-$mode")

			val wrongSheet = open(UfgMakeCodeActivity::class.java, UfgMakeCodeActivity.intent(app, StayUpSlot.INSIDE))

			refuse(wrongSheet, R.string.ufg_make_wrong_sheet, "show")
			snap(wrongSheet, "make-wrong-$mode")
			store.setDraft(StayUpSlot.INSIDE, "")

			// 0.5.0, part B: no subtitle written, so neither key can go on
			val unwritten = open(UfgMakeCodeActivity::class.java, UfgMakeCodeActivity.intent(app, StayUpSlot.INSIDE))

			unwritten.findViewById<android.widget.EditText>(R.id.ufg_make_subtitle).setText("")
			settle()
			snap(unwritten, "make-empty-$mode")

			val pairedPage = open(UfgCodeActivity::class.java, UfgCodeActivity.intent(app, StayUpSlot.INSIDE))

			pairedPage.javaClass.getDeclaredMethod("showPaired", Boolean::class.javaPrimitiveType)
				.apply { isAccessible = true }
				.invoke(pairedPage, true)
			settle()
			snap(pairedPage, "make-paired-top-$mode", end = "make-paired-end-$mode")

			// The diary: this week, an earlier week with no mornings, and this
			// week on a new install with no alarm saved
			snap(open(StayUpDiaryActivity::class.java), "diary-$mode")

			// The diary on a 24-hour clock: every time it could show fits its
			// column on one line (a fixed column cut the last figure of a
			// 24-hour "09:35" on the owner's phone, 18 December 2026)
			ShadowSettings.set24HourTimeFormat(true)

			val diary24 = open(StayUpDiaryActivity::class.java)

			assertDiaryTimesFit(diary24, 24)
			snap(diary24, "diary-24h-$mode")
			ShadowSettings.set24HourTimeFormat(false)
			assertDiaryTimesFit(open(StayUpDiaryActivity::class.java), 12)

			val earlier = open(StayUpDiaryActivity::class.java)

			earlier.findViewById<View>(R.id.ufg_diary_earlier).performClick()
			earlier.findViewById<View>(R.id.ufg_diary_earlier).performClick()
			settle()
			snap(earlier, "diary-empty-$mode")

			val diaryFile = File(app.createDeviceProtectedStorageContext().filesDir, "up_for_good_diary.tsv")
			val diaryKept = diaryFile.readText()
			val habitsFile = File(app.createDeviceProtectedStorageContext().filesDir, "up_for_good_habits.tsv")
			val habitsKept = if (habitsFile.exists()) habitsFile.readText() else null

			diaryFile.delete()
			habitsFile.delete()

			val newInstall = open(StayUpDiaryActivity::class.java)

			newInstall.javaClass.getDeclaredField("alarms").apply { isAccessible = true }.setInt(newInstall, 0)
			newInstall.javaClass.getDeclaredMethod("show").apply { isAccessible = true }.invoke(newInstall)
			settle()
			snap(newInstall, "diary-now-empty-$mode")
			diaryFile.writeText(diaryKept)
			habitsKept?.let { habitsFile.writeText(it) }

			// The plan, written and empty; About
			snap(open(UfgPlanActivity::class.java), "plan-$mode")

			// Left as a phone leaves it: the page keeps what is typed as typing
			// stops (0.5.0, part B), and nothing of it may come later
			val planPage = Robolectric.buildActivity(UfgPlanActivity::class.java).setup()
			val plan = planPage.get()

			settle()
			plan.findViewById<android.widget.EditText>(R.id.ufg_plan_wanted).setText("")
			plan.findViewById<android.widget.EditText>(R.id.ufg_plan_first_step).setText("")
			settle()
			snap(plan, "plan-empty-$mode")
			planPage.pause().stop().destroy()
			settle()
			store.config = paired
			snap(open(UfgAboutActivity::class.java), "about-top-$mode", end = "about-end-$mode")

			// 0.5.0, part B: a licence, on a sheet over About
			val about = open(UfgAboutActivity::class.java)

			about.findViewById<View>(R.id.ufg_about_ofl_serif).performClick()
			snapOver(about, "about-licence-$mode")
			snap(open(UfgSettingsActivity::class.java), "settings-top-$mode", end = "settings-end-$mode")

			// 0.5.0, run 2b: with no inside code paired the typing wait is
			// unavailable, its line under it saying why; no bar at the foot
			store.config = paired.with(StayUpSlot.INSIDE, "", "", "")

			val noInside = open(UfgSettingsActivity::class.java)

			snap(noInside, "settings-no-inside-top-$mode", end = "settings-no-inside-end-$mode")
			assertEquals(View.VISIBLE, noInside.findViewById<View>(R.id.ufg_settings_wait_not_yet).visibility)
			assertEquals(View.GONE, noInside.findViewById<View>(R.id.ufg_settings_bar_column).visibility)
			store.config = paired

			// 0.5.0, run 2a: "Dark" chosen, in the dark it puts in force (the
			// simulated phone draws the tone from the qualifiers, not the choice)
			if (night.first == "night")
			{
				assertTrue(UfgLook.write(app, UfgLook.Choice.DARK))
				snap(open(UfgSettingsActivity::class.java), "settings-chosen-dark-top-$mode")
				app.createDeviceProtectedStorageContext().getSharedPreferences("up_for_good", Context.MODE_PRIVATE)
					.edit().remove(UfgLook.KEY).commit()
			}

			// A page with a field, over the keyboard; a page with a pinned bar,
			// over three buttons
			viewport = Viewport.STANDARD.copy(keyboard = 264)

			// The field typed in, clear above the keys that stand on the keyboard (0.5.0, part B)
			for ((name, page, field) in listOf(
				Triple("alarm-keys", open(UfgAlarmActivity::class.java, UfgAlarmActivity.intent(app, alarms[0].id)),
					R.id.ufg_alarm_name),
				Triple("make-keys", open(UfgMakeCodeActivity::class.java,
					UfgMakeCodeActivity.intent(app, StayUpSlot.INSIDE)), R.id.ufg_make_subtitle),
				Triple("plan-keys", open(UfgPlanActivity::class.java), R.id.ufg_plan_first_step)))
			{
				page.findViewById<View>(field).requestFocus()
				snap(page, "$name-$mode")
			}
			snap(open(UfgHabitActivity::class.java, UfgHabitActivity.intent(app, coded[1].id)), "habit-keys-$mode")
			viewport = Viewport.STANDARD.copy(bottom = 48)
			snap(open(UfgCodeActivity::class.java, UfgCodeActivity.intent(app, StayUpSlot.INSIDE)), "code-buttons-$mode")
			viewport = Viewport.STANDARD

			// Trying a code out: the answer in the camera's place, for each kind
			for ((view, answer) in listOf(
				"scan-answer" to (R.string.ufg_scan_test_outside to "Letterbox"),
				"scan-answer-inside" to (R.string.ufg_scan_test_inside to "Bathroom mirror"),
				"scan-answer-habit" to (R.string.ufg_scan_test_habit to "A walk outside"),
				"scan-answer-none" to (R.string.ufg_scan_test_none to null)))
			{
				val scan = open(StayUpScanActivity::class.java,
					StayUpScanActivity.intent(app, StayUpScanActivity.MODE_TEST))

				StayUpScanActivity::class.java.getDeclaredMethod("showTestAnswer", Int::class.javaPrimitiveType,
					String::class.java)
					.apply { isAccessible = true }
					.invoke(scan, answer.first, answer.second)
				settle()
				snap(scan, "$view-$mode")
			}

			// The scanner while the alarm rings, and a code that is not the one asked for
			StayUp.ringingSince = SystemClock.elapsedRealtime() - 60_000L
			snap(cameraShown(open(StayUpScanActivity::class.java,
				StayUpScanActivity.intent(app, StayUpScanActivity.MODE_INSIDE))), "scan-$mode")

			val wrongCode = cameraShown(open(StayUpScanActivity::class.java,
				StayUpScanActivity.intent(app, StayUpScanActivity.MODE_INSIDE)))

			call(wrongCode, "showWrong", R.string.ufg_scan_wrong_inside)
			snap(wrongCode, "scan-wrong-$mode")

			// The camera refused: at the inside code before the wait is over and
			// after, at the outside code, and when pairing
			for ((view, scanMode) in listOf(
				"scan-no-camera" to StayUpScanActivity.MODE_INSIDE,
				"scan-no-camera-typing" to StayUpScanActivity.MODE_INSIDE,
				"scan-no-camera-outside" to StayUpScanActivity.MODE_OUTSIDE,
				"scan-no-camera-pair" to StayUpScanActivity.MODE_PAIR))
			{
				StayUp.ringingSince = SystemClock.elapsedRealtime() -
					(if (view == "scan-no-camera-typing") 4 else 1) * 60_000L

				val refused = open(StayUpScanActivity::class.java, StayUpScanActivity.intent(app, scanMode))

				StayUpScanActivity::class.java.getDeclaredMethod("onNoCamera", Boolean::class.javaPrimitiveType)
					.apply { isAccessible = true }
					.invoke(refused, false)
				settle()
				snap(refused, "$view-$mode")
			}

			// 0.5.0, part B: the camera allowed, but it does not start
			StayUp.ringingSince = SystemClock.elapsedRealtime() - 60_000L

			val notStarted = open(StayUpScanActivity::class.java,
				StayUpScanActivity.intent(app, StayUpScanActivity.MODE_INSIDE))

			StayUpScanActivity::class.java.getDeclaredMethod("onNoCamera", Boolean::class.javaPrimitiveType)
				.apply { isAccessible = true }
				.invoke(notStarted, true)
			settle()
			snap(notStarted, "scan-no-camera-start-$mode")
			StayUp.ringingSince = 0

			// The first ring, while typing is not yet offered, and once it is,
			// with the five words typed over the keyboard, and with a slip
			StayUp.ringingSince = SystemClock.elapsedRealtime()

			val ringing = ring(StayUpGate.INSIDE)

			snap(ringing, "ring-$mode")
			assertRowsAboveBar(ringing, "ring-$mode", R.id.ufg_ring_bar,
				listOf(R.id.ufg_ring_inside, R.id.ufg_ring_outside), drawnHeight = true)
			StayUp.ringingSince = SystemClock.elapsedRealtime() - 11 * 60_000L

			val typing = ring(StayUpGate.INSIDE)

			snap(typing, "ring-typing-$mode")

			// 0.5.0, part B: with no plan and no first step, and with the longest plan
			// (its door grows, and the room scrolls)
			store.config = paired.copy(wantedThing = "", firstStep = "")

			val unplanned = ring(StayUpGate.INSIDE)

			snap(unplanned, "ring-bare-$mode")
			assertRowsAboveBar(unplanned, "ring-bare-$mode", R.id.ufg_ring_bar,
				listOf(R.id.ufg_ring_inside, R.id.ufg_ring_outside), drawnHeight = false)
			store.config = paired.copy(wantedThing = LONGEST_PLAN)
			snap(ring(StayUpGate.INSIDE), "ring-long-$mode", end = "ring-long-end-$mode")

			store.config = paired
			typing.findViewById<View>(R.id.ufg_ring_type).performClick()
			settle()

			val words = ShadowDialog.getLatestDialog().window!!.decorView
				.findViewById<android.widget.TextView>(R.id.ufg_typing_sentence).text.toString()

			viewport = Viewport.STANDARD.copy(keyboard = 264)
			snapSheet(typing, "dialog-words-$mode", typed = words, dismiss = false)
			snapSheet(typing, "dialog-words-slip-$mode", typed = words.dropLast(1), dismiss = false)
			viewport = Viewport.STANDARD.copy(bottom = 48)
			snapSheet(typing, "dialog-words-buttons-$mode", typed = "")
			viewport = Viewport.STANDARD

			// With a three-button navigation bar: the key stays in view
			viewport = Viewport.STANDARD.copy(bottom = 48)

			val ringButtons = ring(StayUpGate.INSIDE)

			snap(ringButtons, "ring-buttons-$mode")
			assertRowsAboveBar(ringButtons, "ring-buttons-$mode", R.id.ufg_ring_bar,
				listOf(R.id.ufg_ring_inside, R.id.ufg_ring_outside), drawnHeight = false)
			viewport = Viewport.STANDARD
			StayUp.ringingSince = 0

			// No inside code paired: a sentence stops the alarm. Neither code:
			// the same, and no window opens (with the sentence typed over the
			// keyboard). An inside code and no outside code: the same, said so
			store.config = paired.with(StayUpSlot.INSIDE, "", "", "")
			snap(ring(StayUpGate.INSIDE_OPEN), "ring-no-code-$mode")
			store.config = paired.with(StayUpSlot.INSIDE, "", "", "").with(StayUpSlot.OUTSIDE, "", "", "")

			val noCodes = ring(StayUpGate.NONE)

			snap(noCodes, "ring-no-codes-$mode")
			noCodes.findViewById<View>(R.id.ufg_ring_button).performClick()
			viewport = Viewport.STANDARD.copy(keyboard = 264)
			snapSheet(noCodes, "dialog-sentence-$mode", typed = app.getString(R.string.ufg_ring_stop_sentence))
			viewport = Viewport.STANDARD
			store.config = paired.with(StayUpSlot.OUTSIDE, "", "", "")
			snap(ring(StayUpGate.NONE), "ring-no-outside-$mode")
			store.config = paired

			// The window, open for eight minutes of twenty; "Not today" typed
			// over the keyboard; with three buttons; then its time run out
			openWindow(late = false)

			val window = open(StayUpWindowActivity::class.java)

			store.config = paired.copy(wantedThing = LONGEST_PLAN)
			snap(open(StayUpWindowActivity::class.java), "window-long-$mode", end = "window-long-end-$mode")
			store.config = paired
			snap(window, "window-$mode")
			assertRowsAboveBar(window, "window-$mode", R.id.ufg_window_bar,
				listOf(R.id.ufg_window_inside, R.id.ufg_window_outside), drawnHeight = true)
			assertDoorTimeFits(open(StayUpWindowActivity::class.java), R.id.ufg_window_time_row, R.id.ufg_window_time,
				R.id.ufg_window_ampm, clearOfPull = false)
			window.findViewById<View>(R.id.ufg_window_not_today).performClick()
			viewport = Viewport.STANDARD.copy(keyboard = 264)
			snapSheet(window, "dialog-not-today-$mode", typed = "I am choosing not")
			viewport = Viewport.STANDARD.copy(bottom = 48)

			val windowButtons = open(StayUpWindowActivity::class.java)

			snap(windowButtons, "window-buttons-$mode")
			assertRowsAboveBar(windowButtons, "window-buttons-$mode", R.id.ufg_window_bar,
				listOf(R.id.ufg_window_inside, R.id.ufg_window_outside), drawnHeight = false)
			viewport = Viewport.STANDARD
			openWindow(late = true)
			snap(open(StayUpWindowActivity::class.java), "window-late-$mode")

			// Its time run out with the second ring's time not known (after a
			// restart), and with setting it refused
			StayUp.secondRing = null
			snap(open(StayUpWindowActivity::class.java), "window-late-unknown-$mode")
			StayUp.secondRing = StayUpSecondRing(store.window.openedAt, 0L, refused = true)
			snap(open(StayUpWindowActivity::class.java), "window-late-refused-$mode")

			// The second ring, after the window ran out
			snap(ring(StayUpGate.OUTSIDE), "ring-again-$mode")

			// 0.5.0, part B: the same after the first was stopped by typing
			openWindow(late = true, typed = true)
			snap(ring(StayUpGate.OUTSIDE), "ring-again-typed-$mode")
			openWindow(late = true)

			// The second ring with three buttons at the foot: the key and "Not today" stay in view
			viewport = Viewport.STANDARD.copy(bottom = 48)

			val againButtons = ring(StayUpGate.OUTSIDE)

			snap(againButtons, "ring-again-buttons-$mode")
			assertRowsAboveBar(againButtons, "ring-again-buttons-$mode", R.id.ufg_ring_bar,
				listOf(R.id.ufg_ring_inside, R.id.ufg_ring_outside), drawnHeight = false)
			viewport = Viewport.STANDARD

			// The main screen and a code's page while the window is open, with
			// everything an alarm needs refused and three mornings of typing
			openWindow(late = false)
			allow(false)

			val diary = File(app.createDeviceProtectedStorageContext().filesDir, "up_for_good_diary.tsv")
			val diaryText = diary.readText()
			val pairedAt = store.insidePairedAt

			diary.delete()
			store.insidePairedAt = 0

			for (back in 3 downTo 1)
			{
				val at = Date().time - back * 24 * 60 * 60_000L

				store.addEntry(StayUpEntry(at, at + 15 * 60_000L, StayUpOutcome.SCANNED_OUTSIDE, true))
			}

			val notices = main()

			snap(notices, "main-notices-$mode")
			assertPairUnderItsSentence(notices, top = 16, bottom = 12)

			// The window is open for the first alarm: its switch is shown
			// unavailable beforehand, the others' are not (0.4.0, part B)
			val switches = notices.findViewById<LinearLayout>(R.id.ufg_main_alarms).let { list ->
				(0 until list.childCount).mapNotNull { list.getChildAt(it).findViewById<View>(R.id.ufg_row_on) }
			}

			assertEquals(listOf(false, true, true), switches.map { it.isEnabled })
			notices.findViewById<View>(R.id.ufg_main_notice_more).performClick()
			snapOver(notices, "dialog-notices-$mode")
			assertMainTimeFits(notices)
			diary.writeText(diaryText)
			store.insidePairedAt = pairedAt

			// "Not now": only the quiet row is left while an alarm is on, and it
			// is still so when the screen is made again
			val later = main()

			later.findViewById<View>(R.id.ufg_main_notice_later).performClick()
			settle()
			assertEquals(UfgNoticeKind.entries.toSet(), store.noticesPutAway)

			val quiet = main()

			snap(quiet, "main-notices-quiet-$mode")
			assertEquals(View.GONE, quiet.findViewById<View>(R.id.ufg_main_notice_lead).visibility)
			assertEquals(View.GONE, quiet.findViewById<View>(R.id.ufg_main_notice_keys).visibility)
			assertEquals("4 to allow", quiet.findViewById<TextView>(R.id.ufg_main_notice_more).text.toString())
			quiet.findViewById<View>(R.id.ufg_main_notice_more).performClick()
			settle()

			val sheet = ShadowDialog.getLatestDialog()

			assertEquals(app.getString(R.string.ufg_notice_not_yet),
				sheet.findViewById<TextView>(R.id.ufg_notices_title).text.toString())
			assertEquals(4, sheet.findViewById<LinearLayout>(R.id.ufg_notices_list).childCount)

			// It scrolls, so that nothing in it is out of reach at the largest
			// text or on a phone on its side (0.4.0, part B)
			// the list alone, between its title and "Close", which stay (0.5.0, part B)
			fun scrolls(id: Int) = generateSequence(sheet.findViewById<View>(id).parent) { it.parent }
				.any { it is NestedScrollView }

			assertTrue(scrolls(R.id.ufg_notices_list))
			assertFalse(scrolls(R.id.ufg_notices_title))
			assertFalse(scrolls(R.id.ufg_notices_close))
			sheet.dismiss()
			store.clearNoticesPutAway()
			snap(open(UfgCodeActivity::class.java, UfgCodeActivity.intent(app, StayUpSlot.INSIDE)), "code-locked-top-$mode",
				end = "code-locked-end-$mode")
			snap(open(UfgAlarmActivity::class.java, UfgAlarmActivity.intent(app, alarms[0].id)), "alarm-locked-top-$mode",
				end = "alarm-locked-end-$mode")

			// Settings while the window is open: the typing wait locked, the
			// reason on the bar at the foot; "Show the guide again" unavailable
			// beforehand, its line saying why (0.4.0, part B, on About until
			// 0.5.0). The list's time is drawn at its longest, as drawn
			store.morningMinutes = 360

			val lockedSettings = open(UfgSettingsActivity::class.java)

			snap(lockedSettings, "settings-locked-top-$mode", end = "settings-locked-end-$mode")
			assertEquals(false, lockedSettings.findViewById<View>(R.id.ufg_settings_guide).isEnabled)
			assertEquals(View.VISIBLE, lockedSettings.findViewById<View>(R.id.ufg_settings_guide_locked).visibility)
			assertEquals(View.VISIBLE, lockedSettings.findViewById<View>(R.id.ufg_settings_bar_column).visibility)
			assertEquals(false, lockedSettings.findViewById<View>(R.id.ufg_settings_list_more).isEnabled)
			store.morningMinutes = StayUpHabitLogic.DEFAULT_MORNING_MINUTES
			store.window = StayUpWindow()
			allow(true)

			// A phone turned on its side: the column stands centred, the room
			// runs on to the edges
			viewport = Viewport.WIDE
			RuntimeEnvironment.setQualifiers(viewport.qualifiers(night.first))
			snap(main(), "main-wide-$mode")
			StayUp.ringingSince = SystemClock.elapsedRealtime()
			snap(cameraShown(open(StayUpScanActivity::class.java,
				StayUpScanActivity.intent(app, StayUpScanActivity.MODE_INSIDE))), "scan-wide-$mode")
			StayUp.ringingSince = 0
			snap(open(UfgCodeActivity::class.java, UfgCodeActivity.intent(app, StayUpSlot.INSIDE)), "code-wide-$mode")
			snap(guide(4), "firstrun-4-wide-$mode")

			// 0.5.0, part B: this morning's list turned (outdoors.html, "morning-turned")
			morningList(coded.take(1))
			snap(open(UfgMorningActivity::class.java), "morning-wide-$mode")
			viewport = Viewport.WIDE_LOW
			RuntimeEnvironment.setQualifiers(viewport.qualifiers(night.first))
			snap(open(UfgMorningActivity::class.java), "morning-wide-360-$mode")
			morningList(coded)
			snap(open(UfgMorningActivity::class.java), "morning-wide-360-done-$mode")
			store.settleMorning(force = true)

			// The ringing screen and the window turned on their side (A2,
			// direction 1, "Across the floor"), with three buttons at the side: at
			// 800 by 480, 800 by 360 and 640 by 360 dp, where the group is narrow
			val secondRingKept = StayUp.secondRing

			for ((turned, size) in listOf(Viewport.WIDE to "", Viewport.WIDE_LOW to "-360",
				Viewport.WIDE_NARROW to "-narrow"))
			{
				viewport = turned
				RuntimeEnvironment.setQualifiers(viewport.qualifiers(night.first))

				// The first ring before typing is offered (the footnote under the
				// key), and once it is (the text key)
				StayUp.ringingSince = SystemClock.elapsedRealtime()

				val first = ring(StayUpGate.INSIDE)

				snap(first, "ring-wide$size-$mode")
				assertRingTurned(first, "ring-wide$size-$mode")
				StayUp.ringingSince = SystemClock.elapsedRealtime() - 11 * 60_000L

				val typingTurned = ring(StayUpGate.INSIDE)

				snap(typingTurned, "ring-wide$size-typing-$mode")
				assertRingTurned(typingTurned, "ring-wide$size-typing-$mode")
				assertStandsAsBefore(first, typingTurned, "ring-wide$size")

				// The five words turned, with the keyboard up: the words, the field
				// and the keys in sight together; at 800 by 360 also without the
				// keyboard, as upright but centred
				if (turned != Viewport.WIDE)
				{
					typingTurned.findViewById<View>(R.id.ufg_ring_type).performClick()
					settle()

					val field = ShadowDialog.getLatestDialog().window!!.decorView
						.findViewById<android.widget.EditText>(R.id.ufg_typing_field)

					// The keyboard may not take the screen with its own editor
					assertTrue("the typing field lets the keyboard take the screen",
						(field.imeOptions and android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI) != 0)

					if (turned == Viewport.WIDE_LOW)
					{
						snapSheet(typingTurned, "dialog-words-wide-open-$mode", typed = "", dismiss = false)
					}

					viewport = turned.copy(keyboard = Viewport.KEYBOARD_TURNED)

					if (turned == Viewport.WIDE_LOW)
					{
						// The words typed whole (the key available), and a long wrong line
						// (the field grows to its four lines), with the keyboard up
						val words = ShadowDialog.getLatestDialog().window!!.decorView
							.findViewById<TextView>(R.id.ufg_typing_sentence).text.toString()
						val longLine = "$words and then a good deal more, typed by mistake, until the line is long " +
							"enough to wrap over every line the field has"

						snapSheet(typingTurned, "dialog-words-wide-matched-$mode", typed = words, dismiss = false)
						snapSheet(typingTurned, "dialog-words-wide-long-$mode", typed = longLine, dismiss = false)
					}

					snapSheet(typingTurned,
						if (turned == Viewport.WIDE_LOW) "dialog-words-wide-$mode" else "dialog-words-wide$size-$mode",
						typed = "", inView = true)
					viewport = turned
				}

				StayUp.ringingSince = 0

				// A two-figure hour: "12:24" on the door, AM or PM beside or under it
				if (turned != Viewport.WIDE)
				{
					StayUp.ringingSince = SystemClock.elapsedRealtime()

					val noon = ring(StayUpGate.INSIDE)

					showTimeAt(noon, R.id.ufg_ring_time_row, twelveTwentyFour())
					snap(noon, "ring-wide$size-1224-$mode")
					assertRingTurned(noon, "ring-wide$size-1224-$mode")
					describeTime(noon, "ring-wide$size-1224-$mode", R.id.ufg_ring_time_row, R.id.ufg_ring_time,
						R.id.ufg_ring_ampm)
					StayUp.ringingSince = 0
				}

				// No codes paired: "Stop the alarm" and the footnote, and the
				// sentence typed turned
				store.config = paired.with(StayUpSlot.INSIDE, "", "", "").with(StayUpSlot.OUTSIDE, "", "", "")

				val noCodesTurned = ring(StayUpGate.NONE)

				snap(noCodesTurned, "ring-wide$size-no-codes-$mode")
				assertRingTurned(noCodesTurned, "ring-wide$size-no-codes-$mode")

				if (turned == Viewport.WIDE_LOW)
				{
					noCodesTurned.findViewById<View>(R.id.ufg_ring_button).performClick()
					viewport = turned.copy(keyboard = Viewport.KEYBOARD_TURNED)
					snapSheet(noCodesTurned, "dialog-sentence-wide-$mode", typed = "", inView = true)
					viewport = turned
				}

				store.config = paired

				// The second ring: the door ajar, the sentence in the step's place
				openWindow(late = true)

				val againTurned = ring(StayUpGate.OUTSIDE)

				snap(againTurned, "ring-wide$size-again-$mode")
				assertRingTurned(againTurned, "ring-wide$size-again-$mode")

				// The window turned, following "Across the floor": the deadline on
				// the door, the ruler at the left, the rows under the door, the key
				// and "Not today" at the right
				openWindow(late = false)

				val windowTurned = open(StayUpWindowActivity::class.java)

				snap(windowTurned, "window-wide$size-$mode")
				assertWindowTurned(windowTurned, "window-wide$size-$mode")

				// A two-figure hour on the window's door; the inside code typed in
				// place of a scan; and the largest text under 150%
				if (turned == Viewport.WIDE_LOW)
				{
					val noonWindow = open(StayUpWindowActivity::class.java)

					showTimeAt(noonWindow, R.id.ufg_window_time_row, twelveTwentyFour())
					snap(noonWindow, "window-wide$size-1224-$mode")
					assertWindowTurned(noonWindow, "window-wide$size-1224-$mode")
					describeTime(noonWindow, "window-wide$size-1224-$mode", R.id.ufg_window_time_row,
						R.id.ufg_window_time, R.id.ufg_window_ampm)

					openWindow(late = false, typed = true)

					val typedWindow = open(StayUpWindowActivity::class.java)

					snap(typedWindow, "window-wide$size-typed-$mode")
					assertWindowTurned(typedWindow, "window-wide$size-typed-$mode")
					openWindow(late = false)
				}

				// "Not today" over it, typed with the keyboard up
				if (turned == Viewport.WIDE_LOW)
				{
					windowTurned.findViewById<View>(R.id.ufg_window_not_today).performClick()
					viewport = turned.copy(keyboard = Viewport.KEYBOARD_TURNED)
					snapSheet(windowTurned, "dialog-not-today-wide-$mode", typed = "", inView = true)
					viewport = turned
				}

				// Its time run out: the lines in the rows' place; on a narrow phone
				// also with the second ring's time not known, and with setting it
				// refused
				if (turned != Viewport.WIDE)
				{
					openWindow(late = true)

					val lateTurned = open(StayUpWindowActivity::class.java)

					snap(lateTurned, "window-wide$size-late-$mode")
					assertWindowTurned(lateTurned, "window-wide$size-late-$mode")
				}

				if (turned == Viewport.WIDE_NARROW)
				{
					val ringKept = StayUp.secondRing

					StayUp.secondRing = null

					val unknownTurned = open(StayUpWindowActivity::class.java)

					snap(unknownTurned, "window-wide-narrow-late-unknown-$mode")
					assertWindowTurned(unknownTurned, "window-wide-narrow-late-unknown-$mode")
					StayUp.secondRing = StayUpSecondRing(store.window.openedAt, 0L, refused = true)

					val refusedTurned = open(StayUpWindowActivity::class.java)

					snap(refusedTurned, "window-wide-narrow-late-refused-$mode")
					assertWindowTurned(refusedTurned, "window-wide-narrow-late-refused-$mode")
					StayUp.secondRing = ringKept
				}

				store.window = StayUpWindow()
			}

			// Text at 130%, the largest that is still laid out across the floor: at 800
			// by 360 dp the figures are printed, not asserted (the key may need the scroll)
			viewport = Viewport.WIDE_LOW
			RuntimeEnvironment.setQualifiers(viewport.qualifiers(night.first))
			RuntimeEnvironment.setFontScale(1.3f)
			StayUp.ringingSince = SystemClock.elapsedRealtime()

			val bigRing = ring(StayUpGate.INSIDE)

			snap(bigRing, "ring-wide-360-130-$mode")
			reportTurned(bigRing, "ring-wide-360-130-$mode", R.id.ufg_ring_scroll, R.id.ufg_ring_button,
				R.id.ufg_ring_keys)
			StayUp.ringingSince = 0
			openWindow(late = false)

			val bigWindow = open(StayUpWindowActivity::class.java)

			snap(bigWindow, "window-wide-360-130-$mode")
			reportTurned(bigWindow, "window-wide-360-130-$mode", R.id.ufg_window_scroll, R.id.ufg_window_scan,
				R.id.ufg_window_keys)
			store.window = StayUpWindow()
			RuntimeEnvironment.setFontScale(1f)

			// With no plan and no first step: nothing moves into their places
			viewport = Viewport.WIDE_LOW
			RuntimeEnvironment.setQualifiers(viewport.qualifiers(night.first))
			StayUp.ringingSince = SystemClock.elapsedRealtime() - 11 * 60_000L
			store.config = paired.copy(wantedThing = "", firstStep = "")

			val bare = ring(StayUpGate.INSIDE)

			snap(bare, "ring-wide-360-bare-$mode")
			assertRingTurned(bare, "ring-wide-360-bare-$mode")
			StayUp.ringingSince = 0
			openWindow(late = false)

			val bareWindow = open(StayUpWindowActivity::class.java)

			snap(bareWindow, "window-wide-360-bare-$mode")
			assertWindowTurned(bareWindow, "window-wide-360-bare-$mode")
			store.window = StayUpWindow()
			StayUp.ringingSince = SystemClock.elapsedRealtime() - 11 * 60_000L

			// A plan and a first step too long for a narrow wall: cut at a whole
			// word, and read out whole
			val longPlan = "Coffee on the balcony, then the long walk down to the river and back before the bus"
			val longStep = "Feet on the floor, then the window open, then a glass of water at the sink"

			store.config = paired.copy(wantedThing = longPlan, firstStep = longStep)
			viewport = Viewport.WIDE_NARROW
			RuntimeEnvironment.setQualifiers(viewport.qualifiers(night.first))

			val long = ring(StayUpGate.INSIDE)

			snap(long, "ring-wide-narrow-long-$mode")
			assertRingTurned(long, "ring-wide-narrow-long-$mode")

			for ((id, whole) in listOf(R.id.ufg_ring_wanted to longPlan, R.id.ufg_ring_step to longStep))
			{
				val line = long.findViewById<TextView>(id)

				println("ring-wide-narrow-long-$mode: \"${line.text}\" (${line.lineCount} lines)")
				assertTrue("\"${line.text}\" is not cut at a whole word", line.text.endsWith("\u2026") &&
					whole.startsWith(line.text.dropLast(1).toString()) &&
					(whole.getOrNull(line.text.length - 1) in listOf(' ', ',')))
				assertEquals(whole, line.contentDescription)
			}

			// The window with the long plan on a narrow wall: cut the same way
			StayUp.ringingSince = 0
			openWindow(late = false)

			val longWindow = open(StayUpWindowActivity::class.java)

			snap(longWindow, "window-wide-narrow-long-$mode")
			assertWindowTurned(longWindow, "window-wide-narrow-long-$mode")

			val longLine = longWindow.findViewById<TextView>(R.id.ufg_window_wanted)

			println("window-wide-narrow-long-$mode: \"${longLine.text}\" (${longLine.lineCount} lines)")
			assertTrue("\"${longLine.text}\" is not cut at a whole word", longLine.text.endsWith("\u2026") &&
				longPlan.startsWith(longLine.text.dropLast(1).toString()))
			assertEquals(longPlan, longLine.contentDescription)
			store.window = StayUpWindow()

			store.config = paired
			StayUp.ringingSince = 0
			StayUp.secondRing = secondRingKept

			// The largest text: the layouts drawn at 200%
			viewport = Viewport.STANDARD
			RuntimeEnvironment.setQualifiers(viewport.qualifiers(night.first))
			RuntimeEnvironment.setFontScale(2f)
			StayUp.ringingSince = SystemClock.elapsedRealtime()
			snap(ring(StayUpGate.INSIDE), "ring-200-top-$mode", end = "ring-200-end-$mode")

			// 0.5.0, part B: the longest plan, whole on the ringing door too
			store.config = paired.copy(wantedThing = LONGEST_PLAN)
			snap(ring(StayUpGate.INSIDE), "ring-200-long-top-$mode", end = "ring-200-long-end-$mode")
			store.config = paired
			StayUp.ringingSince = 0
			snap(main(), "main-200-top-$mode", end = "main-200-end-$mode")
			assertMainTimeFits(main())

			// 0.5.0, run 1b: the window at 200%, where a wide time now shrinks
			// to keep clear of the pull beside its line (plan section 14)
			val ringKept = StayUp.secondRing

			openWindow(late = false)
			snap(open(StayUpWindowActivity::class.java), "window-200-top-$mode", end = "window-200-end-$mode")

			// 0.5.0, part B: the longest plan the page takes, 120 characters,
			// stands whole on the door
			store.config = paired.copy(wantedThing = LONGEST_PLAN)
			assertEquals(120, LONGEST_PLAN.length)
			snap(open(StayUpWindowActivity::class.java), "window-200-long-top-$mode", end = "window-200-long-end-$mode")
			store.config = paired

			// 0.5.0, run 2b: the main screen with every notice, a window open,
			// and three mornings of typing: "Pair again" under its sentence;
			// the sheet of the other notices, top and end
			allow(false)

			val diary200 = File(app.createDeviceProtectedStorageContext().filesDir, "up_for_good_diary.tsv")
			val diaryText200 = diary200.readText()
			val pairedAt200 = store.insidePairedAt

			diary200.delete()
			store.insidePairedAt = 0

			for (back in 3 downTo 1)
			{
				val at = Date().time - back * 24 * 60 * 60_000L

				store.addEntry(StayUpEntry(at, at + 15 * 60_000L, StayUpOutcome.SCANNED_OUTSIDE, true))
			}

			val notices200 = main()

			snap(notices200, "main-notices-200-top-$mode", end = "main-notices-200-end-$mode")
			assertEquals(View.VISIBLE, notices200.findViewById<View>(R.id.ufg_main_typed).visibility)
			assertPairUnderItsSentence(notices200, top = 12, bottom = 8)
			notices200.findViewById<View>(R.id.ufg_main_notice_more).performClick()
			snapOver(notices200, "dialog-notices-200-top-$mode", end = "dialog-notices-200-end-$mode")
			diary200.writeText(diaryText200)
			store.insidePairedAt = pairedAt200
			allow(true)
			store.window = StayUpWindow()
			StayUp.secondRing = ringKept

			// Settings at 200%, with no window open, as drawn
			snap(open(UfgSettingsActivity::class.java), "settings-200-top-$mode", end = "settings-200-end-$mode")
			snap(open(UfgAlarmActivity::class.java, UfgAlarmActivity.intent(app, alarms[0].id)), "alarm-200-top-$mode",
				end = "alarm-200-end-$mode")
			snap(open(StayUpDiaryActivity::class.java), "diary-200-top-$mode", end = "diary-200-end-$mode")
			snap(guide(1), "firstrun-1-200-top-$mode", end = "firstrun-1-200-end-$mode")
			snap(guide(4), "firstrun-4-200-top-$mode", end = "firstrun-4-200-end-$mode")

			// There the time comes down to the pull's level: it and its row
			// mark end 8 dp clear of the pull
			val large = guide(4)

			assertDoorTimeFits(large, R.id.ufg_guide_time_row, R.id.ufg_guide_time_text, R.id.ufg_guide_ampm,
				clearOfPull = true)
			assertMarkClearOfPull(large, R.id.ufg_guide_time_mark)
			morningList(coded.take(1))
			snap(open(UfgMorningActivity::class.java), "morning-200-top-$mode", end = "morning-200-end-$mode")
			store.settleMorning(force = true)
			RuntimeEnvironment.setFontScale(1f)
		}

		store.window = StayUpWindow()
		store.settleMorning(force = true)
		assertNoInkLost()
	}

	/**
	 * The large times keep their ink at the density 2.625 as well (0.5.0, run
	 * 1a): the owner's phone is 1080 by 2404 px, its density not known. Every
	 * place a large time stands is tried as in [checkInk], in light and dark:
	 * the main door and the alarm rows, one alarm's page (at 08:45, as the
	 * owner's picture), the guide's step 4, the morning plan, ringing and the
	 * window, upright, turned, and at 200%. Nothing is drawn to a file. At 2.0
	 * the same check runs on every filled picture ([drawEveryScreenFilled]).
	 */
	@Test
	@Config(application = NacNfcAlarmClockApplication::class, shadows = [UfgNotificationShadow::class])
	fun largeTimesKeepTheirInk()
	{
		val app = RuntimeEnvironment.getApplication() as Application
		val notifications = app.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

		SystemClock.setCurrentTimeMillis(Date().time)
		shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS, Manifest.permission.CAMERA)
		ShadowSettings.setCanDrawOverlays(true)
		ShadowAlarmManager.setCanScheduleExactAlarms(true)
		shadowOf(notifications).setNotificationsEnabled(true)
		UfgNotificationShadow.allowed = true

		val dao = NacAlarmDatabase.getInstance(app).alarmDao()
		val alarms = listOf(
			alarm(8, 45, EnumSet.allOf(Day::class.java), "Morning", true),
			alarm(6, 30, EnumSet.of(Day.MONDAY, Day.TUESDAY, Day.WEDNESDAY, Day.THURSDAY, Day.FRIDAY), "Work", true),
			alarm(10, 15, EnumSet.of(Day.WEDNESDAY), "", false))

		runBlocking {
			for (alarm in alarms)
			{
				alarm.id = dao.insert(alarm)
			}
		}

		val store = StayUpStore(app)
		val insideText = StayUpLogic.payload("Bathroom mirror", StayUpLogic.kindLine(StayUpSlot.INSIDE, "K7M2"))
		val outsideText = StayUpLogic.payload("Letterbox", StayUpLogic.kindLine(StayUpSlot.OUTSIDE, "P4T9"))

		assertEquals(null, UfgCodes.pair(app, StayUpSlot.INSIDE, StayUpLogic.hash(insideText), insideText))
		assertEquals(null, UfgCodes.pair(app, StayUpSlot.OUTSIDE, StayUpLogic.hash(outsideText), outsideText))
		store.config = store.config.copy(wantedThing = "Coffee on the balcony", firstStep = "Feet on the floor")

		val listener = object : NacActiveAlarmLayoutHandler.OnAlarmActionListener
		{
			override fun onSnooze(alarm: NacAlarm) {}
			override fun onDismiss(alarm: NacAlarm) {}
		}

		/** A screen laid out at the viewport's size, as [snap] lays it out, and its times tried. */
		fun check(screen: Activity, name: String)
		{
			insets(screen)
			settle()
			measure(screen)
			settle()
			measure(screen)
			assertTrue("$name: no large time shown", checkInk(screen, name) > 0)
		}

		/** The ringing screen, as the app fills it (for the outside code: the second ring, its door ajar). */
		fun ring(gate: StayUpGate = StayUpGate.INSIDE): UfgBareActivity
		{
			val activity = open(UfgBareActivity::class.java)

			StayUp.ringingSince = SystemClock.elapsedRealtime()
			ufgEdgeToEdge(activity)
			activity.setContentView(ufgRingLayout(activity))
			StayUpRingLayoutHandler(activity, alarms[0], listener, gate, {}, {}, {}, { _, _ -> })
				.setup(activity)
			settle()

			return activity
		}

		/** The window, open for eight minutes of twenty. */
		fun window(): StayUpWindowActivity
		{
			val opened = Date().time - 8 * 60_000L

			store.window = StayUpWindow(openedAt = opened, deadline = opened + 20 * 60_000L, alarmId = alarms[0].id)
			StayUp.secondRing = StayUpSecondRing(opened, opened + 22 * 60_000L)

			return open(StayUpWindowActivity::class.java)
		}

		/** Ringing and the window, then nothing open. */
		fun ringAndWindow(name: String)
		{
			check(ring(), "ring$name")
			StayUp.ringingSince = 0
			check(window(), "window$name")
			store.window = StayUpWindow()
			StayUp.secondRing = null
		}

		for (night in listOf("notnight" to "light", "night" to "dark"))
		{
			val mode = "${night.second}-2.625"

			for ((scale, size) in listOf(1f to "", 2f to "-200"))
			{
				viewport = Viewport.OWNER
				RuntimeEnvironment.setQualifiers(viewport.qualifiers(night.first))
				RuntimeEnvironment.setFontScale(scale)

				check(open(UfgMainActivity::class.java) {
					it.findViewById<LinearLayout>(R.id.ufg_main_alarms).childCount == alarms.size
				}, "main$size-$mode")
				check(open(UfgAlarmActivity::class.java, UfgAlarmActivity.intent(app, alarms[0].id)) {
					it.findViewById<TextView>(R.id.ufg_alarm_time_text).text.isNotEmpty()
				}, "alarm$size-$mode")
				check(guide(4), "firstrun-4$size-$mode")
				check(open(UfgPlanActivity::class.java) {
					it.findViewById<View>(R.id.ufg_plan_time_row).visibility == View.VISIBLE
				}, "plan$size-$mode")
				ringAndWindow("$size-$mode")
			}

			RuntimeEnvironment.setFontScale(1f)

			for ((turned, size) in listOf(Viewport.OWNER_WIDE to "", Viewport.OWNER_WIDE_LOW to "-360"))
			{
				viewport = turned
				RuntimeEnvironment.setQualifiers(viewport.qualifiers(night.first))
				ringAndWindow("-wide$size-$mode")
			}
		}

		// 0.5.0, run 1b: a wide time shrinks to fit on the ringing and window
		// doors (plan section 14), in each case of run 1a's section 8: ringing
		// shut and ajar, upright and turned, and the window turned, at 2.0;
		// the window at 200%, at 2.0 and 2.625. Geometry only: in light
		RuntimeEnvironment.setFontScale(1f)

		/** The second ring: the window's time ran out a minute ago, the door ajar. */
		fun ringAjar(): UfgBareActivity
		{
			val opened = Date().time - 21 * 60_000L

			store.window = StayUpWindow(openedAt = opened, deadline = opened + 20 * 60_000L, alarmId = alarms[0].id)
			StayUp.secondRing = StayUpSecondRing(opened, opened + 22 * 60_000L)

			return ring(StayUpGate.OUTSIDE)
		}

		fun clear(screen: Activity, name: String, window: Boolean) = assertTimeClear(screen, name,
			if (window) R.id.ufg_window_time else R.id.ufg_ring_time,
			if (window) R.id.ufg_window_ampm else R.id.ufg_ring_ampm)

		for ((turned, size) in listOf(Viewport.STANDARD to "", Viewport.WIDE to "-wide"))
		{
			viewport = turned
			RuntimeEnvironment.setQualifiers(viewport.qualifiers("notnight"))
			clear(ring(), "ring$size-shut-2.0", window = false)
			clear(ringAjar(), "ring$size-ajar-2.0", window = false)
			StayUp.ringingSince = 0
			store.window = StayUpWindow()
			StayUp.secondRing = null
		}

		viewport = Viewport.WIDE
		RuntimeEnvironment.setQualifiers(viewport.qualifiers("notnight"))
		clear(window(), "window-wide-2.0", window = true)
		RuntimeEnvironment.setFontScale(2f)

		for ((upright, density) in listOf(Viewport.STANDARD to "2.0", Viewport.OWNER to "2.625"))
		{
			viewport = upright
			RuntimeEnvironment.setQualifiers(viewport.qualifiers("notnight"))
			clear(window(), "window-200-$density", window = true)
		}

		RuntimeEnvironment.setFontScale(1f)
		store.window = StayUpWindow()
		StayUp.secondRing = null
		viewport = Viewport.STANDARD
		assertTrue("Wide times not clear, ${notClear.size} times:\n${notClear.joinToString("\n")}", notClear.isEmpty())
		assertNoInkLost()
	}

	/** A touch at ([x], [y]) in [view]'s own pixels, as the screen sends it. */
	private fun touch(view: View, action: Int, x: Float, y: Float, downAt: Long)
	{
		val event = MotionEvent.obtain(downAt, SystemClock.uptimeMillis(), action, x, y, 0)

		view.dispatchTouchEvent(event)
		event.recycle()
	}

	/** A finger put down at ([x], [y]) in [view], and held past the tap's delay in a scrolling screen. */
	private fun pressAt(view: View, x: Float, y: Float): Long
	{
		val downAt = SystemClock.uptimeMillis()

		touch(view, MotionEvent.ACTION_DOWN, x, y, downAt)
		shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ViewConfiguration.getTapTimeout() + 50L))
		return downAt
	}

	/** A tap at ([x], [y]) in [view]: down, held a moment, and up. */
	private fun tapAt(view: View, x: Float, y: Float)
	{
		val downAt = pressAt(view, x, y)

		touch(view, MotionEvent.ACTION_UP, x, y, downAt)
		settle()
	}

	/** The middle of [part] in [view]'s own pixels. */
	private fun middleOf(part: View, view: View): Pair<Float, Float>
	{
		val at = IntArray(2)
		val origin = IntArray(2)

		part.getLocationInWindow(at)
		view.getLocationInWindow(origin)
		return (at[0] - origin[0] + part.width / 2f) to (at[1] - origin[1] + part.height / 2f)
	}

	/** Whether a row's press shade shows, by its own state (UfgPressDrawable). */
	private fun lit(row: View): Boolean = (row.background as UfgPressDrawable).isLit

	/**
	 * An alarm row's taps, at normal text and at 200% (0.5.0, plan 4E and
	 * 10.6): its switch keeps its own tap and turns the alarm off and on
	 * without opening the page; the rest of the row opens the alarm's page,
	 * an alarm that is off too, and is shaded while pressed or focused by a
	 * keyboard, its quiet words turning ink in light; a press dragged off
	 * the row or cancelled lets the shade go and opens nothing; the switch
	 * focused does not shade the row; and while the alarm is locked a tap in
	 * its switch's area does nothing at all. A row unavailable (the guide's
	 * row on Settings beforehand, About's until 0.5.0) is not shaded when
	 * pressed.
	 */
	@Test
	@Config(application = NacNfcAlarmClockApplication::class, shadows = [UfgNotificationShadow::class])
	fun alarmRowsTakeTheirTaps()
	{
		val app = storeAlarms(alarm(6, 30, EnumSet.allOf(Day::class.java), "Work", true),
			alarm(7, 15, EnumSet.of(Day.WEDNESDAY), "Wed", false))
		val dao = NacAlarmDatabase.getInstance(app).alarmDao()
		val store = StayUpStore(app)
		val ids = runBlocking { dao.getAllAlarms().sortedBy { it.hour }.map { it.id } }
		val ink = ufgColor(app, R.color.ufg_ink)

		fun on(id: Long) = runBlocking { dao.findAlarm(id)?.isEnabled }

		for (scale in listOf(1f, 2f))
		{
			viewport = Viewport.STANDARD
			RuntimeEnvironment.setQualifiers(viewport.qualifiers("notnight"))
			RuntimeEnvironment.setFontScale(scale)

			val main = open(UfgMainActivity::class.java) {
				it.findViewById<LinearLayout>(R.id.ufg_main_alarms).childCount == 2
			}
			val list = main.findViewById<LinearLayout>(R.id.ufg_main_alarms)
			val how = "at ${(scale * 100).roundToInt()}%"

			fun row(i: Int) = list.getChildAt(i)
			fun started() = shadowOf(main).nextStartedActivity

			insets(main)
			measure(main)

			while (started() != null)
			{
				// What the screen opened by itself is not counted
			}

			assertNotNull("$how: no host for the shade", ufgPressHostOf(row(0)))

			// The switch: the alarm off, then on again; the page not opened
			val (sx, sy) = middleOf(row(0).findViewById(R.id.ufg_row_on), row(0))

			tapAt(row(0), sx, sy)
			settle { on(ids[0]) == false }
			assertEquals("$how: the switch did not turn the alarm off", false, on(ids[0]))
			assertEquals("$how: the switch opened the page", null, started())
			measure(main)
			tapAt(row(0), sx, sy)
			settle { on(ids[0]) == true }
			assertEquals("$how: the switch did not turn the alarm on", true, on(ids[0]))
			measure(main)

			// The words: the page opens, for an alarm that is off too
			for (i in 0..1)
			{
				val (wx, wy) = middleOf(row(i).findViewById(R.id.ufg_row_time), row(i))

				tapAt(row(i), wx, wy)

				val opened = started()

				assertEquals("$how: row $i did not open its page", UfgAlarmActivity::class.java.name,
					opened?.component?.className)
				assertEquals("$how: row $i opened another alarm", ids[i], opened?.getLongExtra("alarm_id", 0))
			}

			// Pressed: the shade, and the off alarm's quiet words in ink
			val off = row(1)
			val (ox, oy) = middleOf(off.findViewById(R.id.ufg_row_time), off)
			var downAt = pressAt(off, ox, oy)

			assertTrue("$how: not shaded while pressed", lit(off))
			assertEquals("$how: quiet words not ink while pressed", ink,
				off.findViewById<TextView>(R.id.ufg_row_label).currentTextColor)

			// Dragged off the row: the shade goes, and the page does not open
			touch(off, MotionEvent.ACTION_MOVE, ox, -off.height.toFloat(), downAt)
			settle()
			assertFalse("$how: still shaded when dragged off", lit(off))
			touch(off, MotionEvent.ACTION_UP, ox, -off.height.toFloat(), downAt)
			settle()
			assertEquals("$how: a press dragged off opened the page", null, started())
			assertTrue("$how: the words stayed ink",
				off.findViewById<TextView>(R.id.ufg_row_label).currentTextColor != ink)

			// Cancelled (a scroll took the touch): the same
			downAt = pressAt(off, ox, oy)
			assertTrue("$how: not shaded while pressed", lit(off))
			touch(off, MotionEvent.ACTION_CANCEL, ox, oy, downAt)
			settle()
			assertFalse("$how: still shaded when cancelled", lit(off))
			assertEquals("$how: a cancelled press opened the page", null, started())

			// Focused by a keyboard: shaded; the switch focused: not
			assertTrue("$how: the row took no focus", off.requestFocusFromTouch())
			assertTrue("$how: not shaded when focused", lit(off))
			assertTrue("$how: the switch took no focus", off.findViewById<View>(R.id.ufg_row_on).requestFocus())
			assertFalse("$how: shaded when its switch is focused", lit(off))
			off.findViewById<View>(R.id.ufg_row_on).clearFocus()

			// Locked (its window open): a tap in the switch's area does nothing
			val opened = Date().time - 8 * 60_000L

			store.window = StayUpWindow(openedAt = opened, deadline = opened + 20 * 60_000L, alarmId = ids[0])

			val locked = open(UfgMainActivity::class.java) {
				it.findViewById<LinearLayout>(R.id.ufg_main_alarms).childCount == 2
			}
			val lockedRow = locked.findViewById<LinearLayout>(R.id.ufg_main_alarms).getChildAt(0)

			insets(locked)
			measure(locked)
			while (shadowOf(locked).nextStartedActivity != null)
			{
				// What the screen opened by itself is not counted
			}
			assertFalse("$how: the locked switch is available", lockedRow.findViewById<View>(R.id.ufg_row_on).isEnabled)
			middleOf(lockedRow.findViewById(R.id.ufg_row_on), lockedRow).let { (lx, ly) ->
				val at = pressAt(lockedRow, lx, ly)

				assertFalse("$how: the row shaded under its locked switch", lit(lockedRow))
				touch(lockedRow, MotionEvent.ACTION_UP, lx, ly, at)
				settle()
			}
			assertEquals("$how: a tap in the locked switch's area opened the page", null,
				shadowOf(locked).nextStartedActivity)
			assertEquals("$how: the locked alarm changed", true, on(ids[0]))

			// A row unavailable: the guide's row on Settings (About's until
			// 0.5.0), while the window is open
			val settings = open(UfgSettingsActivity::class.java)
			val guide = settings.findViewById<View>(R.id.ufg_settings_guide)

			insets(settings)
			measure(settings)
			assertFalse("$how: the guide row is available", guide.isEnabled)
			middleOf(guide, guide).let { (gx, gy) ->
				val at = pressAt(guide, gx, gy)

				assertFalse("$how: an unavailable row shaded", lit(guide))
				touch(guide, MotionEvent.ACTION_UP, gx, gy, at)
				settle()
			}
			assertEquals("$how: an unavailable row opened something", null, shadowOf(settings).nextStartedActivity)

			// A row made unavailable while held or focused (a window opening
			// under the finger) lets its shade go
			guide.isEnabled = true
			guide.isPressed = true
			assertTrue("$how: the guide row not shaded when pressed", lit(guide))
			guide.isEnabled = false
			assertFalse("$how: shaded once unavailable while held", lit(guide))
			guide.isPressed = false
			store.window = StayUpWindow()
		}
	}

	/**
	 * An alarm that is off is quiet in its row, in the tone of the look the
	 * screen is in: light, then dark, as the phone's setting changes (0.5.0,
	 * the quiet text that turns ink while pressed). Its time, AM and days
	 * are coloured in code, its "Off" by its layout: the two agree.
	 */
	@Test
	@Config(application = NacNfcAlarmClockApplication::class, shadows = [UfgNotificationShadow::class])
	fun anOffAlarmIsQuietInEitherLook()
	{
		storeAlarms(alarm(6, 30, EnumSet.allOf(Day::class.java), "Work", true),
			alarm(7, 15, EnumSet.of(Day.WEDNESDAY), "Wed", false))

		for (night in listOf("notnight", "night", "notnight"))
		{
			viewport = Viewport.STANDARD
			RuntimeEnvironment.setQualifiers(viewport.qualifiers(night))

			val main = open(UfgMainActivity::class.java) {
				it.findViewById<LinearLayout>(R.id.ufg_main_alarms).childCount == 2
			}
			val off = main.findViewById<LinearLayout>(R.id.ufg_main_alarms).getChildAt(1)
			val quiet = ufgColor(main, R.color.ufg_quiet)

			for (id in listOf(R.id.ufg_row_time, R.id.ufg_row_ampm, R.id.ufg_row_days, R.id.ufg_row_label))
			{
				assertEquals("$night: ${main.resources.getResourceEntryName(id)} not quiet",
					Integer.toHexString(quiet), Integer.toHexString(off.findViewById<TextView>(id).currentTextColor))
			}
		}
	}

	/**
	 * "Delete" on an alarm's page (0.5.0, plan 4E): on the top line, across
	 * from the back key, at normal text and at 200%; not there for a new
	 * alarm; while the alarm is locked, unavailable, and a tap on it does
	 * nothing (and a click that reached it anyway is refused by the page's
	 * own check, read again), and its page's "Sound" holds its words whole
	 * in its dashed outline; deleted, the main screen leaves the alarm out
	 * with "Undo", which puts it back; deleted again and left, it is deleted
	 * once the offer runs out.
	 */
	@Test
	@Config(application = NacNfcAlarmClockApplication::class, shadows = [UfgNotificationShadow::class])
	fun deleteStandsOnTheTopLine()
	{
		val app = storeAlarms(alarm(6, 30, EnumSet.allOf(Day::class.java), "Work", true),
			alarm(7, 15, EnumSet.of(Day.WEDNESDAY), "Wed", false))
		val dao = NacAlarmDatabase.getInstance(app).alarmDao()
		val store = StayUpStore(app)
		val ids = runBlocking { dao.getAllAlarms().sortedBy { it.hour }.map { it.id } }.toMutableList()

		fun count() = runBlocking { dao.getAllAlarms().size }

		for (scale in listOf(1f, 2f))
		{
			viewport = Viewport.STANDARD
			RuntimeEnvironment.setQualifiers(viewport.qualifiers("notnight"))
			RuntimeEnvironment.setFontScale(scale)

			val how = "at ${(scale * 100).roundToInt()}%"

			fun page(id: Long) = open(UfgAlarmActivity::class.java, UfgAlarmActivity.intent(app, id)).also {
				insets(it)
				measure(it)
			}

			// A new alarm has nothing to delete
			assertEquals("$how: Delete on a new alarm", View.GONE,
				page(0).findViewById<View>(R.id.ufg_alarm_delete).visibility)

			// On the top line, across from the back key, its tap area 48 dp high
			val shown = page(ids[1])
			val delete = shown.findViewById<View>(R.id.ufg_alarm_delete)
			val back = shown.findViewById<View>(R.id.ufg_alarm_back)
			val density = shown.resources.displayMetrics.density

			assertEquals("$how: Delete not shown", View.VISIBLE, delete.visibility)
			assertTrue("$how: Delete not on the back key's line", delete.parent === back.parent)
			assertTrue("$how: Delete not across from the back key", delete.left > back.right)
			assertTrue("$how: Delete's tap area under 48 dp", delete.height >= (48 * density).roundToInt())

			// Locked: unavailable; a tap does nothing, and a click is refused
			val opened = Date().time - 8 * 60_000L

			store.window = StayUpWindow(openedAt = opened, deadline = opened + 20 * 60_000L, alarmId = ids[1])

			val locked = page(ids[1])
			val lockedKey = locked.findViewById<View>(R.id.ufg_alarm_delete)

			// The locked page's "Sound", dashed round its words, holds them whole
			val sound = locked.findViewById<TextView>(R.id.ufg_alarm_sound)

			assertEquals("$how: the locked sound's name cut, \"${sound.text}\"", 0,
				(0 until sound.lineCount).sumOf { sound.layout.getEllipsisCount(it) })
			assertEquals("$how: Delete hidden while locked", View.VISIBLE, lockedKey.visibility)
			assertFalse("$how: Delete available while locked", lockedKey.isEnabled)
			middleOf(lockedKey, lockedKey).let { (x, y) -> tapAt(lockedKey, x, y) }
			assertFalse("$how: a tap on Delete while locked closed the page", locked.isFinishing)
			lockedKey.performClick()
			settle()
			assertFalse("$how: Delete while locked closed the page", locked.isFinishing)
			assertEquals(app.getString(R.string.ufg_alarm_ringing), ShadowToast.getTextOfLatestToast())
			store.window = StayUpWindow()

			// Deleted, then undone
			val deleting = page(ids[1])
			val key = deleting.findViewById<View>(R.id.ufg_alarm_delete)

			middleOf(key, key).let { (x, y) -> tapAt(key, x, y) }
			settle { deleting.isFinishing }
			assertTrue("$how: Delete did not close the page", deleting.isFinishing)
			assertEquals("$how: Delete stored a change", 2, count())

			var main = open(UfgMainActivity::class.java) {
				it.findViewById<LinearLayout>(R.id.ufg_main_alarms).childCount == 2
			}

			deliver(deleting, main, "onAlarmPageClosed")
			assertEquals("$how: the deleted alarm still shown", 1,
				main.findViewById<LinearLayout>(R.id.ufg_main_alarms).childCount)
			main.findViewById<View>(R.id.ufg_undo_key).performClick()
			settle { main.findViewById<LinearLayout>(R.id.ufg_main_alarms).childCount == 2 }
			assertEquals("$how: Undo did not put it back", 2,
				main.findViewById<LinearLayout>(R.id.ufg_main_alarms).childCount)
			assertEquals("$how: Undo did not keep it", 2, count())

			// Deleted, and the offer left to run out
			val again = page(ids[1])

			again.findViewById<View>(R.id.ufg_alarm_delete).performClick()
			settle { again.isFinishing }
			main = open(UfgMainActivity::class.java) {
				it.findViewById<LinearLayout>(R.id.ufg_main_alarms).childCount == 2
			}
			deliver(again, main, "onAlarmPageClosed")
			shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(
				UfgUndoLine.shownFor(main, withKey = true) + 1_000L))
			settle { count() == 1 }
			assertEquals("$how: the offer ran out and the alarm stayed", 1, count())
			assertEquals("$how: the other alarm went", ids[0], runBlocking { dao.getAllAlarms().single().id })

			// The deleted alarm stored again, for the next size
			ids[1] = runBlocking { dao.insert(alarm(7, 15, EnumSet.of(Day.WEDNESDAY), "Wed", false)) }
		}
	}

	/**
	 * "Delete" on a page drawn while nothing was locked, tapped after the
	 * alarm began to ring, or after its window opened (0.5.0, gate 3): the
	 * tap is refused by the page's own check, read again; the page stays,
	 * says why, and nothing is deleted.
	 */
	@Test
	@Config(application = NacNfcAlarmClockApplication::class, shadows = [UfgNotificationShadow::class])
	fun deleteOnAPageDrawnBeforeTheAlarmRangIsRefused()
	{
		val app = storeAlarms(alarm(6, 30, EnumSet.allOf(Day::class.java), "Work", true))
		val dao = NacAlarmDatabase.getInstance(app).alarmDao()
		val store = StayUpStore(app)
		val id = runBlocking { dao.getAllAlarms().single().id }

		viewport = Viewport.STANDARD
		RuntimeEnvironment.setQualifiers(viewport.qualifiers("notnight"))

		// Gate 3's check, point 4: the tap waits for the refusal itself, the
		// lock's word to the person, which comes only once the page has read
		// the alarm and the lock again; not for a fixed time
		fun tapDelete(page: Activity)
		{
			val key = page.findViewById<View>(R.id.ufg_alarm_delete)

			assertTrue("Delete unavailable before the lock", key.isEnabled)
			ShadowToast.reset()
			assertTrue("Delete's tap not handled", key.performClick())
			settle { ShadowToast.shownToastCount() > 0 }
			assertEquals(app.getString(R.string.ufg_alarm_ringing), ShadowToast.getTextOfLatestToast())
		}

		val beforeRing = open(UfgAlarmActivity::class.java, UfgAlarmActivity.intent(app, id))
		val beforeWindow = open(UfgAlarmActivity::class.java, UfgAlarmActivity.intent(app, id))

		try
		{
			StayUp.isRinging = true
			StayUp.ringingAlarmId = id
			tapDelete(beforeRing)
			assertFalse("Delete went through while the alarm rang", beforeRing.isFinishing)
		}
		finally
		{
			StayUp.isRinging = false
			StayUp.ringingAlarmId = 0
		}

		val opened = Date().time - 60_000L

		try
		{
			store.window = StayUpWindow(openedAt = opened, deadline = opened + 20 * 60_000L, alarmId = id)
			tapDelete(beforeWindow)
			assertFalse("Delete went through while its window was open", beforeWindow.isFinishing)
		}
		finally
		{
			store.window = StayUpWindow()
		}

		assertEquals(listOf(id), runBlocking { dao.getAllAlarms().map { it.id } })
	}

	/**
	 * The guide opened by "Show the guide again" on Settings, Settings having
	 * been opened from the main screen, the inside code's page or the habits
	 * page (0.5.0, gate 3, finding 15): Settings and the guide end, the guide
	 * starts nothing, so no main screen is started, and the page under
	 * Settings, the same one, not made again, is what returns. The simulated
	 * phone keeps no back stack: which screen Android then brings to the
	 * front is not seen here, only that nothing is started over the one under.
	 */
	@Test
	@Config(application = NacNfcAlarmClockApplication::class, shadows = [UfgNotificationShadow::class])
	fun theGuideFromSettingsReturnsToThePageUnderSettingsAndStartsNoMain()
	{
		val app = storeAlarms(alarm(6, 30, EnumSet.allOf(Day::class.java), "Work", true))
		val inside = madeCode(StayUpSlot.INSIDE, "Bathroom mirror")

		assertEquals(null, UfgCodes.pair(app, StayUpSlot.INSIDE, StayUpLogic.hash(inside), inside))
		viewport = Viewport.STANDARD
		RuntimeEnvironment.setQualifiers(viewport.qualifiers("notnight"))

		val routes = listOf(
			Triple(Robolectric.buildActivity(UfgMainActivity::class.java), R.id.ufg_main_settings, "the main screen"),
			Triple(Robolectric.buildActivity(UfgCodeActivity::class.java, UfgCodeActivity.intent(app, StayUpSlot.INSIDE)),
				R.id.ufg_code_wait_row, "the inside code's page"),
			Triple(Robolectric.buildActivity(UfgHabitsActivity::class.java), R.id.ufg_habits_stays_row, "the habits page"))

		for ((under, row, what) in routes)
		{
			val page = under.setup().get()

			settle()

			while (shadowOf(app).nextStartedActivity != null)
			{
				// What the page started as it opened is not this test's
			}

			page.findViewById<View>(row).performClick()

			val toSettings = shadowOf(app).nextStartedActivity

			assertEquals(what, UfgSettingsActivity::class.java.name, toSettings?.component?.className)
			under.pause().stop()

			val settings = Robolectric.buildActivity(UfgSettingsActivity::class.java, toSettings).setup()

			settings.get().findViewById<View>(R.id.ufg_settings_guide).performClick()

			val toGuide = shadowOf(app).nextStartedActivity

			assertEquals(what, UfgGuideActivity::class.java.name, toGuide?.component?.className)
			assertTrue("$what: Settings stayed", settings.get().isFinishing)
			settings.pause().stop().destroy()

			val guide = Robolectric.buildActivity(UfgGuideActivity::class.java, toGuide).setup()

			guide.get().findViewById<View>(R.id.ufg_guide_skip).performClick()
			settle()
			assertTrue("$what: the guide did not end", guide.get().isFinishing)
			assertEquals("$what: the guide started a screen", null, shadowOf(app).nextStartedActivity)
			guide.pause().stop().destroy()

			// What Android brings back: the page under Settings, as it was
			under.restart().start().resume()
			settle()
			assertTrue("$what: made again", under.get() === page)
			assertFalse("$what: the page under Settings went", page.isFinishing)
			assertEquals("$what: a screen was started on the return", null, shadowOf(app).nextStartedActivity)
			under.pause().stop().destroy()
		}
	}

	/** Store these alarms, as the screens test does, with the phone set up to allow them. */
	private fun storeAlarms(vararg alarms: NacAlarm): Application
	{
		val app = RuntimeEnvironment.getApplication() as Application
		val notifications = app.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

		SystemClock.setCurrentTimeMillis(Date().time)
		shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS, Manifest.permission.CAMERA)
		ShadowSettings.setCanDrawOverlays(true)
		ShadowAlarmManager.setCanScheduleExactAlarms(true)
		shadowOf(notifications).setNotificationsEnabled(true)
		UfgNotificationShadow.allowed = true

		val dao = NacAlarmDatabase.getInstance(app).alarmDao()

		runBlocking {
			for (alarm in alarms)
			{
				alarm.id = dao.insert(alarm)
			}
		}

		return app
	}

	/** A moment on Wed 9 Dec 2026, in the zone the tests started in. */
	private fun onWednesday(hour: Int, minute: Int, second: Int = 0): Long = Calendar.getInstance(zoneKept).apply {
		clear()
		set(2026, Calendar.DECEMBER, 9, hour, minute, second)
	}.timeInMillis

	/** The time receivers the main screen left registered, as the phone keeps them. */
	private fun timeReceivers(app: Application): Int =
		listOf(Intent.ACTION_TIME_TICK, Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED)
			.sumOf { shadowOf(app).getReceiversForIntent(Intent(it)).size }

	/**
	 * The main door keeps the time (0.5.0, 4D; plan 9.8): started, the main
	 * screen registers its time receiver and shows the time now with the next
	 * alarm; the tick, a change of the time and of the zone each redraw the
	 * door's words and nothing else (the alarm rows are the same views); AM
	 * stays where it stood within the hour; the door speaks one sentence, not
	 * as a live region; stopped, no receiver is left; started again, the time
	 * is the time now.
	 */
	@Test
	@Config(application = NacNfcAlarmClockApplication::class, shadows = [UfgNotificationShadow::class])
	fun theMainDoorKeepsTheTime()
	{
		val app = storeAlarms(alarm(18, 30, EnumSet.allOf(Day::class.java), "Evening", true))
		var clock = onWednesday(10, 48, 30)

		UfgMainClock.now = { clock }
		viewport = Viewport.STANDARD
		RuntimeEnvironment.setQualifiers(viewport.qualifiers("notnight"))

		val others = timeReceivers(app)
		val controller = Robolectric.buildActivity(UfgMainActivity::class.java).setup()
		val main = controller.get()
		val list = main.findViewById<LinearLayout>(R.id.ufg_main_alarms)

		settle { list.childCount == 1 }
		insets(main)
		measure(main)

		val door = main.findViewById<UfgDoorView>(R.id.ufg_door)
		val row = main.findViewById<UfgTimeRow>(R.id.ufg_main_time_row)
		val time = main.findViewById<TextView>(R.id.ufg_main_time)
		val ampm = main.findViewById<TextView>(R.id.ufg_main_ampm)
		val label = main.findViewById<TextView>(R.id.ufg_main_next_label)
		val foot = main.findViewById<TextView>(R.id.ufg_main_next_in)
		val alarmRow = list.getChildAt(0)
		val nbsp = "\u00a0"

		fun shown() = "${time.text} ${ampm.text}"
		fun tick(action: String)
		{
			main.timeReceiver.onReceive(main, Intent(action))
			settle()
			measure(main)
		}

		assertEquals("10:48 AM", shown())
		assertEquals(app.getString(R.string.ufg_next_alarm), label.text.toString())
		assertEquals("in 7${nbsp}h 42${nbsp}min", foot.text.toString())
		assertEquals(app.getString(R.string.ufg_now_next_in, ufgTime(main, clock), "in 7${nbsp}h 42${nbsp}min"),
			door.contentDescription)

		// One sentence, from the door: the time and the lines are not read apart,
		// nor as a heading, and a new minute is not read out
		assertEquals(View.IMPORTANT_FOR_ACCESSIBILITY_YES, door.importantForAccessibility)
		assertEquals(View.IMPORTANT_FOR_ACCESSIBILITY_NO, row.importantForAccessibility)
		assertFalse(ViewCompat.isAccessibilityHeading(row))
		assertEquals(View.IMPORTANT_FOR_ACCESSIBILITY_NO, label.importantForAccessibility)
		assertEquals(View.IMPORTANT_FOR_ACCESSIBILITY_NO, foot.importantForAccessibility)
		assertEquals(View.ACCESSIBILITY_LIVE_REGION_NONE, door.accessibilityLiveRegion)
		assertEquals(View.ACCESSIBILITY_LIVE_REGION_NONE, row.accessibilityLiveRegion)

		// Registered while started
		assertTrue(main.timeReceiverOn)
		assertEquals(others + 3, timeReceivers(app))

		// A minute later, by the tick: the time and the line, not the rows; AM
		// where it stood
		val ampmAt = ampm.left

		clock = onWednesday(10, 49, 0)
		tick(Intent.ACTION_TIME_TICK)
		assertEquals("10:49 AM", shown())
		assertEquals("in 7${nbsp}h 41${nbsp}min", foot.text.toString())
		assertTrue("the alarm rows were drawn again", list.getChildAt(0) === alarmRow)
		assertEquals(ampmAt, ampm.left)

		// The time set, and the zone changed
		clock = onWednesday(11, 5, 0)
		tick(Intent.ACTION_TIME_CHANGED)
		assertEquals("11:05 AM", shown())
		assertEquals("in 7${nbsp}h 25${nbsp}min", foot.text.toString())

		val other = TimeZone.getTimeZone(if (zoneKept.rawOffset == 9 * 3_600_000) "UTC" else "Asia/Tokyo")

		TimeZone.setDefault(other)
		tick(Intent.ACTION_TIMEZONE_CHANGED)
		assertEquals(ufgTimeParts(main, clock, other).first, time.text.toString())
		assertTrue(time.text.toString() != "11:05")
		TimeZone.setDefault(zoneKept)
		tick(Intent.ACTION_TIMEZONE_CHANGED)
		assertEquals("11:05 AM", shown())

		// Stopped: no receiver is left. Started again: the time now
		controller.pause().stop()
		assertFalse(main.timeReceiverOn)
		assertEquals(others, timeReceivers(app))
		clock = onWednesday(12, 24, 0)
		controller.restart().resume()
		settle()
		measure(main)
		assertEquals("12:24 PM", shown())
		assertEquals("in 6${nbsp}h 6${nbsp}min", foot.text.toString())
		assertEquals(others + 3, timeReceivers(app))
		controller.pause().stop().destroy()
		assertEquals(others, timeReceivers(app))
	}

	/**
	 * Every minute of the hours 10 and 12 on a 12-hour clock (0.5.0, plan
	 * 10.8), at normal text and at 200%: the main door's time and its AM or PM
	 * stand on one line, whole, AM or PM where it stood all hour, and their
	 * ink keeps clear of the pull: above its top, or 8 dp short of it.
	 */
	@Test
	@Config(application = NacNfcAlarmClockApplication::class, shadows = [UfgNotificationShadow::class])
	fun theMainDoorsTimeKeepsClearOfThePullAllHour()
	{
		storeAlarms(alarm(6, 30, EnumSet.allOf(Day::class.java), "Work", true))

		var clock = onWednesday(10, 0)

		UfgMainClock.now = { clock }

		for (scale in listOf(1f, 2f))
		{
			viewport = Viewport.STANDARD
			RuntimeEnvironment.setQualifiers(viewport.qualifiers("notnight"))
			RuntimeEnvironment.setFontScale(scale)

			val main = open(UfgMainActivity::class.java) {
				it.findViewById<LinearLayout>(R.id.ufg_main_alarms).childCount == 1
			}
			val root = main.window.decorView
			val density = main.resources.displayMetrics.density
			val door = main.findViewById<UfgDoorView>(R.id.ufg_door)
			val time = main.findViewById<TextView>(R.id.ufg_main_time)
			val ampm = main.findViewById<TextView>(R.id.ufg_main_ampm)

			insets(main)

			/** Where [view]'s ink ends across the screen, and where its foot is, in px. */
			fun ink(view: TextView): Pair<Int, Int>
			{
				val bounds = android.graphics.Rect()
				val text = view.text.toString()

				view.paint.getTextBounds(text, 0, text.length, bounds)

				val x = leftIn(view, root) + view.compoundPaddingLeft + view.layout.getPrimaryHorizontal(0)

				return (x + bounds.right).toInt() to (topIn(view, root) + view.baseline + bounds.bottom)
			}

			for (hour in listOf(10, 12))
			{
				var ampmAt: Int? = null

				for (minute in 0 until 60)
				{
					clock = onWednesday(hour, minute)
					main.timeReceiver.onReceive(main, Intent(Intent.ACTION_TIME_TICK))
					measure(main)

					val name = "${time.text} ${ampm.text} at ${scale * 100}%"
					val pullTop = topIn(door, root) + door.pullSpan.start
					val pullLeft = leftIn(door, root) + door.pullStart

					assertEquals(String.format(Locale.ROOT, "%d:%02d", hour, minute), time.text.toString())
					assertTrue("$name: the time is cut", time.paint.measureText(time.text.toString()) <= time.width)
					assertTrue("$name: not on one line", ampm.left >= time.right)
					assertEquals("$name: AM or PM moved within the hour", ampmAt ?: ampm.left, ampm.left)
					ampmAt = ampm.left

					for (view in listOf(time, ampm))
					{
						val (end, foot) = ink(view)

						assertTrue("$name: \"${view.text}\" ends at $end px, its foot at $foot px, against the pull at " +
							"$pullLeft px from $pullTop px", (foot <= pullTop) || (end <= pullLeft - 8 * density))
					}
				}

				println("theMainDoorsTimeKeepsClearOfThePullAllHour: hour $hour at ${scale * 100}%, AM or PM at " +
					"${ampmAt!! / density} dp, the time at ${time.textSize / main.resources.displayMetrics.scaledDensity} sp")
			}
		}
	}

	/** A code made in the app for [slot], as the screens test makes them. */
	private fun madeCode(slot: StayUpSlot, subtitle: String): String =
		StayUpLogic.payload(subtitle, StayUpLogic.kindLine(slot, if (slot == StayUpSlot.INSIDE) "K7M2" else "P4T9"))

	/** A window opened five minutes ago, of twenty. */
	private fun windowOpenNow(): StayUpWindow
	{
		val opened = Date().time - 5 * 60_000L

		return StayUpWindow(openedAt = opened, deadline = opened + 20 * 60_000L)
	}

	/**
	 * Settings' typing wait is checked again at the moment of writing (0.5.0,
	 * plan 10.7 and 9.8, M8): on a page drawn while it could be changed, "+"
	 * changes nothing once an alarm rings, once a window opens, or once the
	 * inside code is gone, though the page was drawn before. Once none holds,
	 * it changes the wait.
	 */
	@Test
	@Config(application = NacNfcAlarmClockApplication::class, shadows = [UfgNotificationShadow::class])
	fun theTypingWaitIsCheckedAgainWhenWritten()
	{
		val app = storeAlarms()
		val store = StayUpStore(app)
		val inside = madeCode(StayUpSlot.INSIDE, "Bathroom mirror")
		val outside = madeCode(StayUpSlot.OUTSIDE, "Letterbox")

		assertEquals(null, UfgCodes.pair(app, StayUpSlot.INSIDE, StayUpLogic.hash(inside), inside))
		assertEquals(null, UfgCodes.pair(app, StayUpSlot.OUTSIDE, StayUpLogic.hash(outside), outside))

		val paired = store.config
		val waitAtFirst = store.typingWaitMinutes

		viewport = Viewport.STANDARD
		RuntimeEnvironment.setQualifiers(viewport.qualifiers("notnight"))

		// The key's own listener, as a tap that came before the page was drawn again
		fun plusAfter(what: String, lock: () -> Unit, unlock: () -> Unit)
		{
			val settings = open(UfgSettingsActivity::class.java)
			val more = settings.findViewById<View>(R.id.ufg_settings_wait_more)

			assertTrue("$what: \"+\" unavailable before", more.isEnabled)
			lock()
			more.callOnClick()
			settle()
			assertEquals("$what: the wait changed", waitAtFirst, store.typingWaitMinutes)
			unlock()
		}

		try
		{
			plusAfter("an alarm ringing", { StayUp.isRinging = true }, { StayUp.isRinging = false })
			plusAfter("a window open", { store.window = windowOpenNow() }, { store.window = StayUpWindow() })
			plusAfter("the inside code removed", { store.config = paired.with(StayUpSlot.INSIDE, "", "", "") },
				{ store.config = paired })
			plusAfter("the outside code gone", { store.config = paired.with(StayUpSlot.OUTSIDE, "", "", "") },
				{ store.config = paired })

			open(UfgSettingsActivity::class.java).findViewById<View>(R.id.ufg_settings_wait_more).performClick()
			settle()
			assertEquals(waitAtFirst + 1, store.typingWaitMinutes)
		}
		finally
		{
			StayUp.isRinging = false
			store.window = StayUpWindow()
		}
	}

	/**
	 * Settings draws "The morning" as things stand (0.5.0, plan 4A, 10.7 and
	 * 10.9): each stepper's end key unavailable at its end (1 and 10 min, 30
	 * min and 6 h); the typing wait locked while an alarm rings (seen on
	 * coming back to the page) or a window is open (seen at once, the page in
	 * front), the reason on the bar at the foot and the guide's row quiet,
	 * without its mark, with its line; unavailable with no inside code, its
	 * own line under it; with both, one line, the lock's. The list's time has
	 * no lock.
	 */
	@Test
	@Config(application = NacNfcAlarmClockApplication::class, shadows = [UfgNotificationShadow::class])
	fun settingsDrawsTheMorningAsThingsStand()
	{
		val app = storeAlarms()
		val store = StayUpStore(app)
		val inside = madeCode(StayUpSlot.INSIDE, "Bathroom mirror")
		val outside = madeCode(StayUpSlot.OUTSIDE, "Letterbox")

		assertEquals(null, UfgCodes.pair(app, StayUpSlot.INSIDE, StayUpLogic.hash(inside), inside))
		assertEquals(null, UfgCodes.pair(app, StayUpSlot.OUTSIDE, StayUpLogic.hash(outside), outside))

		val paired = store.config

		viewport = Viewport.STANDARD
		RuntimeEnvironment.setQualifiers(viewport.qualifiers("notnight"))

		val controller = Robolectric.buildActivity(UfgSettingsActivity::class.java).setup()
		val settings = controller.get()

		settle()

		fun shown(id: Int) = settings.findViewById<View>(id).visibility == View.VISIBLE
		fun on(id: Int) = settings.findViewById<View>(id).isEnabled
		fun again()
		{
			controller.pause().resume()
			settle()
		}

		try
		{
			// As set: open, no bar, no line under the wait
			assertTrue(on(R.id.ufg_settings_wait_less) && on(R.id.ufg_settings_wait_more))
			assertFalse(shown(R.id.ufg_settings_wait_not_yet))
			assertFalse(shown(R.id.ufg_settings_bar_column))
			assertTrue(on(R.id.ufg_settings_guide) && shown(R.id.ufg_settings_guide_mark))
			assertFalse(shown(R.id.ufg_settings_guide_locked))

			// The ends of each range
			store.typingWaitMinutes = 1
			again()
			assertEquals(listOf(false, true), listOf(on(R.id.ufg_settings_wait_less), on(R.id.ufg_settings_wait_more)))
			store.typingWaitMinutes = 10
			again()
			assertEquals(listOf(true, false), listOf(on(R.id.ufg_settings_wait_less), on(R.id.ufg_settings_wait_more)))
			store.morningMinutes = 30
			again()
			assertEquals(listOf(false, true), listOf(on(R.id.ufg_settings_list_less), on(R.id.ufg_settings_list_more)))
			store.morningMinutes = 360
			again()
			assertEquals(listOf(true, false), listOf(on(R.id.ufg_settings_list_less), on(R.id.ufg_settings_list_more)))
			assertEquals("6\u00A0h", settings.findViewById<TextView>(R.id.ufg_settings_list).text.toString())

			// An alarm rang while the page was away: locked on its return
			StayUp.isRinging = true
			again()
			assertEquals(listOf(false, false), listOf(on(R.id.ufg_settings_wait_less), on(R.id.ufg_settings_wait_more)))
			assertTrue(shown(R.id.ufg_settings_bar_column))
			assertEquals(app.getString(R.string.ufg_settings_wait_locked),
				settings.findViewById<TextView>(R.id.ufg_settings_wait_locked).text.toString())
			assertFalse(shown(R.id.ufg_settings_wait_not_yet))
			assertEquals(ufgColor(settings, R.color.ufg_quiet),
				settings.findViewById<TextView>(R.id.ufg_settings_wait).currentTextColor)
			assertFalse(on(R.id.ufg_settings_guide) || shown(R.id.ufg_settings_guide_mark))
			assertTrue(shown(R.id.ufg_settings_guide_locked))

			// The list's time is not locked: it changes, half an hour at a time
			assertTrue(on(R.id.ufg_settings_list_less))
			settings.findViewById<View>(R.id.ufg_settings_list_less).performClick()
			settle()
			assertEquals(330, store.morningMinutes)
			StayUp.isRinging = false
			again()
			assertFalse(shown(R.id.ufg_settings_bar_column))

			// A window opening with the page in front: locked at once, and open again once it closes
			store.window = windowOpenNow()
			settle()
			assertTrue(shown(R.id.ufg_settings_bar_column))
			assertFalse(on(R.id.ufg_settings_wait_more))
			store.window = StayUpWindow()
			settle()
			assertFalse(shown(R.id.ufg_settings_bar_column))
			assertTrue(on(R.id.ufg_settings_wait_less))

			// No inside code: unavailable, its line under it, no bar
			store.config = paired.with(StayUpSlot.INSIDE, "", "", "")
			again()
			assertFalse(on(R.id.ufg_settings_wait_less) || on(R.id.ufg_settings_wait_more))
			assertTrue(shown(R.id.ufg_settings_wait_not_yet))
			assertEquals(app.getString(R.string.ufg_settings_wait_no_inside),
				settings.findViewById<TextView>(R.id.ufg_settings_wait_not_yet).text.toString())
			assertFalse(shown(R.id.ufg_settings_bar_column))

			// An inside code and no outside code: the same, with a line of its own (0.5.0, part B)
			store.config = paired.with(StayUpSlot.OUTSIDE, "", "", "")
			again()
			assertFalse(on(R.id.ufg_settings_wait_less) || on(R.id.ufg_settings_wait_more))
			assertTrue(shown(R.id.ufg_settings_wait_not_yet))
			assertEquals(app.getString(R.string.ufg_settings_wait_no_outside),
				settings.findViewById<TextView>(R.id.ufg_settings_wait_not_yet).text.toString())
			assertFalse(shown(R.id.ufg_settings_bar_column))
			store.config = paired.with(StayUpSlot.INSIDE, "", "", "")

			// No inside code and an alarm ringing: one line, the lock's
			StayUp.isRinging = true
			again()
			assertFalse(shown(R.id.ufg_settings_wait_not_yet))
			assertTrue(shown(R.id.ufg_settings_bar_column))
		}
		finally
		{
			StayUp.isRinging = false
			store.window = StayUpWindow()
		}
	}

	/**
	 * "Show the guide again" on Settings (0.5.0, plan 9.2, 10.7 and 11.6): it
	 * opens the guide and Settings goes; the guide so opened ends on the
	 * screen under Settings (it starts nothing; the first run's guide brings
	 * the main screen back), and so too when Settings was opened by the row
	 * on the inside code's page. A ring that began after the page was drawn
	 * is still checked at the press: nothing opens, and the line says why.
	 */
	@Test
	@Config(application = NacNfcAlarmClockApplication::class, shadows = [UfgNotificationShadow::class])
	fun theGuideRowOpensTheGuideWhichEndsUnderSettings()
	{
		val app = storeAlarms()
		val store = StayUpStore(app)
		val inside = madeCode(StayUpSlot.INSIDE, "Bathroom mirror")

		assertEquals(null, UfgCodes.pair(app, StayUpSlot.INSIDE, StayUpLogic.hash(inside), inside))
		viewport = Viewport.STANDARD
		RuntimeEnvironment.setQualifiers(viewport.qualifiers("notnight"))

		// Settings from the main screen's key, then from the inside code's row
		val fromKey = Intent(app, UfgSettingsActivity::class.java)
		val code = open(UfgCodeActivity::class.java, UfgCodeActivity.intent(app, StayUpSlot.INSIDE))

		code.findViewById<View>(R.id.ufg_code_wait_row).performClick()

		val fromRow = shadowOf(code).nextStartedActivity

		for (opened in listOf(fromKey, fromRow))
		{
			val settings = open(UfgSettingsActivity::class.java, opened)

			settings.findViewById<View>(R.id.ufg_settings_guide).performClick()

			val guideIntent = shadowOf(settings).nextStartedActivity

			assertEquals(UfgGuideActivity::class.java.name, guideIntent.component?.className)
			assertTrue("Settings stayed", settings.isFinishing)

			val guide = open(UfgGuideActivity::class.java, guideIntent)

			guide.findViewById<View>(R.id.ufg_guide_skip).performClick()
			settle()
			assertTrue("the guide did not end", guide.isFinishing)
			assertEquals("the guide brought a screen back over the one under Settings", null,
				shadowOf(guide).nextStartedActivity)
		}

		// The first run's guide ends on the main screen, brought back
		val first = open(UfgGuideActivity::class.java, UfgGuideActivity.intent(app))

		first.findViewById<View>(R.id.ufg_guide_skip).performClick()
		settle()

		val main = shadowOf(first).nextStartedActivity

		assertEquals(UfgMainActivity::class.java.name, main.component?.className)
		assertTrue((main.flags and Intent.FLAG_ACTIVITY_CLEAR_TOP) != 0)

		// Drawn before a ring began, pressed during it
		val settings = open(UfgSettingsActivity::class.java)

		try
		{
			StayUp.isRinging = true
			settings.findViewById<View>(R.id.ufg_settings_guide).performClick()
			settle()
			assertEquals(null, shadowOf(settings).nextStartedActivity)
			assertFalse(settings.isFinishing)
			assertEquals(View.VISIBLE, settings.findViewById<View>(R.id.ufg_settings_guide_locked).visibility)
			assertFalse(settings.findViewById<View>(R.id.ufg_settings_guide).isEnabled)
		}
		finally
		{
			StayUp.isRinging = false
			store.window = StayUpWindow()
		}
	}

	/**
	 * Where a setting moved to Settings, a row stands in its place and opens
	 * Settings (0.5.0, plan 4A, 10.7): on the inside code's page while paired,
	 * in the locked and "had" forms too (and not on the outside code's page,
	 * nor with the inside code unpaired); on the habits page.
	 */
	@Test
	@Config(application = NacNfcAlarmClockApplication::class, shadows = [UfgNotificationShadow::class])
	fun theRowsWhereTheSettingsStoodOpenSettings()
	{
		val app = storeAlarms()
		val store = StayUpStore(app)
		val inside = madeCode(StayUpSlot.INSIDE, "Bathroom mirror")
		val outside = madeCode(StayUpSlot.OUTSIDE, "Letterbox")

		assertEquals(null, UfgCodes.pair(app, StayUpSlot.INSIDE, StayUpLogic.hash(inside), inside))
		assertEquals(null, UfgCodes.pair(app, StayUpSlot.OUTSIDE, StayUpLogic.hash(outside), outside))

		val paired = store.config

		viewport = Viewport.STANDARD
		RuntimeEnvironment.setQualifiers(viewport.qualifiers("notnight"))

		fun insideRow(): View = open(UfgCodeActivity::class.java, UfgCodeActivity.intent(app, StayUpSlot.INSIDE))
			.findViewById(R.id.ufg_code_wait_row)

		fun opensSettings(page: Activity, row: View, what: String)
		{
			assertEquals("$what: the row is not shown", View.VISIBLE, row.visibility)
			assertTrue("$what: the row is unavailable", row.isEnabled)
			row.performClick()
			assertEquals(what, UfgSettingsActivity::class.java.name, shadowOf(page).nextStartedActivity?.component?.className)
		}

		val code = open(UfgCodeActivity::class.java, UfgCodeActivity.intent(app, StayUpSlot.INSIDE))

		opensSettings(code, code.findViewById(R.id.ufg_code_wait_row), "the inside code")

		try
		{
			store.window = windowOpenNow()

			val locked = open(UfgCodeActivity::class.java, UfgCodeActivity.intent(app, StayUpSlot.INSIDE))

			opensSettings(locked, locked.findViewById(R.id.ufg_code_wait_row), "the inside code, locked")
		}
		finally
		{
			store.window = StayUpWindow()
		}

		store.config = paired.with(StayUpSlot.INSIDE, StayUpLogic.hash("5000112637922"), "Kitchen cupboard", "")
		assertEquals("a code the person had", View.VISIBLE, insideRow().visibility)
		store.config = paired.with(StayUpSlot.INSIDE, "", "", "")
		assertEquals("no inside code", View.GONE, insideRow().visibility)
		store.config = paired
		assertEquals("the outside code", View.GONE,
			open(UfgCodeActivity::class.java, UfgCodeActivity.intent(app, StayUpSlot.OUTSIDE))
				.findViewById<View>(R.id.ufg_code_wait_row).visibility)

		val habits = open(UfgHabitsActivity::class.java)

		opensSettings(habits, habits.findViewById(R.id.ufg_habits_stays_row), "the habits page")
	}

	/**
	 * Back from pairing a code, the guide's next step says so at its head
	 * (0.5.0, plan 4F, 10.7 and 11.6), for both of its launchers: "The inside
	 * code is paired." on step 3, with the guide made again while it was away
	 * (what it left for is kept); the line survives a turn; "The outside code
	 * is paired." on step 4 after a scan; gone once the step is left, back or
	 * on. Not said for a code found paired already, nor on a step reached by
	 * "Skip this step".
	 */
	@Test
	@Config(application = NacNfcAlarmClockApplication::class, shadows = [UfgNotificationShadow::class])
	fun theGuideSaysAPairingMadeFromItOnTheNextStep()
	{
		val app = storeAlarms()
		val store = StayUpStore(app)
		val inside = madeCode(StayUpSlot.INSIDE, "Bathroom mirror")
		val outside = madeCode(StayUpSlot.OUTSIDE, "Letterbox")
		val unpaired = store.config

		viewport = Viewport.STANDARD
		RuntimeEnvironment.setQualifiers(viewport.qualifiers("notnight"))

		for (fromSettings in listOf(false, true))
		{
			store.config = unpaired

			val how = if (fromSettings) "from Settings" else "the first run"
			val controller = Robolectric.buildActivity(UfgGuideActivity::class.java,
				UfgGuideActivity.intent(app, fromSettings = fromSettings)).setup()
			var guide = controller.get()

			fun count() = guide.findViewById<TextView>(R.id.ufg_guide_count).text.toString()
			fun line() = guide.findViewById<TextView>(R.id.ufg_guide_paired_now)
			fun titleGap() = (guide.findViewById<View>(R.id.ufg_guide_title).layoutParams as ViewGroup.MarginLayoutParams)
				.topMargin / guide.resources.displayMetrics.density

			settle()
			call(guide, "showStep", 2)

			// Left for the maker; made again meanwhile; the code paired there
			guide.findViewById<View>(R.id.ufg_guide_key).performClick()

			val make = shadowOf(guide).nextStartedActivityForResult

			assertEquals(UfgMakeCodeActivity::class.java.name, make.intent.component?.className)
			controller.recreate()
			guide = controller.get()
			assertEquals(null, UfgCodes.pair(app, StayUpSlot.INSIDE, StayUpLogic.hash(inside), inside))
			guide.activityResultRegistry.dispatchResult(make.requestCode, Activity.RESULT_OK, Intent())
			settle()
			assertEquals(how, "3 of 4", count())
			assertEquals(how, View.VISIBLE, line().visibility)
			assertEquals(how, "The inside code is paired.", line().text.toString())
			assertEquals(how, 12f, titleGap())

			// A turn keeps it
			controller.recreate()
			guide = controller.get()
			settle()
			assertEquals(how, "3 of 4", count())
			assertEquals("$how, turned", "The inside code is paired.", line().text.toString())
			assertEquals("$how, turned", View.VISIBLE, line().visibility)

			// Left for the scanner, which pairs the outside code
			guide.findViewById<View>(R.id.ufg_guide_scan).performClick()

			val scan = shadowOf(guide).nextStartedActivityForResult

			guide.activityResultRegistry.dispatchResult(scan.requestCode, Activity.RESULT_OK, Intent()
				.putExtra(StayUpScanActivity.EXTRA_HASH, StayUpLogic.hash(outside))
				.putExtra(StayUpScanActivity.EXTRA_TEXT, outside)
				.putExtra(StayUpScanActivity.EXTRA_MODE, StayUpScanActivity.MODE_PAIR))
			settle()
			assertEquals(how, "4 of 4", count())
			assertEquals(how, "The outside code is paired.", line().text.toString())

			// Gone once the step is left: back, and on again with "Next"
			guide.onBackPressedDispatcher.onBackPressed()
			settle()
			assertEquals(how, "3 of 4", count())
			assertEquals("$how, back", View.GONE, line().visibility)
			assertEquals("$how, back", 16f, titleGap())
			guide.findViewById<View>(R.id.ufg_guide_key).performClick()
			settle()
			assertEquals(how, "4 of 4", count())
			assertEquals("$how, on", View.GONE, line().visibility)
		}

		// A code found paired already on return says nothing
		store.config = unpaired
		assertEquals(null, UfgCodes.pair(app, StayUpSlot.INSIDE, StayUpLogic.hash(inside), inside))

		val again = guide(2)

		again.javaClass.getDeclaredMethod("scan").apply { isAccessible = true }.invoke(again)

		val found = shadowOf(again).nextStartedActivityForResult

		again.activityResultRegistry.dispatchResult(found.requestCode, Activity.RESULT_OK, Intent())
		settle()
		assertEquals("3 of 4", again.findViewById<TextView>(R.id.ufg_guide_count).text.toString())
		assertEquals("paired already", View.GONE, again.findViewById<View>(R.id.ufg_guide_paired_now).visibility)

		// A step reached by "Skip this step" says nothing
		store.config = unpaired

		val skipped = guide(2)

		skipped.findViewById<View>(R.id.ufg_guide_skip).performClick()
		settle()
		assertEquals("3 of 4", skipped.findViewById<TextView>(R.id.ufg_guide_count).text.toString())
		assertEquals("skipped", View.GONE, skipped.findViewById<View>(R.id.ufg_guide_paired_now).visibility)
	}

	/**
	 * The main screen's fourth key opens Settings (0.5.0), and its back key, or
	 * the phone's own back, returns to the main screen.
	 */
	@Test
	@Config(application = NacNfcAlarmClockApplication::class, shadows = [UfgNotificationShadow::class])
	fun theFourthKeyOpensSettings()
	{
		storeAlarms(alarm(6, 30, EnumSet.allOf(Day::class.java), "Work", true))
		viewport = Viewport.STANDARD
		RuntimeEnvironment.setQualifiers(viewport.qualifiers("notnight"))

		val main = open(UfgMainActivity::class.java)
		val keys = main.findViewById<LinearLayout>(R.id.ufg_main_links)

		assertEquals(listOf("Diary", "Morning plan", "Settings", "About"),
			(0 until keys.childCount).map { (keys.getChildAt(it) as TextView).text.toString() })

		// 0.5.0, run 1b: each on one line beside the door, as drawn, though
		// each key is 8 dp wider on each side for its press shade
		insets(main)
		measure(main)
		assertEquals(listOf(1, 1, 1, 1), (0 until keys.childCount).map { (keys.getChildAt(it) as TextView).lineCount })

		main.findViewById<View>(R.id.ufg_main_settings).performClick()

		val opened = shadowOf(main).nextStartedActivity

		assertEquals(UfgSettingsActivity::class.java.name, opened.component?.className)

		val settings = open(UfgSettingsActivity::class.java, opened)

		assertEquals("Up for Good", settings.findViewById<TextView>(R.id.ufg_settings_back).text.toString())
		assertEquals("Settings", settings.findViewById<TextView>(R.id.ufg_settings_title).text.toString())
		settings.findViewById<View>(R.id.ufg_settings_back).performClick()
		assertTrue("the back key did not return", settings.isFinishing)

		val again = open(UfgSettingsActivity::class.java, opened)

		(again as AppCompatActivity).onBackPressedDispatcher.onBackPressed()
		assertTrue("the phone's back did not return", again.isFinishing)
		assertFalse("the main screen is gone", main.isFinishing)

		// The house's pages at the end of the scroll at 200%: four rows, the same four
		RuntimeEnvironment.setFontScale(2f)

		val large = open(UfgMainActivity::class.java)
		val end = large.findViewById<LinearLayout>(R.id.ufg_main_links_end)

		assertEquals(View.VISIBLE, end.visibility)
		assertEquals(View.GONE, large.findViewById<View>(R.id.ufg_main_links).visibility)
		assertEquals(listOf("Diary", "Morning plan", "Settings", "About"),
			(0 until end.childCount).map { (end.getChildAt(it) as TextView).text.toString() })
	}

}

/**
 * The ink of a large time as drawn in place, against the ink its glyphs
 * should draw (0.5.0, run 1a: the first figure of "08:45" was cut flat at
 * its left on the owner's phone, 20 December 2026).
 *
 * - **Drawn:** the screen drawn twice over the time's place, once as it is
 *   and once with the time's text made transparent; where the two differ is
 *   the ink that reached the screen, after every clip on the way.
 * - **Should be there:** the same text drawn alone on a bitmap that clips
 *   nothing, with a copy of the view's own paint (font, size, letter spacing,
 *   features), at the view's own origin and baseline, where the layout
 *   draws its first letter (its alignment and any margin at the start).
 *
 * A pixel of the glyphs' own is one the unclipped mask covers by half or
 * more ([SOLID]); it is lost when the two frames differ there by less than
 * [DRAWN] of 255 in every channel. Pixels under half covered are left out:
 * they are the antialiased edge, where a sub-pixel difference in where the
 * edge falls could show as a difference of a few levels. `getTextBounds`
 * gives the ink box only to describe where the ink stands, never as the
 * pass mark.
 */
internal object UfgInk
{

	/** A mask pixel covered at least this much (of 255) is the glyphs' own ink. */
	const val SOLID = 128

	/**
	 * Drawn ink differs from the frame without the text by at least this
	 * much (of 255) in some channel. Large text holds 3 to 1 against its
	 * ground, so a pixel at least half covered differs by far more.
	 */
	const val DRAWN = 8

	/**
	 * What was found for one text, in pixels across [root]: how many of the
	 * glyphs' own pixels there are and how many were lost, the columns the
	 * lost ones stand in, where the ink should start and where it was drawn
	 * from, and the ink box's left by `getTextBounds` (geometry only). A
	 * column is -1 where there is none.
	 */
	data class Result(val solid: Int, val lost: Int, val lostFrom: Int, val lostTo: Int, val shouldStart: Int,
		val drawnStart: Int, val boundsLeft: Int, val drawnEnd: Int = -1, val drawnTop: Int = -1,
		val drawnBottom: Int = -1)
	{
		val whole: Boolean
			get() = lost == 0
	}

	/** Measure [text], laid out and shown in [root], which is drawn at (0, 0). */
	fun measure(text: TextView, root: View): Result
	{
		val layout = requireNotNull(text.layout) { "\"${text.text}\" is not laid out" }

		require(layout.lineCount == 1) { "\"${text.text}\" stands on ${layout.lineCount} lines" }

		val left = leftIn(text, root)
		val top = topIn(text, root)
		val reach = ceil(text.textSize.toDouble()).toInt()
		val region = android.graphics.Rect(left - reach, top - reach, left + text.width + reach,
			top + text.height + reach)

		require(region.intersect(0, 0, root.width, root.height)) { "\"${text.text}\" is outside the screen" }

		val drawn = frame(root, region)
		val colors = text.textColors

		text.setTextColor(Color.TRANSPARENT)

		val bare = try
		{
			frame(root, region)
		}
		finally
		{
			text.setTextColor(colors)
		}

		val shown = text.text.toString()
		// Where the layout draws the first letter: its alignment and any
		// margin at the text's start (0.5.0, run 1a: AM's), which
		// `getLineLeft` leaves out; the same as it where there is none
		val x = left + text.compoundPaddingLeft - text.scrollX + layout.getPrimaryHorizontal(0)
		val baseline = (top + text.baseline).toFloat()
		val paint = android.text.TextPaint(text.paint).apply {
			color = Color.BLACK
			shader = null
			clearShadowLayer()
		}
		val mask = Bitmap.createBitmap(region.width(), region.height(), Bitmap.Config.ARGB_8888)

		Canvas(mask).apply {
			translate(-region.left.toFloat(), -region.top.toFloat())
			drawText(shown, x, baseline, paint)
		}

		val bounds = android.graphics.Rect()

		paint.getTextBounds(shown, 0, shown.length, bounds)

		val w = region.width()
		val h = region.height()
		val a = IntArray(w * h).also { drawn.getPixels(it, 0, w, 0, 0, w, h) }
		val b = IntArray(w * h).also { bare.getPixels(it, 0, w, 0, 0, w, h) }
		val m = IntArray(w * h).also { mask.getPixels(it, 0, w, 0, 0, w, h) }
		var solid = 0
		var lost = 0
		var lostFrom = Int.MAX_VALUE
		var lostTo = -1
		var shouldStart = Int.MAX_VALUE
		var drawnStart = Int.MAX_VALUE

		// 0.5.0, run 1b: the drawn ink's last column, and its first and last
		// rows, as run 1a measured the overflow (section 8 of its report)
		var drawnEnd = -1
		var drawnTop = Int.MAX_VALUE
		var drawnBottom = -1

		for (i in 0 until w * h)
		{
			val column = region.left + i % w
			val ink = Color.alpha(m[i])
			val difference = maxOf(abs(Color.red(a[i]) - Color.red(b[i])), abs(Color.green(a[i]) - Color.green(b[i])),
				abs(Color.blue(a[i]) - Color.blue(b[i])))

			if (ink > 0) shouldStart = min(shouldStart, column)
			if (difference >= DRAWN) drawnStart = min(drawnStart, column)

			if (difference >= DRAWN)
			{
				val row = region.top + i / w

				drawnEnd = max(drawnEnd, column)
				drawnTop = min(drawnTop, row)
				drawnBottom = max(drawnBottom, row)
			}

			if (ink >= SOLID)
			{
				solid++

				if (difference < DRAWN)
				{
					lost++
					lostFrom = min(lostFrom, column)
					lostTo = max(lostTo, column)
				}
			}
		}

		val none = { c: Int -> if (c == Int.MAX_VALUE) -1 else c }

		return Result(solid, lost, none(lostFrom), lostTo, none(shouldStart), none(drawnStart),
			(x + bounds.left).toInt(), drawnEnd, none(drawnTop), drawnBottom)
	}

	/** [root] drawn over [region] alone, as the pictures are drawn. */
	private fun frame(root: View, region: android.graphics.Rect): Bitmap
	{
		val bitmap = Bitmap.createBitmap(region.width(), region.height(), Bitmap.Config.ARGB_8888)

		Canvas(bitmap).apply {
			translate(-region.left.toFloat(), -region.top.toFloat())
			clipRect(region)
			root.draw(this)
		}

		return bitmap
	}

	/** Where a view's left edge stands in [root], as laid out and scrolled. */
	fun leftIn(view: View, root: View): Int
	{
		var left = 0
		var at = view

		while (at !== root)
		{
			val parent = at.parent as View

			left += at.left - parent.scrollX
			at = parent
		}

		return left
	}

	/** Where a view's top stands in [root], as laid out and scrolled. */
	fun topIn(view: View, root: View): Int
	{
		var top = 0
		var at = view

		while (at !== root)
		{
			val parent = at.parent as View

			top += at.top - parent.scrollY
			at = parent
		}

		return top
	}

}
