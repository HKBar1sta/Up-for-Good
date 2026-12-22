/*
 * Up for Good 0.4.0, part B (review of the turned screens, L1): the typing
 * prompt's sheet, turned with the keyboard up, settles: laid out again with
 * nothing changed, it asks for no layout and moves nothing.
 * Added in 2026 to a fork of NFC Alarm Clock. GPL-3.0-or-later.
 */
package com.nfcalarmclock.stayup

import android.view.View
import android.view.ViewGroup
import android.widget.ScrollView
import android.widget.TextView
import com.nfcalarmclock.R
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

/**
 * The sheet as a phone turned on its side, 800 by 360 dp, shows it with the
 * keyboard up: 156 dp are left for it (the status bar 24, the keyboard 180,
 * assumed), so its keys stand beside its words. A frame that finds nothing
 * changed must leave the sheet as it is.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = android.app.Application::class)
class UfgTypingSheetTest
{

	/** What the sheet shows, to compare one frame with the next. */
	private data class Frame(
		val places: List<List<Int>>,
		val shown: List<Int>,
		val texts: List<String>,
		val scrolledTo: Int,
		val beside: Boolean)

	private class Opened(val sheet: UfgTypingSheetLayout, val wide: Int, val high: Int)
	{
		fun scroll(): ScrollView = sheet.findViewById(R.id.ufg_typing_scroll)
	}

	/** The sheet, filled as the app fills it, measured and laid out once in 156 dp, on a phone [screenDp] wide with 48 dp of keys at its side. */
	private fun open(screenDp: Int = 800): Opened
	{
		RuntimeEnvironment.setQualifiers("w${screenDp}dp-h360dp-land-xhdpi")

		val activity = Robolectric.buildActivity(UfgBareActivity::class.java).setup().get()
		val density = activity.resources.displayMetrics.density
		val sheet = activity.layoutInflater.inflate(R.layout.ufg_typing_sheet, null) as UfgTypingSheetLayout

		sheet.findViewById<TextView>(R.id.ufg_typing_title).setText(R.string.ufg_type_title)
		sheet.findViewById<TextView>(R.id.ufg_typing_lead).setText(R.string.ufg_type_lead)
		sheet.findViewById<TextView>(R.id.ufg_typing_sentence).text = "silver honey yellow daisy eleven"
		sheet.findViewById<TextView>(R.id.ufg_typing_after).setText(R.string.ufg_type_after)
		sheet.findViewById<TextView>(R.id.ufg_typing_after_end).setText(R.string.ufg_type_after)
		sheet.findViewById<TextView>(R.id.ufg_typing_label).setText(R.string.ufg_type_field)
		sheet.findViewById<TextView>(R.id.ufg_typing_state).setText(R.string.ufg_typed_words_wait)
		sheet.findViewById<TextView>(R.id.ufg_typing_confirm).setText(R.string.ufg_ring_stop_confirm)

		val opened = Opened(sheet, ((screenDp - 48) * density).toInt(), (156 * density).toInt())

		lay(opened)
		assertTrue("the keys stand beside the words", sheet.beside)
		return opened
	}

	private fun measure(opened: Opened)
	{
		opened.sheet.measure(View.MeasureSpec.makeMeasureSpec(opened.wide, View.MeasureSpec.EXACTLY),
			View.MeasureSpec.makeMeasureSpec(opened.high, View.MeasureSpec.AT_MOST))
	}

	private fun lay(opened: Opened)
	{
		measure(opened)
		opened.sheet.layout(0, 0, opened.sheet.measuredWidth, opened.sheet.measuredHeight)
	}

	/** The sheet as it is laid out, once its first requests are met, as frames would settle it. */
	private fun settled(opened: Opened)
	{
		repeat(5) {
			if (opened.sheet.isLayoutRequested)
			{
				lay(opened)
			}
		}
	}

	private fun views(view: View): List<View> =
		listOf(view) + ((view as? ViewGroup)?.let { group -> (0 until group.childCount).flatMap { views(group.getChildAt(it)) } }
			?: emptyList())

	private fun frame(opened: Opened): Frame
	{
		val all = views(opened.sheet)

		return Frame(
			places = all.map { listOf(it.left, it.top, it.right, it.bottom) },
			shown = all.map { it.visibility },
			texts = all.filterIsInstance<TextView>().map { it.text.toString() },
			scrolledTo = opened.scroll().scrollY,
			beside = opened.sheet.beside)
	}

	/** The frame after the first one, when the sheet is asked to be laid out again and nothing has changed. */
	private fun again(opened: Opened)
	{
		opened.sheet.forceLayout()
		measure(opened)
	}

	@Test
	fun aSheetLaidOutAgainWithNothingChangedAsksForNoLayout()
	{
		val opened = open()

		settled(opened)

		val before = frame(opened)

		again(opened)

		// A view that is gone is never laid out, so its flag stays; it asks nothing of the sheet
		val asking = views(opened.sheet).filter { (it !== opened.sheet) && it.isLayoutRequested && (it.visibility != View.GONE) }
			.map { it.javaClass.simpleName + "#" + (if (it.id > 0) it.resources.getResourceEntryName(it.id) else "-") }

		assertTrue("the sheet's own measure asked for layout of: $asking", asking.isEmpty())
		opened.sheet.layout(0, 0, opened.sheet.measuredWidth, opened.sheet.measuredHeight)
		assertFalse("the sheet asks for layout after being laid out",
			views(opened.sheet).any { it.isLayoutRequested && (it.visibility != View.GONE) })
		assertEquals(before, frame(opened))
	}

	@Test
	fun aPersonsOwnScrollIsKeptOnceTheSheetIsSettled()
	{
		val opened = open()

		settled(opened)

		val scroll = opened.scroll()
		val room = scroll.getChildAt(0).height - scroll.height

		assertTrue("the words scroll", room > 0)

		val own = if (scroll.scrollY > 0) 0 else room

		scroll.scrollTo(0, own)
		again(opened)
		opened.sheet.layout(0, 0, opened.sheet.measuredWidth, opened.sheet.measuredHeight)
		assertEquals(own, scroll.scrollY)
	}

	/**
	 * 0.5.0, part B: the line that shows how far the words are scrolled stands
	 * 12 dp clear of the keys beside them. It is drawn inside the scroll's own
	 * padding, at its end.
	 */
	@Test
	fun theScrollsLineStandsClearOfTheKeys()
	{
		for (screenDp in listOf(640, 720, 800))
		{
			val opened = open(screenDp)

			settled(opened)

			val density = opened.sheet.resources.displayMetrics.density
			val scroll = opened.scroll()
			val keys = opened.sheet.findViewById<View>(R.id.ufg_typing_keys)
			val clear = (keys.left - (scroll.right - scroll.paddingRight)) / density

			println("theScrollsLineStandsClearOfTheKeys: $clear dp at $screenDp dp")
			assertTrue("the words do not scroll at $screenDp dp", scroll.getChildAt(0).height > scroll.height)
			assertTrue("$clear dp between the line and the keys at $screenDp dp", clear >= 12f)
		}
	}

}
