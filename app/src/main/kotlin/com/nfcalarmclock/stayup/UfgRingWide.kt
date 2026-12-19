/*
 * Up for Good: the ringing screen and the window turned on their side (0.4.0,
 * part B, A2).
 * Added in 2026 to a fork of NFC Alarm Clock. GPL-3.0-or-later.
 */
package com.nfcalarmclock.stayup

import android.content.Context
import android.content.res.Configuration
import android.graphics.Rect
import android.text.StaticLayout
import android.util.AttributeSet
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import com.nfcalarmclock.R
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Whether a screen with a door is laid out across the floor in this window: on
 * a phone turned on its side, at text under 150% (direction 1, "Across the
 * floor"; DESIGN.md, section 5). At 150% and over it keeps the portrait column.
 */
fun ufgAcrossTheFloor(context: Context): Boolean =
	(context.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE) && !ufgLargeText(context)

/**
 * The ringing screen's layout for this window: turned, "Across the floor"
 * (DESIGN.md, section 5, "The ringing screen turned on its side"); otherwise
 * the portrait column.
 */
fun ufgRingLayout(context: Context): Int =
	if (ufgAcrossTheFloor(context)) R.layout.ufg_ring_wide else R.layout.ufg_ring

/**
 * The window's layout for this window: turned, as the ringing screen
 * (DESIGN.md, section 5, "The window turned"); otherwise the portrait column.
 */
fun ufgWindowLayout(context: Context): Int =
	if (ufgAcrossTheFloor(context)) R.layout.ufg_window_wide else R.layout.ufg_window

/**
 * The ringing screen or the window turned: the door runs off the top, behind
 * the status bar; the group keeps clear of a bar at the side, and of one at
 * the foot, as its own padding. There is no pinned bar: the key stands on the
 * floor.
 */
fun ufgRingWideScreen(root: View, group: UfgRingWideLayout, door: UfgDoorView)
{
	val margin = root.resources.getDimensionPixelSize(R.dimen.ufg_margin)

	door.runsOffTop = true

	ufgInsets(root) { insets ->
		val (left, right) = insets.sides(margin)

		door.topInset = insets.top
		ufgPadBy(group, PAD_INSETS, left = left, right = right, bottom = insets.bottom)
		group.requestLayout()
	}
}

/**
 * Where the parts of the ringing screen turned stand across its group, in px
 * from the left edge of its content (DESIGN.md, section 5).
 *
 * @property narrow The group is under its widest: "First step" stands on the wall, not on the floor.
 * @property doorStart The door's left edge; the door is centred.
 * @property stepWidth The width of "First step"'s column on the floor, from the content's left edge; 0 when narrow.
 * @property rowsStart Where the code rows start: under the door's left edge.
 * @property keyStart Where the key's column, and the wall above it, start.
 * @property leftWallWidth The wall left of the door, from the content's left edge.
 * @property rightWallStart Where the wall right of the door starts; it runs to the content's right edge.
 */
data class UfgRingColumns(
	val narrow: Boolean,
	val doorStart: Int,
	val stepWidth: Int,
	val rowsStart: Int,
	val rowsWidth: Int,
	val keyStart: Int,
	val keyWidth: Int,
	val leftWallWidth: Int,
	val rightWallStart: Int,
	val rightWallWidth: Int)

/**
 * The rules of the ringing screen turned, as functions of sizes in px
 * (DESIGN.md, section 5, "The ringing screen turned on its side").
 */
object UfgRingWide
{

	/** The group's widest, with its two 24 dp margins, in dp. */
	const val GROUP_MOST = 720

	/** The group's content at its widest, in dp: under this it is narrow. */
	const val CONTENT_MOST = GROUP_MOST - 2 * 24

	/** Between the floor's columns, in dp. */
	const val COLUMN_GAP = 24

	/** The least between a wall's words and the door, in dp. */
	const val WALL_GAP = 12

	/** The code rows' column is never narrower than this, in dp: the key's column narrows first. */
	const val ROWS_LEAST = 156

	/** From the door's foot to the floor's columns (the floor line's band, 4, and 16), in dp. */
	const val FLOOR_TOP = 20

	/** Under the floor's tallest column, in dp. */
	const val FLOOR_FOOT = 16

	/** From the status bar to a wall's first line, and from its last line to the floor line, in dp. */
	const val WALL_TOP = 16
	const val WALL_FOOT = 16

	/** Between the date and "First step" (on the window, the ruler) on a narrow wall, in dp. */
	const val WALL_BETWEEN = 16

	/** Whether a group whose content is [content] wide is narrow: under its widest, [most]. */
	fun isNarrow(content: Int, most: Int): Boolean = content < most

	/**
	 * The floor's height: [top] above its columns, the tallest of [columns],
	 * and [foot] under it.
	 */
	fun floorHeight(top: Int, columns: List<Int>, foot: Int): Int = top + (columns.maxOrNull() ?: 0) + foot

	/**
	 * Where each part stands across the group's content.
	 *
	 * @param content The group's content width.
	 * @param door The door's width, with its crack.
	 * @param key What the key's column needs: the widest key's words on one line, with its ends.
	 * @param narrow The group is under its widest.
	 */
	fun columns(content: Int, door: Int, key: Int, gap: Int, wallGap: Int, rowsLeast: Int,
		narrow: Boolean): UfgRingColumns
	{
		val doorStart = ((content - door) / 2).coerceAtLeast(0)
		val keyWidth = min(key, content - doorStart - gap - rowsLeast).coerceAtLeast(0)
		val keyStart = content - keyWidth
		val rightWallStart = max(keyStart, doorStart + door + wallGap)

		return UfgRingColumns(
			narrow = narrow,
			doorStart = doorStart,
			stepWidth = if (narrow) 0 else (doorStart - gap).coerceAtLeast(0),
			rowsStart = doorStart,
			rowsWidth = (keyStart - gap - doorStart).coerceAtLeast(0),
			keyStart = keyStart,
			keyWidth = keyWidth,
			leftWallWidth = (doorStart - wallGap).coerceAtLeast(0),
			rightWallStart = rightWallStart,
			rightWallWidth = (content - rightWallStart).coerceAtLeast(0))
	}

	/**
	 * The door's height below the status bar: what the room leaves above the
	 * floor, in whole steps of the grid (what is over goes to the floor's
	 * foot), and never less than [least].
	 *
	 * @param room The window's height below the status bar.
	 * @param step The grid's step: 4 dp.
	 */
	fun doorHeight(room: Int, floor: Int, least: Int, step: Int): Int =
		max(least, (room - floor).coerceAtLeast(0) / step * step)

	/** How many lines of [line] stand in [height]: at least one. */
	fun linesIn(height: Int, line: Int): Int = if (line <= 0) 1 else max(1, height / line)

	/**
	 * A line cut to [lines]: whole if it fits; otherwise cut at the last whole
	 * word that fits with [ellipsis] after it, its last punctuation dropped. A
	 * first word that does not fit alone is kept, and wraps.
	 *
	 * @param lineCount How many lines a text takes in its place.
	 */
	fun cutAtWord(text: String, lines: Int, ellipsis: String, lineCount: (String) -> Int): String
	{
		if (lineCount(text) <= lines)
		{
			return text
		}

		val words = text.trim().split(Regex("\\s+"))

		for (n in words.size - 1 downTo 1)
		{
			val cut = words.take(n).joinToString(" ").trimEnd(',', ';', ':', '.', '-', '\u2013', '\u2014') + ellipsis

			if (lineCount(cut) <= lines)
			{
				return cut
			}
		}

		return words.first() + ellipsis
	}

}

/**
 * The ringing screen, or the window, turned on its side (DESIGN.md, section
 * 5): the door runs off the top, centred, as tall as the room leaves above the
 * floor; the date on the wall at its left, the plan on the wall at its right,
 * in ink; under the floor line, the left column ("First step"; on the window,
 * the ruler), the middle column under the door (the two code rows), and the
 * key with what stands under it. Narrow, the left column stands on the wall
 * under the date, and at the second ring the sentence takes the date's place.
 *
 * Its children, by id: the date, the door, the plan's wall, the left column,
 * the middle column and the keys. The ids are the ringing screen's unless the
 * layout names others (`ufgWide*`, the window). Where the left column holds
 * "First step" and its line (R.id.ufg_ring_step_label, R.id.ufg_ring_step),
 * the line is cut to its place; anything else stands there whole.
 */
class UfgRingWideLayout @JvmOverloads constructor(
	context: Context,
	attrs: AttributeSet? = null
) : ViewGroup(context, attrs)
{

	private val density = resources.displayMetrics.density
	private val margin = resources.getDimensionPixelSize(R.dimen.ufg_margin)
	private val grid = dp(4)
	private val ink = ufgColor(context, R.color.ufg_ink)
	private val quiet = ufgColor(context, R.color.ufg_quiet)
	private val ellipsis = context.getString(R.string.ufg_cut_ellipsis)

	/** The ids of the parts, read from the layout, or the ringing screen's. */
	private val ids: IntArray = context.obtainStyledAttributes(attrs, R.styleable.UfgRingWideLayout).let { a ->
		val read = intArrayOf(
			a.getResourceId(R.styleable.UfgRingWideLayout_ufgWideDate, R.id.ufg_ring_date),
			a.getResourceId(R.styleable.UfgRingWideLayout_ufgWidePlanWall, R.id.ufg_ring_plan_wall),
			a.getResourceId(R.styleable.UfgRingWideLayout_ufgWidePlanLabel, R.id.ufg_ring_wanted_label),
			a.getResourceId(R.styleable.UfgRingWideLayout_ufgWidePlan, R.id.ufg_ring_wanted),
			a.getResourceId(R.styleable.UfgRingWideLayout_ufgWideLeft, R.id.ufg_ring_step_group),
			a.getResourceId(R.styleable.UfgRingWideLayout_ufgWideMiddle, R.id.ufg_ring_rows),
			a.getResourceId(R.styleable.UfgRingWideLayout_ufgWideKeys, R.id.ufg_ring_keys),
			a.getResourceId(R.styleable.UfgRingWideLayout_ufgWideKey, R.id.ufg_ring_button))

		a.recycle()
		read
	}

	private lateinit var date: TextView
	private lateinit var door: UfgDoorView
	private lateinit var planWall: ViewGroup
	private lateinit var planLabel: TextView
	private lateinit var plan: TextView
	private lateinit var stepGroup: View
	private var stepLabel: TextView? = null
	private var step: TextView? = null
	private lateinit var rows: View
	private lateinit var keys: View
	private lateinit var key: TextView
	private var typeNote: TextView? = null
	private var typeKey: TextView? = null

	/**
	 * The footnote under the key while typing is not yet offered, which the
	 * key's column keeps room for once the text key stands there instead (and
	 * the other way round), so that the door, the floor line and the key do not
	 * move between the two: the ringing screen only. Null where there is no
	 * such change (the window; a ring with no inside code to scan).
	 */
	var typingNote: String? = null
		set(value)
		{
			if (field != value)
			{
				field = value
				requestLayout()
			}
		}

	/** The second ring: on a narrow wall the sentence takes the date's place. */
	var again: Boolean = false
		set(value)
		{
			if (field != value)
			{
				field = value
				requestLayout()
			}
		}

	/** Where the parts stood at the last measure (read by the screen's test). */
	var columns: UfgRingColumns? = null
		private set

	/** The door's height at the last measure, with the status bar it runs behind. */
	var bandHeight: Int = 0
		private set

	private var stepOnFloor = false
	private var stepOnWall = false

	private fun dp(value: Int): Int = (value * density).roundToInt()

	override fun onFinishInflate()
	{
		super.onFinishInflate()
		date = findViewById(ids[0])
		door = findViewById(R.id.ufg_door)
		planWall = findViewById(ids[1])
		planLabel = findViewById(ids[2])
		plan = findViewById(ids[3])
		stepGroup = findViewById(ids[4])
		stepLabel = findViewById(R.id.ufg_ring_step_label)
		step = findViewById(R.id.ufg_ring_step)
		rows = findViewById(ids[5])
		keys = findViewById(ids[6])
		key = findViewById(ids[7])
		typeNote = findViewById(R.id.ufg_ring_type_note)
		typeKey = findViewById(R.id.ufg_ring_type)
	}

	override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int)
	{
		val across = insetsAcross()
		val size = MeasureSpec.getSize(widthMeasureSpec)
		val widest = dp(UfgRingWide.GROUP_MOST) + across
		val width = if (MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.UNSPECIFIED) widest else min(size, widest)
		val content = width - paddingLeft - paddingRight
		val narrow = UfgRingWide.isNarrow(content, dp(UfgRingWide.CONTENT_MOST))
		val c = UfgRingWide.columns(content, door.layoutParams.width, keyNeeds(), dp(UfgRingWide.COLUMN_GAP),
			dp(UfgRingWide.WALL_GAP), dp(UfgRingWide.ROWS_LEAST), narrow)
		val hasStep = ((step ?: stepGroup).visibility != View.GONE)

		columns = c
		stepOnFloor = hasStep && !narrow
		stepOnWall = hasStep && narrow

		// The floor: the rows and the keys, and "First step" never taller than the rows
		rows.measure(exactly(c.rowsWidth), unspecified())
		keys.measure(exactly(c.keyWidth), unspecified())

		val columnHeights = mutableListOf(rows.measuredHeight, keyColumnHeight(c.keyWidth))

		if (stepOnFloor)
		{
			stepLabel?.let { setColor(it, quiet) }
			step?.let { fitLines(it, c.stepWidth, rows.measuredHeight - labelBlock(stepLabel, it)) }
			stepGroup.measure(exactly(c.stepWidth), unspecified())
			columnHeights.add(stepGroup.measuredHeight)
		}

		val floor = UfgRingWide.floorHeight(dp(UfgRingWide.FLOOR_TOP), columnHeights, dp(UfgRingWide.FLOOR_FOOT)) +
			paddingBottom

		// The walls: the date alone at the left, except on a narrow wall at the
		// second ring, where the sentence takes its place
		val dateShown = !(stepOnWall && again)

		setVisible(date, dateShown)
		date.measure(atMost(c.leftWallWidth), unspecified())

		val wallTop = door.topInset + dp(UfgRingWide.WALL_TOP)
		val wallEnds = dp(UfgRingWide.WALL_TOP) + dp(UfgRingWide.WALL_FOOT)
		val dateBlock = if (dateShown) date.measuredHeight else 0
		val stepAbove = if (dateShown) dateBlock + dp(UfgRingWide.WALL_BETWEEN) else 0
		val leftLeast = if (stepOnWall) stepAbove + leftOnWallNeeds(c.leftWallWidth) else dateBlock
		val rightLeast = if (plan.visibility != View.GONE) labelBlock(planLabel, plan) + plan.lineHeight else 0

		door.measure(exactly(door.layoutParams.width), unspecified())

		val least = max(door.measuredHeight, door.topInset + wallEnds + max(leftLeast, rightLeast))
		val band = if (MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.EXACTLY)
			door.topInset + UfgRingWide.doorHeight(MeasureSpec.getSize(heightMeasureSpec) - door.topInset, floor,
				least - door.topInset, grid)
		else
			least

		bandHeight = band

		// A door that runs off the top adds the status bar to the height it is given
		door.measure(exactly(door.layoutParams.width), exactly(band - door.topInset))

		val wallRoom = band - wallTop - dp(UfgRingWide.WALL_FOOT)

		if (plan.visibility != View.GONE)
		{
			fitLines(plan, c.rightWallWidth, wallRoom - labelBlock(planLabel, plan))
		}

		planWall.measure(exactly(c.rightWallWidth), unspecified())

		if (stepOnWall)
		{
			stepLabel?.let { setColor(it, ink) }
			step?.let { fitLines(it, c.leftWallWidth, wallRoom - stepAbove - labelBlock(stepLabel, it)) }
			stepGroup.measure(exactly(c.leftWallWidth), unspecified())
		}

		val height = if (MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.EXACTLY)
			max(MeasureSpec.getSize(heightMeasureSpec), band + floor)
		else
			band + floor

		setMeasuredDimension(width, height)
	}

	override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int)
	{
		val c = columns ?: return
		val x = paddingLeft
		val wallTop = door.topInset + dp(UfgRingWide.WALL_TOP)
		val floorTop = bandHeight + dp(UfgRingWide.FLOOR_TOP)

		door.layout(x + c.doorStart, 0, x + c.doorStart + door.measuredWidth, door.measuredHeight)
		place(date, x, wallTop)
		place(planWall, x + c.rightWallStart, wallTop)
		place(rows, x + c.rowsStart, floorTop)
		place(keys, x + c.keyStart, floorTop)

		when
		{
			stepOnFloor -> place(stepGroup, x, floorTop)
			stepOnWall -> place(stepGroup, x,
				if (date.visibility == View.GONE) wallTop else date.bottom + dp(UfgRingWide.WALL_BETWEEN))
			else -> stepGroup.layout(0, 0, 0, 0)
		}
	}

	private fun place(view: View, left: Int, top: Int)
	{
		if (view.visibility == View.GONE)
		{
			return
		}

		view.layout(left, top, left + view.measuredWidth, top + view.measuredHeight)
	}

	/**
	 * What the key's column needs: the widest of the three things the ringing
	 * screen's key can say, on one line, with the key's ends; on the 4 dp grid.
	 * The same in every state, and on the window, so that nothing moves between
	 * them, nor when the screen goes from ringing to the window.
	 */
	private fun keyNeeds(): Int
	{
		val words = listOf(R.string.ufg_scan_inside, R.string.ufg_scan_outside, R.string.ufg_ring_stop)
			.maxOf { key.paint.measureText(context.getString(it)) }
		val need = ceil(words).toInt() + key.paddingStart + key.paddingEnd

		return (need + grid - 1) / grid * grid
	}

	/**
	 * The key's column at the taller of its two states, where it has two (the
	 * footnote under the key, or the text key under it); as it stands, where
	 * it has one.
	 */
	private fun keyColumnHeight(width: Int): Int
	{
		val note = typeNote
		val text = typeKey
		val words = typingNote

		if ((note == null) || (text == null) || (words == null))
		{
			return keys.measuredHeight
		}

		text.measure(exactly(width), unspecified())

		val textBlock = ((text.layoutParams as MarginLayoutParams).topMargin) + text.measuredHeight
		val noteBlock = ((note.layoutParams as MarginLayoutParams).topMargin) + noteHeight(note, words, width)

		return max(keys.measuredHeight, key.measuredHeight + max(noteBlock, textBlock))
	}

	/** What a footnote's text takes in [width], as the note itself would take it. */
	fun noteHeight(note: TextView, text: String, width: Int): Int
	{
		val room = width - note.compoundPaddingLeft - note.compoundPaddingRight

		return note.compoundPaddingTop + note.compoundPaddingBottom +
			StaticLayout.Builder.obtain(text, 0, text.length, note.paint, room.coerceAtLeast(0))
				.setLineSpacing(note.lineSpacingExtra, note.lineSpacingMultiplier)
				.setIncludePad(note.includeFontPadding)
				.setBreakStrategy(note.breakStrategy)
				.setHyphenationFrequency(note.hyphenationFrequency)
				.build()
				.height
	}

	/**
	 * What the left column needs on a narrow wall: "First step"'s label and
	 * one line of it, which is then cut to the wall; or, where the column holds
	 * no line to cut (the window's ruler), the whole of it.
	 */
	private fun leftOnWallNeeds(width: Int): Int
	{
		val line = step ?: return stepGroup.let {
			it.measure(exactly(width), unspecified())
			it.measuredHeight
		}

		return labelBlock(stepLabel, line) + line.lineHeight
	}

	/** A label and the gap under it, before its text; nothing where there is no label, or it is not shown. */
	private fun labelBlock(label: TextView?, text: TextView): Int
	{
		val gap = (text.layoutParams as? MarginLayoutParams)?.topMargin ?: 0

		if ((label == null) || (label.visibility == View.GONE))
		{
			return 0
		}

		label.measure(unspecified(), unspecified())
		return label.measuredHeight + gap
	}

	/**
	 * Cut a line to as many lines as stand in [height] at [width], at a whole
	 * word (DESIGN.md: a line too long for its wall). Its whole text is kept,
	 * and read out by a screen reader.
	 */
	private fun fitLines(view: TextView, width: Int, height: Int)
	{
		val shown = view.text.toString()
		val held = view.getTag(R.id.ufg_tag_full_text) as? Pair<*, *>
		val full = if ((held != null) && (held.second == shown)) held.first as String else shown
		val room = width - view.compoundPaddingLeft - view.compoundPaddingRight
		val lines = UfgRingWide.linesIn(height, view.lineHeight)
		val cut = if (room <= 0) full else UfgRingWide.cutAtWord(full, lines, ellipsis) { lineCount(view, it, room) }

		if (cut != shown)
		{
			view.text = cut
		}

		view.setTag(R.id.ufg_tag_full_text, full to cut)
		view.contentDescription = if (cut == full) null else full
		view.measure(exactly(width), unspecified())
	}

	private fun lineCount(view: TextView, text: String, width: Int): Int =
		StaticLayout.Builder.obtain(text, 0, text.length, view.paint, width)
			.setBreakStrategy(view.breakStrategy)
			.setHyphenationFrequency(view.hyphenationFrequency)
			.build()
			.lineCount

	private fun setColor(view: TextView, color: Int)
	{
		if (view.currentTextColor != color)
		{
			view.setTextColor(color)
		}
	}

	private fun setVisible(view: View, shown: Boolean)
	{
		val wanted = if (shown) View.VISIBLE else View.GONE

		if (view.visibility != wanted)
		{
			view.visibility = wanted
		}
	}

	/** The side insets in this group's padding (ufgPadBy), left and right together. */
	private fun insetsAcross(): Int
	{
		@Suppress("UNCHECKED_CAST")
		val insets = (getTag(R.id.ufg_tag_padding) as? Map<Int, Rect>)?.get(PAD_INSETS) ?: return 0

		return insets.left + insets.right
	}

	private fun exactly(size: Int): Int = MeasureSpec.makeMeasureSpec(size.coerceAtLeast(0), MeasureSpec.EXACTLY)

	private fun atMost(size: Int): Int = MeasureSpec.makeMeasureSpec(size.coerceAtLeast(0), MeasureSpec.AT_MOST)

	private fun unspecified(): Int = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)

	override fun generateLayoutParams(attrs: AttributeSet?): LayoutParams = MarginLayoutParams(context, attrs)

	override fun generateDefaultLayoutParams(): LayoutParams =
		MarginLayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT)

	override fun generateLayoutParams(p: LayoutParams?): LayoutParams = MarginLayoutParams(p)

	override fun checkLayoutParams(p: LayoutParams?): Boolean = p is MarginLayoutParams

}
