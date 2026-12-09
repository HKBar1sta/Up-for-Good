/*
 * Up for Good: the two-code "stay-up window".
 * Added in 2026 to a fork of NFC Alarm Clock. GPL-3.0-or-later.
 */
package com.nfcalarmclock.stayup

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.nfcalarmclock.R
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * The diary: a week as a timetable. One row a day: when the window was
 * closed, and which of the two codes were scanned.
 *
 * It states what happened and nothing else: no streaks, no praise, no blame.
 */
class StayUpDiaryActivity
	: AppCompatActivity()
{

	/** Weeks back from this one. */
	private var weeksBack = 0

	override fun onCreate(savedInstanceState: Bundle?)
	{
		super.onCreate(savedInstanceState)
		setContentView(R.layout.ufg_diary)
		weeksBack = savedInstanceState?.getInt(STATE_WEEKS) ?: 0

		findViewById<View>(R.id.ufg_diary_back).setOnClickListener { finish() }
		findViewById<View>(R.id.ufg_diary_earlier).setOnClickListener {
			weeksBack = (weeksBack + 1).coerceAtMost(MAX_WEEKS)
			show()
		}
		findViewById<View>(R.id.ufg_diary_later).setOnClickListener {
			weeksBack = (weeksBack - 1).coerceAtLeast(0)
			show()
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
		show()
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
		val first = Date(starts[0])
		val rows = StayUpLogic.entryPerDay(StayUpStore(this).entries(), starts).take(7)
		val shown = rows.filterNotNull()
		val dayFormat = SimpleDateFormat("EEE d", Locale.getDefault())

		findViewById<TextView>(R.id.ufg_diary_title).text =
			getString(R.string.ufg_diary_count, shown.sumOf { it.scans }, shown.size * 2)
		findViewById<TextView>(R.id.ufg_diary_year).text =
			SimpleDateFormat("yyyy  /  MMM  /", Locale.getDefault()).format(first)
		findViewById<TextView>(R.id.ufg_diary_week).text = getString(R.string.ufg_diary_week,
			Calendar.getInstance().apply { time = first }.get(Calendar.WEEK_OF_YEAR))
		findViewById<View>(R.id.ufg_diary_later).visibility = if (weeksBack > 0) View.VISIBLE else View.INVISIBLE
		findViewById<View>(R.id.ufg_diary_empty).visibility = if (shown.isEmpty()) View.VISIBLE else View.GONE

		list.removeAllViews()

		rows.forEachIndexed { i, entry ->
			val row = LayoutInflater.from(this).inflate(R.layout.ufg_diary_row, list, false)
			val isAhead = starts[i] > now
			val dayView = row.findViewById<TextView>(R.id.ufg_row_day)
			val status = row.findViewById<TextView>(R.id.ufg_row_status)
			val boxIn = row.findViewById<UfgTickBox>(R.id.ufg_row_in)
			val boxOut = row.findViewById<UfgTickBox>(R.id.ufg_row_out)

			dayView.text = dayFormat.format(Date(starts[i]))
			dayView.setTextColor(ContextCompat.getColor(this,
				if ((entry == null) || isAhead) R.color.ufg_faint else R.color.ufg_text))

			if (entry == null)
			{
				row.findViewById<View>(R.id.ufg_row_time).visibility = View.GONE
				status.visibility = View.GONE
				boxIn.visibility = View.INVISIBLE
				boxOut.visibility = View.INVISIBLE
			}
			else
			{
				val outcomeNote = getString(when (entry.outcome)
				{
					StayUpOutcome.SCANNED_OUTSIDE -> R.string.ufg_outcome_scanned
					StayUpOutcome.NOT_TODAY -> R.string.ufg_outcome_not_today
					StayUpOutcome.LEFT_OPEN -> R.string.ufg_outcome_left_open
					StayUpOutcome.RANG_UNANSWERED -> R.string.ufg_outcome_rang_unanswered
					StayUpOutcome.ALARM_UNANSWERED -> R.string.ufg_outcome_alarm_unanswered
				})

				// A morning on which the alarm was stopped by typing says so, and
				// its first box stays empty: no code was scanned for it
				val note = listOf(outcomeNote, if (entry.typed) getString(R.string.ufg_outcome_typed) else "")
					.filter { it.isNotEmpty() }.joinToString(" · ")

				row.findViewById<TextView>(R.id.ufg_row_time).text = ufgTime(this, entry.closedAt)
				status.text = note
				status.visibility = if (note.isEmpty()) View.GONE else View.VISIBLE
				boxIn.isChecked = entry.insideScanned
				boxOut.isChecked = entry.outsideScanned
				row.contentDescription = listOf(dayView.text, ufgTime(this, entry.closedAt), note,
					getString(R.string.ufg_diary_count, entry.scans, 2)).filter { it.isNotEmpty() }.joinToString(", ")
			}

			list.addView(row)
		}
	}

	companion object
	{
		private const val STATE_WEEKS = "weeks"
		private const val MAX_WEEKS = 520
	}

}
