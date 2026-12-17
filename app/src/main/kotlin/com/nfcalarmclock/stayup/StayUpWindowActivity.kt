/*
 * Up for Good: the two-code "stay-up window".
 * Added in 2026 to a fork of NFC Alarm Clock. GPL-3.0-or-later.
 */
package com.nfcalarmclock.stayup

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.WindowManager
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import com.nfcalarmclock.R
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The stay-up window (0.4.0: the door ajar, design/mockups/window.html): the
 * deadline on the door, the window as a ruler on the floor, the inside code
 * ticked and the outside code still to scan.
 */
class StayUpWindowActivity
	: AppCompatActivity()
{

	private lateinit var store: StayUpStore
	private val handler = Handler(Looper.getMainLooper())
	private val tick = object : Runnable
	{
		override fun run()
		{
			refresh()
			handler.postDelayed(this, 5_000)
		}
	}

	/**
	 * The window the scanner was started for. A result that comes back after
	 * that window has gone, or another has opened, closes nothing.
	 */
	private var scanFor: Long = 0

	private val scanLauncher =
		registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
			val mode = result.data?.getStringExtra(StayUpScanActivity.EXTRA_MODE)
			val target = scanFor

			scanFor = 0

			if ((result.resultCode == RESULT_OK) && (mode == StayUpScanActivity.MODE_OUTSIDE)
				&& (target != 0L) && !StayUp.isRinging)
			{
				val typed = (result.data?.getBooleanExtra(StayUpScanActivity.EXTRA_TYPED, false) == true)

				close(if (typed) StayUpOutcome.NOT_TODAY else StayUpOutcome.SCANNED_OUTSIDE, target)
			}
		}

	/**
	 * Close the window this screen was showing, then show the morning list
	 * if one was stored, or else the diary.
	 */
	private fun close(outcome: StayUpOutcome, openedAt: Long)
	{
		val closed = StayUp.closeWindow(this, outcome, openedAt = openedAt)

		if (closed == StayUpClosed.NO_WINDOW)
		{
			refresh()
			return
		}

		// The diary cannot open before the phone's first unlock after a restart
		try
		{
			startActivity(if (closed == StayUpClosed.LIST_STORED) UfgMorningActivity.intent(this)
				else Intent(this, StayUpDiaryActivity::class.java))
		}
		catch (_: Exception)
		{
		}

		finish()
	}

	override fun onCreate(savedInstanceState: Bundle?)
	{
		super.onCreate(savedInstanceState)

		// The alarm was most likely stopped over the lock screen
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
		setContentView(R.layout.ufg_window)
		store = StayUpStore(this)

		val door = findViewById<UfgDoorView>(R.id.ufg_door)

		door.opening = 1f
		ufgDoorScreen(
			root = findViewById(R.id.ufg_window_root),
			scroll = findViewById(R.id.ufg_window_scroll),
			room = findViewById(R.id.ufg_window_room),
			column = findViewById(R.id.ufg_window_column),
			bar = findViewById(R.id.ufg_window_bar),
			door = door)
		scanFor = savedInstanceState?.getLong(STATE_SCAN_FOR) ?: 0

		findViewById<View>(R.id.ufg_window_scan).setOnClickListener { scanOutside() }

		// The main screen's key "Scan the outside code" comes this way, so the
		// result is checked here as for this screen's own key
		if ((savedInstanceState == null) && intent.getBooleanExtra(EXTRA_SCAN, false)
			&& store.window.isOpen && !StayUp.isRinging)
		{
			scanOutside()
		}

		findViewById<View>(R.id.ufg_window_not_today).setOnClickListener {
			val target = store.window.openedAt

			showNotTodayDialog(this) {
				if (!StayUp.isRinging && (target != 0L))
				{
					StayUp.closeWindow(this, StayUpOutcome.NOT_TODAY, openedAt = target)
				}
				finish()
			}
		}
	}

	private fun scanOutside()
	{
		scanFor = store.window.openedAt
		scanLauncher.launch(StayUpScanActivity.intent(this, StayUpScanActivity.MODE_OUTSIDE))
	}

	override fun onSaveInstanceState(outState: Bundle)
	{
		super.onSaveInstanceState(outState)
		outState.putLong(STATE_SCAN_FOR, scanFor)
	}

	override fun onResume()
	{
		super.onResume()
		handler.removeCallbacks(tick)
		tick.run()
	}

	override fun onPause()
	{
		super.onPause()
		handler.removeCallbacks(tick)
	}

	/**
	 * Redraw the page from what is stored.
	 */
	private fun refresh()
	{
		val window = store.window

		// Nothing to show, or the alarm is ringing again and its own screen
		// is the one to use
		if (!window.isOpen || StayUp.isRinging)
		{
			finish()
			return
		}

		val now = System.currentTimeMillis()
		val config = store.config
		val late = StayUpLogic.minutesLeft(window, now) <= 0

		findViewById<TextView>(R.id.ufg_window_date).text =
			SimpleDateFormat("EEE d MMM", Locale.getDefault()).format(Date(now))

		// The door: the deadline, labelled; once it has passed, the state
		val deadline = findViewById<View>(R.id.ufg_window_deadline)

		findViewById<UfgTimeRow>(R.id.ufg_window_time_row).show(this, window.deadline)
		deadline.contentDescription = getString(R.string.ufg_window_open_spoken, ufgTime(this, window.deadline))
		deadline.visibility = if (late) View.GONE else View.VISIBLE
		findViewById<View>(R.id.ufg_window_time_up).visibility = if (late) View.VISIBLE else View.GONE

		val wanted = config.wantedThing.trim()

		findViewById<TextView>(R.id.ufg_window_wanted).text = wanted
		findViewById<View>(R.id.ufg_window_wanted).visibility = if (wanted.isEmpty()) View.GONE else View.VISIBLE
		findViewById<View>(R.id.ufg_window_wanted_label).visibility = if (wanted.isEmpty()) View.GONE else View.VISIBLE

		findViewById<UfgRulerView>(R.id.ufg_window_ruler).show(window.openedAt, window.deadline, now)

		// Before the deadline, the two codes; after it, when the alarm rings
		// again, as the time it was set for if this process set it
		findViewById<View>(R.id.ufg_window_rows).visibility = if (late) View.GONE else View.VISIBLE
		findViewById<View>(R.id.ufg_window_late).visibility = if (late) View.VISIBLE else View.GONE

		showKnobRow(findViewById(R.id.ufg_window_inside), true,
			getString(R.string.ufg_code_inside),
			getString(if (window.typed) R.string.ufg_typed_at else R.string.ufg_scanned_at,
				ufgTime(this, window.openedAt)))
		showKnobRow(findViewById(R.id.ufg_window_outside), false,
			getString(R.string.ufg_code_outside), config.outsideLabel)

		val kept = StayUp.secondRing
		val line = StayUpLogic.lateLine(window, kept)
		val body = findViewById<TextView>(R.id.ufg_window_body)

		when (line)
		{
			StayUpLateLine.AT -> body.text = getString(R.string.ufg_window_body_late,
				ufgTime(this, StayUpLogic.secondRingFor(window, kept) ?: 0L))
			StayUpLateLine.SHORTLY -> body.setText(R.string.ufg_window_body_late_unknown)
			StayUpLateLine.NONE -> Unit
		}

		// Setting the alarm again was refused: only what closes the window is said
		body.visibility = if (line == StayUpLateLine.NONE) View.GONE else View.VISIBLE
	}

	companion object
	{
		private const val STATE_SCAN_FOR = "scan_for"

		/** Start the scanner for the outside code at once (0.4.0, the main screen's key). */
		private const val EXTRA_SCAN = "com.nfcalarmclock.stayup.EXTRA_SCAN"

		fun intent(context: Context, scan: Boolean = false): Intent
		{
			return Intent(context, StayUpWindowActivity::class.java)
				.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
				.putExtra(EXTRA_SCAN, scan)
		}
	}

}
