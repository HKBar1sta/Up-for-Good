/*
 * Up for Good: the two-code "stay-up window".
 * Added in 2026 to a fork of NFC Alarm Clock. GPL-3.0-or-later.
 */
package com.nfcalarmclock.stayup

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.EditText
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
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

	/** The camera cannot be used: not allowed, or (allowed) it would not start. */
	private var noCamera = NO_CAMERA_NONE

	/** The phone has a settings page for this app (it is hidden once one fails to open). */
	private var hasSettings = true

	/** Look again whether typing may stand in for the code yet. */
	private val typingLater = Runnable { showNoCamera() }

	/**
	 * What the screen shows that a turn of the phone must keep (0.4.0, the
	 * scanner no longer held upright): Android's question about the camera
	 * still open, the answer after trying a code, a code that was not the one
	 * asked for, and a typing prompt with its words and what was typed.
	 */
	private var asking = false
	private var answer = 0
	private var answerPlace: String? = null
	private var wrong = 0
	private var prompt: AlertDialog? = null
	private var promptWords = ""

	private val permissionLauncher =
		registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
			asking = false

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
	 * have a way to be stopped: offer typing in place of the scan, with the
	 * same wait as on the ringing screen at the inside code, so that switching
	 * the camera off is no quicker way to stop the alarm.
	 *
	 * @param failed The camera is allowed but would not start.
	 */
	private fun onNoCamera(failed: Boolean = false)
	{
		noCamera = if (failed) NO_CAMERA_FAILED else NO_CAMERA_REFUSED
		isScanning = false
		showNoCamera()
	}

	/**
	 * The camera refused (camera.html): no line at the top; a pane of denser
	 * glass says so; the main key opens the phone's settings for this app;
	 * typing where an alarm needs it, and "Back".
	 */
	private fun showNoCamera()
	{
		val type = findViewById<TextView>(R.id.ufg_scan_type)
		val note = findViewById<TextView>(R.id.ufg_scan_note)
		val failed = (noCamera == NO_CAMERA_FAILED)

		type.removeCallbacks(typingLater)
		message.visibility = View.GONE
		findViewById<View>(R.id.ufg_scan_camera).visibility = View.GONE
		findViewById<View>(R.id.ufg_scan_wrong).visibility = View.GONE
		showPane(UfgPaneLayout.FILL_DENSE, null,
			getString(if (failed) R.string.ufg_scan_no_camera_start else R.string.ufg_scan_no_camera),
			when
			{
				!failed -> getString(R.string.ufg_scan_no_camera_how)

				// Nothing is typed in the code's place here, and no key opens the
				// settings: what is left to do is said (0.5.0, part B)
				(mode != MODE_INSIDE) && (mode != MODE_OUTSIDE) -> getString(R.string.ufg_scan_no_camera_again)
				else -> null
			}, centred = false)

		findViewById<TextView>(R.id.ufg_scan_main).apply {
			setText(R.string.ufg_scan_settings)
			visibility = if (failed || !hasSettings) View.GONE else View.VISIBLE
			setOnClickListener { openSettings() }
		}

		when (mode)
		{
			// In place of the inside code: the same wait and the same fresh words
			// as on the ringing screen
			MODE_INSIDE ->
			{
				val wait = store.typingWaitMinutes
				val since = StayUp.ringingSince
				val now = android.os.SystemClock.elapsedRealtime()
				val allowed = StayUpLogic.typingAllowed(since, now, wait)

				note.text = if (allowed) getString(R.string.ufg_scan_typing_now)
					else resources.getQuantityString(R.plurals.ufg_scan_typing_after, wait, wait)
				note.visibility = View.VISIBLE
				type.setText(R.string.ufg_type_key)
				type.isEnabled = allowed
				type.visibility = View.VISIBLE
				type.setOnClickListener {
					if (typingAllowedNow())
					{
						showWordsPrompt(StayUpLogic.freshWords(), typed = "")
					}
					else
					{
						showNoCamera()
					}
				}

				// It becomes available by itself when the wait is over (or
				// shortly, if the start of the ring is not known yet)
				if (!allowed)
				{
					val left = if (since > 0) since + wait * 60_000L - now else 5_000L

					type.postDelayed(typingLater, left.coerceIn(1_000L, 11 * 60_000L))
				}
			}

			MODE_OUTSIDE ->
			{
				note.setText(R.string.ufg_scan_sentence_note)
				note.visibility = View.VISIBLE
				type.setText(R.string.ufg_scan_type)
				type.isEnabled = true
				type.visibility = View.VISIBLE
				type.setOnClickListener { showSentencePrompt(typed = "") }
			}

			// Pairing or trying a code out: nothing is typed in a code's place
			else ->
			{
				note.visibility = View.GONE
				type.visibility = View.GONE
			}
		}

		setBackWidth(narrow = (type.visibility == View.VISIBLE))
	}

	/** Typing may stand in for the inside code: the alarm has rung for the wait set. */
	private fun typingAllowedNow(): Boolean = StayUpLogic.typingAllowed(StayUp.ringingSince,
		android.os.SystemClock.elapsedRealtime(), store.typingWaitMinutes)

	/** The five words in place of the inside code; kept, with what was typed, over a turn. */
	private fun showWordsPrompt(words: String, typed: String)
	{
		promptWords = words
		prompt = showWordsDialog(this, R.string.ufg_type_title, R.string.ufg_type_lead,
			R.string.ufg_type_after, R.string.ufg_ring_stop_confirm, words = words, typed = typed) {
			finishWith(Intent().putExtra(EXTRA_TYPED, true))
		}
	}

	/** The sentence in place of the outside code; kept, with what was typed, over a turn. */
	private fun showSentencePrompt(typed: String)
	{
		promptWords = ""
		prompt = showNotTodayDialog(this, R.string.ufg_scan_type, R.string.ufg_scan_type_lead,
			R.string.ufg_scan_type_after, typed = typed) {
			finishWith(Intent().putExtra(EXTRA_TYPED, true))
		}
	}

	/**
	 * After a turn of the phone, the typing prompt that was open, with the
	 * same words and what was typed: only where typing is still offered, as
	 * its key would offer it now.
	 */
	private fun reopenPrompt(state: Bundle)
	{
		if (!state.getBoolean(STATE_PROMPT))
		{
			return
		}

		val typed = state.getString(STATE_PROMPT_TYPED) ?: ""
		val words = state.getString(STATE_PROMPT_WORDS) ?: ""

		when
		{
			(mode == MODE_INSIDE) && words.isNotEmpty() && typingAllowedNow() -> showWordsPrompt(words, typed)
			mode == MODE_OUTSIDE -> showSentencePrompt(typed)
		}
	}

	/** The phone's own settings page for this app, where the camera is allowed. */
	private fun openSettings()
	{
		try
		{
			startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
				Uri.fromParts("package", packageName, null)))
		}
		catch (e: ActivityNotFoundException)
		{
			// No settings page answers: the key goes
			NacLog.w("Up for Good: no settings page for this app: $e")
			hasSettings = false
			findViewById<View>(R.id.ufg_scan_main).visibility = View.GONE
		}
	}

	/** "Back" stands beside a typing key at 96 dp, and otherwise across the column. */
	private fun setBackWidth(narrow: Boolean)
	{
		val back = findViewById<View>(R.id.ufg_scan_cancel)

		back.layoutParams = (back.layoutParams as LinearLayout.LayoutParams).apply {
			width = if (narrow) resources.getDimensionPixelSize(R.dimen.ufg_back_narrow) else 0
			weight = if (narrow) 0f else 1f
		}
	}

	/**
	 * The square holds a pane in place of the camera: an answer after trying
	 * a code (on the ground of the code's place), or the camera refused.
	 *
	 * @param knobOutside The answer's ring, in the outside tones or not; null for none.
	 * @param centred The words centred, as a short answer is.
	 */
	private fun showPane(fill: Int, knobOutside: Boolean?, says: String, place: String?, centred: Boolean)
	{
		val pane = findViewById<UfgPaneLayout>(R.id.ufg_scan_answer)
		val outdoor = (fill == UfgPaneLayout.FILL_OUTDOOR)

		pane.fill = fill
		pane.gravity = if (centred) Gravity.CENTER else (Gravity.CENTER_VERTICAL or Gravity.START)
		pane.visibility = View.VISIBLE
		findViewById<UfgKnobView>(R.id.ufg_scan_knob).apply {
			visibility = if (knobOutside == null) View.GONE else View.VISIBLE
			isOutside = (knobOutside == true)
			isLarge = true
			isChecked = (knobOutside != null)
		}
		findViewById<TextView>(R.id.ufg_scan_answer_says).apply {
			text = says
			gravity = if (centred) Gravity.CENTER else Gravity.START
		}
		findViewById<TextView>(R.id.ufg_scan_answer_place).apply {
			text = place ?: ""
			visibility = if (place.isNullOrEmpty()) View.GONE else View.VISIBLE
			gravity = if (centred) Gravity.CENTER else Gravity.START

			// Under an answer, the place is quiet; under the camera refused, it is what to do
			setTextColor(ufgColor(context, when
			{
				!centred -> R.color.ufg_ink
				outdoor -> R.color.ufg_quiet_out
				else -> R.color.ufg_quiet
			}))
			(layoutParams as LinearLayout.LayoutParams).topMargin =
				if (centred) 0 else resources.getDimensionPixelSize(R.dimen.ufg_s8)
		}
		pane.contentDescription = listOfNotNull(says, place).joinToString(" ")
	}

	/** Back to the camera: the pane goes, the line at the top is the scanning line. */
	private fun showCamera()
	{
		answer = 0
		answerPlace = null
		message.visibility = View.VISIBLE
		message.setText(hintFor(mode))
		findViewById<View>(R.id.ufg_scan_answer).visibility = View.GONE
		findViewById<View>(R.id.ufg_scan_camera).visibility = View.VISIBLE
		findViewById<View>(R.id.ufg_scan_main).visibility = View.GONE
		findViewById<View>(R.id.ufg_scan_type).visibility = View.GONE
		showCameraNote()
		setBackWidth(narrow = false)
	}

	/** What scanning does, under the camera, where the mode has such a line. */
	private fun showCameraNote()
	{
		findViewById<TextView>(R.id.ufg_scan_note).apply {
			when (mode)
			{
				MODE_INSIDE -> setText(R.string.ufg_scan_stops)
				MODE_OUTSIDE -> setText(R.string.ufg_scan_closes)
			}
			visibility = if ((mode == MODE_INSIDE) || (mode == MODE_OUTSIDE)) View.VISIBLE else View.GONE
		}
	}

	/**
	 * A code that is not the one asked for: said in front, under the camera,
	 * until the next, in the place of the camera's own line (0.5.0, part B).
	 */
	private fun showWrong(words: Int)
	{
		wrong = words
		findViewById<View>(R.id.ufg_scan_note).visibility = View.GONE
		findViewById<TextView>(R.id.ufg_scan_wrong).apply {
			setText(words)
			visibility = View.VISIBLE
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

		ufgEdgeToEdge(this)
		setContentView(R.layout.ufg_scan)
		ufgSidePage(findViewById(R.id.ufg_scan_root), findViewById(R.id.ufg_scan_column))

		// On a low window (a phone turned on its side) the camera's square and
		// its answers shrink, so the keys under them stay within reach
		val heightDp = resources.configuration.screenHeightDp

		if (heightDp in 1 until TALL_ENOUGH_DP)
		{
			val square = ((heightDp - LOW_WINDOW_ROOM_DP).coerceAtLeast(LOW_SQUARE_MIN_DP)
				* resources.displayMetrics.density).toInt()

			findViewById<View>(R.id.ufg_scan_camera).layoutParams.height = square
			findViewById<View>(R.id.ufg_scan_answer).minimumHeight = square
		}

		store = StayUpStore(this)
		mode = intent.getStringExtra(EXTRA_MODE) ?: MODE_PAIR
		expected = intent.getStringExtra(EXTRA_EXPECT) ?: ""
		scanner = findViewById(R.id.ufg_scanner)
		message = findViewById(R.id.ufg_scan_message)

		scanner.setStatusText("")

		// Only the four corners are drawn over the camera's picture
		scanner.viewFinder.visibility = View.GONE
		hasSettings = savedInstanceState?.getBoolean(STATE_SETTINGS) ?: true
		showCamera()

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
					onNoCamera(failed = true)
				}
			}
		})

		findViewById<View>(R.id.ufg_scan_cancel).setOnClickListener { finish() }

		// Made again after a turn of the phone: as it was, without asking
		// again or starting the camera where it was stopped
		val state = savedInstanceState
		val shownAnswer = state?.getInt(STATE_ANSWER) ?: 0

		noCamera = state?.getInt(STATE_NO_CAMERA) ?: NO_CAMERA_NONE

		when
		{
			shownAnswer != 0 -> showTestAnswer(shownAnswer, state?.getString(STATE_ANSWER_PLACE))

			// Back with the camera allowed meanwhile: onResume starts it
			noCamera != NO_CAMERA_NONE ->
			{
				showNoCamera()
				state?.let { reopenPrompt(it) }
			}

			// Android's question is still open: its answer comes to this screen
			state?.getBoolean(STATE_ASKING) == true -> asking = true

			ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
				== PackageManager.PERMISSION_GRANTED ->
			{
				startScanning()
				state?.getInt(STATE_WRONG)?.takeIf { it != 0 }?.let { showWrong(it) }
			}

			else ->
			{
				asking = true
				permissionLauncher.launch(Manifest.permission.CAMERA)
			}
		}
	}

	override fun onResume()
	{
		super.onResume()

		// Back from the phone's settings: the camera may be allowed now
		if ((noCamera == NO_CAMERA_REFUSED) && (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
				== PackageManager.PERMISSION_GRANTED))
		{
			noCamera = NO_CAMERA_NONE
			findViewById<View>(R.id.ufg_scan_type).removeCallbacks(typingLater)
			showCamera()
			startScanning()
		}
		else if (noCamera != NO_CAMERA_NONE)
		{
			// The typing wait may have ended while away
			showNoCamera()
		}

		if (isScanning)
		{
			scanner.resume()
		}
	}

	override fun onSaveInstanceState(outState: Bundle)
	{
		super.onSaveInstanceState(outState)
		outState.putBoolean(STATE_SETTINGS, hasSettings)
		outState.putInt(STATE_NO_CAMERA, noCamera)
		outState.putBoolean(STATE_ASKING, asking)
		outState.putInt(STATE_ANSWER, answer)
		outState.putString(STATE_ANSWER_PLACE, answerPlace)
		outState.putInt(STATE_WRONG, if (findViewById<View>(R.id.ufg_scan_wrong).visibility == View.VISIBLE) wrong else 0)

		val open = prompt?.takeIf { it.isShowing }

		outState.putBoolean(STATE_PROMPT, open != null)

		if (open != null)
		{
			outState.putString(STATE_PROMPT_WORDS, promptWords)
			outState.putString(STATE_PROMPT_TYPED,
				open.findViewById<EditText>(R.id.ufg_typing_field)?.text?.toString() ?: "")
		}
	}

	override fun onDestroy()
	{
		findViewById<View>(R.id.ufg_scan_type)?.removeCallbacks(typingLater)

		// Not left open over a screen that is gone (a turn opens it again)
		prompt?.dismiss()
		super.onDestroy()
	}

	override fun onPause()
	{
		super.onPause()
		scanner.pause()
	}

	private fun startScanning()
	{
		findViewById<View>(R.id.ufg_scan_wrong).visibility = View.GONE
		showCameraNote()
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
				// Another sheet: the making page says so, and nothing changes
				if (expected.isNotEmpty() && (text != expected))
				{
					finishWith(Intent().putExtra(EXTRA_WRONG, true))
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
					showWrong(R.string.ufg_scan_wrong_inside)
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
					showWrong(R.string.ufg_scan_wrong_outside)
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
					showWrong(R.string.ufg_scan_wrong_habit)
				}
			}

			// Trying a code out tells what it is and changes nothing
			else ->
			{
				val habit = store.habits.firstOrNull { it.hash == hash }

				// The place's or the habit's name under the answer
				when
				{
					StayUpLogic.isInsideCode(config, hash) ->
						showTestAnswer(R.string.ufg_scan_test_inside, config.label(StayUpSlot.INSIDE))
					hash == config.outsideHash ->
						showTestAnswer(R.string.ufg_scan_test_outside, config.label(StayUpSlot.OUTSIDE))
					(hash == config.backupHash) && hash.isNotEmpty() ->
						showTestAnswer(R.string.ufg_scan_test_backup, config.label(StayUpSlot.BACKUP))
					habit != null -> showTestAnswer(R.string.ufg_scan_test_habit, habit.name)
					else -> showTestAnswer(R.string.ufg_scan_test_none)
				}
			}
		}
	}

	/**
	 * Trying a code out: the camera stops and the answer takes its place, so
	 * that it is plain the code was read. The square takes the colour of the
	 * code's place (scanner.html): the outside code and its backup in
	 * daylight, the inside code and a habit's code in the room's lit tone, a
	 * code that is not one of yours on denser glass. A key starts the camera
	 * again.
	 */
	private fun showTestAnswer(answer: Int, place: String? = null)
	{
		val again = findViewById<TextView>(R.id.ufg_scan_main)
		val fill = when (answer)
		{
			R.string.ufg_scan_test_outside, R.string.ufg_scan_test_backup -> UfgPaneLayout.FILL_OUTDOOR
			R.string.ufg_scan_test_none -> UfgPaneLayout.FILL_DENSE
			else -> UfgPaneLayout.FILL_INDOOR
		}

		isScanning = false
		this.answer = answer
		answerPlace = place
		scanner.barcodeView.stopDecoding()
		scanner.pause()
		scanner.visibility = View.INVISIBLE
		message.setText(R.string.ufg_scan_read)
		message.visibility = View.VISIBLE
		findViewById<View>(R.id.ufg_scan_camera).visibility = View.GONE
		findViewById<View>(R.id.ufg_scan_note).visibility = View.GONE
		findViewById<View>(R.id.ufg_scan_wrong).visibility = View.GONE
		showPane(fill, if (fill == UfgPaneLayout.FILL_DENSE) null else (fill == UfgPaneLayout.FILL_OUTDOOR),
			getString(answer), place, centred = true)
		message.announceForAccessibility(getString(answer))

		again.setText(R.string.ufg_scan_test_again)
		again.visibility = View.VISIBLE
		again.setOnClickListener {
			showCamera()
			ignoreUntil = android.os.SystemClock.elapsedRealtime() + 800
			startScanning()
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
		const val EXTRA_TEXT = "text"
		const val EXTRA_EXPECT = "expect"
		const val EXTRA_TYPED = "typed"
		const val EXTRA_HABIT = "habit"
		const val EXTRA_LIST = "list"

		/** In a pairing scan's result: another sheet than the one asked for was scanned. */
		const val EXTRA_WRONG = "wrong"

		/** Below this window height the camera's square shrinks (it is 416 dp). */
		private const val TALL_ENOUGH_DP = 700

		/** What the square leaves for the line above it and the keys below it, on a low window. */
		private const val LOW_WINDOW_ROOM_DP = 240

		/** The square is never smaller than this. */
		private const val LOW_SQUARE_MIN_DP = 200
		private const val STATE_SETTINGS = "settings"
		private const val STATE_NO_CAMERA = "no_camera"
		private const val STATE_ASKING = "asking"
		private const val STATE_ANSWER = "answer"
		private const val STATE_ANSWER_PLACE = "answer_place"
		private const val STATE_WRONG = "wrong"
		private const val STATE_PROMPT = "prompt"
		private const val STATE_PROMPT_WORDS = "prompt_words"
		private const val STATE_PROMPT_TYPED = "prompt_typed"
		private const val NO_CAMERA_NONE = 0
		private const val NO_CAMERA_REFUSED = 1
		private const val NO_CAMERA_FAILED = 2

		/** The scanning line at the top, by what is scanned for. */
		fun hintFor(mode: String): Int = when (mode)
		{
			MODE_INSIDE -> R.string.ufg_scan_hint_inside
			MODE_OUTSIDE -> R.string.ufg_scan_hint_outside
			MODE_TEST -> R.string.ufg_scan_hint_test
			MODE_HABIT -> R.string.ufg_scan_hint_habit
			else -> R.string.ufg_scan_hint_pair
		}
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
