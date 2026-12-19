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
import android.text.TextWatcher
import android.util.AttributeSet
import android.util.TypedValue
import android.view.View
import android.view.accessibility.AccessibilityEvent
import android.widget.Checkable
import android.widget.EditText
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.core.widget.NestedScrollView
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import androidx.core.content.res.ResourcesCompat
import com.nfcalarmclock.R
import java.util.Date

/**
 * The stay-up window as a ruler on the floor (DESIGN.md, section 2): one tick
 * a minute from the inside code to the deadline, a taller tick every five, the
 * start and end in ink under it, and a mark in the key tone, "Now" and the
 * time, with its stem down to the ticks. A still measure: it moves only when
 * the minute changes, and never by itself.
 */
class UfgRulerView @JvmOverloads constructor(
	context: Context,
	attrs: AttributeSet? = null
) : View(context, attrs)
{

	private val metrics = resources.displayMetrics
	private val paint = Paint()
	private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
		textSize = sp(12f)
		typeface = ResourcesCompat.getFont(context, R.font.ufg_sans_medium)
		letterSpacing = 0.03f
		fontFeatureSettings = "tnum"
	}
	private val pill = RectF()

	/** The window's start and deadline, and the minute now, all in milliseconds. */
	private var start = 0L
	private var end = 0L
	private var now = 0L

	/** Whole minutes gone since the window opened, and whether the deadline has passed. */
	private var gone = 0
	private var late = false
	private var startLabel = ""
	private var endLabel = ""
	private var nowLabel = ""

	/**
	 * Show the window. The mark stands at the whole minute: called more often,
	 * nothing is redrawn until the minute changes.
	 */
	fun show(openedAt: Long, deadline: Long, nowMillis: Long)
	{
		val minute = nowMillis - nowMillis % MINUTE
		val goneNow = ((nowMillis - openedAt) / MINUTE).toInt()

		if ((openedAt == start) && (deadline == end) && (minute == now) && (goneNow == gone))
		{
			return
		}

		start = openedAt
		end = deadline
		now = minute
		gone = goneNow
		late = nowMillis >= deadline
		startLabel = ufgTime(context, openedAt)
		endLabel = ufgTime(context, deadline)
		nowLabel = context.getString(R.string.ufg_ruler_now, ufgTime(context, minute))

		// What the ruler shows, in words for a screen reader (0.4.0, part B)
		contentDescription = context.getString(if (late) R.string.ufg_ruler_spoken_late else R.string.ufg_ruler_spoken,
			startLabel, ufgTime(context, minute), endLabel)
		invalidate()
	}

	private fun dp(value: Float): Float = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value, metrics)

	private fun sp(value: Float): Float = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, value, metrics)

	/** The mark's height: a label's line of 20 at the phone's text size. */
	private val pillHeight: Float
		get() = sp(20f)

	private val ticksBottom: Float
		get() = pillHeight + dp(20f)

	override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int)
	{
		val height = ticksBottom + dp(4f) + sp(16f) + dp(4f)

		setMeasuredDimension(getDefaultSize(suggestedMinimumWidth, widthMeasureSpec), Math.ceil(height.toDouble()).toInt())
	}

	override fun onDraw(canvas: Canvas)
	{
		super.onDraw(canvas)

		if (end <= start)
		{
			return
		}

		val ink = ContextCompat.getColor(context, R.color.ufg_ink)
		val stroke = dp(1.5f)
		val left = 0f
		val right = width - stroke
		val bottom = ticksBottom
		val minutes = ((end - start + MINUTE / 2) / MINUTE).toInt().coerceAtLeast(1)

		// The ticks: one a minute, a taller one every five, and the last
		paint.color = ink

		for (i in 0..minutes)
		{
			val x = left + (right - left) * i / minutes
			val tall = (i % 5 == 0) || (i == minutes)

			canvas.drawRect(x, bottom - dp(if (tall) 20f else 12f), x + stroke, bottom, paint)
		}

		// The start and the end, under them
		val labelTop = bottom + dp(4f)
		val baseline = labelTop + (sp(16f) - labelPaint.descent() - labelPaint.ascent()) / 2

		labelPaint.color = ink
		canvas.drawText(startLabel, 0f, baseline, labelPaint)
		canvas.drawText(endLabel, width - labelPaint.measureText(endLabel), baseline, labelPaint)

		// Now: the mark and its stem
		// The mark stands on the tick of the whole minutes gone
		val share = if (late) 1f else gone.coerceIn(0, minutes).toFloat() / minutes
		val x = left + (right - left) * share
		val textW = labelPaint.measureText(nowLabel)
		val pillW = textW + dp(24f)
		val pillLeft = if (share >= 1f) width - pillW else (x + stroke / 2 - pillW / 2).coerceIn(0f, width - pillW)

		paint.color = ink
		canvas.drawRect(x, pillHeight, x + stroke, bottom, paint)
		paint.color = ContextCompat.getColor(context, R.color.ufg_key)
		pill.set(pillLeft, 0f, pillLeft + pillW, pillHeight)
		canvas.drawRoundRect(pill, pillHeight / 2, pillHeight / 2, paint)
		labelPaint.color = ContextCompat.getColor(context, R.color.ufg_key_text)
		canvas.drawText(nowLabel, pillLeft + dp(12f),
			(pillHeight - labelPaint.descent() - labelPaint.ascent()) / 2, labelPaint)
	}

	companion object
	{
		private const val MINUTE = 60_000L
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
 *
 * @param lead What the sentence is for, said before it.
 * @param after A line after the sentence, or null.
 * @param typed 0.4.0: what was typed before the screen was made again.
 * @return 0.4.0: the prompt, so that the screen can keep it.
 */
fun showSentenceDialog(
	activity: Activity,
	title: Int,
	lead: Int,
	after: Int?,
	sentenceId: Int,
	confirm: Int,
	onConfirmed: () -> Unit,
	typed: String = ""): AlertDialog
{
	return showSentenceDialog(activity, title, lead, after, activity.getString(sentenceId), confirm, onConfirmed,
		typed = typed)
}

/**
 * Ask the person to type a few words that are different every time.
 *
 * @param words 0.4.0: the words to type; fresh ones unless a prompt is
 *              opened again after its screen was made again.
 * @param typed 0.4.0: what was typed before the screen was made again.
 * @return 0.4.0: the prompt, so that the screen can keep it.
 */
fun showWordsDialog(
	activity: Activity,
	title: Int,
	lead: Int,
	after: Int?,
	confirm: Int,
	words: String = StayUpLogic.freshWords(),
	typed: String = "",
	onConfirmed: () -> Unit): AlertDialog
{
	return showSentenceDialog(activity, title, lead, after, words, confirm, onConfirmed,
		isWords = true, typed = typed)
}

/**
 * The typing prompt (0.4.0: a sheet in front of the room, still an
 * AlertDialog). Its key is unavailable until what is typed matches, a line
 * under the field says so in words, and the match is checked again when the
 * key is pressed.
 *
 * @param typed 0.4.0: what was typed before the screen was made again.
 * @return 0.4.0: the prompt, so that the screen can keep it.
 */
fun showSentenceDialog(
	activity: Activity,
	title: Int,
	lead: Int,
	after: Int?,
	sentence: String,
	confirm: Int,
	onConfirmed: () -> Unit,
	isWords: Boolean = false,
	typed: String = ""): AlertDialog
{
	val view = activity.layoutInflater.inflate(R.layout.ufg_typing_sheet, null)
	val input = view.findViewById<EditText>(R.id.ufg_typing_field)
	val state = view.findViewById<TextView>(R.id.ufg_typing_state)
	val button = view.findViewById<TextView>(R.id.ufg_typing_confirm)
	val waiting = activity.getString(if (isWords) R.string.ufg_typed_words_wait else R.string.ufg_typed_sentence_wait)
	val matching = activity.getString(if (isWords) R.string.ufg_typed_words_match else R.string.ufg_typed_sentence_match)

	view.findViewById<TextView>(R.id.ufg_typing_title).setText(title)
	view.findViewById<TextView>(R.id.ufg_typing_lead).setText(lead)
	view.findViewById<TextView>(R.id.ufg_typing_sentence).text = sentence
	view.findViewById<TextView>(R.id.ufg_typing_label).setText(
		if (isWords) R.string.ufg_type_field else R.string.ufg_type_sentence_field)
	view.findViewById<TextView>(R.id.ufg_typing_after).apply {
		if (after == null) visibility = View.GONE else setText(after)
	}

	// A long sentence wraps instead of being cut off. The field stays one line
	// to the keyboard: Enter adds no new line
	input.setHorizontallyScrolling(false)
	button.setText(confirm)
	button.isEnabled = false
	state.text = waiting

	val dialog = AlertDialog.Builder(activity)
		.setView(view)
		.create()

	view.findViewById<View>(R.id.ufg_typing_back).setOnClickListener { dialog.dismiss() }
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
			val matches = StayUpLogic.sentenceMatches(s?.toString() ?: "", sentence)

			button.isEnabled = matches
			state.text = if (matches) matching else waiting
		}

		override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
		override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
	})

	// Opened again with what was typed, and the key and its line to match
	if (typed.isNotEmpty())
	{
		input.setText(typed)
		input.setSelection(input.text.length)
	}

	// In front of the room: the raised tone, square, flat, the width of the
	// screen at its foot; the keyboard's room is taken from its own window, so
	// the keys stay in view and the words above them scroll
	dialog.window?.let { window ->
		window.setBackgroundDrawable(UfgRaisedDrawable(activity))
		window.setGravity(android.view.Gravity.BOTTOM)
		window.setDimAmount(TYPING_DIM)
		@Suppress("deprecation")
		window.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
	}

	// Before Android 8.1 a dialog over the lock screen needs the flag itself
	@Suppress("deprecation")
	dialog.window?.addFlags(android.view.WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED)
	dialog.show()
	dialog.window?.setLayout(android.view.ViewGroup.LayoutParams.MATCH_PARENT,
		android.view.ViewGroup.LayoutParams.WRAP_CONTENT)

	return dialog
}

