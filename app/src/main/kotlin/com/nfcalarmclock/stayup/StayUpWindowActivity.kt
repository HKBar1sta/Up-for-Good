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
import android.widget.Button
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import com.nfcalarmclock.R
import java.text.DateFormat
import java.util.Date

/**
 * The stay-up window: the inside stamp is on the page, the outside stamp is
 * open, and a ruler shows the time left to reach the outside code.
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

	private val scanLauncher =
		registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
			if ((result.resultCode == RESULT_OK) && !StayUp.isRinging)
			{
				val typed = (result.data?.getBooleanExtra(StayUpScanActivity.EXTRA_TYPED, false) == true)

				StayUp.closeWindow(this,
					if (typed) StayUpOutcome.NOT_TODAY else StayUpOutcome.SCANNED_OUTSIDE)

				// The diary cannot open before the phone's first unlock after a restart
				try
				{
					startActivity(Intent(this, StayUpDiaryActivity::class.java))
				}
				catch (_: Exception)
				{
				}

				finish()
			}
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

		findViewById<Button>(R.id.ufg_window_scan).setOnClickListener {
			scanLauncher.launch(StayUpScanActivity.intent(this, StayUpScanActivity.MODE_OUTSIDE))
		}

		findViewById<TextView>(R.id.ufg_window_not_today).setOnClickListener {
			showNotTodayDialog(this) {
				if (!StayUp.isRinging)
				{
					StayUp.closeWindow(this, StayUpOutcome.NOT_TODAY)
				}
				finish()
			}
		}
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
		val timeFormat = DateFormat.getTimeInstance(DateFormat.SHORT)
		val minutes = StayUpLogic.minutesLeft(window, now)

		findViewById<TextView>(R.id.ufg_window_date).text =
			DateFormat.getDateInstance(DateFormat.FULL).format(Date(now))

		setStamp(findViewById(R.id.ufg_window_stamp_inside), true,
			getString(R.string.ufg_stamp_inside_at, timeFormat.format(Date(window.openedAt))))
		setStamp(findViewById(R.id.ufg_window_stamp_outside), false,
			getString(R.string.ufg_stamp_outside_open))

		findViewById<TextView>(R.id.ufg_window_minutes).text = if (minutes > 0)
		{
			resources.getQuantityString(R.plurals.ufg_minutes_left, minutes, minutes)
		}
		else
		{
			getString(R.string.ufg_time_is_up)
		}

		findViewById<StayUpRulerView>(R.id.ufg_window_ruler).fraction =
			StayUpLogic.fractionUsed(window, now)
		findViewById<TextView>(R.id.ufg_window_start).text = timeFormat.format(Date(window.openedAt))
		findViewById<TextView>(R.id.ufg_window_end).text = timeFormat.format(Date(window.deadline))

		val body = findViewById<TextView>(R.id.ufg_window_body)
		body.text = when
		{
			minutes <= 0 -> getString(R.string.ufg_window_body_late)
			config.wantedThing.isNotBlank() -> getString(R.string.ufg_window_body_wanted, config.wantedThing.trim())
			else -> getString(R.string.ufg_window_body)
		}
		body.visibility = View.VISIBLE
	}

	companion object
	{
		fun intent(context: Context): Intent
		{
			return Intent(context, StayUpWindowActivity::class.java)
				.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
		}
	}

}
