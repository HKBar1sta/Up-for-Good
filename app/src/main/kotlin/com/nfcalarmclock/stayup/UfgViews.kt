/*
 * Up for Good: the drawn controls of the screens, and a few helpers.
 * Added in 2026 to a fork of NFC Alarm Clock. GPL-3.0-or-later.
 */
package com.nfcalarmclock.stayup

import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.util.AttributeSet
import android.view.View
import android.view.accessibility.AccessibilityEvent
import android.widget.Checkable
import android.widget.EditText
import android.widget.FrameLayout
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.core.content.res.ResourcesCompat
import com.nfcalarmclock.R
import java.util.Date

/**
 * A drawn tick-box. On is shown in the text colour, not in blue.
 *
 * The box is 22dp; the view around it can be as large as the finger needs.
 */
class UfgTickBox @JvmOverloads constructor(
	context: Context,
	attrs: AttributeSet? = null
) : View(context, attrs), Checkable
{

	private val density = resources.displayMetrics.density
	private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
	private val rect = RectF()
	private val tick = Path()
	private var checked = false

	/** Drawn fainter: the box states something and is not there to be tapped. */
	var isQuiet: Boolean = false
		set(value)
		{
			field = value
			invalidate()
		}

	override fun isChecked(): Boolean = checked

	override fun setChecked(value: Boolean)
	{
		if (checked != value)
		{
			checked = value
			invalidate()
			sendAccessibilityEvent(AccessibilityEvent.TYPE_VIEW_CLICKED)
		}
	}

	override fun toggle()
	{
		isChecked = !checked
	}

	override fun getAccessibilityClassName(): CharSequence = android.widget.CheckBox::class.java.name

	override fun onInitializeAccessibilityNodeInfo(info: android.view.accessibility.AccessibilityNodeInfo)
	{
		super.onInitializeAccessibilityNodeInfo(info)
		info.isCheckable = true
		info.isChecked = checked
	}

	override fun onDraw(canvas: Canvas)
	{
		super.onDraw(canvas)

		val size = 22 * density
		val left = (width - size) / 2f
		val top = (height - size) / 2f
		val radius = 5 * density

		rect.set(left, top, left + size, top + size)

		if (checked)
		{
			paint.style = Paint.Style.FILL
			paint.color = ContextCompat.getColor(context, if (isQuiet) R.color.ufg_quiet else R.color.ufg_text)
			canvas.drawRoundRect(rect, radius, radius, paint)

			tick.reset()
			tick.moveTo(left + size * 0.22f, top + size * 0.52f)
			tick.lineTo(left + size * 0.42f, top + size * 0.72f)
			tick.lineTo(left + size * 0.80f, top + size * 0.30f)

			paint.style = Paint.Style.STROKE
			paint.strokeWidth = 2 * density
			paint.strokeCap = Paint.Cap.ROUND
			paint.strokeJoin = Paint.Join.ROUND
			paint.color = ContextCompat.getColor(context, R.color.ufg_ground)
			canvas.drawPath(tick, paint)
		}
		else
		{
			val inset = 0.75f * density

			rect.inset(inset, inset)
			paint.style = Paint.Style.STROKE
			paint.strokeWidth = 1.5f * density
			paint.color = ContextCompat.getColor(context, R.color.ufg_ctl)
			canvas.drawRoundRect(rect, radius, radius, paint)
		}
	}

}

/**
 * The mark beside a code: three corner squares of a QR code when one is
 * paired, a dashed square when none is.
 */