/** How far the room behind a typing prompt is dimmed (the scrim, DESIGN.md, section 3). */
private const val TYPING_DIM = 0.46f

/**
 * "Not today": no penalty, the morning is written in the diary as such.
 *
 * @param typed 0.4.0: what was typed before the screen was made again.
 * @return 0.4.0: the prompt, so that the screen can keep it.
 */
fun showNotTodayDialog(
	activity: Activity,
	title: Int = R.string.ufg_not_today,
	lead: Int = R.string.ufg_not_today_lead,
	after: Int = R.string.ufg_not_today_after,
	typed: String = "",
	onConfirmed: () -> Unit): AlertDialog
{
	return showSentenceDialog(activity, title, lead, after, R.string.ufg_not_today_sentence,
		R.string.ufg_not_today_confirm, onConfirmed, typed = typed)
}

/**
 * A sheet in front of the page (0.4.0): the raised tone, square, risen
 * whole. Its content scrolls inside it where it is taller than the screen
 * (a phone turned on its side, text at its largest; part B), and stands as
 * drawn where it fits. The raised ground and its lit top edge stay put.
 *
 * @return The sheet, and the layout's own root inside it.
 */
fun ufgSheet(activity: Activity, layout: Int): Pair<BottomSheetDialog, View>
{
	val sheet = BottomSheetDialog(activity)
	val scroll = NestedScrollView(activity).apply {
		overScrollMode = View.OVER_SCROLL_NEVER
		background = UfgRaisedDrawable(activity)
	}
	val view = activity.layoutInflater.inflate(layout, scroll, false)

	scroll.addView(view)
	sheet.setContentView(scroll)
	sheet.behavior.state = BottomSheetBehavior.STATE_EXPANDED
	sheet.behavior.skipCollapsed = true
	return sheet to view
}

/**
 * A row with its knob (0.4.0): one of the morning's codes, or a habit. The
 * ring is plain; done, it holds a tick and the words stay as they are.
 */
fun showKnobRow(row: View, done: Boolean, name: String, where: String)
{
	val nameView = row.findViewById<TextView>(R.id.ufg_knob_name)
	val whereView = row.findViewById<TextView>(R.id.ufg_knob_where)

	row.findViewById<UfgKnobView>(R.id.ufg_knob).isChecked = done
	nameView.text = name
	whereView.text = where
	whereView.visibility = if (where.isBlank()) View.GONE else View.VISIBLE
	row.contentDescription = if (where.isBlank()) name else "$name, $where"
}
