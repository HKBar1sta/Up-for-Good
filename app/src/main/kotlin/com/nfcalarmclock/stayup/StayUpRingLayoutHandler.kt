/*
 * Up for Good: the two-code "stay-up window".
 * Added in 2026 to a fork of NFC Alarm Clock. GPL-3.0-or-later.
 */
package com.nfcalarmclock.stayup

import android.content.Context
import android.view.View
import android.widget.Button
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.nfcalarmclock.R
import com.nfcalarmclock.alarm.activealarm.NacActiveAlarmLayoutHandler
import com.nfcalarmclock.alarm.db.NacAlarm
import java.text.DateFormat
import java.util.Date

/**
 * The ringing screen when the two codes are in use.
 *
 * First ring: the plan for the morning and one button, "Scan the inside code".
 * When the alarm rings again because the window was missed: "Scan the outside
 * code", and "Not today".
 *
 * There is no snooze and no plain dismiss here.
 */
class StayUpRingLayoutHandler(
	private val activity: AppCompatActivity,
	alarm: NacAlarm?,
	onAlarmActionListener: OnAlarmActionListener,
	private val gate: StayUpGate,
	private val onScan: (mode: String) -> Unit,
	private val onNotToday: () -> Unit
) : NacActiveAlarmLayoutHandler(activity, alarm, onAlarmActionListener)
{

	private val store = StayUpStore(activity)

	override fun setup(context: Context)
	{
		val config = store.config
		val window = store.window
		val now = Date()
		val timeFormat = DateFormat.getTimeInstance(DateFormat.SHORT)
		val isAgain = (gate == StayUpGate.OUTSIDE)
		val usesNfc = shouldUseNfc

		text(R.id.ufg_ring_date).text = DateFormat.getDateInstance(DateFormat.FULL).format(now)
		text(R.id.ufg_ring_time).text = timeFormat.format(now)

		// The plan written the evening before
		show(R.id.ufg_ring_wanted_label, R.id.ufg_ring_wanted, config.wantedThing)
		show(R.id.ufg_ring_step_label, R.id.ufg_ring_step,
			if (isAgain) activity.getString(R.string.ufg_ring_again_step) else config.firstStep)

		// The day's two stamps
		setStamp(text(R.id.ufg_ring_stamp_inside), isAgain,
			if (isAgain) activity.getString(R.string.ufg_stamp_inside_at, timeFormat.format(Date(window.openedAt)))
			else activity.getString(R.string.ufg_stamp_inside_not_yet), onDark = true)
		setStamp(text(R.id.ufg_ring_stamp_outside), false,
			activity.getString(R.string.ufg_stamp_outside_not_yet), onDark = true)

		val button = activity.findViewById<Button>(R.id.ufg_ring_button)
		val note = text(R.id.ufg_ring_note)
		val notToday = text(R.id.ufg_ring_not_today)

		note.visibility = View.GONE
		notToday.visibility = if (isAgain) View.VISIBLE else View.GONE
		notToday.setOnClickListener { onNotToday() }

		when (gate)
		{
			StayUpGate.OUTSIDE ->
			{
				button.setText(R.string.ufg_scan_outside)
				button.setOnClickListener { onScan(StayUpScanActivity.MODE_OUTSIDE) }
			}

			StayUpGate.INSIDE ->
			{
				button.setText(R.string.ufg_scan_inside)
				button.setOnClickListener { onScan(StayUpScanActivity.MODE_INSIDE) }

				if (usesNfc)
				{
					note.setText(R.string.ufg_ring_nfc_note)
					note.visibility = View.VISIBLE
				}
			}

			else ->
			{
				// No inside code is paired. The alarm's own NFC tag, if it has
				// one, is the inside code; otherwise a plain button stops it
				if (usesNfc)
				{
					button.visibility = View.GONE
					note.setText(R.string.ufg_ring_nfc_only)
					note.visibility = View.VISIBLE
				}
				else
				{
					button.setText(R.string.ufg_ring_stop)
					button.setOnClickListener { alarm?.let { onAlarmActionListener.onDismiss(it) } }
				}
			}
		}
	}

	override fun start(context: Context)
	{
		text(R.id.ufg_ring_time).text = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date())
	}

	override fun stop(context: Context)
	{
	}

	private fun text(id: Int): TextView = activity.findViewById(id)

	private fun show(labelId: Int, textId: Int, value: String)
	{
		val visibility = if (value.isBlank()) View.GONE else View.VISIBLE

		text(labelId).visibility = visibility
		text(textId).visibility = visibility
		text(textId).text = value.trim()
	}

}
