/*
 * Up for Good: the two-code "stay-up window".
 * Added in 2026 to a fork of NFC Alarm Clock. GPL-3.0-or-later.
 */
package com.nfcalarmclock.stayup

import android.content.Context
import android.view.View
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.nfcalarmclock.R
import com.nfcalarmclock.alarm.activealarm.NacActiveAlarmLayoutHandler
import com.nfcalarmclock.alarm.db.NacAlarm
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The ringing screen.
 *
 * First ring: the plan for the morning and one key, "Scan the inside code".
 * When the alarm rings again because the window was missed: "Scan the outside
 * code", and "Not today".
 *
 * With no inside code paired, the one key is "Stop the alarm", and it asks
 * for a sentence to be typed. There is no snooze and no plain dismiss.
 */
class StayUpRingLayoutHandler(
	private val activity: AppCompatActivity,
	alarm: NacAlarm?,
	onAlarmActionListener: OnAlarmActionListener,
	private val gate: StayUpGate,
	private val onScan: (mode: String) -> Unit,
	private val onTyped: () -> Unit,
	private val onNotToday: () -> Unit
) : NacActiveAlarmLayoutHandler(activity, alarm, onAlarmActionListener)
{

	private val store = StayUpStore(activity)

	override fun setup(context: Context)
	{
		val config = store.config
		val window = store.window
		val isAgain = (gate == StayUpGate.OUTSIDE)

		text(R.id.ufg_ring_date).text = SimpleDateFormat("EEE d MMM", Locale.getDefault()).format(Date())
		text(R.id.ufg_ring_time).text = ufgTime(activity, System.currentTimeMillis())

		// The plan written the evening before
		show(R.id.ufg_ring_wanted_label, R.id.ufg_ring_wanted, config.wantedThing)
		show(R.id.ufg_ring_step_label, R.id.ufg_ring_step,
			if (isAgain) activity.getString(R.string.ufg_ring_again_step) else config.firstStep)

		// At the second ring the sentence is not a first step: it stands alone
		if (isAgain)
		{
			text(R.id.ufg_ring_step_label).visibility = View.GONE
		}

		// The morning's two codes
		val inside = activity.findViewById<View>(R.id.ufg_ring_inside)
		val outside = activity.findViewById<View>(R.id.ufg_ring_outside)

		showTickRow(inside, isAgain, activity.getString(R.string.ufg_code_inside),
			if (isAgain) activity.getString(
				if (window.typed) R.string.ufg_typed_at else R.string.ufg_scanned_at,
				ufgTime(activity, window.openedAt))
			else config.insideLabel)
		showTickRow(outside, false, activity.getString(R.string.ufg_code_outside), config.outsideLabel)
		inside.visibility = if (config.insideHash.isEmpty() && !isAgain) View.GONE else View.VISIBLE
		outside.visibility = if (config.outsideHash.isEmpty()) View.GONE else View.VISIBLE

		val button = text(R.id.ufg_ring_button)
		val notToday = text(R.id.ufg_ring_not_today)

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
				showTyping()
			}

			else ->
			{
				// No inside code is paired (and perhaps no outside code
				// either): the alarm stops once a sentence has been typed
				button.setText(R.string.ufg_ring_stop)
				button.setOnClickListener {
					showSentenceDialog(activity, R.string.ufg_ring_stop, R.string.ufg_ring_stop_message,
						R.string.ufg_ring_stop_sentence, R.string.ufg_ring_stop_confirm) {
						alarm?.let { onAlarmActionListener.onDismiss(it) }
					}
				}
			}
		}
	}

	override fun start(context: Context)
	{
		text(R.id.ufg_ring_time).text = ufgTime(activity, System.currentTimeMillis())

		// The wait may have ended while the screen was not in front
		if (gate == StayUpGate.INSIDE)
		{
			showTyping()
		}
	}

	override fun stop(context: Context)
	{
		text(R.id.ufg_ring_type).removeCallbacks(showTypingLater)
	}

	private val showTypingLater = Runnable { showTyping() }

	/**
	 * For a code that is lost or will not scan: once the alarm has rung for
	 * the set time, words can be typed in its place. Until then a line says
	 * so, without a clock counting down.
	 */
	private fun showTyping()
	{
		val note = text(R.id.ufg_ring_type_note)
		val key = text(R.id.ufg_ring_type)
		val wait = store.typingWaitMinutes
		val since = StayUp.ringingSince
		val now = android.os.SystemClock.elapsedRealtime()

		key.removeCallbacks(showTypingLater)

		if (StayUpLogic.typingAllowed(since, now, wait))
		{
			note.visibility = View.GONE
			key.visibility = View.VISIBLE
			key.setOnClickListener {
				showWordsDialog(activity, R.string.ufg_type_title, R.string.ufg_type_message,
					R.string.ufg_ring_stop_confirm) { onTyped() }
			}
		}
		else
		{
			note.text = activity.resources.getQuantityString(R.plurals.ufg_type_note, wait, wait)
			note.visibility = View.VISIBLE
			key.visibility = View.GONE

			// Look again when the time is up (or shortly, if the start of the
			// ring is not known yet)
			val left = if (since > 0) since + wait * 60_000L - now else 5_000L

			key.postDelayed(showTypingLater, left.coerceIn(1_000L, 11 * 60_000L))
		}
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
