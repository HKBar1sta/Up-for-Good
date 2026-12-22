/*
 * Up for Good: the two-code "stay-up window".
 * Added in 2026 to a fork of NFC Alarm Clock. GPL-3.0-or-later.
 */
package com.nfcalarmclock.stayup

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.nfcalarmclock.R
import com.nfcalarmclock.alarm.NacAlarmViewModel
import com.nfcalarmclock.log.NacLog
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * The diary's rules that need no screen.
 */
object UfgDiaryLogic
{

	/**
	 * Whether the diary offers "Set an alarm": only on the present week, with
	 * no morning in it, and with no alarm saved at all, on or off.
	 */
	fun offersAlarm(weeksBack: Int, mornings: Int, alarms: Int): Boolean =
		(weeksBack == 0) && (mornings == 0) && (alarms == 0)

}

/**
 * The diary: a week as a timetable. One row a day: when the window was
 * closed, and which of the two codes were scanned.
 *
 * It states what happened and nothing else: no streaks, no praise, no blame.
 *
 * Up for Good 0.4.0: a room with no door (design/mockups/diary.html).
 */
@AndroidEntryPoint
class StayUpDiaryActivity
	: AppCompatActivity()
{

	private val alarmViewModel: NacAlarmViewModel by viewModels()

	/** Weeks back from this one. */
	private var weeksBack = 0

	/** How many alarms are saved, on or off; -1 until read. */
	private var alarms = -1

	private var large = false

	/** The time column's width in pixels, measured with the first row; 0 until then. */
	private var timeWidth = 0

	override fun onCreate(savedInstanceState: Bundle?)
	{
		ufgEdgeToEdge(this)
		super.onCreate(savedInstanceState)
		setContentView(R.layout.ufg_diary)
		weeksBack = savedInstanceState?.getInt(STATE_WEEKS) ?: 0
		large = ufgLargeText(this)

		ufgSidePage(findViewById(R.id.ufg_diary_root), findViewById(R.id.ufg_diary_column))
		ufgBackKey(this, R.id.ufg_diary_back)
		findViewById<View>(R.id.ufg_diary_earlier).setOnClickListener {
			showWeek((weeksBack + 1).coerceAtMost(MAX_WEEKS))
		}
		findViewById<View>(R.id.ufg_diary_later).setOnClickListener {
			showWeek((weeksBack - 1).coerceAtLeast(0))
		}
		findViewById<View>(R.id.ufg_diary_set_alarm).setOnClickListener {
			startActivity(UfgAlarmActivity.intent(this, 0))
		}

		// At the largest text the In and Out columns widen, and the two keys
		// stand one above the other
		if (large)
		{
			val cell = resources.getDimensionPixelSize(R.dimen.ufg_diary_cell_large)

			for (id in listOf(R.id.ufg_diary_head_in, R.id.ufg_diary_head_out))
			{
				findViewById<View>(id).layoutParams.width = cell
			}

			(findViewById<View>(R.id.ufg_diary_head_out).layoutParams as ViewGroup.MarginLayoutParams).marginStart =
				resources.getDimensionPixelSize(R.dimen.ufg_s8)
			findViewById<LinearLayout>(R.id.ufg_diary_weeks).orientation = LinearLayout.VERTICAL

			for (id in listOf(R.id.ufg_diary_earlier, R.id.ufg_diary_later))
			{
				findViewById<View>(id).layoutParams = LinearLayout.LayoutParams(
					LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
			}

			(findViewById<View>(R.id.ufg_diary_later).layoutParams as ViewGroup.MarginLayoutParams).topMargin =
				resources.getDimensionPixelSize(R.dimen.ufg_s8)
		}
	}

	override fun onSaveInstanceState(outState: Bundle)
	{
		super.onSaveInstanceState(outState)
		outState.putInt(STATE_WEEKS, weeksBack)
	}

	override fun onResume()
	{
		super.onResume()

		// A morning list whose time is up is written down and let go
		StayUpStore(this).settleMorning()
		show()

		// Read again on each return: an alarm may have been set meanwhile
		lifecycleScope.launch {
			alarms = try
			{
				alarmViewModel.getAllAlarms().size
			}
			catch (e: CancellationException)
			{
				// The screen is going: nothing more is drawn
				throw e
			}
			catch (e: Exception)
			{
				NacLog.w("Up for Good: could not count the alarms: $e")
				-1
			}
			show()
		}
	}

	/**
	 * Another week. At the largest text its first days are above the screen
	 * from the two keys: it is shown from its top (0.5.0, part B).
	 */
	private fun showWeek(back: Int)
	{
		weeksBack = back
		show()

		if (large)
		{
			findViewById<View>(R.id.ufg_diary_scroll).scrollTo(0, 0)
		}
	}

	private fun show()
	{
		val list = findViewById<LinearLayout>(R.id.ufg_diary_list)
		val now = System.currentTimeMillis()

		// The start of each day of the week on show, and of the day after it
		val day = Calendar.getInstance()

		day.set(Calendar.HOUR_OF_DAY, 0)
		day.set(Calendar.MINUTE, 0)
		day.set(Calendar.SECOND, 0)
		day.set(Calendar.MILLISECOND, 0)

		while (day.get(Calendar.DAY_OF_WEEK) != day.firstDayOfWeek)
		{
			day.add(Calendar.DAY_OF_MONTH, -1)
		}

		day.add(Calendar.DAY_OF_MONTH, -7 * weeksBack)

		val starts = (0..7).map {
			val start = day.timeInMillis

			day.add(Calendar.DAY_OF_MONTH, 1)
			start
		}
		val store = StayUpStore(this)
		val rows = StayUpLogic.entryPerDay(store.entries(), starts).take(7)
		val shown = rows.filterNotNull()
		val dayFormat = SimpleDateFormat("EEE d", Locale.getDefault())

		// The habits done each day: the lists that have ended, and the ticks
		// of the one open now. Never what was not done
		val habitLines = store.habitLines() + listOfNotNull(StayUpHabitLogic.lineOf(store.openMorning(now)))
		val habits = StayUpHabitLogic.habitsPerDay(habitLines, starts).take(7)
		val mornings = rows.indices.count { (rows[it] != null) || habits[it].isNotEmpty() }
		val empty = (mornings == 0)
		val offersAlarm = UfgDiaryLogic.offersAlarm(weeksBack, mornings, alarms)

		findViewById<TextView>(R.id.ufg_diary_week).text = weekRange(starts[0], starts[6])
		findViewById<TextView>(R.id.ufg_diary_count).apply {
			text = getString(R.string.ufg_diary_count_spoken, shown.sumOf { it.scans }, shown.size * 2)
			visibility = if (shown.isEmpty()) View.GONE else View.VISIBLE
		}
		findViewById<View>(R.id.ufg_diary_days).visibility = if (empty) View.GONE else View.VISIBLE
		findViewById<TextView>(R.id.ufg_diary_empty).apply {
			setText(if (weeksBack == 0) R.string.ufg_diary_empty else R.string.ufg_diary_empty_past)
			visibility = if (empty) View.VISIBLE else View.GONE
		}
		findViewById<View>(R.id.ufg_diary_empty_note).visibility = if (empty) View.VISIBLE else View.GONE
		findViewById<View>(R.id.ufg_diary_no_alarm).visibility = if (offersAlarm) View.VISIBLE else View.GONE
		findViewById<View>(R.id.ufg_diary_set_alarm).visibility = if (offersAlarm) View.VISIBLE else View.GONE

		// The newest week's end is shown unavailable, not hidden
		findViewById<View>(R.id.ufg_diary_later).isEnabled = (weeksBack > 0)
		findViewById<View>(R.id.ufg_diary_earlier).isEnabled = (weeksBack < MAX_WEEKS)

		list.removeAllViews()

		if (empty)
		{
			return
		}

		rows.forEachIndexed { i, entry ->
			val row = LayoutInflater.from(this).inflate(R.layout.ufg_diary_row, list, false)
			val dayName = dayFormat.format(Date(starts[i]))
			val dayView = row.findViewById<TextView>(if (large) R.id.ufg_row_day_top else R.id.ufg_row_day)
			val status = row.findViewById<TextView>(R.id.ufg_row_status)
			val habitsView = row.findViewById<TextView>(R.id.ufg_row_habits)

			// A name never breaks inside itself; the list wraps between names
			val done = habits[i].joinToString(", ") { it.replace(' ', '\u00A0') }

			if (large)
			{
				fitLarge(row)
			}
			else
			{
				row.findViewById<TextView>(R.id.ufg_row_time).let { time ->
					if (timeWidth == 0) timeWidth = timeColumnWidth(time)
					time.layoutParams.width = timeWidth
				}
			}

			dayView.text = dayName
			dayView.visibility = View.VISIBLE
			habitsView.text = done
			habitsView.visibility = if (done.isEmpty()) View.GONE else View.VISIBLE

			if (entry == null)
			{
				// A day ahead, or one with no morning: its name alone
				dayView.setTextColor(ufgColor(this, R.color.ufg_unlit))
				row.findViewById<View>(R.id.ufg_row_when).visibility = View.GONE
				row.findViewById<View>(R.id.ufg_row_knobs).visibility = View.GONE
				row.minimumHeight = resources.getDimensionPixelSize(R.dimen.ufg_s40)
				row.contentDescription = listOf(dayName, done).filter { it.isNotEmpty() }.joinToString(", ")
				list.addView(row)
				return@forEachIndexed
			}

			val outcome = getString(when (entry.outcome)
			{
				StayUpOutcome.SCANNED_OUTSIDE -> R.string.ufg_outcome_scanned
				StayUpOutcome.NOT_TODAY -> R.string.ufg_outcome_not_today
				StayUpOutcome.LEFT_OPEN -> R.string.ufg_outcome_left_open
				StayUpOutcome.RANG_UNANSWERED -> R.string.ufg_outcome_rang_unanswered
				StayUpOutcome.ALARM_UNANSWERED -> R.string.ufg_outcome_alarm_unanswered
			})

			// A morning on which nobody answered has no time of getting up:
			// none is shown or read out, and what happened stands in its place
			val unanswered = (entry.outcome == StayUpOutcome.ALARM_UNANSWERED)
				|| (entry.outcome == StayUpOutcome.RANG_UNANSWERED)

			// A morning on which the alarm was stopped by typing says so, and
			// its In knob stays empty: no code was scanned for it
			val notes = listOf(if (entry.typed) getString(R.string.ufg_outcome_typed) else "",
				if (unanswered) "" else outcome).filter { it.isNotEmpty() }
			val (time, ampm) = if (unanswered) "" to "" else ufgTimeParts(this, entry.closedAt)

			dayView.setTextColor(ufgColor(this, R.color.ufg_ink))
			row.findViewById<View>(R.id.ufg_row_when).visibility = if (unanswered) View.GONE else View.VISIBLE
			row.findViewById<TextView>(R.id.ufg_row_time).text = time
			row.findViewById<TextView>(R.id.ufg_row_ampm).apply {
				text = ampm
				visibility = if (ampm.isEmpty()) View.GONE else View.VISIBLE
			}
			row.findViewById<TextView>(R.id.ufg_row_unanswered).apply {
				text = outcome
				visibility = if (unanswered) View.VISIBLE else View.GONE
			}
			status.text = notes.joinToString("\n")
			status.visibility = if (notes.isEmpty()) View.GONE else View.VISIBLE
			row.findViewById<UfgKnobView>(R.id.ufg_row_in).isChecked = entry.insideScanned
			row.findViewById<UfgKnobView>(R.id.ufg_row_out).isChecked = entry.outsideScanned

			// Which of the two codes was scanned, as the In and Out knobs show
			// it (0.4.0, part B)
			row.contentDescription = listOf(dayName, if (unanswered) "" else ufgTime(this, entry.closedAt),
				(if (unanswered) listOf(outcome) else notes).joinToString(", "),
				getString(if (entry.insideScanned) R.string.ufg_diary_inside_scanned
					else R.string.ufg_diary_inside_not_scanned),
				getString(if (entry.outsideScanned) R.string.ufg_diary_outside_scanned
					else R.string.ufg_diary_outside_not_scanned), done)
				.filter { it.isNotEmpty() }.joinToString(", ")
			list.addView(row)
		}
	}

	/**
	 * Up for Good: the time column is as wide as the longest time the phone's
	 * own clock can show, measured in the serif, and never narrower than the
	 * layout's 44 dp. A fixed column, drawn for "6:48", cut the last figure of
	 * a 24-hour "09:35" (the owner's phone, 18 December 2026). The serif's
	 * figures differ in width, so the widest stands in every place of a time
	 * of full length ("10:22" on a 12-hour clock, "22:22" on a 24-hour one).
	 */
	private fun timeColumnWidth(time: TextView): Int
	{
		val paint = time.paint
		val sample = ufgTimeParts(this, 22, 22).first
		val widest = "0123456789".maxBy { paint.measureText(it.toString()) }
		val padded = sample.map { if (it.isDigit()) widest else it }.joinToString("")
		val need = kotlin.math.ceil(maxOf(paint.measureText(padded), paint.measureText(sample))).toInt()

		return maxOf(time.layoutParams.width, need + time.paddingStart + time.paddingEnd)
	}

	/**
	 * One day at the largest text: the day's name takes a line of its own,
	 * the time sits at the start with AM in a column of its own, the
	 * knobs keep to the time's line, under their labels, and what happened
	 * and the habits done run under that line.
	 */
	private fun fitLarge(row: View)
	{
		val cell = resources.getDimensionPixelSize(R.dimen.ufg_diary_cell_large)

		row.findViewById<View>(R.id.ufg_row_day).visibility = View.GONE
		row.findViewById<View>(R.id.ufg_row_time).layoutParams.width = LinearLayout.LayoutParams.WRAP_CONTENT
		row.findViewById<View>(R.id.ufg_row_ampm).apply {
			layoutParams.width = resources.getDimensionPixelSize(R.dimen.ufg_diary_ampm_large)
			(layoutParams as ViewGroup.MarginLayoutParams).marginStart = resources.getDimensionPixelSize(R.dimen.ufg_s8)
		}
		row.findViewById<View>(R.id.ufg_row_knobs).layoutParams.height = LinearLayout.LayoutParams.WRAP_CONTENT

		for (id in listOf(R.id.ufg_row_in_cell, R.id.ufg_row_out_cell))
		{
			row.findViewById<View>(id).layoutParams.width = cell
		}

		(row.findViewById<View>(R.id.ufg_row_out_cell).layoutParams as ViewGroup.MarginLayoutParams).marginStart =
			resources.getDimensionPixelSize(R.dimen.ufg_s8)

		// What happened and the habits done run the full width under the
		// time's line, not in the narrow column left of the knobs. A morning
		// nobody answered keeps its words on the line, in the time's place
		val mid = row.findViewById<ViewGroup>(R.id.ufg_row_mid)

		for (id in listOf(R.id.ufg_row_status, R.id.ufg_row_habits))
		{
			val view = row.findViewById<View>(id)

			mid.removeView(view)
			(row as ViewGroup).addView(view, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
				LinearLayout.LayoutParams.WRAP_CONTENT))
		}
	}

	/** The week on show: "6 to 12 Dec", or "29 Nov to 5 Dec" across a month. */
	private fun weekRange(first: Long, last: Long): String
	{
		val a = Calendar.getInstance().apply { timeInMillis = first }
		val b = Calendar.getInstance().apply { timeInMillis = last }
		val sameMonth = (a.get(Calendar.MONTH) == b.get(Calendar.MONTH))
		val full = SimpleDateFormat("d MMM", Locale.getDefault())
		val start = if (sameMonth) SimpleDateFormat("d", Locale.getDefault()).format(Date(first))
			else full.format(Date(first))

		return getString(R.string.ufg_diary_week_range, start, full.format(Date(last)))
	}

	companion object
	{
		private const val STATE_WEEKS = "weeks"
		private const val MAX_WEEKS = 520
	}

}
