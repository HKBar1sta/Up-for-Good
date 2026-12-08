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
import android.widget.Button
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.google.zxing.ResultPoint
import com.journeyapps.barcodescanner.BarcodeCallback
import com.journeyapps.barcodescanner.BarcodeResult
import com.journeyapps.barcodescanner.DecoratedBarcodeView
import com.nfcalarmclock.R

/**
 * The camera screen that reads a QR code or barcode.
 *
 * It either hands back the hash of whatever it read (pairing), or only
 * finishes once it has read the code it was asked for (inside, outside).
 * The picture never leaves the camera preview and nothing is saved but a hash.
 */
class StayUpScanActivity
	: AppCompatActivity()
{

	private lateinit var scanner: DecoratedBarcodeView
	private lateinit var message: TextView
	private lateinit var store: StayUpStore
	private var mode: String = MODE_PAIR
	private var isDone = false
	private var isScanning = false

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
	 * The camera is not allowed. A ringing alarm must still have a way to be
	 * stopped: offer the typed sentence in place of the scan.
	 */
	private fun onNoCamera()
	{
		message.setText(R.string.ufg_scan_no_camera)

		if ((mode == MODE_INSIDE) || (mode == MODE_OUTSIDE))
		{
			val button = findViewById<Button>(R.id.ufg_scan_type)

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

			if (!isDone && text.isNotEmpty())
			{
				onCodeRead(StayUpLogic.hash(text))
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
		scanner = findViewById(R.id.ufg_scanner)
		message = findViewById(R.id.ufg_scan_message)

		scanner.setStatusText("")
		message.setText(when (mode)
		{
			MODE_INSIDE -> R.string.ufg_scan_hint_inside
			MODE_OUTSIDE -> R.string.ufg_scan_hint_outside
			MODE_TEST -> R.string.ufg_scan_hint_test
			else -> R.string.ufg_scan_hint_pair
		})

		findViewById<Button>(R.id.ufg_scan_cancel).setOnClickListener { finish() }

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
	private fun onCodeRead(hash: String)
	{
		val config = store.config

		when (mode)
		{
			MODE_PAIR -> finishWith(Intent().putExtra(EXTRA_HASH, hash))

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

			else ->
			{
				message.setText(when
				{
					StayUpLogic.isInsideCode(config, hash) -> R.string.ufg_scan_test_inside
					hash == config.outsideHash -> R.string.ufg_scan_test_outside
					(hash == config.backupHash) && hash.isNotEmpty() -> R.string.ufg_scan_test_backup
					else -> R.string.ufg_scan_test_none
				})
			}
		}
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
		const val EXTRA_TYPED = "typed"
		const val MODE_PAIR = "pair"
		const val MODE_INSIDE = "inside"
		const val MODE_OUTSIDE = "outside"
		const val MODE_TEST = "test"

		fun intent(context: Context, mode: String): Intent
		{
			return Intent(context, StayUpScanActivity::class.java).putExtra(EXTRA_MODE, mode)
		}
	}

}
