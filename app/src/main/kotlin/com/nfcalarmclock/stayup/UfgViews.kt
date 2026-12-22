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
import android.view.ViewGroup
import android.view.accessibility.AccessibilityEvent
import android.widget.Checkable
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.core.view.doOnNextLayout
import androidx.core.widget.NestedScrollView
import androidx.core.widget.doAfterTextChanged
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import androidx.core.content.res.ResourcesCompat
import com.nfcalarmclock.R
import java.util.Date
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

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
		// Up for Good 0.4.0, push review: on a ruler narrower than its mark the
		// mark stands at the left edge; coerceIn would throw on an empty range
		val pillRoom = (width - pillW).coerceAtLeast(0f)
		val pillLeft = if (share >= 1f) pillRoom else (x + stroke / 2 - pillW / 2).coerceIn(0f, pillRoom)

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
fun ufgTime(context: Context, millis: Long, zone: java.util.TimeZone? = null): String
{
	// 0.5.0: in the zone given, where one is (the main door's one clock)
	return android.text.format.DateFormat.getTimeFormat(context)
		.apply { zone?.let { timeZone = it } }
		.format(Date(millis))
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
	val view = activity.layoutInflater.inflate(R.layout.ufg_typing_sheet, null) as UfgTypingSheetLayout
	val input = view.findViewById<EditText>(R.id.ufg_typing_field)
	val state = view.findViewById<TextView>(R.id.ufg_typing_state)
	val button = view.findViewById<TextView>(R.id.ufg_typing_confirm)
	val matching = activity.getString(if (isWords) R.string.ufg_typed_words_match else R.string.ufg_typed_sentence_match)

	// The line under the field says where the key is: below it, or beside the
	// words while the keyboard is up on a phone turned on its side
	fun waiting(): String = activity.getString(when
	{
		view.beside && isWords -> R.string.ufg_typed_words_wait_beside
		view.beside -> R.string.ufg_typed_sentence_wait_beside
		isWords -> R.string.ufg_typed_words_wait
		else -> R.string.ufg_typed_sentence_wait
	})

	view.findViewById<TextView>(R.id.ufg_typing_title).setText(title)
	view.findViewById<TextView>(R.id.ufg_typing_lead).setText(lead)
	view.findViewById<TextView>(R.id.ufg_typing_sentence).text = sentence
	view.findViewById<TextView>(R.id.ufg_typing_label).setText(
		if (isWords) R.string.ufg_type_field else R.string.ufg_type_sentence_field)
	for (id in listOf(R.id.ufg_typing_after, R.id.ufg_typing_after_end))
	{
		view.findViewById<TextView>(id).apply {
			if (after == null) visibility = View.GONE else setText(after)
		}
	}

	// A long sentence wraps instead of being cut off. The field stays one line
	// to the keyboard: Enter adds no new line
	input.setHorizontallyScrolling(false)

	// Set here, not in the layout: a field of one line to the keyboard is held
	// to one line's height as it is made, and cut its second in half (0.5.0, part B)
	input.maxLines = TYPING_LINES
	button.setText(confirm)
	button.isEnabled = false
	state.text = waiting()
	view.onBeside = {
		if (!button.isEnabled)
		{
			state.text = waiting()
		}
	}

	val dialog = AlertDialog.Builder(activity)
		.setView(view)
		.create()

	// What is typed is not lost to a tap beside the prompt; Back and "Go back" close it (0.5.0, part B)
	input.doAfterTextChanged { dialog.setCanceledOnTouchOutside(it.isNullOrEmpty()) }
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
			state.text = if (matches) matching else waiting()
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
	// screen at its foot, its words centred in it; the keyboard's room is taken
	// from its own window, so the keys stay in view and the words above them
	// scroll (turned, with the keyboard up, the keys stand beside the words)
	dialog.window?.let { window ->
		window.setBackgroundDrawable(UfgRaisedDrawable(activity))
		window.setGravity(android.view.Gravity.BOTTOM)
		window.setDimAmount(ResourcesCompat.getFloat(activity.resources, R.dimen.ufg_scrim_dim))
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

/** The most lines the field of a typing prompt grows to; past them it scrolls inside. */
private const val TYPING_LINES = 4

/**
 * The typing prompt's sheet (DESIGN.md, section 5, "The typing prompt
 * turned"): its words in a column at most ufg_column_max wide, centred in
 * the window, the words scrolling above the keys in a row at its foot.
 *
 * Where the window is wider than that column, and too short for the words
 * to copy, the field and the row of keys together (a phone turned on its side
 * with the keyboard up), the keys stand in a column beside the words instead,
 * at the sheet's foot; the line after the words to copy moves under the
 * field; and the words to copy stand at the top of what shows, so that they,
 * the field and the keys are in sight together. The title and the lead
 * scroll off above.
 *
 * Whether the keys stand beside or under is worked out from figures, in the
 * same way on every measure, and a view is touched only when the answer
 * changes: a sheet laid out again with nothing changed asks for no layout and
 * leaves a person's own scroll where it is.
 *
 * Its two children are the words' scroll and the keys (UfgTypingKeys).
 */
class UfgTypingSheetLayout @JvmOverloads constructor(
	context: Context,
	attrs: AttributeSet? = null
) : ViewGroup(context, attrs)
{

	private val density = resources.displayMetrics.density
	private val most = resources.getDimensionPixelSize(R.dimen.ufg_column_max)

	private lateinit var scroll: ScrollView
	private lateinit var content: ViewGroup
	private lateinit var keys: UfgTypingKeys
	private lateinit var words: View
	private lateinit var label: View
	private lateinit var field: View
	private lateinit var hint: View
	private lateinit var after: View
	private lateinit var afterEnd: View

	/** The words' column's foot padding as drawn; the keys beside put a margin of their own under the hint. */
	private var contentFoot = 0

	/** The same column's end padding as drawn: part of it goes to the scroll while the keys stand beside. */
	private var contentEnd = 0

	/** The keys' height in a row, as measured the last time they stood in one. */
	private var rowHeight = 0

	/** What the words were last scrolled for: the arrangement, the height shown and the column's height. */
	private var scrolledFor: List<Int>? = null

	/** The keys stand beside the words, not under them. */
	var beside: Boolean = false
		private set

	/** Told when the keys move beside the words or back under them, before the words are measured. */
	var onBeside: ((Boolean) -> Unit)? = null

	private fun dp(value: Int): Int = (value * density).roundToInt()

	override fun onFinishInflate()
	{
		super.onFinishInflate()
		scroll = getChildAt(0) as ScrollView
		content = scroll.getChildAt(0) as ViewGroup
		keys = getChildAt(1) as UfgTypingKeys
		words = findViewById(R.id.ufg_typing_sentence)
		label = findViewById(R.id.ufg_typing_label)
		field = findViewById(R.id.ufg_typing_field)
		hint = findViewById(R.id.ufg_typing_state)
		after = findViewById(R.id.ufg_typing_after)
		afterEnd = findViewById(R.id.ufg_typing_after_end)
		contentFoot = content.paddingBottom
		contentEnd = content.paddingRight
	}

	override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int)
	{
		val width = if (MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.UNSPECIFIED) most
			else MeasureSpec.getSize(widthMeasureSpec)
		val room = if (MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.UNSPECIFIED) Int.MAX_VALUE
			else MeasureSpec.getSize(heightMeasureSpec)
		val column = min(width, most)

		// The keys' height in a row is learnt while they stand in one, which
		// they do before the sheet has ever been too short
		if (!beside)
		{
			keys.measure(exactly(column), unspecified())
			rowHeight = keys.measuredHeight
		}

		// Beside or under, from figures: no view is flipped to find out
		arrange((width > most) && ((room - rowHeight) < (wordsToField(column) + dp(WORDS_GAP))))

		if (!beside)
		{
			keys.measure(exactly(column), unspecified())
			scroll.measure(exactly(column), unspecified())

			val scrollHeight = min(scroll.measuredHeight, room - keys.measuredHeight).coerceAtLeast(0)

			scroll.measure(exactly(column), exactly(scrollHeight))
			setMeasuredDimension(width, scrollHeight + keys.measuredHeight)
			return
		}

		// The keys beside the words, the words' column as wide as is left (the
		// keys' column carries the sheet's right margin and the foot's 16 dp
		// as its own padding)
		keys.measure(unspecified(), unspecified())

		val text = min(most, width - keys.measuredWidth)

		scroll.measure(exactly(text), unspecified())

		val height = min(room, max(scroll.measuredHeight, keys.measuredHeight + keys.paddingTop))

		scroll.measure(exactly(text), exactly(height))
		setMeasuredDimension(width, height)
	}

	override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int)
	{
		val width = r - l
		val height = b - t

		if (!beside)
		{
			val left = (width - scroll.measuredWidth) / 2

			scroll.layout(left, 0, left + scroll.measuredWidth, scroll.measuredHeight)
			keys.layout(left, scroll.measuredHeight, left + keys.measuredWidth, height)

			// Turned, a column that must scroll shows its words at the top, as it does beside the keys
			scrollToWords(turned = width > most)
			return
		}

		val left = (width - (scroll.measuredWidth + keys.measuredWidth)) / 2
		val keysLeft = left + scroll.measuredWidth
		val keysTop = height - keys.measuredHeight

		scroll.layout(left, 0, keysLeft, height)
		keys.layout(keysLeft, keysTop, keysLeft + keys.measuredWidth, keysTop + keys.measuredHeight)
		scrollToWords(turned = true)
	}

	/**
	 * The words to copy at the top of what shows, and the field under them in
	 * sight; where both cannot be, the field. Done when the arrangement, the
	 * height shown or the column's height changes, and not otherwise, so that a
	 * person's own scroll stays.
	 */
	private fun scrollToWords(turned: Boolean)
	{
		if (!turned)
		{
			scrolledFor = null
			return
		}

		val shown = scroll.height
		val now = listOf(if (beside) 1 else 0, shown, content.height)

		if (now == scrolledFor)
		{
			return
		}

		scrolledFor = now

		var top = words.top - dp(WORDS_GAP)

		if (field.bottom - top > shown)
		{
			top = field.bottom - shown
		}

		scroll.scrollTo(0, top.coerceIn(0, (content.height - shown).coerceAtLeast(0)))
	}

	/** Put the keys and the line after the words where they stand, beside or under; a view changes only if it differs. */
	private fun arrange(side: Boolean)
	{
		val hasAfter = (after as? TextView)?.text?.isNotEmpty() == true

		keys.stacked = side
		setShown(after, hasAfter && !side)
		setShown(afterEnd, hasAfter && side)

		// Beside, the line under the field is last where there is no line after the words:
		// 8 dp stand under it, where the column's end allows
		val foot = if (side && !hasAfter) dp(WORDS_GAP) else contentFoot

		// Beside, the line that shows how far the words are scrolled stood
		// against the keys (0.5.0, part B): it is drawn inside the scroll's own
		// padding, so 12 dp of the words' margin are the scroll's instead, and
		// the words keep their width
		val clear = if (side) dp(BAR_CLEAR) else 0
		val end = contentEnd - clear

		if (scroll.paddingRight != clear)
		{
			scroll.setPadding(scroll.paddingLeft, scroll.paddingTop, clear, scroll.paddingBottom)
		}

		if ((content.paddingBottom != foot) || (content.paddingRight != end))
		{
			content.setPadding(content.paddingLeft, content.paddingTop, end, foot)
		}

		if (beside != side)
		{
			beside = side
			onBeside?.invoke(side)
		}
	}

	/**
	 * From the top of the words to copy to the foot of the field, as the words'
	 * column stands upright at [column]: worked out from the views' own
	 * measures, each put back as its parent last gave it, so that whichever
	 * arrangement the sheet is in, the figure is the same.
	 */
	private fun wordsToField(column: Int): Int
	{
		val hasAfter = (after as? TextView)?.text?.isNotEmpty() == true
		val parts = listOfNotNull(words, if (hasAfter) after else null, label, field)
		val live = content.measuredWidth - content.paddingLeft - content.paddingRight
		val inner = column - content.paddingLeft - contentEnd
		var total = 0

		for ((i, part) in parts.withIndex())
		{
			val params = part.layoutParams as MarginLayoutParams

			part.measure(exactly(inner - params.leftMargin - params.rightMargin), unspecified())
			total += part.measuredHeight + (if (i > 0) params.topMargin else 0) + (if (i < parts.size - 1) params.bottomMargin else 0)

			if ((live > 0) && (live != inner))
			{
				part.measure(exactly(live - params.leftMargin - params.rightMargin), unspecified())
			}
		}

		return total
	}

	private fun setShown(view: View, shown: Boolean)
	{
		val wanted = if (shown) View.VISIBLE else View.GONE

		if (view.visibility != wanted)
		{
			view.visibility = wanted
		}
	}

	private fun exactly(size: Int): Int = MeasureSpec.makeMeasureSpec(size.coerceAtLeast(0), MeasureSpec.EXACTLY)

	private fun unspecified(): Int = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)

	companion object
	{
		/** Above the words to copy, at the top of what shows, in dp. */
		const val WORDS_GAP = 8

		/** Between the scroll's line and the keys beside it, in dp. */
		const val BAR_CLEAR = 12
	}

}