class UfgGlyphView @JvmOverloads constructor(
	context: Context,
	attrs: AttributeSet? = null
) : View(context, attrs)
{

	private val density = resources.displayMetrics.density
	private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

	var isPaired: Boolean = false
		set(value)
		{
			field = value
			invalidate()
		}

	override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int)
	{
		val size = (22 * density).toInt()

		setMeasuredDimension(size, size)
	}

	override fun onDraw(canvas: Canvas)
	{
		super.onDraw(canvas)

		val d = density

		if (!isPaired)
		{
			paint.style = Paint.Style.STROKE
			paint.strokeWidth = 1.5f * d
			paint.color = ContextCompat.getColor(context, R.color.ufg_ctl)
			paint.pathEffect = DashPathEffect(floatArrayOf(3 * d, 3 * d), 0f)
			canvas.drawRoundRect(0.75f * d, 0.75f * d, 21.25f * d, 21.25f * d, 3 * d, 3 * d, paint)
			paint.pathEffect = null
			return
		}

		paint.color = ContextCompat.getColor(context, R.color.ufg_text)

		for ((dx, dy) in listOf(0f to 0f, 13f to 0f, 0f to 13f))
		{
			paint.style = Paint.Style.STROKE
			paint.strokeWidth = 1.5f * d
			canvas.drawRect((dx + 0.75f) * d, (dy + 0.75f) * d, (dx + 8.25f) * d, (dy + 8.25f) * d, paint)
			paint.style = Paint.Style.FILL
			canvas.drawRect((dx + 3f) * d, (dy + 3f) * d, (dx + 6f) * d, (dy + 6f) * d, paint)
		}

		paint.style = Paint.Style.FILL
		canvas.drawRect(13 * d, 13 * d, 17 * d, 17 * d, paint)
		canvas.drawRect(18 * d, 18 * d, 22 * d, 22 * d, paint)
	}

}

/**
 * The stay-up window as a ruler: one tick a twentieth, the part that has
 * passed in the text colour, and a blue mark with the time for "now".
 */
class UfgRulerView @JvmOverloads constructor(
	context: Context,
	attrs: AttributeSet? = null
) : View(context, attrs)
{

	private val density = resources.displayMetrics.density
	private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
	private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
		textAlign = Paint.Align.CENTER
		textSize = 12 * resources.displayMetrics.scaledDensity
		typeface = ResourcesCompat.getFont(context, R.font.ufg_sans)
		isFakeBoldText = true
		fontFeatureSettings = "tnum"
	}
	private val pill = RectF()

	/** Share of the window used, 0 to 1. */
	var fraction: Float = 0f
		set(value)
		{
			field = value.coerceIn(0f, 1f)
			invalidate()
		}

	/** The time now, as it is written on the mark. */
	var nowLabel: String = ""
		set(value)
		{
			field = value
			invalidate()
		}

	override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int)
	{
		setMeasuredDimension(
			getDefaultSize(suggestedMinimumWidth, widthMeasureSpec),
			(58 * density).toInt())
	}

	override fun onDraw(canvas: Canvas)
	{
		super.onDraw(canvas)

		val d = density
		val pillHalf = maxOf(24 * d, textPaint.measureText(nowLabel) / 2 + 8 * d)
		val left = 0.5f * d
		val right = width - 0.5f * d
		val base = height - 1f * d
		val used = Math.round(fraction * TICKS)
		val text = ContextCompat.getColor(context, R.color.ufg_text)
		val ctl = ContextCompat.getColor(context, R.color.ufg_ctl)
		val mark = ContextCompat.getColor(context, R.color.ufg_mark)

		paint.style = Paint.Style.STROKE
		paint.strokeWidth = 1 * d

		for (i in 0..TICKS)
		{
			val x = left + (right - left) * i / TICKS

			paint.color = if (i <= used) text else ctl
			canvas.drawLine(x, base, x, base - (if (i % 5 == 0) 16 else 9) * d, paint)
		}

		paint.color = ContextCompat.getColor(context, R.color.ufg_line)
		canvas.drawLine(left, base, right, base, paint)

		// Now
		val x = left + (right - left) * fraction
		val pillX = x.coerceIn(pillHalf, width - pillHalf)

		paint.color = mark
		paint.strokeWidth = 2 * d
		canvas.drawLine(x, base, x, base - 30 * d, paint)

		if (nowLabel.isNotEmpty())
		{
			paint.style = Paint.Style.FILL
			pill.set(pillX - pillHalf, base - 52 * d, pillX + pillHalf, base - 30 * d)
			canvas.drawRoundRect(pill, 8 * d, 8 * d, paint)
			textPaint.color = ContextCompat.getColor(context, R.color.ufg_onmark)
			canvas.drawText(nowLabel, pillX, base - 36.5f * d, textPaint)
		}
	}

	companion object
	{
		private const val TICKS = 20
	}

}

