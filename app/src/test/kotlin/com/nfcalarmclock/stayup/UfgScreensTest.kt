/*
 * Up for Good: pictures of the screens' layouts, drawn on a computer.
 * Added in 2026 to a fork of NFC Alarm Clock. GPL-3.0-or-later.
 */
package com.nfcalarmclock.stayup

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.view.View
import com.nfcalarmclock.R
import java.io.File
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Draws each `ufg_*` layout as it is written, in light and in dark, into
 * `app/src/test/screenshots/`. These are the empty layouts, without the
 * alarms, codes or diary a phone would fill in: they show fonts, colours and
 * spacing, not behaviour. Pictures are written only when the build is run
 * with `-Pufg.screens.record=true`.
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

}