/**
 * The typing prompt's two keys: in a row at the sheet's foot, as drawn
 * (a LinearLayout), or, [stacked], in a column beside the words, as wide as
 * the wider key, in the same order ("Go back" above the main key, which stays
 * nearest the keyboard), 4 dp apart. Stacked, the row's start padding is
 * dropped (the words' column has its own margin beside it) and the rest is
 * kept: the end padding is the sheet's right margin, the foot padding the
 * keys' 16 dp above the sheet's foot. The keys stand inside the padding, as a
 * ViewGroup clips its children to it.
 */
class UfgTypingKeys @JvmOverloads constructor(
	context: Context,
	attrs: AttributeSet? = null
) : LinearLayout(context, attrs)
{

	private val gap = (4 * resources.displayMetrics.density).roundToInt()

	/** The row's start padding, as drawn, put back when the keys stand in a row again. */
	private val rowStart = paddingStart

	var stacked: Boolean = false
		set(value)
		{
			if (field != value)
			{
				field = value
				setPaddingRelative(if (value) 0 else rowStart, paddingTop, paddingEnd, paddingBottom)
				requestLayout()
			}
		}

	override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int)
	{
		if (!stacked)
		{
			super.onMeasure(widthMeasureSpec, heightMeasureSpec)
			return
		}

		val free = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
		val shown = (0 until childCount).map(::getChildAt).filter { it.visibility != View.GONE }

		shown.forEach { it.measure(free, free) }

		val widest = shown.maxOfOrNull { it.measuredWidth } ?: 0

		shown.forEach { it.measure(MeasureSpec.makeMeasureSpec(widest, MeasureSpec.EXACTLY), free) }
		setMeasuredDimension(paddingLeft + widest + paddingRight,
			paddingTop + shown.sumOf { it.measuredHeight } + gap * (shown.size - 1).coerceAtLeast(0) + paddingBottom)
	}

	override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int)
	{
		if (!stacked)
		{
			super.onLayout(changed, l, t, r, b)
			return
		}

		var top = paddingTop

		for (child in (0 until childCount).map(::getChildAt).filter { it.visibility != View.GONE })
		{
			child.layout(paddingLeft, top, paddingLeft + child.measuredWidth, top + child.measuredHeight)
			top += child.measuredHeight + gap
		}
	}

}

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
 * A code's sheet row (ufg_sheet_row): a sheet made here says so under itself,
 * and its keys start level with its top; otherwise what the row says stands
 * over the keys (0.5.0, part B).
 */
