/*
 * Up for Good: the first-run guide.
 * Added in 2026 to a fork of NFC Alarm Clock. GPL-3.0-or-later.
 */
package com.nfcalarmclock.stayup

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.google.android.material.timepicker.MaterialTimePicker
import com.nfcalarmclock.R
import com.nfcalarmclock.alarm.NacAlarmViewModel
import com.nfcalarmclock.log.NacLog
import com.nfcalarmclock.system.NacCalendar.Day
import dagger.hilt.android.AndroidEntryPoint
import java.util.EnumSet
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The first-run guide (0.4.0, design/mockups/firstrun.html): four steps on
 * one screen, the door in the same place on each. The two codes; the inside
 * code; the outside code; a first alarm. Every step can be skipped, and the
 * guide never asks for a permission. Opened once by the main screen on a
 * phone with nothing set up, and again from Settings (0.5.0; About until
 * then).
 */
@AndroidEntryPoint
class UfgGuideActivity
	: AppCompatActivity()
{

	private val alarmViewModel: NacAlarmViewModel by viewModels()
	private lateinit var store: StayUpStore

	/** The step shown, 1 to 4. */
	private var step = 1

	/** A refusal from pairing, shown on the step until the step changes. */
	private var problem = 0

	/** The first alarm, as it stands on the fourth step. */
	private var hour = FIRST_HOUR
	private var minute = FIRST_MINUTE
	private var days: EnumSet<Day> = Day.WEEKDAY
	private var minutes = StayUpConfig.DEFAULT_WINDOW_MINUTES

	/**
	 * "Set this alarm" has been tapped. Kept across a turn and a restart: a
	 * screen made again after it ends at once, so the alarm is made once.
	 */
	private var isSetting = false

	/** The guide has ended, so it does not end twice. */
	private var hasEnded = false

	/** Text at its largest. */
	private var large = false

	/**
	 * The slot the guide left its step to pair (for the scanner or the
	 * maker), and whether it was paired then; null when it has not left
	 * (0.5.0, plan 4F). Kept across a turn and a restart.
	 */
	private var leftToPair: StayUpSlot? = null
	private var pairedWhenLeft = false

	/**
	 * The code whose pairing on this visit brought the guide to the step it
	 * shows: said in one quiet line at the step's head, until the step is
	 * left (0.5.0, plan 4F). Kept across a turn.
	 */
	private var pairedNow: StayUpSlot? = null

	/** Back goes a step back, from the second step on; on the first it leaves. */
	private val stepBack = object : OnBackPressedCallback(false)
	{
		override fun handleOnBackPressed()
		{
			showStep(step - 1)
		}
	}

	private val pairLauncher =
		registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
			val hash = result.data?.getStringExtra(StayUpScanActivity.EXTRA_HASH) ?: ""
			val text = result.data?.getStringExtra(StayUpScanActivity.EXTRA_TEXT) ?: ""
			val mode = result.data?.getStringExtra(StayUpScanActivity.EXTRA_MODE)
			val slot = slot()

			if ((result.resultCode == RESULT_OK) && hash.isNotEmpty() && (mode == StayUpScanActivity.MODE_PAIR)
				&& (slot != null))
			{
				problem = UfgCodes.pair(this, slot, hash, text) ?: 0
			}

			afterReturn()
		}

	/** Back from making a code: the maker pairs it itself, once its printed sheet is scanned. */
	private val makeLauncher =
		registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
			afterReturn()
		}

	override fun onCreate(savedInstanceState: Bundle?)
	{
		super.onCreate(savedInstanceState)
		ufgEdgeToEdge(this)
		setContentView(R.layout.ufg_guide)
		store = StayUpStore(this)
		large = ufgLargeText(this)

		// Shown once: whichever way it is left, it has been seen
		store.guideDone = true

		if (savedInstanceState != null)
		{
			step = savedInstanceState.getInt(STATE_STEP, 1).coerceIn(1, STEPS)
			problem = savedInstanceState.getInt(STATE_PROBLEM)
			hour = savedInstanceState.getInt(STATE_HOUR, FIRST_HOUR)
			minute = savedInstanceState.getInt(STATE_MINUTE, FIRST_MINUTE)
			minutes = savedInstanceState.getInt(STATE_MINUTES, minutes)
			isSetting = savedInstanceState.getBoolean(STATE_SETTING)
			leftToPair = slotNamed(savedInstanceState.getString(STATE_LEFT_TO_PAIR))
			pairedWhenLeft = savedInstanceState.getBoolean(STATE_PAIRED_WHEN_LEFT)
			pairedNow = slotNamed(savedInstanceState.getString(STATE_PAIRED_NOW))
			days = EnumSet.noneOf(Day::class.java).apply {
				savedInstanceState.getStringArrayList(STATE_DAYS).orEmpty()
					.mapNotNullTo(this) { name -> Day.entries.firstOrNull { it.name == name } }
			}
		}

		// Made again after "Set this alarm": the alarm is being made, or made
		if (isSetting)
		{
			end()
			return
		}

		onBackPressedDispatcher.addCallback(this, stepBack)

		// The days' reach depends on the side gesture areas
		ufgDoorScreen(findViewById(R.id.ufg_guide_root), findViewById(R.id.ufg_guide_scroll),
			findViewById(R.id.ufg_guide_room), findViewById(R.id.ufg_guide_column), findViewById(R.id.ufg_guide_bar),
			onInsets = { show() })
		setUp()

		// A time picker that was open when the screen was made again has lost
		// what to do with its answer
		(supportFragmentManager.findFragmentByTag(UfgAlarmActivity.TAG_TIME) as? MaterialTimePicker)?.let {
			listenTo(it)
		}

		// Not showStep: a refusal shown before a turn stays shown after it
		stepBack.isEnabled = (step > 1)
		show()
	}

	override fun onSaveInstanceState(outState: Bundle)
	{
		super.onSaveInstanceState(outState)
		outState.putInt(STATE_STEP, step)
		outState.putInt(STATE_PROBLEM, problem)
		outState.putInt(STATE_HOUR, hour)
		outState.putInt(STATE_MINUTE, minute)
		outState.putInt(STATE_MINUTES, minutes)
		outState.putBoolean(STATE_SETTING, isSetting)
		outState.putString(STATE_LEFT_TO_PAIR, leftToPair?.name)
		outState.putBoolean(STATE_PAIRED_WHEN_LEFT, pairedWhenLeft)
		outState.putString(STATE_PAIRED_NOW, pairedNow?.name)
		outState.putStringArrayList(STATE_DAYS, ArrayList(days.map { it.name }))
	}

	/** The keys, the sheets' pictures and what text at its largest changes. */
	private fun setUp()
	{
		findViewById<UfgPlaceView>(R.id.ufg_guide_place_out).isOutside = true

		val qr = resources.getDimensionPixelSize(R.dimen.ufg_guide_sheet_qr)

		for ((sheet, name, sample) in listOf(
			Triple(R.id.ufg_guide_sheet_in, R.string.ufg_code_inside, SAMPLE_INSIDE),
			Triple(R.id.ufg_guide_sheet_out, R.string.ufg_code_outside, SAMPLE_OUTSIDE)))
		{
			findViewById<View>(sheet).apply {
				findViewById<ImageView>(R.id.ufg_guide_sheet_qr).setImageBitmap(UfgCodes.bitmap(context, sample, qr))
				findViewById<TextView>(R.id.ufg_guide_sheet_name).setText(name)
			}
		}

		findViewById<View>(R.id.ufg_guide_key).setOnClickListener { mainKey() }
		findViewById<View>(R.id.ufg_guide_scan).setOnClickListener { scan() }
		findViewById<View>(R.id.ufg_guide_skip).setOnClickListener {
			if ((step == 1) || (step == STEPS)) end() else showStep(step + 1)
		}
		ufgPressRow(findViewById(R.id.ufg_guide_time))
		findViewById<View>(R.id.ufg_guide_time).setOnClickListener {
			val picker = UfgAlarmActivity.timePicker(this, hour, minute)

			listenTo(picker)
			picker.show(supportFragmentManager, UfgAlarmActivity.TAG_TIME)
		}
		findViewById<View>(R.id.ufg_guide_less).setOnClickListener {
			minutes = StayUpLogic.clampMinutes(minutes - UfgAlarmActivity.WINDOW_STEP)
			show()
		}
		findViewById<View>(R.id.ufg_guide_more).setOnClickListener {
			minutes = StayUpLogic.clampMinutes(minutes + UfgAlarmActivity.WINDOW_STEP)
			show()
		}

		if (large)
		{
			// The stepper takes a line of its own under its words, as on an alarm's page
			val area = resources.getDimensionPixelSize(R.dimen.ufg_round_area_large)

			findViewById<LinearLayout>(R.id.ufg_guide_stay_row).apply {
				orientation = LinearLayout.VERTICAL
				gravity = android.view.Gravity.NO_GRAVITY
			}
			findViewById<TextView>(R.id.ufg_guide_stay_label).layoutParams =
				LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
			(findViewById<View>(R.id.ufg_guide_stepper).layoutParams as LinearLayout.LayoutParams).topMargin =
				resources.getDimensionPixelSize(R.dimen.ufg_s4)
			findViewById<TextView>(R.id.ufg_guide_minutes).minWidth =
				resources.getDimensionPixelSize(R.dimen.ufg_value_box_large)

			for (id in listOf(R.id.ufg_guide_less, R.id.ufg_guide_more))
			{
				findViewById<TextView>(id).apply {
					layoutParams = LinearLayout.LayoutParams(area, area)
					setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 40f)
				}
			}
		}
	}

	private fun listenTo(picker: MaterialTimePicker)
	{
		picker.addOnPositiveButtonClickListener {
			hour = picker.hour
			minute = picker.minute
			show()
		}
	}

	/** The code a step sets up: the inside code on the second, the outside code on the third. */
	private fun slot(): StayUpSlot? = when (step)
	{
		2 -> StayUpSlot.INSIDE
		3 -> StayUpSlot.OUTSIDE
		else -> null
	}

	private fun isPaired(slot: StayUpSlot): Boolean = store.config.hash(slot).isNotEmpty()

	private fun slotNamed(name: String?): StayUpSlot? = StayUpSlot.entries.firstOrNull { it.name == name }

	/** Leaving the step for the scanner or the maker: which code, and whether it was paired then. */
	private fun leaveToPair(slot: StayUpSlot)
	{
		leftToPair = slot
		pairedWhenLeft = isPaired(slot)
	}

	/** A step reached by a key ("Next", "Skip this step", back): its paired line, if any, goes. */
	private fun showStep(n: Int)
	{
		step = n.coerceIn(1, STEPS)
		problem = 0
		pairedNow = null
		stepBack.isEnabled = (step > 1)
		show()
		findViewById<View>(R.id.ufg_guide_scroll).scrollTo(0, 0)
	}

	/** The main key: on to the second step, make a code, go on, or set the alarm. */
	private fun mainKey()
	{
		val slot = slot()

		when
		{
			step == 1 -> showStep(2)
			step == STEPS -> setAlarm()
			slot == null -> {}
			isPaired(slot) -> showStep(step + 1)
			else ->
			{
				problem = 0
				leaveToPair(slot)
				makeLauncher.launch(UfgMakeCodeActivity.intent(this, slot, fromGuide = true))
			}
		}
	}

	/** Pair a code the person already has. */
	private fun scan()
	{
		problem = 0
		slot()?.let { leaveToPair(it) }
		pairLauncher.launch(StayUpScanActivity.intent(this, StayUpScanActivity.MODE_PAIR))
	}

	/**
	 * Back from the scanner or the maker: on once the code is really paired,
	 * as the store says; the step stays after a cancel, a refusal or a sheet
	 * printed and not yet scanned. An alarm ringing, or a window open, ends
	 * the guide: the main screen shows them. Going on after a pairing made
	 * here, the next step says so at its head, spoken once as it arrives.
	 */
	private fun afterReturn()
	{
		val slot = slot() ?: return
		val paired = isPaired(slot)

		// What was not seen leaving counts as paired before: nothing is said
		val wasPaired = (leftToPair != slot) || pairedWhenLeft

		leftToPair = null

		when (UfgMainLogic.guideAfterReturn(paired = paired, ringing = StayUp.isRinging,
			windowOpen = store.window.isOpen))
		{
			UfgGuideReturn.ENDS -> end()
			UfgGuideReturn.GOES_ON ->
			{
				showStep(step + 1)

				if (UfgMainLogic.guidePairedLine(UfgGuideReach.PAIRING, pairedWhenLeft = wasPaired,
						pairedOnReturn = paired))
				{
					pairedNow = slot
					show()

					findViewById<TextView>(R.id.ufg_guide_paired_now).let { it.announceForAccessibility(it.text) }
				}
			}
			UfgGuideReturn.STAYS -> show()
		}
	}

	/**
	 * Make the first alarm, as an alarm's page makes a new one, and end. Once
	 * only: a second tap, or the screen made again, makes nothing more.
	 */
	private fun setAlarm()
	{
		if (isSetting)
		{
			return
		}

		if (StayUp.isRinging || store.window.isOpen)
		{
			end()
			return
		}

		isSetting = true

		val context = applicationContext
		val repository = alarmViewModel.alarmRepository
		val at = hour to minute
		val on = EnumSet.copyOf(days)
		val window = minutes

		lifecycleScope.launch {
			// Stored and scheduled whole, even if the screen goes meanwhile
			val ok = withContext(NonCancellable) {
				val alarm = UfgAlarms.newAlarm(context, hour = at.first, minute = at.second, days = on)

				UfgAlarms.addNew(context, repository, store, alarm, window)
			}

			if (!ok)
			{
				NacLog.e("Up for Good: the guide's alarm could not be saved")
				Toast.makeText(context, R.string.ufg_alarm_not_saved, Toast.LENGTH_LONG).show()
			}

			end()
		}
	}

	/**
	 * End on the main screen: the one already under the guide, brought back,
	 * never a second one on top of it. Opened from Settings, which went as it
	 * opened the guide, the guide ends on the screen that was under Settings
	 * (0.5.0, plan 11.6): the main screen, or the page whose row opened it.
	 */
	private fun end()
	{
		if (hasEnded)
		{
			return
		}

		hasEnded = true
		store.guideDone = true

		if (!intent.getBooleanExtra(EXTRA_FROM_SETTINGS, false))
		{
			startActivity(Intent(this, UfgMainActivity::class.java)
				.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
		}

		finish()
	}

	private fun show()
	{
		val insidePaired = isPaired(StayUpSlot.INSIDE)
		val slot = slot()
		val paired = (slot != null) && isPaired(slot)
		val door = findViewById<UfgDoorView>(R.id.ufg_door)

		findViewById<TextView>(R.id.ufg_guide_count).text = getString(R.string.ufg_guide_count, step, STEPS)

		// A code paired from the step before: one quiet line at this step's
		// head, 16 dp under the floor and 12 above the title (firstrun-3-paired)
		val pairedLine = findViewById<TextView>(R.id.ufg_guide_paired_now)
		val said = pairedNow

		pairedLine.visibility = if (said != null) View.VISIBLE else View.GONE
		said?.let {
			pairedLine.setText(if (it == StayUpSlot.INSIDE) R.string.ufg_guide_inside_paired_now
				else R.string.ufg_guide_outside_paired_now)
		}
		findViewById<View>(R.id.ufg_guide_title).apply {
			layoutParams = (layoutParams as ViewGroup.MarginLayoutParams).apply {
				topMargin = resources.getDimensionPixelSize(if (said != null) R.dimen.ufg_s12 else R.dimen.ufg_s16)
			}
		}

		// The door: ajar; shut with the inside code beside it; open on the
		// morning with the outside code in the doorway; shut with the alarm's time
		door.smallMorning = (step == 3)
		door.opening = when (step)
		{
			1 -> 1f
			3 -> 2f
			else -> 0f
		}
		findViewById<View>(R.id.ufg_guide_sheet_in).visibility = when
		{
			step == 2 -> View.VISIBLE
			(step > 2) && insidePaired -> View.VISIBLE
			else -> View.INVISIBLE
		}
		findViewById<View>(R.id.ufg_guide_sheet_out).visibility = if (step == 3) View.VISIBLE else View.GONE
		showTime(step == STEPS)

		findViewById<TextView>(R.id.ufg_guide_title).setText(when (step)
		{
			1 -> R.string.ufg_guide_two_title
			2 -> R.string.ufg_guide_inside_title
			3 -> R.string.ufg_guide_outside_title
			else -> R.string.ufg_guide_alarm_title
		})
		findViewById<View>(R.id.ufg_guide_codes).visibility = if (step == 1) View.VISIBLE else View.GONE

		// The second and third steps: what the code does, and how to get one
		findViewById<TextView>(R.id.ufg_guide_does).apply {
			visibility = if (slot != null) View.VISIBLE else View.GONE
			if (slot != null) setText(if (step == 2) R.string.ufg_guide_inside_does else R.string.ufg_guide_outside_does)
		}
		findViewById<TextView>(R.id.ufg_guide_how).apply {
			// How to get an inside code matters no more once one is paired;
			// the window's length still does
			visibility = if ((step == 3) || ((step == 2) && !paired)) View.VISIBLE else View.GONE
			if (slot != null) setText(if (step == 2) R.string.ufg_guide_inside_how else R.string.ufg_guide_outside_window)
		}
		findViewById<TextView>(R.id.ufg_guide_paired).apply {
			visibility = if (paired) View.VISIBLE else View.GONE
			if (slot != null) setText(if (step == 2) R.string.ufg_guide_inside_paired else R.string.ufg_guide_outside_paired)
		}
		findViewById<TextView>(R.id.ufg_guide_problem).apply {
			if (problem != 0) setText(problem)
			visibility = if ((problem != 0) && (slot != null)) View.VISIBLE else View.GONE
		}

		showAlarm()

		// The keys
		findViewById<TextView>(R.id.ufg_guide_key).setText(when
		{
			step == 1 -> R.string.ufg_guide_start
			step == STEPS -> R.string.ufg_guide_set
			paired -> R.string.ufg_guide_next
			else -> R.string.ufg_code_make
		})
		findViewById<View>(R.id.ufg_guide_scan).visibility = if ((slot != null) && !paired) View.VISIBLE else View.GONE
		findViewById<TextView>(R.id.ufg_guide_skip).apply {
			setText(if (step == 1) R.string.ufg_guide_skip_all else R.string.ufg_guide_skip)

			// A code paired already: "Next" goes on, and there is nothing to skip (0.5.0, part B)
			visibility = if (paired) View.GONE else View.VISIBLE
		}
	}

	/** The first alarm's time on the shut door, on the fourth step only. */
	private fun showTime(shown: Boolean)
	{
		val time = findViewById<View>(R.id.ufg_guide_time)

		time.visibility = if (shown) View.VISIBLE else View.GONE
		findViewById<View>(R.id.ufg_guide_rings_at).visibility = time.visibility

		if (!shown)
		{
			return
		}

		findViewById<ImageView>(R.id.ufg_guide_time_mark).setImageDrawable(
			UfgMarkDrawable(this, ufgColor(this, R.color.ufg_ink)))

		// At the largest text, "Rings at" brings the time down to the pull's
		// level in this narrow door: the time and its mark then end 8 dp
		// clear of the pull, the time set smaller to stay on one line
		// (set again, so that a margin at the end is resolved anew)
		time.layoutParams = (time.layoutParams as ViewGroup.MarginLayoutParams).apply {
			marginEnd = if (ufgLargeText(this@UfgGuideActivity))
				findViewById<UfgDoorView>(R.id.ufg_door).pullReach.coerceAtLeast(0) else 0
		}

		val (text, ampm) = ufgTimeParts(this, hour, minute)

		findViewById<TextView>(R.id.ufg_guide_time_text).text = text
		findViewById<TextView>(R.id.ufg_guide_ampm).apply {
			this.text = ufgInkFromStart(this, ampm)
			visibility = if (ampm.isEmpty()) View.GONE else View.VISIBLE
		}
		time.contentDescription = getString(R.string.ufg_alarm_change_time, ufgTime(this, hour, minute))
	}

	/** The fourth step: what stops the alarm, its days and its window. */
	private fun showAlarm()
	{
		findViewById<View>(R.id.ufg_guide_alarm).visibility = if (step == STEPS) View.VISIBLE else View.GONE

		if (step != STEPS)
		{
			return
		}

		findViewById<TextView>(R.id.ufg_guide_stops).setText(UfgAlarmActivity.stopNote(store.config))
		findViewById<TextView>(R.id.ufg_guide_days_label).text = UfgAlarmActivity.daysInWords(this, days)
		UfgAlarmActivity.showDays(findViewById(R.id.ufg_guide_days), days, large, locked = false) { day ->
			if (days.contains(day)) days.remove(day) else days.add(day)
			show()
		}

		// One step of five minutes; an end that cannot go further is unavailable
		findViewById<TextView>(R.id.ufg_guide_minutes).text = getString(R.string.ufg_alarm_minutes, minutes)
		findViewById<View>(R.id.ufg_guide_less).isEnabled =
			(StayUpLogic.clampMinutes(minutes - UfgAlarmActivity.WINDOW_STEP) != minutes)
		findViewById<View>(R.id.ufg_guide_more).isEnabled =
			(StayUpLogic.clampMinutes(minutes + UfgAlarmActivity.WINDOW_STEP) != minutes)
	}

	companion object
	{
		private const val STEPS = 4
		private const val FIRST_HOUR = 6
		private const val FIRST_MINUTE = 30

		/**
		 * What the sheets drawn in the guide carry: fixed sample texts, not in
		 * the form of a code made here, so that neither pairs as anything.
		 */
		private const val SAMPLE_INSIDE = "Up for Good: a sample inside code, drawn in the guide"
		private const val SAMPLE_OUTSIDE = "Up for Good: a sample outside code, drawn in the guide"

		private const val STATE_STEP = "step"
		private const val STATE_PROBLEM = "problem"
		private const val STATE_HOUR = "hour"
		private const val STATE_MINUTE = "minute"
		private const val STATE_MINUTES = "minutes"
		private const val STATE_DAYS = "days"
		private const val STATE_SETTING = "setting"
		private const val STATE_LEFT_TO_PAIR = "left_to_pair"
		private const val STATE_PAIRED_WHEN_LEFT = "paired_when_left"
		private const val STATE_PAIRED_NOW = "paired_now"

		/** Opened from Settings: it ends on the screen under Settings, not on the main screen. */
		private const val EXTRA_FROM_SETTINGS = "from_settings"

		fun intent(context: Context, fromSettings: Boolean = false): Intent =
			Intent(context, UfgGuideActivity::class.java).putExtra(EXTRA_FROM_SETTINGS, fromSettings)
	}

}
