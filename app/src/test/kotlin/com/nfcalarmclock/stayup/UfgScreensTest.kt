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
import android.view.View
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
import java.util.Calendar
import java.util.Date
import java.util.EnumSet
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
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
	val keyboard: Int = 0)
{

	/** Robolectric's qualifiers, in the order Android reads them. */
	fun qualifiers(night: String): String = "$size-$night-xhdpi"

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
	}

}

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
	private fun snapOver(activity: Activity, name: String, typed: String? = null)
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
		for (night in listOf("notnight" to "light", "night" to "dark"))
		{
			RuntimeEnvironment.setQualifiers(viewport.qualifiers(night.first))
			snap(guide(2), "firstrun-2-paired-${night.second}")
			snap(guide(3), "firstrun-3-${night.second}")
			snap(guide(4), "firstrun-4-${night.second}")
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
			snap(main(), "main-$mode")
			assertMainTimeFits(main())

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

			val plan = open(UfgPlanActivity::class.java)

			plan.findViewById<android.widget.EditText>(R.id.ufg_plan_wanted).setText("")
			plan.findViewById<android.widget.EditText>(R.id.ufg_plan_first_step).setText("")
			settle()
			snap(plan, "plan-empty-$mode")
			plan.finish()
			settle()
			store.config = paired
			snap(open(UfgAboutActivity::class.java), "about-top-$mode", end = "about-end-$mode")

			// A page with a field, over the keyboard; a page with a pinned bar,
			// over three buttons
			viewport = Viewport.STANDARD.copy(keyboard = 264)
			snap(open(UfgAlarmActivity::class.java, UfgAlarmActivity.intent(app, alarms[0].id)), "alarm-keys-$mode")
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
			val title = sheet.findViewById<View>(R.id.ufg_notices_title)

			assertTrue(generateSequence(title.parent) { it.parent }.any { it is NestedScrollView })
			sheet.dismiss()
			store.clearNoticesPutAway()
			snap(open(UfgCodeActivity::class.java, UfgCodeActivity.intent(app, StayUpSlot.INSIDE)), "code-locked-top-$mode",
				end = "code-locked-end-$mode")
			snap(open(UfgAlarmActivity::class.java, UfgAlarmActivity.intent(app, alarms[0].id)), "alarm-locked-$mode")

			// About's "Show the guide again" is unavailable beforehand, its
			// line saying why (0.4.0, part B)
			val about = open(UfgAboutActivity::class.java)

			assertEquals(false, about.findViewById<View>(R.id.ufg_about_guide).isEnabled)
			assertEquals(View.VISIBLE, about.findViewById<View>(R.id.ufg_about_guide_locked).visibility)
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
			StayUp.ringingSince = 0
			snap(main(), "main-200-top-$mode", end = "main-200-end-$mode")
			assertMainTimeFits(main())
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
	}

}
