/*
 * Up for Good: the two-code "stay-up window".
 * Added in 2026 to a fork of NFC Alarm Clock. GPL-3.0-or-later.
 */
package com.nfcalarmclock.stayup

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.WindowManager
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.google.zxing.ResultPoint
import com.journeyapps.barcodescanner.BarcodeCallback
import com.journeyapps.barcodescanner.BarcodeResult
import com.journeyapps.barcodescanner.CameraPreview
import com.journeyapps.barcodescanner.DecoratedBarcodeView
import com.nfcalarmclock.R
import com.nfcalarmclock.log.NacLog

/**
 * The camera screen that reads a QR code or barcode.
 *
 * It either hands back what it read (pairing), or only finishes once it has
 * read the code it was asked for (inside, outside). The picture never leaves
 * the camera preview.
 */
class StayUpScanActivity
	: AppCompatActivity()
{

	private lateinit var scanner: DecoratedBarcodeView
	private lateinit var message: TextView
	private lateinit var store: StayUpStore
	private var mode: String = MODE_PAIR
	private var expected: String = ""
	private var isDone = false
	private var isScanning = false
	private var ignoreUntil = 0L

	private val permissionLauncher =
		registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
			if (granted)
			{
				startScanning()
			}
			else
			{
				onNoCamera()
			}
		}

	/**
	 * The camera is not allowed, or does not work. A ringing alarm must still
	 * have a way to be stopped: offer the typed sentence in place of the scan.
	 */
	private fun onNoCamera()
	{
		message.setText(R.string.ufg_scan_no_camera)

		if (mode == MODE_INSIDE)
		{
			// In place of the inside code: the same wait and the same fresh
			// words as on the ringing screen, so that switching the camera off
			// is no quicker way to stop the alarm
			val button = findViewById<android.widget.TextView>(R.id.ufg_scan_type)
			val wait = store.typingWaitMinutes
			val note = resources.getQuantityString(R.plurals.ufg_type_note, wait, wait)

			message.text = getString(R.string.ufg_scan_no_camera) + "\n\n" + note
			button.setText(R.string.ufg_type_key)
			button.visibility = View.VISIBLE
			button.setOnClickListener {
				if (StayUpLogic.typingAllowed(StayUp.ringingSince, android.os.SystemClock.elapsedRealtime(), wait))
				{
					showWordsDialog(this, R.string.ufg_type_title, R.string.ufg_type_message,
						R.string.ufg_ring_stop_confirm) {
						finishWith(Intent().putExtra(EXTRA_TYPED, true))
					}
				}
				else
				{
					message.text = getString(R.string.ufg_scan_no_camera) + "\n\n" + note
				}
			}
		}
		else if (mode == MODE_OUTSIDE)
		{
			val button = findViewById<View>(R.id.ufg_scan_type)

			button.visibility = View.VISIBLE
			button.setOnClickListener {
				showNotTodayDialog(this, R.string.ufg_scan_type, R.string.ufg_scan_type_message) {
					finishWith(Intent().putExtra(EXTRA_TYPED, true))
				}
			}
		}
	}

	private val callback = object : BarcodeCallback
	{
		override fun barcodeResult(result: BarcodeResult?)
		{
			val text = result?.text ?: return

			// A code read just before the camera was stopped can still arrive
			// after it was started again: nothing counts for a moment
			if (!isDone && isScanning && text.isNotEmpty()
				&& (android.os.SystemClock.elapsedRealtime() >= ignoreUntil))
			{
				onCodeRead(text)
			}
		}

		override fun possibleResultPoints(resultPoints: MutableList<ResultPoint>?)
		{
		}
	}

	override fun onCreate(savedInstanceState: Bundle?)
	{
		super.onCreate(savedInstanceState)

		// The alarm may be ringing over the lock screen
		if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1)
		{
			setShowWhenLocked(true)
			setTurnScreenOn(true)
		}
		else
		{
			@Suppress("deprecation")
			window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED)
		}
		window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

		setContentView(R.layout.ufg_scan)

		store = StayUpStore(this)
		mode = intent.getStringExtra(EXTRA_MODE) ?: MODE_PAIR
		expected = intent.getStringExtra(EXTRA_EXPECT) ?: ""
		scanner = findViewById(R.id.ufg_scanner)
		message = findViewById(R.id.ufg_scan_message)

		scanner.setStatusText("")
		message.setText(when (mode)
		{
			MODE_INSIDE -> R.string.ufg_scan_hint_inside
			MODE_OUTSIDE -> R.string.ufg_scan_hint_outside
			MODE_TEST -> R.string.ufg_scan_hint_test
			MODE_HABIT -> R.string.ufg_scan_hint_habit
			else -> R.string.ufg_scan_hint_pair
		})

		// A camera that will not start, though it is allowed, is treated like
		// one that is not allowed
		scanner.barcodeView.addStateListener(object : CameraPreview.StateListener
		{
			override fun previewSized() {}
			override fun previewStarted() {}
			override fun previewStopped() {}
			override fun cameraClosed() {}

			override fun cameraError(error: Exception?)
			{
				NacLog.w("Up for Good: the camera did not start: $error")

				if (!isDone)
				{
					onNoCamera()
				}
			}
		})

		findViewById<View>(R.id.ufg_scan_cancel).setOnClickListener { finish() }

		if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
			== PackageManager.PERMISSION_GRANTED)
		{
			startScanning()
		}
		else
		{
			permissionLauncher.launch(Manifest.permission.CAMERA)
		}
	}

	override fun onResume()
	{
		super.onResume()

		if (isScanning)
		{
			scanner.resume()
		}
	}

	override fun onPause()
	{
		super.onPause()
		scanner.pause()
	}

	private fun startScanning()
	{
		isScanning = true
		scanner.visibility = View.VISIBLE
		scanner.decodeContinuous(callback)
		scanner.resume()
	}

	/**
	 * A code was read.
	 */
	private fun onCodeRead(text: String)
	{
		val hash = StayUpLogic.hash(text)
		val config = store.config

		when (mode)
		{
			MODE_PAIR ->
			{
				// Pairing a sheet that was just printed: it has to be that sheet
				if (expected.isNotEmpty() && (text != expected))
				{
					message.setText(R.string.ufg_make_wrong_sheet)
				}
				else
				{
					finishWith(Intent().putExtra(EXTRA_HASH, hash).putExtra(EXTRA_TEXT, text))
				}
			}

			MODE_INSIDE ->
			{
				if (StayUpLogic.isInsideCode(config, hash))
				{
					finishWith(Intent())
				}
				else
				{
					message.setText(R.string.ufg_scan_wrong_inside)
				}
			}

			MODE_OUTSIDE ->
			{
				if (StayUpLogic.isOutsideCode(config, hash))
				{
					finishWith(Intent())
				}
				else
				{
					message.setText(R.string.ufg_scan_wrong_outside)
				}
			}

			// A habit's code: only the one asked for. The list and the habit
			// it was asked for go back with it, to be checked again there
			MODE_HABIT ->
			{
				if (expected.isNotEmpty() && (hash == expected))
				{
					finishWith(Intent()
						.putExtra(EXTRA_HASH, hash)
						.putExtra(EXTRA_HABIT, intent.getLongExtra(EXTRA_HABIT, 0))
						.putExtra(EXTRA_LIST, intent.getLongExtra(EXTRA_LIST, 0)))
				}
				else
				{
					message.setText(R.string.ufg_scan_wrong_habit)
				}
			}

			// Trying a code out tells what it is and changes nothing
			else ->
			{
				showTestAnswer(when
				{
					StayUpLogic.isInsideCode(config, hash) -> R.string.ufg_scan_test_inside
					hash == config.outsideHash -> R.string.ufg_scan_test_outside
					(hash == config.backupHash) && hash.isNotEmpty() -> R.string.ufg_scan_test_backup
					store.habits.any { it.hash == hash } -> R.string.ufg_scan_test_habit
					else -> R.string.ufg_scan_test_none
				})
			}
		}
	}

	/**
	 * Trying a code out: the camera stops and the answer takes its place, so
	 * that it is plain the code was read. A key starts the camera again.
	 */
	private fun showTestAnswer(answer: Int)
	{
		val again = findViewById<TextView>(R.id.ufg_scan_type)

		isScanning = false
		scanner.barcodeView.stopDecoding()
		scanner.pause()
		scanner.visibility = View.GONE
		setMessageFills(true)
		message.setText(answer)
		message.announceForAccessibility(getString(answer))

		again.setText(R.string.ufg_scan_test_again)
		again.visibility = View.VISIBLE
		again.setOnClickListener {
			again.visibility = View.GONE
			setMessageFills(false)
			message.setText(R.string.ufg_scan_hint_test)
			ignoreUntil = android.os.SystemClock.elapsedRealtime() + 800
			startScanning()
		}
	}

	/**
	 * The message either sits above the camera, or takes the camera's place
	 * in larger letters.
	 */
	private fun setMessageFills(fills: Boolean)
	{
		val params = message.layoutParams as android.widget.LinearLayout.LayoutParams

		params.height = if (fills) 0 else android.view.ViewGroup.LayoutParams.WRAP_CONTENT
		params.weight = if (fills) 1f else 0f
		message.layoutParams = params
		message.gravity = if (fills) android.view.Gravity.CENTER else android.view.Gravity.CENTER_VERTICAL
		message.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, if (fills) 26f else 17f)
	}

	private fun finishWith(data: Intent)
	{
		isDone = true
		setResult(RESULT_OK, data.putExtra(EXTRA_MODE, mode))
		finish()
	}

	companion object
	{
		const val EXTRA_MODE = "mode"
		const val EXTRA_HASH = "hash"
		const val EXTRA_TEXT = "text"
		const val EXTRA_EXPECT = "expect"
		const val EXTRA_TYPED = "typed"
		const val EXTRA_HABIT = "habit"
		const val EXTRA_LIST = "list"
		const val MODE_PAIR = "pair"
		const val MODE_INSIDE = "inside"
		const val MODE_OUTSIDE = "outside"
		const val MODE_TEST = "test"
		const val MODE_HABIT = "habit"

		/**
		 * @param expect When pairing: the one text that will do, or "" for any code.
		 */
		fun intent(context: Context, mode: String, expect: String = ""): Intent
		{
			return Intent(context, StayUpScanActivity::class.java)
				.putExtra(EXTRA_MODE, mode)
				.putExtra(EXTRA_EXPECT, expect)
		}

		/**
		 * Scan a habit's code to tick it on this morning's list.
		 *
		 * @param hash The habit's code, as it is on the list.
		 * @param openedAt The list the tick is for.
		 */
		fun habitIntent(context: Context, hash: String, habitId: Long, openedAt: Long): Intent
		{
			return intent(context, MODE_HABIT, hash)
				.putExtra(EXTRA_HABIT, habitId)
				.putExtra(EXTRA_LIST, openedAt)
		}
	}

}
