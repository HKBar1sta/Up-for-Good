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
 * The stay-up window: the inside code is ticked, the outside code is open,
 * and a ruler shows the time left to reach it.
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

		setContentView(R.layout.ufg_window)
		store = StayUpStore(this)
		scanFor = savedInstanceState?.getLong(STATE_SCAN_FOR) ?: 0

		findViewById<View>(R.id.ufg_window_scan).setOnClickListener {
			scanFor = store.window.openedAt
			scanLauncher.launch(StayUpScanActivity.intent(this, StayUpScanActivity.MODE_OUTSIDE))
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
		val minutes = StayUpLogic.minutesLeft(window, now)

		findViewById<TextView>(R.id.ufg_window_date).text =
			SimpleDateFormat("EEE d MMM", Locale.getDefault()).format(Date(now))

		findViewById<TextView>(R.id.ufg_window_minutes).text = if (minutes > 0)
		{
			resources.getQuantityString(R.plurals.ufg_minutes_left, minutes, minutes)
		}
		else
		{
			getString(R.string.ufg_time_is_up)
		}
		findViewById<View>(R.id.ufg_window_left).visibility = if (minutes > 0) View.VISIBLE else View.INVISIBLE

		findViewById<UfgRulerView>(R.id.ufg_window_ruler).apply {
			fraction = StayUpLogic.fractionUsed(window, now)
			nowLabel = ufgTime(context, now)
		}
		findViewById<TextView>(R.id.ufg_window_start).text = ufgTime(this, window.openedAt)
		findViewById<TextView>(R.id.ufg_window_end).text = ufgTime(this, window.deadline)

		showTickRow(findViewById(R.id.ufg_window_inside), true, getString(R.string.ufg_code_inside),
			getString(if (window.typed) R.string.ufg_typed_at else R.string.ufg_scanned_at,
				ufgTime(this, window.openedAt)))
		showTickRow(findViewById(R.id.ufg_window_outside), false, getString(R.string.ufg_code_outside),
			config.outsideLabel)

		findViewById<TextView>(R.id.ufg_window_body).text = when
		{
			minutes <= 0 -> getString(R.string.ufg_window_body_late)
			config.wantedThing.isNotBlank() -> getString(R.string.ufg_window_body_wanted, config.wantedThing.trim())
			else -> getString(R.string.ufg_window_body)
		}
	}

	companion object
	{
		private const val STATE_SCAN_FOR = "scan_for"

		fun intent(context: Context): Intent
		{
			return Intent(context, StayUpWindowActivity::class.java)
				.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
		}
	}

}
