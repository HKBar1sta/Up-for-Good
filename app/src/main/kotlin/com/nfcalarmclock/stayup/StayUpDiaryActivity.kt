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
import com.nfcalarmclock.R
import java.text.DateFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The diary: the stamp book. One row a morning, newest first.
 *
 * It states what happened and nothing else: no streaks, no praise, no blame.
 */
class StayUpDiaryActivity
	: AppCompatActivity()
{

	override fun onCreate(savedInstanceState: Bundle?)
	{
		super.onCreate(savedInstanceState)
		setContentView(R.layout.ufg_diary)
	}

	override fun onResume()
	{
		super.onResume()

		val entries = StayUpStore(this).entries().take(MAX_ROWS)
		val list = findViewById<LinearLayout>(R.id.ufg_diary_list)
		val weekAgo = System.currentTimeMillis() - 7 * 24 * 60 * 60 * 1000L
		val week = entries.filter { it.closedAt >= weekAgo }
		val dayFormat = SimpleDateFormat("EEE d MMM", Locale.getDefault())
		val timeFormat = DateFormat.getTimeInstance(DateFormat.SHORT)

		findViewById<TextView>(R.id.ufg_diary_title).text = if (entries.isEmpty())
		{
			getString(R.string.ufg_diary_empty_title)
		}
		else
		{
			getString(R.string.ufg_diary_stamps, week.sumOf { it.stamps }, week.size * 2)
		}

		findViewById<TextView>(R.id.ufg_diary_empty).visibility =
			if (entries.isEmpty()) View.VISIBLE else View.GONE
		findViewById<View>(R.id.ufg_diary_header).visibility =
			if (entries.isEmpty()) View.GONE else View.VISIBLE

		list.removeAllViews()

		for (entry in entries)
		{
			val row = LayoutInflater.from(this).inflate(R.layout.ufg_diary_row, list, false)
			val scanned = (entry.outcome == StayUpOutcome.SCANNED_OUTSIDE)

			row.findViewById<TextView>(R.id.ufg_row_day).text = dayFormat.format(Date(entry.closedAt))
			row.findViewById<TextView>(R.id.ufg_row_time).text =
				if (scanned) timeFormat.format(Date(entry.closedAt)) else "–"
			row.findViewById<TextView>(R.id.ufg_row_status).text = getString(when (entry.outcome)
			{
				StayUpOutcome.SCANNED_OUTSIDE -> R.string.ufg_outcome_scanned
				StayUpOutcome.NOT_TODAY -> R.string.ufg_outcome_not_today
				StayUpOutcome.LEFT_OPEN -> R.string.ufg_outcome_left_open
				StayUpOutcome.RANG_UNANSWERED -> R.string.ufg_outcome_rang_unanswered
				StayUpOutcome.ALARM_UNANSWERED -> R.string.ufg_outcome_alarm_unanswered
			})
			row.findViewById<View>(R.id.ufg_row_stamp_1).setBackgroundResource(
				if (entry.stamps >= 1) R.drawable.ufg_mark_filled else R.drawable.ufg_mark_empty)
			row.findViewById<View>(R.id.ufg_row_stamp_2).setBackgroundResource(
				if (entry.stamps >= 2) R.drawable.ufg_mark_filled else R.drawable.ufg_mark_empty)

			list.addView(row)
		}
	}

	companion object
	{
		private const val MAX_ROWS = 60
	}

}
