/*
 * Up for Good: the morning list, on its own screen and as a card on the main
 * screen.
 * Added in 2026 to a fork of NFC Alarm Clock. GPL-3.0-or-later.
 */
package com.nfcalarmclock.stayup

import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.result.ActivityResult
import androidx.appcompat.app.AppCompatActivity
import com.nfcalarmclock.R
import com.nfcalarmclock.log.NacLog
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/**
 * The rows of this morning's list, the closing sentence and "Done". The same
 * on the morning screen and on the main screen's card.
 *
 * It holds nothing of its own: every draw reads the stored list afresh, and
 * every tick, untick and scan names the list and the habit it is for and is
 * checked again against what is stored.
 *
 * @param root The view holding the rows, the closing line and "Done" (ufg_morning,
 *             ufg_main_morning).
 * @param scan Starts the scanner for a habit's code, with the screen's own
 *             launcher.
 * @param changed Called after anything changed, or when the list's time ran
 *                out while the screen was in front: the screen redraws.
 * @param rowHeight A row's least height: 64 dp outside, 56 in the main
 *                  screen's open doorway.
 */
class UfgMorningPart(
	private val activity: AppCompatActivity,
	private val root: View,
	private val scan: (Intent) -> Unit,
	private val changed: () -> Unit,
	private val rowHeight: Int = R.dimen.ufg_row_tight)
{

	private val store = StayUpStore(activity)
	private val handler = Handler(Looper.getMainLooper())
	private val timeUp = Runnable { changed() }

	/**
	 * Draw the list that is open now.
	 *
	 * @return The list drawn, or null if none is open (nothing is drawn).
	 */
	fun show(now: Long = System.currentTimeMillis()): MorningList?
	{
		handler.removeCallbacks(timeUp)

		val list = store.openMorning(now) ?: return null
		val holder = root.findViewById<LinearLayout>(R.id.ufg_morning_rows)
		val inflater = LayoutInflater.from(activity)
		val done = StayUpHabitLogic.allDone(list)

		holder.removeAllViews()

		for (item in list.items)
		{
			val row = inflater.inflate(R.layout.ufg_habit_knob_row, holder, false)

			row.minimumHeight = activity.resources.getDimensionPixelSize(rowHeight)
			ufgPressRow(row)
			ufgSpaceRow(row)
			drawRow(row, item, list.openedAt)
			holder.addView(row)
		}

		root.findViewById<View>(R.id.ufg_morning_closing).visibility = if (done) View.VISIBLE else View.GONE
		root.findViewById<View>(R.id.ufg_morning_done).apply {
			visibility = if (done) View.VISIBLE else View.GONE
			setOnClickListener { finishList(list.openedAt) }
		}

		// Redraw when the time is up, while the screen is in front. Nothing is
		// scheduled with the system
		handler.postDelayed(timeUp, (list.closesAt - now + 500).coerceIn(1_000L, 7 * 60 * 60_000L))

		return list
	}

	/**
	 * The screen has gone to the back.
	 */
	fun stop()
	{
		handler.removeCallbacks(timeUp)
	}

	/**
	 * One habit: a plain ring, outside, and for a habit with a code the line
	 * that says how it is ticked and a "Scan" key until its code has been
	 * scanned. A tick, by hand or by code, is undone by a tap.
	 */
	private fun drawRow(row: View, item: MorningItem, openedAt: Long)
	{
		val needsScan = item.hash.isNotEmpty() && !item.isDone
		val key = row.findViewById<TextView>(R.id.ufg_habit_scan)
		val line = row.findViewById<TextView>(R.id.ufg_knob_where)

		val name = row.findViewById<TextView>(R.id.ufg_knob_name)

		name.text = item.name
		row.findViewById<UfgKnobView>(R.id.ufg_knob).apply {
			isOutside = true
			isChecked = item.isDone

			// At the largest text the knob stands by the name's first line, as
			// the name wraps beside it (DESIGN.md, section 5; morning-200)
			if (ufgLargeText(activity))
			{
				val size = activity.resources.getDimensionPixelSize(R.dimen.ufg_knob)

				(row as LinearLayout).gravity = android.view.Gravity.TOP
				(layoutParams as LinearLayout.LayoutParams).topMargin =
					((name.lineHeight - size) / 2).coerceAtLeast(0)
			}
		}

		// The words say how a habit with its own code is ticked (DESIGN.md,
		// section 2: its ring is as plain as every habit's)
		line.visibility = if (item.hash.isEmpty()) View.GONE else View.VISIBLE
		line.text = if (item.isDone) activity.getString(R.string.ufg_scanned_at, ufgTime(activity, item.doneAt))
			else activity.getString(R.string.ufg_habit_by_code_short)

		key.visibility = if (needsScan) View.VISIBLE else View.GONE

		// At the largest text "Scan" stands under its habit's name (DESIGN.md,
		// section 5), as a stepper moves under its label
		if (ufgLargeText(activity) && (key.parent !== row.findViewById(R.id.ufg_habit_words)))
		{
			(key.parent as? android.view.ViewGroup)?.removeView(key)
			row.findViewById<LinearLayout>(R.id.ufg_habit_words).addView(key,
				LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
					.apply { topMargin = activity.resources.getDimensionPixelSize(R.dimen.ufg_s8) })
		}

		if (needsScan)
		{
			row.contentDescription = activity.getString(R.string.ufg_habit_scan_named, item.name)
			row.accessibilityDelegate = null
			row.setOnClickListener {
				scan(StayUpScanActivity.habitIntent(activity, item.hash, item.habitId, openedAt))
			}
			return
		}

		// Read out as the tick-box it looks like
		row.contentDescription = if (item.hash.isEmpty()) item.name else "${item.name}, ${line.text}"
		row.accessibilityDelegate = object : View.AccessibilityDelegate()
		{
			override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo)
			{
				super.onInitializeAccessibilityNodeInfo(host, info)
				info.className = android.widget.CheckBox::class.java.name
				info.isCheckable = true
				info.isChecked = item.isDone
			}
		}
		row.setOnClickListener {
			val now = System.currentTimeMillis()

			store.changeMorning { stored ->
				if (item.isDone) StayUpHabitLogic.untick(stored, openedAt, item.habitId, now)
				else StayUpHabitLogic.tick(stored, openedAt, item.habitId, now)
			}
			changed()
		}
	}

	/**
	 * A scan for a habit came back. It ticks only the habit and the list it
	 * was started for, and only if that list is still the one open.
	 */
	fun onScanResult(result: ActivityResult)
	{
		val data = result.data

		if ((result.resultCode == AppCompatActivity.RESULT_OK) && (data != null)
			&& (data.getStringExtra(StayUpScanActivity.EXTRA_MODE) == StayUpScanActivity.MODE_HABIT))
		{
			val hash = data.getStringExtra(StayUpScanActivity.EXTRA_HASH) ?: ""
			val habitId = data.getLongExtra(StayUpScanActivity.EXTRA_HABIT, 0)
			val openedAt = data.getLongExtra(StayUpScanActivity.EXTRA_LIST, 0)
			val now = System.currentTimeMillis()

			if (hash.isNotEmpty())
			{
				store.changeMorning { StayUpHabitLogic.tick(it, openedAt, habitId, now, hash) }
			}
		}

		changed()
	}

	/**
	 * "Done": the list is finished and written to the diary.
	 */
	private fun finishList(openedAt: Long)
	{
		val now = System.currentTimeMillis()

		store.changeMorning { StayUpHabitLogic.finish(it, openedAt, now) }
		store.settleMorning(now)
		changed()
	}

}

