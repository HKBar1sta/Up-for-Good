/*
 * Up for Good: the two-code "stay-up window".
 * Added in 2026 to a fork of NFC Alarm Clock. GPL-3.0-or-later.
 */
package com.nfcalarmclock.stayup

import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.util.AttributeSet
import android.view.View
import android.widget.EditText
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import com.nfcalarmclock.R

/**
 * The time left, drawn as a ruler: twenty ticks that fill in from the left.
 */
class StayUpRulerView @JvmOverloads constructor(
	context: Context,
	attrs: AttributeSet? = null
) : View(context, attrs)
{

	private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
		color = 0xFF1E2547.toInt()
		strokeCap = Paint.Cap.BUTT
	}

	/** Share of the window used, 0 to 1. */
	var fraction: Float = 0f
		set(value)
		{
			field = value.coerceIn(0f, 1f)
			invalidate()
		}

	override fun onDraw(canvas: Canvas)
	{
		super.onDraw(canvas)

		val density = resources.displayMetrics.density
		val left = paddingLeft + density
		val right = width - paddingRight - density
		val bottom = height - paddingBottom.toFloat()
		val full = bottom - paddingTop
		val used = (fraction * TICKS).toInt()

		for (i in 0 until TICKS)
		{
			val x = left + (right - left) * i / (TICKS - 1)
			val isUsed = i <= used
			val isLong = (i % 5 == 0)
			val top = bottom - if (isLong) full else full * 0.6f

			paint.strokeWidth = density * if (isUsed) 3f else 1.5f
			paint.alpha = if (isUsed) 255 else 115
			canvas.drawLine(x, top, x, bottom, paint)
		}

		// The base line
		paint.strokeWidth = density * 1.5f
		paint.alpha = 115
		canvas.drawLine(left, bottom - density, right, bottom - density, paint)
	}

	companion object
	{
		private const val TICKS = 20
	}

}

/**
 * Set a stamp box to "stamped" or "empty".
 *
 * @param box The TextView that is the stamp.
 * @param stamped Whether it has been earned.
 * @param onDark Whether the box sits on the dark alarm screen.
 */
fun setStamp(box: TextView, stamped: Boolean, label: String, onDark: Boolean = false)
{
	box.text = label

	if (stamped)
	{
		box.setBackgroundResource(R.drawable.ufg_stamp_filled)
		box.setTextColor(0xFFDE9A12.toInt())
		box.rotation = -4f
	}
	else
	{
		box.setBackgroundResource(if (onDark) R.drawable.ufg_stamp_empty_dark else R.drawable.ufg_stamp_empty)
		box.setTextColor(if (onDark) 0xFFA9B0CF.toInt() else 0xFF5A6185.toInt())
		box.rotation = 0f
	}
}

/**
 * Ask the person to type the sentence before "not today" counts.
 *
 * There is no penalty: the morning is written in the diary as "Not today".
 */
fun showNotTodayDialog(
	activity: Activity,
	title: Int = R.string.ufg_not_today,
	message: Int = R.string.ufg_not_today_message,
	onConfirmed: () -> Unit)
{
	val sentence = activity.getString(R.string.ufg_not_today_sentence)
	val pad = (20 * activity.resources.displayMetrics.density).toInt()
	val input = EditText(activity).apply {
		inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
		hint = sentence
	}
	val holder = android.widget.FrameLayout(activity).apply {
		setPadding(pad, pad / 2, pad, 0)
		addView(input)
	}

	val dialog = AlertDialog.Builder(activity)
		.setTitle(title)
		.setMessage(activity.getString(message, sentence))
		.setView(holder)
		.setPositiveButton(R.string.ufg_not_today_confirm, null)
		.setNegativeButton(R.string.ufg_not_today_back, null)
		.create()

	dialog.setOnShowListener {
		val button = dialog.getButton(AlertDialog.BUTTON_POSITIVE)

		button.isEnabled = false
		button.setOnClickListener {
			if (StayUpLogic.sentenceMatches(input.text.toString(), sentence))
			{
				dialog.dismiss()
				onConfirmed()
			}
		}

		input.addTextChangedListener(object : TextWatcher
		{
			override fun afterTextChanged(s: Editable?)
			{
				button.isEnabled = StayUpLogic.sentenceMatches(s?.toString() ?: "", sentence)
			}

			override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
			override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
		})
	}

	dialog.show()
}