fun ufgShowMadeHere(sheet: View, made: Boolean)
{
	sheet.findViewById<View>(R.id.ufg_sheet_made).visibility = if (made) View.VISIBLE else View.GONE
	sheet.findViewById<View>(R.id.ufg_sheet_kind).visibility = if (made) View.GONE else View.VISIBLE

	val first = sheet.findViewById<View>(R.id.ufg_sheet_scan)

	first.layoutParams = (first.layoutParams as ViewGroup.MarginLayoutParams).apply {
		topMargin = if (made) 0 else sheet.resources.getDimensionPixelSize(R.dimen.ufg_s8)
	}
}

/**
 * Scroll a page to its end once what was just added there ([added]) is laid
 * out (0.5.0, part B).
 */
fun ufgShowEnd(scroll: ScrollView, added: View)
{
	added.doOnNextLayout {
		// The page takes its new height in the same pass, after this view
		it.post { scroll.getChildAt(0)?.let { page -> scroll.scrollTo(0, page.height) } }
	}
}

/**
 * A row's room over and under its words once the text is larger than normal
 * (0.5.0, part B; at the largest as drawn, large.html, .phone.big .rowx): its
 * least height then no longer keeps it apart from the next. At normal text
 * it does, and nothing is added.
 */
fun ufgSpaceRow(row: View)
{
	if (row.resources.configuration.fontScale > 1f)
	{
		val pad = row.resources.getDimensionPixelSize(
			if (ufgLargeText(row.context)) R.dimen.ufg_row_pad_large else R.dimen.ufg_row_pad)

		row.setPaddingRelative(row.paddingStart, pad, row.paddingEnd, pad)
	}
}

/**
 * A row with its knob (0.4.0): one of the morning's codes. The ring is plain;
 * done, it holds a tick and the words stay as they are. A screen reader is
 * told in words what the empty ring shows (0.5.0, part B), if the code is
 * waited for ([isAwaited]): not one that is not paired, which its line says
 * already, nor one whose scan a sentence stands in for.
 */
fun showKnobRow(row: View, done: Boolean, name: String, where: String, isAwaited: Boolean = true)
{
	ufgSpaceRow(row)

	val nameView = row.findViewById<TextView>(R.id.ufg_knob_name)
	val whereView = row.findViewById<TextView>(R.id.ufg_knob_where)

	row.findViewById<UfgKnobView>(R.id.ufg_knob).isChecked = done
	nameView.text = name
	whereView.text = where
	whereView.visibility = if (where.isBlank()) View.GONE else View.VISIBLE
	row.contentDescription = listOf(name, where,
		if (!done && isAwaited) row.context.getString(R.string.ufg_not_scanned_yet) else "")
		.filter { it.isNotBlank() }.joinToString(", ")
}
