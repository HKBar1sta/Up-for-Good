/*
 * Up for Good: the two-code "stay-up window".
 * Added in 2026 to a fork of NFC Alarm Clock. GPL-3.0-or-later.
 */
package com.nfcalarmclock.stayup

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.view.View
import android.view.ViewGroup
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import com.nfcalarmclock.R
import com.nfcalarmclock.alarm.activealarm.NacActiveAlarmLayoutHandler
import com.nfcalarmclock.alarm.db.NacAlarm
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The ringing screen (0.4.0: the door shut, design/mockups/screens.html).
 *
 * First ring: the time on the door, the plan for the morning, the two codes,
 * and one key, "Scan the inside code". When the alarm rings again because the
 * window was missed: the door stands ajar, "Scan the outside code", and "Not
 * today".
 *
 * With no inside code paired, or no outside code, the one key is "Stop the
 * alarm", and it asks for a sentence to be typed. There is no snooze and no
 * plain dismiss.
 */
class StayUpRingLayoutHandler(
	private val activity: AppCompatActivity,
	alarm: NacAlarm?,
	onAlarmActionListener: OnAlarmActionListener,
	private val gate: StayUpGate,
	private val onScan: (mode: String) -> Unit,
	private val onTyped: () -> Unit,
	private val onNotToday: (window: Long) -> Unit,
	private val onPromptShown: (prompt: StayUpRingPrompt, dialog: AlertDialog) -> Unit
) : NacActiveAlarmLayoutHandler(activity, alarm, onAlarmActionListener)
{

	private val store = StayUpStore(activity)

	/** At the largest text sizes the note under the key moves to the end of the scroll. */
	private val large = ufgLargeText(activity)

	/** The screen turned on its side (A2: ufgRingLayout): the key stands on the floor, not in a bar. */
	private val wide = activity.findViewById<View>(R.id.ufg_ring_column) is UfgRingWideLayout

	/** The ringing screen turned, where the screen is turned. */
	private val wideGroup: UfgRingWideLayout?
		get() = activity.findViewById<View>(R.id.ufg_ring_column) as? UfgRingWideLayout

	init
	{
		val door = activity.findViewById<UfgDoorView>(R.id.ufg_door)
		val group = activity.findViewById<View>(R.id.ufg_ring_column)

		if (group is UfgRingWideLayout)
		{
			ufgRingWideScreen(activity.findViewById(R.id.ufg_ring_root), group, door)
		}
		else
		{
			portraitScreen(door)
		}

		// A screen taken away without losing the focus first leaves no receiver behind
		activity.lifecycle.addObserver(object : DefaultLifecycleObserver
		{
			override fun onDestroy(owner: LifecycleOwner) = leaveMinute()
		})
	}

	/** The portrait column, the room scrolling under the key pinned at its foot. */
	private fun portraitScreen(door: UfgDoorView)
	{
		// At 200% the door runs off the left edge, 456 tall, so the time can
		// stand at full size (DESIGN.md, section 5; mockups, large.html)
		if (large)
		{
			ufgLargeDoor(door)
		}

		ufgDoorScreen(
			root = activity.findViewById(R.id.ufg_ring_root),
			scroll = activity.findViewById<ScrollView>(R.id.ufg_ring_scroll),
			room = activity.findViewById(R.id.ufg_ring_room),
			column = activity.findViewById(R.id.ufg_ring_column),
			bar = activity.findViewById(R.id.ufg_ring_bar),
			door = door,
			doorGivesWay = true)
	}

	/**
	 * The time now on the door (0.5.0, part B): the phone's tick each minute,
	 * and a change of the time or the zone, redraw the time and the date and
	 * nothing else, as on the main screen (UfgMainActivity.timeReceiver).
	 */
	private val timeReceiver = object : BroadcastReceiver()
	{
		override fun onReceive(context: Context, intent: Intent)
		{
			showNow()
		}
	}

	/** Whether [timeReceiver] is registered (read by the test). */
	internal var timeReceiverOn = false
		private set

	/** The time and the date now, on the door. */
	private fun showNow()
	{
		val now = UfgMainClock.now()

		text(R.id.ufg_ring_date).text = SimpleDateFormat("EEE d MMM", Locale.getDefault()).format(Date(now))
		activity.findViewById<UfgTimeRow>(R.id.ufg_ring_time_row).show(activity, now)
	}

	/** Follow the minute; once only, however often it is asked. */
	private fun followMinute()
	{
		if (timeReceiverOn)
		{
			return
		}

		val filter = IntentFilter().apply {
			addAction(Intent.ACTION_TIME_TICK)
			addAction(Intent.ACTION_TIME_CHANGED)
			addAction(Intent.ACTION_TIMEZONE_CHANGED)
		}

		// The system's broadcasts still arrive at a receiver not exported
		ContextCompat.registerReceiver(activity, timeReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
		timeReceiverOn = true
	}

	private fun leaveMinute()
	{
		if (timeReceiverOn)
		{
			activity.unregisterReceiver(timeReceiver)
			timeReceiverOn = false
		}
	}

	override fun setup(context: Context)
	{
		val config = store.config
		val window = store.window
		val isAgain = (gate == StayUpGate.OUTSIDE)

		showNow()

		// While the window is open the door stands ajar, and more light comes in
		activity.findViewById<UfgDoorView>(R.id.ufg_door).opening = if (isAgain) 1f else 0f

		// The plan written the evening before
		show(R.id.ufg_ring_wanted_label, R.id.ufg_ring_wanted, config.wantedThing)
		show(R.id.ufg_ring_step_label, R.id.ufg_ring_step,
			if (isAgain) activity.getString(R.string.ufg_ring_again_step) else config.firstStep)

		// At the second ring the sentence is not a first step: it stands alone,
		// closer to the floor line (upright; turned, it stands where the step does)
		val step = text(R.id.ufg_ring_step)

		if (!wide)
		{
			(step.layoutParams as ViewGroup.MarginLayoutParams).topMargin = activity.resources.getDimensionPixelSize(
				if (isAgain) R.dimen.ufg_s16 else R.dimen.ufg_s4)
		}

		wideGroup?.again = isAgain

		if (isAgain)
		{
			text(R.id.ufg_ring_step_label).visibility = View.GONE
		}

		// The morning's two codes, each with its knob: the fill is the kind,
		// the tick is the state
		val notPaired = activity.getString(R.string.ufg_code_not_paired)

		showKnobRow(activity.findViewById(R.id.ufg_ring_inside), isAgain,
			activity.getString(R.string.ufg_code_inside),
			when
			{
				isAgain -> activity.getString(if (window.typed) R.string.ufg_typed_at else R.string.ufg_scanned_at,
					// The time and its AM or PM kept on one line
					ufgTime(activity, window.openedAt).replace(' ', '\u00A0'))
				config.insideHash.isEmpty() -> notPaired
				else -> config.insideLabel
			},
			// With no outside code a sentence stops the alarm (0.5.0, part B)
			isAwaited = config.insideHash.isNotEmpty() && config.outsideHash.isNotEmpty())
		showKnobRow(activity.findViewById(R.id.ufg_ring_outside), false,
			activity.getString(R.string.ufg_code_outside),
			if (config.outsideHash.isEmpty()) notPaired else config.outsideLabel,
			isAwaited = config.outsideHash.isNotEmpty())

		val button = text(R.id.ufg_ring_button)
		val notToday = text(R.id.ufg_ring_not_today)

		notToday.visibility = if (isAgain) View.VISIBLE else View.GONE
		notToday.setOnClickListener { showPrompt(promptFor(StayUpRingPrompt.Kind.NOT_TODAY)) }

		when (StayUpLogic.asksFor(gate))
		{
			StayUpAsk.OUTSIDE_CODE ->
			{
				button.setText(R.string.ufg_scan_outside)
				button.setOnClickListener { onScan(StayUpScanActivity.MODE_OUTSIDE) }
				wideGroup?.typingNote = null
				showNote(null)
			}

			StayUpAsk.INSIDE_CODE ->
			{
				button.setText(R.string.ufg_scan_inside)
				button.setOnClickListener { onScan(StayUpScanActivity.MODE_INSIDE) }
				showTyping()
			}

			StayUpAsk.SENTENCE ->
			{
				// No inside code is paired, or no outside code: the alarm stops
				// once a sentence has been typed, and the note and the sheet say
				// which is missing
				val noInside = config.insideHash.isEmpty()
				val note = when
				{
					gate == StayUpGate.INSIDE_OPEN -> R.string.ufg_ring_note_no_inside
					noInside -> R.string.ufg_ring_note_no_codes
					else -> R.string.ufg_ring_note_no_outside
				}

				button.setText(R.string.ufg_ring_stop)
				wideGroup?.typingNote = null
				showNote(activity.getString(note))
				button.setOnClickListener { showPrompt(promptFor(StayUpRingPrompt.Kind.STOP)) }
			}
		}
	}

	override fun start(context: Context)
	{
		followMinute()
		showNow()

		// The wait may have ended while the screen was not in front
		if (gate == StayUpGate.INSIDE)
		{
			showTyping()
		}
	}

	override fun stop(context: Context)
	{
		leaveMinute()
		text(R.id.ufg_ring_type).removeCallbacks(showTypingLater)
	}

	private val showTypingLater = Runnable { showTyping() }

	/**
	 * The note under the key, or at the end of the scroll at the largest text
	 * sizes; null for none.
	 */
	private fun showNote(note: String?)
	{
		val atEnd = large && !wide
		val here = text(if (atEnd) R.id.ufg_ring_type_note_end else R.id.ufg_ring_type_note)

		// Turned, the note has one place, in the key's column
		activity.findViewById<TextView?>(if (atEnd) R.id.ufg_ring_type_note else R.id.ufg_ring_type_note_end)
			?.visibility = View.GONE
		here.text = note ?: ""
		here.visibility = if (note == null) View.GONE else View.VISIBLE
	}

	/**
	 * For a code that is lost or will not scan: once the alarm has rung for
	 * the set time, words can be typed in its place. Until then a line says
	 * so, without a clock counting down.
	 */
	private fun showTyping()
	{
		val key = text(R.id.ufg_ring_type)
		val wait = store.typingWaitMinutes
		val since = StayUp.ringingSince
		val now = android.os.SystemClock.elapsedRealtime()

		val waitNote = activity.resources.getQuantityString(R.plurals.ufg_type_note, wait, wait)

		key.removeCallbacks(showTypingLater)

		// Turned, the key's column keeps room for both: the footnote, and the
		// text key that takes its place, so that nothing moves when it does
		wideGroup?.typingNote = waitNote

		if (StayUpLogic.typingAllowed(since, now, wait))
		{
			showNote(null)
			key.visibility = View.VISIBLE
			key.setOnClickListener {
				showPrompt(promptFor(StayUpRingPrompt.Kind.WORDS, StayUpLogic.freshWords()))
			}
		}
		else
		{
			showNote(waitNote)
			key.visibility = View.GONE

			// Look again when the time is up (or shortly, if the start of the
			// ring is not known yet)
			val left = if (since > 0) since + wait * 60_000L - now else 5_000L

			key.postDelayed(showTypingLater, left.coerceIn(1_000L, 11 * 60_000L))
		}
	}

	/** A prompt opened now, for the ring in hand (0.4.0, gate 3). */
	private fun promptFor(kind: StayUpRingPrompt.Kind, words: String = ""): StayUpRingPrompt =
		StayUpRingPrompt(kind, alarmId = alarm?.id ?: 0L, ringFor = StayUp.reRingWindow, words = words)

	/**
	 * Show one of the screen's typing prompts (0.4.0, gate 3): opened now, or
	 * opened again, with what was typed, when the screen was made again. "Not
	 * today" answers for the ring it was opened for.
	 */
	fun showPrompt(prompt: StayUpRingPrompt, typed: String = "")
	{
		val dialog = when (prompt.kind)
		{
			StayUpRingPrompt.Kind.STOP ->
			{
				val lead = if (store.config.insideHash.isEmpty()) R.string.ufg_ring_stop_lead
					else R.string.ufg_ring_stop_lead_no_outside

				showSentenceDialog(activity, R.string.ufg_ring_stop, lead, null,
					R.string.ufg_ring_stop_sentence, R.string.ufg_ring_stop_confirm,
					{ alarm?.let { onAlarmActionListener.onDismiss(it) } }, typed = typed)
			}

			StayUpRingPrompt.Kind.WORDS ->
				showWordsDialog(activity, R.string.ufg_type_title, R.string.ufg_type_lead, R.string.ufg_type_after,
					R.string.ufg_ring_stop_confirm, words = prompt.words, typed = typed) { onTyped() }

			StayUpRingPrompt.Kind.NOT_TODAY ->
				showNotTodayDialog(activity, typed = typed) { onNotToday(prompt.ringFor) }
		}

		onPromptShown(prompt, dialog)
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

/**
 * A typing prompt open on the ringing screen (0.4.0, gate 3), kept when the
 * screen is made again: which one, the ring it was opened for (the alarm, and
 * the window whose second ring it was, or 0), and the words it showed.
 */
data class StayUpRingPrompt(
	val kind: Kind,
	val alarmId: Long,
	val ringFor: Long,
	val words: String = "")
{

	enum class Kind
	{
		/** The sentence that stops the alarm when a code is not paired. */
		STOP,

		/** The words typed in place of the inside code. */
		WORDS,

		/** "Not today", at the second ring. */
		NOT_TODAY
	}

	/** Whether the ring in hand is still the one it was opened for. */
	fun isFor(isRinging: Boolean, ringingAlarmId: Long, reRingWindow: Long): Boolean =
		isRinging && (alarmId == ringingAlarmId) && (ringFor == reRingWindow)

}
