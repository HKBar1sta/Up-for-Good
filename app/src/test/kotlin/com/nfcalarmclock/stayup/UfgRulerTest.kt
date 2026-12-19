/*
 * Up for Good 0.4.0, push review: the stay-up window's ruler draws at any
 * width, even one narrower than its "Now" mark (a narrow window turned on
 * its side, or split screen), where it used to throw while drawing.
 * Added in 2026 to a fork of NFC Alarm Clock. GPL-3.0-or-later.
 */
package com.nfcalarmclock.stayup

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = android.app.Application::class)
class UfgRulerTest
{

	/** The ruler laid out [widthDp] wide and drawn, at a window's start, middle and after its deadline. */
	private fun draw(widthDp: Int)
	{
		val activity = Robolectric.buildActivity(UfgBareActivity::class.java).setup().get()
		val density = activity.resources.displayMetrics.density
		val ruler = UfgRulerView(activity)
		val opened = 1_700_000_000_000L - 1_700_000_000_000L % 60_000L
		val deadline = opened + 20 * 60_000L

		for (now in listOf(opened, opened + 10 * 60_000L, deadline + 60_000L))
		{
			ruler.show(opened, deadline, now)
			ruler.measure(View.MeasureSpec.makeMeasureSpec((widthDp * density).toInt(), View.MeasureSpec.EXACTLY),
				View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
			ruler.layout(0, 0, ruler.measuredWidth, ruler.measuredHeight)

			val bitmap = Bitmap.createBitmap(ruler.measuredWidth.coerceAtLeast(1), ruler.measuredHeight,
				Bitmap.Config.ARGB_8888)

			ruler.draw(Canvas(bitmap))
		}
	}

	@Test
	fun drawsNarrowerThanItsMark()
	{
		draw(40)
	}

	@Test
	fun drawsAtAnUsualWidth()
	{
		draw(312)
	}

}
