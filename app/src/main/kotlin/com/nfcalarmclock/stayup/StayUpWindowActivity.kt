/*
 * Up for Good: the two-code "stay-up window".
 * Added in 2026 to a fork of NFC Alarm Clock. GPL-3.0-or-later.
 */
package com.nfcalarmclock.stayup

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.content.Intent
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.animation.AccelerateDecelerateInterpolator
import android.widget.EditText
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.nfcalarmclock.R
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The stay-up window (0.4.0: the door ajar, design/mockups/window.html): the
 * deadline on the door, the window as a ruler on the floor, the inside code
 * ticked and the outside code still to scan. Turned on its side, laid out
 * across the floor as the ringing screen is (ufgWindowLayout).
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

	/** The "Not today" prompt while it is open, and the window it is for. */
	private var notToday: AlertDialog? = null
	private var notTodayFor = 0L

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
	 * The screen to open once the door has opened (0.4.0): set only by the
	 * close that opened it, and taken by [goOn], which opens it once.
	 */
	private var next: Intent? = null

	/** The door opening, while it moves. */
	private var opener: ValueAnimator? = null

	/**
	 * Close the window this screen was showing, then show the morning list
	 * if one was stored, or else the diary. The closing, its diary line, the
	 * cancelling and the storing of the list are all done first; only then,
	 * after the outside code, does the door open (0.4.0).
	 */
	private fun close(outcome: StayUpOutcome, openedAt: Long)
	{
		val closed = StayUp.closeWindow(this, outcome, openedAt = openedAt)

		if (closed == StayUpClosed.NO_WINDOW)
		{
			refresh()
			return
		}

		next = if (closed == StayUpClosed.LIST_STORED) UfgMorningActivity.intent(this)
			else Intent(this, StayUpDiaryActivity::class.java)

		if ((outcome == StayUpOutcome.SCANNED_OUTSIDE) && doorMoves())
		{
			openDoor()
		}
		else
		{
			goOn()
		}
	}

	/** Whether the phone's animations are on. */
	private fun doorMoves(): Boolean = UfgMainLogic.doorMoves(Build.VERSION.SDK_INT,
		// Asked only on Android 8 and later; the check is for Lint, which cannot see the rule's
		animatorsEnabled = { (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) || ValueAnimator.areAnimatorsEnabled() },
		durationScale = { Settings.Global.getFloat(contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) })

	/**
	 * The one staged movement: the door goes from ajar to open, and the
	 * morning sweeps across the screen from its latch side. At its end, or at
	 * a tap, or when the screen is left or turned, the next screen opens.
	 */
	private fun openDoor()
	{
		val root = findViewById<ViewGroup>(R.id.ufg_window_root)
		val door = findViewById<UfgDoorView>(R.id.ufg_door)
		val latch = Rect(0, 0, door.width - door.crackWidth, door.height)

		handler.removeCallbacks(tick)
		root.offsetDescendantRectToMyCoords(door, latch)

		val sweep = UfgSweepDrawable(this, latch.right.toFloat())

		root.foreground = sweep
		opener = ValueAnimator.ofFloat(1f, 2f).apply {
			duration = DOOR_OPENS_MS
			interpolator = AccelerateDecelerateInterpolator()
			addUpdateListener {
				val value = it.animatedValue as Float

				door.opening = value
				sweep.share = value - 1f
			}
			addListener(object : AnimatorListenerAdapter()
			{
				override fun onAnimationEnd(animation: Animator)
				{
					goOn()
				}
			})
			start()
		}
	}

	/**
	 * Open the screen the door leads to, and close this one. Only once: the
	 * screen to open is taken as it is opened, so a second call (the
	 * movement's end after a tap, a pause after the end) finds none.
	 */
	private fun goOn()
	{
		val screen = next ?: return

		next = null
		wentOn = true
		opener?.cancel()
		opener = null

		// The diary cannot open before the phone's first unlock after a restart
		try
		{
			startActivity(screen)
		}
		catch (_: Exception)
		{
		}

		finish()
	}

	/** This screen has opened the next one: made again after a turn, it only closes. */
	private var wentOn = false

	/** A tap anywhere while the door opens goes straight on, and reaches nothing under it. */
	override fun dispatchTouchEvent(ev: MotionEvent): Boolean
	{
		if (next == null)
		{
			return super.dispatchTouchEvent(ev)
		}

		if (ev.actionMasked == MotionEvent.ACTION_DOWN)
		{
			goOn()
		}

		return true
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
		setContentView(ufgWindowLayout(this))
		store = StayUpStore(this)

		// Turned while the door was opening: the next screen is open already
		if (savedInstanceState?.getBoolean(STATE_WENT_ON) == true)
		{
			finish()
			return
		}

		val door = findViewById<UfgDoorView>(R.id.ufg_door)
		val group = findViewById<View>(R.id.ufg_window_column)

		door.opening = 1f

		// Turned, across the floor, the key on the floor (ufgWindowLayout);
		// upright, the room scrolls under the keys pinned at its foot
		if (group is UfgRingWideLayout)
		{
			ufgRingWideScreen(findViewById(R.id.ufg_window_root), group, door)
		}
		else
		{
			// At the largest text, the ringing screen's door, which grows with
			// a long plan: the room scrolls to the rest of it (0.5.0, part B)
			if (ufgLargeText(this))
			{
				ufgLargeDoor(door)
			}

			ufgDoorScreen(
				root = findViewById(R.id.ufg_window_root),
				scroll = findViewById(R.id.ufg_window_scroll),
				room = findViewById(R.id.ufg_window_room),
				column = group,
				bar = findViewById(R.id.ufg_window_bar),
				door = door,
				doorGivesWay = true)
		}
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
			showNotToday(store.window.openedAt, typed = "")
		}

		// Up for Good 0.4.0, push review: after a turn of the phone, the
		// "Not today" prompt that was open, with what was typed, for the
		// same window only
		val notTodayTarget = savedInstanceState?.getLong(STATE_NOT_TODAY_FOR) ?: 0L

		if ((notTodayTarget != 0L) && store.window.isOpen && (store.window.openedAt == notTodayTarget))
		{
			showNotToday(notTodayTarget, savedInstanceState?.getString(STATE_NOT_TODAY_TYPED) ?: "")
		}
	}

	/**
	 * The "Not today" prompt for the window opened at [target].
	 */
	private fun showNotToday(target: Long, typed: String)
	{
		notTodayFor = target
		notToday = showNotTodayDialog(this, typed = typed) {
			if (!StayUp.isRinging && (target != 0L))
			{
				StayUp.closeWindow(this, StayUpOutcome.NOT_TODAY, openedAt = target)
			}
			finish()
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
		outState.putBoolean(STATE_WENT_ON, wentOn)

		val open = notToday?.takeIf { it.isShowing }

		if (open != null)
		{
			outState.putLong(STATE_NOT_TODAY_FOR, notTodayFor)
			outState.putString(STATE_NOT_TODAY_TYPED,
				open.findViewById<EditText>(R.id.ufg_typing_field)?.text?.toString() ?: "")
		}
	}

	override fun onDestroy()
	{
		// Not left open over a screen that is gone (a turn opens it again)
		notToday?.dismiss()
		super.onDestroy()
	}

	override fun onResume()
	{
		super.onResume()
		handler.removeCallbacks(tick)

		// The window is closed and the door is opening: nothing to redraw
		if (next == null)
		{
			tick.run()
		}
	}

	override fun onPause()
	{
		super.onPause()
		handler.removeCallbacks(tick)

		// Left, or turned, while the door opens: the movement ends here and the
		// next screen opens now
		goOn()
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
				ufgTime(this, window.openedAt).replace(' ', '\u00A0')))
		showKnobRow(findViewById(R.id.ufg_window_outside), false,
			getString(R.string.ufg_code_outside), config.outsideLabel)

		val kept = StayUp.secondRing
		val line = StayUpLogic.lateLine(window, kept)
		val body = findViewById<TextView>(R.id.ufg_window_body)

		when (line)
		{
			StayUpLateLine.AT -> body.text = getString(
				if (StayUpLogic.hasRungAgain(window, kept, now)) R.string.ufg_window_body_rang
				else R.string.ufg_window_body_late,
				// The time and its AM or PM kept on one line (a narrow column, turned)
				ufgTime(this, StayUpLogic.secondRingFor(window, kept) ?: 0L).replace(' ', '\u00A0'))
			StayUpLateLine.SHORTLY -> body.setText(R.string.ufg_window_body_late_unknown)
			StayUpLateLine.NONE -> Unit
		}

		// Setting the alarm again was refused: only what closes the window is said
		body.visibility = if (line == StayUpLateLine.NONE) View.GONE else View.VISIBLE
	}

	companion object
	{
		private const val STATE_SCAN_FOR = "scan_for"
		private const val STATE_WENT_ON = "went_on"
		private const val STATE_NOT_TODAY_FOR = "not_today_for"
		private const val STATE_NOT_TODAY_TYPED = "not_today_typed"

		/** The door opens in this long (0.4.0; to be judged on the phone). */
		private const val DOOR_OPENS_MS = 400L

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