/**
 * A time of day as the phone writes it (12 or 24 hours).
 */
fun ufgTime(context: Context, millis: Long): String
{
	return android.text.format.DateFormat.getTimeFormat(context).format(Date(millis))
}

/**
 * A time of day from an hour and a minute.
 */
fun ufgTime(context: Context, hour: Int, minute: Int): String
{
	val cal = java.util.Calendar.getInstance()

	cal.set(java.util.Calendar.HOUR_OF_DAY, hour)
	cal.set(java.util.Calendar.MINUTE, minute)
	return ufgTime(context, cal.timeInMillis)
}

/**
 * Ask the person to type a sentence before something counts.
 */
fun showSentenceDialog(
	activity: Activity,
	title: Int,
	message: Int,
	sentenceId: Int,
	confirm: Int,
	onConfirmed: () -> Unit)
{
	showSentenceDialog(activity, title, message, activity.getString(sentenceId), confirm, onConfirmed)
}

/**
 * Ask the person to type a few words that are different every time.
 */
fun showWordsDialog(
	activity: Activity,
	title: Int,
	message: Int,
	confirm: Int,
	onConfirmed: () -> Unit)
{
	showSentenceDialog(activity, title, message, StayUpLogic.freshWords(), confirm, onConfirmed,
		showAsHint = false)
}

fun showSentenceDialog(
	activity: Activity,
	title: Int,
	message: Int,
	sentence: String,
	confirm: Int,
	onConfirmed: () -> Unit,
	showAsHint: Boolean = true)
{
	val pad = (20 * activity.resources.displayMetrics.density).toInt()
	val input = EditText(activity).apply {
		inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
		hint = if (showAsHint) sentence else activity.getString(R.string.ufg_type_field)

		// A long sentence as the hint wraps instead of being cut off. The
		// field stays one line to the keyboard: Enter adds no new line
		setHorizontallyScrolling(false)
		maxLines = 4
	}
	val holder = FrameLayout(activity).apply {
		setPadding(pad, pad / 2, pad, 0)
		addView(input)
	}

	val dialog = AlertDialog.Builder(activity)
		.setTitle(title)
		.setMessage(activity.getString(message, sentence))
		.setView(holder)
		.setPositiveButton(confirm, null)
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

	// Before Android 8.1 a dialog over the lock screen needs the flag itself
	@Suppress("deprecation")
	dialog.window?.addFlags(android.view.WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED)
	dialog.show()
}

/**
 * "Not today": no penalty, the morning is written in the diary as such.
 */
fun showNotTodayDialog(
	activity: Activity,
	title: Int = R.string.ufg_not_today,
	message: Int = R.string.ufg_not_today_message,
	onConfirmed: () -> Unit)
{
	showSentenceDialog(activity, title, message, R.string.ufg_not_today_sentence,
		R.string.ufg_not_today_confirm, onConfirmed)
}

/**
 * One of the morning's two codes as a row with a tick-box: done rows are
 * struck through, as a finished task is.
 */
fun showTickRow(row: View, done: Boolean, name: String, where: String)
{
	val nameView = row.findViewById<android.widget.TextView>(R.id.ufg_tick_name)
	val whereView = row.findViewById<android.widget.TextView>(R.id.ufg_tick_where)

	row.findViewById<UfgTickBox>(R.id.ufg_tick_box).apply {
		isQuiet = done
		isChecked = done
	}
	nameView.text = name
	nameView.paintFlags = if (done)
		nameView.paintFlags or Paint.STRIKE_THRU_TEXT_FLAG
	else
		nameView.paintFlags and Paint.STRIKE_THRU_TEXT_FLAG.inv()
	nameView.setTextColor(ContextCompat.getColor(row.context, if (done) R.color.ufg_quiet else R.color.ufg_text))
	whereView.text = where
	whereView.visibility = if (where.isBlank()) View.GONE else View.VISIBLE
	row.contentDescription = if (where.isBlank()) name else "$name, $where"
}
