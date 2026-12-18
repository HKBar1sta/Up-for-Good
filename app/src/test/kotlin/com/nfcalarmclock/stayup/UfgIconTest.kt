/*
 * Up for Good: pictures of the launcher icon, drawn on a computer.
 * Added in 2026 to a fork of NFC Alarm Clock. GPL-3.0-or-later.
 */
package com.nfcalarmclock.stayup

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.RectF
import android.graphics.drawable.Drawable
import androidx.core.content.ContextCompat
import com.nfcalarmclock.R
import java.io.File
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sign
import kotlin.math.sin
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Draws the launcher icon's layers (0.4.0) the way a launcher would, without
 * a launcher: the back and front layers on a 108 unit canvas, cut by a
 * circle and by a squircle; the one-colour layer tinted on a pale ground and
 * on a dark one; and the five older-phone sizes, square and round, which are
 * also written for the mipmap folders. Into `app/src/test/screenshots/icon/`,
 * only when the build is run with `-Pufg.screens.record=true`.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = android.app.Application::class)
class UfgIconTest
{

	private val context = RuntimeEnvironment.getApplication()

	private fun layer(id: Int): Drawable
	{
		val drawable = ContextCompat.getDrawable(context, id)

		checkNotNull(drawable) { "no drawable $id" }
		return drawable.mutate()
	}

	/**
	 * Draw the layers into a square of so many pixels showing the middle 72
	 * units of the 108 (what a launcher's mask shows at most), cut by [shape].
	 */
	private fun draw(size: Int, shape: Path, layers: List<Drawable>, ground: Int? = null): Bitmap
	{
		val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
		val canvas = Canvas(bitmap)
		val unit = size / VISIBLE
		val reach = (LAYER * unit).toInt()
		val inset = ((LAYER - VISIBLE) / 2 * unit).toInt()

		canvas.clipPath(shape)
		ground?.let { canvas.drawColor(it) }

		for (drawable in layers)
		{
			drawable.setBounds(-inset, -inset, reach - inset, reach - inset)
			drawable.draw(canvas)
		}

		return bitmap
	}

	private fun circle(size: Int): Path = Path().apply {
		addCircle(size / 2f, size / 2f, size / 2f, Path.Direction.CW)
	}

	/** A superellipse, as some launchers cut icons. */
	private fun squircle(size: Int): Path
	{
		val path = Path()
		val r = size / 2f

		for (i in 0..SQUIRCLE_POINTS)
		{
			val t = 2 * Math.PI * i / SQUIRCLE_POINTS
			val c = cos(t)
			val s = sin(t)
			val x = r + r * sign(c).toFloat() * abs(c).pow(2.0 / SQUIRCLE_N).toFloat()
			val y = r + r * sign(s).toFloat() * abs(s).pow(2.0 / SQUIRCLE_N).toFloat()

			if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
		}

		path.close()
		return path
	}

	/** The older phones' square icon: the look's small rounding, with a margin of 1 in 24. */
	private fun rounded(size: Int): Path = Path().apply {
		val margin = size / LEGACY_MARGIN
		val radius = size * LEGACY_RADIUS

		addRoundRect(RectF(margin, margin, size - margin, size - margin), radius, radius, Path.Direction.CW)
	}

	/** The older phones' round icon, with the same margin. */
	private fun round(size: Int): Path = Path().apply {
		addCircle(size / 2f, size / 2f, size / 2f - size / LEGACY_MARGIN, Path.Direction.CW)
	}

	private fun write(bitmap: Bitmap, name: String)
	{
		val file = File("src/test/screenshots/icon/$name.png")

		file.parentFile?.mkdirs()
		file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
	}

	@Test
	fun drawTheIcon()
	{
		assumeTrue(System.getProperty("ufg.screens.record") == "true")

		val back = layer(R.drawable.ufg_ic_background)
		val front = layer(R.drawable.ufg_ic_foreground)

		write(draw(PICTURE, circle(PICTURE), listOf(back, front)), "adaptive-circle")
		write(draw(PICTURE, squircle(PICTURE), listOf(back, front)), "adaptive-squircle")

		// Themed icons: the system's tones, a dark mark on a pale ground and a pale one on a dark ground
		for ((name, tones) in listOf("monochrome-pale" to (PALE_GROUND to PALE_MARK),
			"monochrome-dark" to (DARK_GROUND to DARK_MARK)))
		{
			val mono = layer(R.drawable.ufg_ic_monochrome)

			mono.colorFilter = PorterDuffColorFilter(tones.second, PorterDuff.Mode.SRC_IN)
			write(draw(PICTURE, circle(PICTURE), listOf(mono), ground = tones.first), name)
		}

		// The older phones' sizes, written for the mipmap folders, and side by side
		val sheet = Bitmap.createBitmap(LEGACY.sumOf { it.second } + GAP * (LEGACY.size + 1),
			2 * LEGACY.last().second + 3 * GAP, Bitmap.Config.ARGB_8888)
		val canvas = Canvas(sheet)
		var x = GAP

		canvas.drawColor(Color.rgb(0x80, 0x80, 0x80))

		for ((folder, size) in LEGACY)
		{
			val square = draw(size, rounded(size), listOf(back, front))
			val roundOne = draw(size, round(size), listOf(back, front))

			write(square, "mipmap-$folder/ic_launcher")
			write(roundOne, "mipmap-$folder/ic_launcher_round")
			canvas.drawBitmap(square, x.toFloat(), GAP.toFloat(), Paint())
			canvas.drawBitmap(roundOne, x.toFloat(), (2 * GAP + LEGACY.last().second).toFloat(), Paint())
			x += size + GAP
		}

		write(sheet, "legacy-sizes")
	}

	companion object
	{
		/** The pictures for the owner: 432 pixels, four to the unit of 108. */
		private const val PICTURE = 432

		/** A layer is 108 units; a launcher's mask shows the middle 72 at most. */
		private const val LAYER = 108f
		private const val VISIBLE = 72f

		private const val SQUIRCLE_N = 4.0
		private const val SQUIRCLE_POINTS = 360

		private const val LEGACY_MARGIN = 24f
		private const val LEGACY_RADIUS = 4f / 48f
		private const val GAP = 16

		private val LEGACY = listOf("mdpi" to 48, "hdpi" to 72, "xhdpi" to 96, "xxhdpi" to 144, "xxxhdpi" to 192)

		// Stand-ins for a themed launcher's tones, not the app's: the system picks them
		private val PALE_GROUND = Color.rgb(0xE6, 0xE1, 0xF2)
		private val PALE_MARK = Color.rgb(0x2E, 0x28, 0x45)
		private val DARK_GROUND = Color.rgb(0x26, 0x23, 0x30)
		private val DARK_MARK = Color.rgb(0xD5, 0xCF, 0xEA)
	}

}