/**
 * This morning's list, shown once the outside code has closed the window.
 * It can be left at once: the list stays on the main screen until its time
 * is up.
 */
class UfgMorningActivity
	: AppCompatActivity()
{

	private lateinit var part: UfgMorningPart

	/** The phone is turned on its side: the shorter sky ([turnYard]). */
	private val isTurned: Boolean
		get() = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE

	/** How much of its drawn height the yard has given up, in px ([fitYard]). */
	private var yardGivenUp = 0

	/** The yard's height is settled: a habit was touched. */
	private var yardStands = false

	private val scanLauncher =
		registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()) {
			part.onScanResult(it)
		}

	override fun onCreate(savedInstanceState: Bundle?)
	{
		super.onCreate(savedInstanceState)

		// The window was most likely closed over the lock screen
		if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1)
		{
			setShowWhenLocked(true)
		}
		else
		{
			@Suppress("deprecation")
			window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED)
		}

		ufgEdgeToEdge(this)
		setContentView(R.layout.ufg_morning)
		ufgPageScreen(findViewById(R.id.ufg_morning_root), findViewById(R.id.ufg_morning_column),
			findViewById(R.id.ufg_morning_bar))

		// Turned on its side, the sky is shorter and the doorway stands beside
		// the column; at the largest text there is none
		if (isTurned)
		{
			turnYard()
		}
		// At the largest text the doorway is left out, so as not to crowd the
		// title, and the title stands higher above the ground line
		else if (ufgLargeText(this))
		{
			findViewById<UfgRoomLayout>(R.id.ufg_morning_room).isLarge = true
			findViewById<View>(R.id.ufg_morning_doorway).visibility = View.GONE
			findViewById<View>(R.id.ufg_morning_yard).layoutParams.height =
				resources.getDimensionPixelSize(R.dimen.ufg_yard_large)
			findViewById<View>(R.id.ufg_morning_title_block).apply {
				setPadding(paddingLeft, paddingTop, paddingRight, resources.getDimensionPixelSize(R.dimen.ufg_s32))
				(layoutParams as ViewGroup.MarginLayoutParams).marginEnd = 0
			}
		}

		fitTitle(findViewById(R.id.ufg_morning_title))

		part = UfgMorningPart(this, findViewById(R.id.ufg_morning_root),
			scan = { intent ->
				try
				{
					scanLauncher.launch(intent)
				}
				catch (e: Exception)
				{
					NacLog.w("Up for Good: could not start the scanner: $e")
				}
			},
			changed = {
				// Nothing moves under a finger: once a habit is touched the yard stands
				yardStands = true
				refresh()
			},
			rowHeight = R.dimen.ufg_row)

		if (!isTurned)
		{
			findViewById<View>(R.id.ufg_morning_bar).addOnLayoutChangeListener { bar, _, _, _, _, _, _, _, _ ->
				bar.post { fitYard() }
			}
			findViewById<View>(R.id.ufg_morning_rows).addOnLayoutChangeListener { rows, _, _, _, _, _, _, _, _ ->
				rows.post { fitYard() }
			}
		}

		findViewById<View>(R.id.ufg_morning_later).setOnClickListener { finish() }
	}

	override fun onResume()
	{
		super.onResume()
		refresh()
	}

	/**
	 * "This morning" at the largest size, up to its own, at which its longest
	 * word fits the width it has: "morning" cannot break, and at twice 56 it
	 * is wider than a phone's column (0.4.0, part B: fitted to the width, not
	 * capped at a size, so that it holds on any column). Where the phone
	 * already scales large text less, its own size stands.
	 */
	private fun fitTitle(title: TextView)
	{
		val own = title.textSize

		title.addOnLayoutChangeListener { _, left, _, right, _, oldLeft, _, oldRight, _ ->
			if ((right - left) != (oldRight - oldLeft))
			{
				// Not from inside the layout pass that reported it
				title.post { title.setTextSize(TypedValue.COMPLEX_UNIT_PX, UfgMainLogic.fitSize(own,
					title.width - title.totalPaddingLeft - title.totalPaddingRight) { size ->
						title.paint.let {
							val keep = it.textSize
							it.textSize = size
							val widest = title.text.split(' ').maxOf { word -> it.measureText(word) }
							it.textSize = keep
							widest
						}
					}) }
			}
		}
	}

	/**
	 * The yard on a phone turned on its side (0.5.0, part B; DESIGN.md, line
	 * "Turned on its side"): the ground line 164 dp from the top, the title on
	 * one line, and the doorway on the ground line just right of the column,
	 * with the horizon's glow behind it. At the largest text the doorway is
	 * left out, and the yard grows with the title; the page scrolls.
	 */
	private fun turnYard()
	{
		val room = findViewById<UfgRoomLayout>(R.id.ufg_morning_room)
		val yard = findViewById<ViewGroup>(R.id.ufg_morning_yard)
		val doorway = findViewById<View>(R.id.ufg_morning_doorway)

		yard.layoutParams.height = ViewGroup.LayoutParams.WRAP_CONTENT
		yard.minimumHeight = resources.getDimensionPixelSize(R.dimen.ufg_yard_turned)
		findViewById<View>(R.id.ufg_morning_title_block).apply {
			setPadding(paddingLeft, paddingTop, paddingRight, resources.getDimensionPixelSize(R.dimen.ufg_s32))
			(layoutParams as ViewGroup.MarginLayoutParams).marginEnd = 0
		}

		if (ufgLargeText(this))
		{
			room.isLarge = true
			doorway.visibility = View.GONE
			return
		}

		// It stands past the column's edge, where its parents would cut it
		for (parent in listOf<ViewGroup>(room, findViewById(R.id.ufg_morning_column), yard))
		{
			parent.clipChildren = false
		}

		room.glowBehind = doorway
		(doorway.layoutParams as ViewGroup.MarginLayoutParams).apply {
			height = resources.getDimensionPixelSize(R.dimen.ufg_doorway_turned)

			// Taller than the yard: it reaches up beside the status bar
			topMargin = yard.minimumHeight - height
		}
		placeDoorway(doorway, resources.getDimensionPixelSize(R.dimen.ufg_margin))

		// On a narrow phone it keeps clear of a bar at the side, over the
		// column's end, where the title leaves room; or goes where it does not
		findViewById<View>(R.id.ufg_morning_bar).let { bar ->
			bar.addOnLayoutChangeListener { _, left, _, right, _, _, _, _, _ ->
				bar.post {
					val title = findViewById<TextView>(R.id.ufg_morning_title)
					val clear = resources.getDimensionPixelSize(R.dimen.ufg_s8)
					val start = (right - left - bar.paddingRight - clear - doorway.layoutParams.width -
						startOf(yard, room) - yard.width).coerceAtMost(resources.getDimensionPixelSize(R.dimen.ufg_margin))
					val words = title.paint.measureText(title.text.toString()).roundToInt()

					doorway.visibility = if (yard.width + start - 2 * clear >= words) View.VISIBLE else View.GONE
					placeDoorway(doorway, start)
				}
			}
		}
	}

	/** Stand the doorway [start] px past the column's end; it takes nothing of the title's width. */
	private fun placeDoorway(doorway: View, start: Int)
	{
		val params = doorway.layoutParams as ViewGroup.MarginLayoutParams

		if ((params.marginStart != start) || (params.marginEnd != -start - params.width))
		{
			params.marginStart = start
			params.marginEnd = -start - params.width
			doorway.layoutParams = params
		}
	}

	/** Where [view] starts across, inside [parent]. */
	private fun startOf(view: View, parent: ViewGroup): Int = Rect().let {
		parent.offsetDescendantRectToMyCoords(view, it)
		it.left
	}

	/**
	 * A list that runs on under the bar shows that it does (0.5.0, part B):
	 * where the bar's top falls between two habits, so that the list looks
	 * whole, the yard gives up a little height and the next habit is cut by
	 * the bar. Only as the page opens.
	 */
	private fun fitYard()
	{
		val scroll = findViewById<View>(R.id.ufg_morning_scroll)
		val bar = findViewById<View>(R.id.ufg_morning_bar)
		val rows = findViewById<LinearLayout>(R.id.ufg_morning_rows)
		val room = findViewById<ViewGroup>(R.id.ufg_morning_room)
		val yard = findViewById<View>(R.id.ufg_morning_yard)

		if (yardStands || (scroll.height == 0) || (scroll.scrollY != 0) || (rows.childCount == 0))
		{
			return
		}

		val density = resources.displayMetrics.density
		val names = (0 until rows.childCount).map { i ->
			val name = rows.getChildAt(i).findViewById<View>(R.id.ufg_knob_name)
			val at = Rect(0, 0, name.width, name.height)

			room.offsetDescendantRectToMyCoords(name, at)
			at.top + yardGivenUp to at.bottom + yardGivenUp
		}

		// Never more than the title leaves over
		val block = findViewById<View>(R.id.ufg_morning_title_block)
		val spare = (yard.height + yardGivenUp - block.height).coerceAtLeast(0)
		val step = (YARD_STEP * density).roundToInt()
		val give = UfgMainLogic.yardGivesUp(names, bar.top, least = (NAME_CUT * density).roundToInt(),
			step = step, most = minOf((YARD_GIVES * density).roundToInt(), spare))

		if (give != yardGivenUp)
		{
			yard.layoutParams.height += yardGivenUp - give
			yardGivenUp = give
			yard.requestLayout()
		}
	}

	override fun onPause()
	{
		super.onPause()
		part.stop()
	}

	/**
	 * Redraw from what is stored. With no list open there is nothing to show.
	 */
	private fun refresh()
	{
		val now = System.currentTimeMillis()

		findViewById<TextView>(R.id.ufg_morning_date).text =
			SimpleDateFormat("EEE d MMM", Locale.getDefault()).format(Date(now))

		if (part.show(now) == null)
		{
			StayUpStore(this).settleMorning(now)
			finish()
			return
		}

		// "Later" alone stands in the middle; beside "Done" it keeps to the
		// start, its words on the margin and its tap area not past it, clear
		// of the side gesture area (0.4.0, part B)
		val done = findViewById<View>(R.id.ufg_morning_done).visibility == View.VISIBLE

		findViewById<TextView>(R.id.ufg_morning_later).apply {
			gravity = android.view.Gravity.CENTER_VERTICAL or
				(if (done) android.view.Gravity.START else android.view.Gravity.CENTER_HORIZONTAL)
			setPaddingRelative(if (done) 0 else paddingEnd, paddingTop, paddingEnd, paddingBottom)
		}
	}

	companion object
	{
		/** The most the yard gives up so that a habit is cut by the bar, and its step, in dp. */
		private const val YARD_GIVES = 48f
		private const val YARD_STEP = 4f

		/** How much of a name shows over the bar, and is hidden under it, for it to read as cut, in dp. */
		private const val NAME_CUT = 8f

		fun intent(context: Context): Intent
		{
			return Intent(context, UfgMorningActivity::class.java)
				.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
		}
	}

}
