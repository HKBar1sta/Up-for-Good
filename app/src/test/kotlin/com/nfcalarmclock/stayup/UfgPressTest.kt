/*
 * Up for Good 0.5.0: the press shade's state, and the shaft it reads in dark.
 * Added in 2026 to a fork of NFC Alarm Clock. GPL-3.0-or-later.
 */
package com.nfcalarmclock.stayup

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.RectF
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import com.nfcalarmclock.R
import kotlin.math.abs
import kotlin.math.roundToInt
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = android.app.Application::class)
class UfgPressTest
{

	@After
	fun forget()
	{
		RuntimeEnvironment.setQualifiers("w360dp-h800dp-notnight-xhdpi")
	}

	/** The row's own state lights its shade: enabled, and pressed or focused. */
	@Test
	fun theRowsOwnStateLightsItsShade()
	{
		val shade = UfgPressDrawable()
		val enabled = android.R.attr.state_enabled

		shade.state = intArrayOf(enabled, android.R.attr.state_pressed)
		assertTrue("pressed", shade.isLit)
		shade.state = intArrayOf(enabled, android.R.attr.state_focused)
		assertTrue("focused by a keyboard", shade.isLit)
		shade.state = intArrayOf(enabled)
		assertFalse("let go", shade.isLit)
		shade.state = intArrayOf(android.R.attr.state_pressed)
		assertFalse("pressed while unavailable", shade.isLit)
		shade.state = intArrayOf(android.R.attr.state_focused)
		assertFalse("focused while unavailable", shade.isLit)
	}

	/**
	 * The shaft as the press shade reads it in dark is the shaft as drawn: 0
	 * above the floor line, past its end and in a room with no door; strongest
	 * under the door, falling off toward us; its edges spreading with depth,
	 * so that a place beside the door is off it near the floor line and on it
	 * further down; and weaker with the door open than shut.
	 */
	@Test
	fun theShaftIsReadWhereItIsDrawn()
	{
		RuntimeEnvironment.setQualifiers("w360dp-h800dp-night-xhdpi")

		val context = RuntimeEnvironment.getApplication()
		val dp = context.resources.displayMetrics.density
		val room = UfgRoomDrawable(context)
		val width = (360 * dp).roundToInt()
		val height = (800 * dp).roundToInt()

		// The main screen's door: 24 to 224 dp across, its floor line at 240
		val door = RectF(24 * dp, 0f, 224 * dp, 240 * dp)
		val floor = 240 * dp

		fun at(x: Float, below: Float) = room.shaftAt(x * dp, floor + below * dp)

		room.prepare(width, height, door, 0f, 0)

		assertEquals("above the floor line", 0f, at(124f, -8f), 0f)
		assertTrue("under the door: ${at(124f, 40f)}", at(124f, 40f) > 0.4f)
		assertTrue("falling off toward us", at(124f, 240f) < at(124f, 40f))
		assertEquals("past the shaft's end (380 dp)", 0f, at(124f, 400f), 0f)
		assertEquals("beside the door near the floor line", 0f, at(0f, 4f), 0f)
		assertTrue("beside the door further down: ${at(0f, 300f)}", at(0f, 300f) > 0f)

		val shut = at(124f, 120f)

		room.prepare(width, height, door, 2f, 0)
		assertTrue("open, weaker than shut", at(124f, 120f) < shut)

		room.prepare(width, height, null, 0f, 0)
		assertEquals("a room with no door", 0f, at(124f, 40f), 0f)
		room.prepareSide(width, height)
		assertEquals("a page with no door", 0f, at(124f, 40f), 0f)
	}

	/**
	 * In dark a row's shade follows the shaft under it, and is sampled again
	 * when the door's state changes, as the room's light does; with no door,
	 * it is flat, the quiet tone at 12%. A column hosts the shade and draws it
	 * beyond the row, 16 dp past its start.
	 */
	@Test
	fun theShadeIsTonedAgainWhenTheDoorChanges()
	{
		RuntimeEnvironment.setQualifiers("w360dp-h800dp-night-xhdpi")

		val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
		val dp = activity.resources.displayMetrics.density
		val px = { value: Int -> (value * dp).roundToInt() }
		val room = UfgRoomLayout(activity)
		val column = UfgColumnLayout(activity).apply {
			orientation = LinearLayout.VERTICAL
			setPadding(px(24), 0, px(24), 0)
		}
		val door = UfgDoorView(activity).apply { id = R.id.ufg_door }
		val row = View(activity).apply { isClickable = true }

		column.addView(door, LinearLayout.LayoutParams(px(202), px(240)))
		column.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, px(64)).apply {
			topMargin = px(16)
		})
		room.addView(column, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
			ViewGroup.LayoutParams.MATCH_PARENT))
		activity.setContentView(room)
		ufgPressRow(row)

		fun layOut()
		{
			val decor = activity.window.decorView

			decor.measure(View.MeasureSpec.makeMeasureSpec(px(360), View.MeasureSpec.EXACTLY),
				View.MeasureSpec.makeMeasureSpec(px(800), View.MeasureSpec.EXACTLY))
			decor.layout(0, 0, px(360), px(800))
		}

		// The shade's colour drawn by the column, without the room: under
		// the door's middle, where the shaft is, or 12 dp from the screen's
		// edge, in the column's padding beyond the row
		fun shade(x: Int = px(124)): Int
		{
			val bitmap = Bitmap.createBitmap(column.width, column.height, Bitmap.Config.ARGB_8888)

			column.draw(Canvas(bitmap))
			return bitmap.getPixel(x, row.top + row.height / 2)
		}

		// Within a few steps a channel, as read back unpremultiplied
		fun near(a: Int, b: Int) = listOf(24, 16, 8, 0).all { abs(((a shr it) and 0xFF) - ((b shr it) and 0xFF)) <= 10 }

		val quiet = ufgColor(activity, R.color.ufg_press)

		layOut()
		row.isPressed = true

		val shut = shade()

		assertTrue("no shade drawn", Color.alpha(shut) > 0)

		// Under the door the shade is the wall's tone on the shaft, from the
		// first layout on: the room's light, prepared after the column, is
		// told to it in the same pass
		assertFalse("the shade under the door is flat (${Integer.toHexString(shut)})", near(shut, quiet))
		assertTrue("no shade beyond the row, 12 dp from the edge", Color.alpha(shade(px(12))) > 0)
		assertEquals("a shade 8 dp from the edge, not 4", 0, Color.alpha(shade(px(4))))

		door.opening = 2f
		layOut()

		val open = shade()

		assertFalse("the shade was not sampled again when the door opened", near(open, shut))
		assertFalse("the shade under the open door is flat", near(open, quiet))

		door.visibility = View.GONE
		layOut()

		val flat = shade()

		assertEquals("no door: the quiet tone at 12%", 0.12f * 255, Color.alpha(flat).toFloat(), 1.5f)
		assertTrue("no door: the quiet tone at 12% (${Integer.toHexString(flat)})", near(flat, quiet))

		row.isPressed = false
		assertEquals("let go, no shade", 0, Color.alpha(shade()))
	}

	/**
	 * On an alarm's row the shade ends where the switch's area starts, and
	 * is fully rounded (DESIGN.md, "A row pressed"): the switch's area,
	 * 64 dp of the row's 80, counts as the row's height. At 200%, where the
	 * switch stands on the first line with the row's other lines under it,
	 * the shade runs the row's full width below the switch's area.
	 */
	@Test
	fun theShadeKeepsClearOfTheSwitch()
	{
		val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
		val dp = activity.resources.displayMetrics.density
		val px = { value: Int -> (value * dp).roundToInt() }

		/** A column holding one row, the row pressed, drawn: [large] the 200% row. */
		fun drawn(large: Boolean): Bitmap
		{
			val column = UfgColumnLayout(activity).apply {
				orientation = LinearLayout.VERTICAL
				setPadding(px(24), 0, px(24), 0)
			}
			val line = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
			val switch = View(activity).apply { isClickable = true }
			val row = LinearLayout(activity).apply {
				orientation = LinearLayout.VERTICAL
				setPadding(0, px(8), 0, px(8))
				isClickable = true
			}

			line.addView(View(activity), LinearLayout.LayoutParams(0, px(64), 1f))
			line.addView(switch, LinearLayout.LayoutParams(px(52), px(64)))
			row.addView(line, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, px(64)))

			if (large)
			{
				row.addView(View(activity), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, px(80)))
			}

			column.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
				ViewGroup.LayoutParams.WRAP_CONTENT))
			ufgPressRow(row, switchArea = switch)
			column.measure(View.MeasureSpec.makeMeasureSpec(px(360), View.MeasureSpec.EXACTLY),
				View.MeasureSpec.makeMeasureSpec(px(400), View.MeasureSpec.EXACTLY))
			column.layout(0, 0, px(360), px(400))
			row.isPressed = true

			return Bitmap.createBitmap(px(360), px(400), Bitmap.Config.ARGB_8888).also { column.draw(Canvas(it)) }
		}

		fun shaded(bitmap: Bitmap, x: Int, y: Int) = Color.alpha(bitmap.getPixel(px(x), px(y))) > 0

		// The row: 24 to 336 dp across, 0 to 80 down; its switch's area 284 to 336
		val row = drawn(large = false)

		assertTrue("no shade on the row", shaded(row, 140, 40))
		assertTrue("no shade just short of the switch's area", shaded(row, 282, 40))
		assertFalse("the shade over the switch's area", shaded(row, 300, 40))
		assertFalse("the shade under the switch's area", shaded(row, 310, 74))
		assertFalse("the shade not rounded at its corner", shaded(row, 10, 6))
		assertTrue("the shade not 8 dp from the edge", shaded(row, 9, 40))
		assertFalse("the shade nearer the edge than 8 dp", shaded(row, 7, 40))
		assertFalse("the shade not 4 dp short of the row's top", shaded(row, 140, 3))

		// At 200%: the row 160 dp, its switch's area on the first line
		val large = drawn(large = true)

		assertFalse("the shade over the switch's area at 200%", shaded(large, 310, 40))
		assertTrue("no shade under the switch's area at 200%", shaded(large, 310, 120))
		assertTrue("no shade under the words at 200%", shaded(large, 140, 120))
	}

}
