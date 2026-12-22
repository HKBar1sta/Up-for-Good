/*
 * Up for Good: choosing the morning habits, and one habit.
 * Added in 2026 to a fork of NFC Alarm Clock. GPL-3.0-or-later.
 */
package com.nfcalarmclock.stayup

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.text.InputFilter
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.ActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.widget.doAfterTextChanged
import com.nfcalarmclock.R

/**
 * Words for why a change to the habits was refused.
 */
fun habitRefusalText(refusal: HabitRefusal): Int = when (refusal)
{
	HabitRefusal.EMPTY -> R.string.ufg_habit_empty
	HabitRefusal.TOO_LONG -> R.string.ufg_habit_too_long
	HabitRefusal.SAME_NAME -> R.string.ufg_habit_same
	HabitRefusal.TOO_MANY -> R.string.ufg_habits_full
	HabitRefusal.NOT_FOUND -> R.string.ufg_habit_gone
}

/**
 * How long the morning list stays, as hours and minutes.
 */
fun ufgHoursMinutes(context: Context, minutes: Int): String = when
{
	minutes < 60 -> context.getString(R.string.ufg_alarm_minutes, minutes)
	minutes % 60 == 0 -> context.getString(R.string.ufg_hours, minutes / 60)
	else -> context.getString(R.string.ufg_hours_minutes, minutes / 60, minutes % 60)
}

/**
 * The morning habits: the list, adding one, and a row to Settings, where how
 * long the morning list stays after the outside code is set (0.5.0).
 *
 * Up for Good 0.4.0: a room with no door; adding a habit and naming one are
 * sheets in front of the page (design/mockups/habits.html).
 */
class UfgHabitsActivity
	: AppCompatActivity()
{

	private lateinit var store: StayUpStore
	private lateinit var room: UfgRoomLayout

	/**
	 * The line at the foot, over "+ Habit": a habit just removed on its page,
	 * with "Undo". The habit as removed is kept by the line's key alone: if
	 * the page goes, the removal stands.
	 */
	private lateinit var line: UfgUndoLine

	private val habitPage =
		registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { onHabitPageClosed(it) }

	override fun onCreate(savedInstanceState: Bundle?)
	{
		ufgEdgeToEdge(this)
		super.onCreate(savedInstanceState)
		setContentView(R.layout.ufg_habits)
		store = StayUpStore(this)
		room = findViewById(R.id.ufg_habits_root)
		line = UfgUndoLine(findViewById(R.id.ufg_undo_line))

		ufgSidePage(room, findViewById(R.id.ufg_habits_column), findViewById(R.id.ufg_habits_bar))
		ufgBackKey(this, R.id.ufg_habits_back)
		findViewById<View>(R.id.ufg_habits_add).setOnClickListener { add() }
		findViewById<View>(R.id.ufg_habits_stays_row).apply {
			ufgPressRow(this)
			setOnClickListener { startActivity(UfgSettingsActivity.intent(this@UfgHabitsActivity)) }
		}
		findViewById<ImageView>(R.id.ufg_habits_stays_mark).setImageDrawable(
			UfgMarkDrawable(this, ufgColor(this, R.color.ufg_ctl)))
	}

	override fun onResume()
	{
		super.onResume()
		refresh()
	}

	override fun onStop()
	{
		super.onStop()

		// The page is left: an offer of "Undo" ends, and the removal stands
		line.hide()
	}

	override fun onDestroy()
	{
		line.hide()
		super.onDestroy()
	}

	/** A habit removed on its page: said here, with "Undo". */
	private fun onHabitPageClosed(result: ActivityResult)
	{
		val removed = UfgHabitActivity.removedFrom(result.data)

		if ((result.resultCode == RESULT_OK) && (removed != null))
		{
			line.show(R.string.ufg_habit_removed, undo = { restore(removed) })
		}
	}

	/** "Undo": that habit back into the list as it is now, or why not. */
	private fun restore(removed: RemovedHabit)
	{
		store.restoreHabit(removed)?.let { line.show(undoRefusalText(it)) }
		refresh()
	}

	private fun refresh()
	{
		val habits = store.habits
		val list = findViewById<LinearLayout>(R.id.ufg_habits_list)
		val full = habits.size >= StayUpHabitLogic.MAX_HABITS

		list.removeAllViews()

		for (habit in habits)
		{
			val row = LayoutInflater.from(this).inflate(R.layout.ufg_habit_row, list, false)

			row.findViewById<TextView>(R.id.ufg_habit_row_name).text = habit.name
			row.findViewById<TextView>(R.id.ufg_habit_row_how).setText(
				if (habit.hasCode) R.string.ufg_habit_by_code_short else R.string.ufg_habit_by_hand_short)
			row.findViewById<ImageView>(R.id.ufg_habit_row_mark).setImageDrawable(
				UfgMarkDrawable(this, ufgColor(this, R.color.ufg_ctl)))
			row.setOnClickListener { habitPage.launch(UfgHabitActivity.intent(this, habit.id)) }
			ufgPressRow(row)
			list.addView(row)
		}

		val none = if (habits.isEmpty()) View.VISIBLE else View.GONE

		list.visibility = if (habits.isEmpty()) View.GONE else View.VISIBLE
		findViewById<View>(R.id.ufg_habits_none).visibility = none
		findViewById<View>(R.id.ufg_habits_none_note).visibility = none

		// Eight: the key is shown unavailable, and the raised bar says why
		findViewById<View>(R.id.ufg_habits_full).visibility = if (full) View.VISIBLE else View.GONE
		findViewById<View>(R.id.ufg_habits_add).isEnabled = !full
		ufgBarFront(room, findViewById(R.id.ufg_habits_bar), full)
	}

	/**
	 * The suggestions not chosen yet, and "Something else".
	 */
	private fun add()
	{
		val habits = store.habits

		if (habits.size >= StayUpHabitLogic.MAX_HABITS)
		{
			refresh()
			return
		}

		val offered = resources.getStringArray(R.array.ufg_habit_suggestions)
			.filter { name -> habits.none { it.name.equals(name, ignoreCase = true) } }
		val (sheet, view) = ufgSheet(this, R.layout.ufg_habit_add_sheet)
		val list = view.findViewById<LinearLayout>(R.id.ufg_habit_add_list)

		for (name in offered + getString(R.string.ufg_habit_something_else))
		{
			val row = LayoutInflater.from(this).inflate(R.layout.ufg_habit_add_row, list, false)

			row.findViewById<TextView>(R.id.ufg_habit_add_name).text = name
			row.findViewById<ImageView>(R.id.ufg_habit_add_mark).setImageDrawable(
				UfgMarkDrawable(this, ufgColor(this, R.color.ufg_ctl)))
			ufgPressRow(row)
			row.setOnClickListener {
				sheet.dismiss()

				if (name in offered)
				{
					addNamed(name)
				}
				else
				{
					askName()
				}
			}
			list.addView(row)
		}

		view.findViewById<View>(R.id.ufg_habit_add_back).setOnClickListener { sheet.dismiss() }
		sheet.show()
	}

	/**
	 * A name of the person's own, on a sheet above the keyboard. A name that
	 * is refused says why, and the sheet stays.
	 */
	private fun askName()
	{
		val (sheet, view) = ufgSheet(this, R.layout.ufg_habit_name_sheet)
		val field = view.findViewById<EditText>(R.id.ufg_habit_name_field)
		val problem = view.findViewById<TextView>(R.id.ufg_habit_name_problem)
		val add = view.findViewById<View>(R.id.ufg_habit_name_add)

		// "Add", and the keyboard's Done, do nothing while the name is blank
		fun hasName() = StayUpHabitLogic.tidyName(field.text.toString()).isNotEmpty()

		val confirm = {
			val refusal = store.addHabit(field.text.toString())

			if (refusal == null)
			{
				sheet.dismiss()
				showAdded()
			}
			else
			{
				problem.setText(habitRefusalText(refusal))
				problem.visibility = View.VISIBLE
			}
		}

		field.filters = arrayOf(InputFilter.LengthFilter(StayUpHabitLogic.MAX_NAME))
		field.setOnEditorActionListener { _, action, _ ->
			(action == EditorInfo.IME_ACTION_DONE).also { if (it && hasName()) confirm() }
		}
		add.isEnabled = hasName()
		field.doAfterTextChanged {
			add.isEnabled = hasName()

			// A refused name's reason goes once the name is changed, and what is
			// typed is not lost to a tap beside the sheet (0.5.0, part B)
			problem.visibility = View.GONE
			sheet.setCanceledOnTouchOutside(it.isNullOrEmpty())
		}
		add.setOnClickListener { confirm() }
		view.findViewById<View>(R.id.ufg_habit_name_back).setOnClickListener { sheet.dismiss() }

		// The window is resized above the keyboard, so the sheet stands on it
		@Suppress("DEPRECATION")
		sheet.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
			or WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
		sheet.show()
		field.requestFocus()
	}

	private fun addNamed(name: String)
	{
		val refusal = store.addHabit(name)

		if (refusal == null)
		{
			showAdded()
		}
		else
		{
			toast(habitRefusalText(refusal))
			refresh()
		}
	}

	/** A habit just added stands last: in view, also where the list is longer than the page (0.5.0, part B). */
	private fun showAdded()
	{
		refresh()
		ufgShowEnd(findViewById(R.id.ufg_habits_scroll), findViewById(R.id.ufg_habits_list))
	}

	private fun toast(message: Int)
	{
		Toast.makeText(this, message, Toast.LENGTH_LONG).show()
	}

}

/**
 * One habit: its name, its place in the list, and whether it is ticked by
 * hand or by scanning its own code.
 *
 * Changes apply from the next morning: a list that is open has its own copy.
 */
class UfgHabitActivity
	: AppCompatActivity()
{

	private lateinit var store: StayUpStore
	private var habitId: Long = 0

	/** "Scan a code" chosen, though no code is paired yet. */
	private var wantsCode = false

	/** Why the last pairing (or putting a code back) was refused, said on the page; 0 for none. */
	private var problem = 0

	/**
	 * The line at the page's foot: its code just unpaired, with "Undo". The
	 * code as it was is kept by the line's key alone: if the page goes, it
	 * stays unpaired.
	 */
	private lateinit var line: UfgUndoLine

	private val pairLauncher =
		registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
			val hash = result.data?.getStringExtra(StayUpScanActivity.EXTRA_HASH) ?: ""
			val text = result.data?.getStringExtra(StayUpScanActivity.EXTRA_TEXT) ?: ""
			val mode = result.data?.getStringExtra(StayUpScanActivity.EXTRA_MODE)

			if ((result.resultCode == RESULT_OK) && hash.isNotEmpty() && (mode == StayUpScanActivity.MODE_PAIR))
			{
				problem = UfgCodes.pairHabit(this, habitId, hash, text) ?: 0

				if (problem == 0)
				{
					window.decorView.announceForAccessibility(getString(R.string.ufg_code_paired_now))
				}
			}

			refresh()
		}

	private val testLauncher =
		registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { }

	override fun onCreate(savedInstanceState: Bundle?)
	{
		ufgEdgeToEdge(this)
		super.onCreate(savedInstanceState)
		setContentView(R.layout.ufg_habit)
		store = StayUpStore(this)
		habitId = intent.getLongExtra(EXTRA_HABIT, 0)
		wantsCode = savedInstanceState?.getBoolean(STATE_WANTS_CODE) ?: false
		problem = savedInstanceState?.getInt(STATE_PROBLEM) ?: 0

		val habit = habit()

		if (habit == null)
		{
			finish()
			return
		}

		if (savedInstanceState == null)
		{
			findViewById<EditText>(R.id.ufg_habit_name).setText(habit.name)
		}

		val sheet = findViewById<View>(R.id.ufg_habit_sheet)

		line = UfgUndoLine(findViewById(R.id.ufg_undo_line))
		line.asPane(true)
		ufgSidePage(findViewById(R.id.ufg_habit_root), findViewById(R.id.ufg_habit_column), withKeyboard = true)
		ufgBackKey(this, R.id.ufg_habit_back)
		// A refused name's reason goes once the name is changed
		findViewById<EditText>(R.id.ufg_habit_name).doAfterTextChanged {
			findViewById<View>(R.id.ufg_habit_name_refused).visibility = View.GONE
		}
		findViewById<EditText>(R.id.ufg_habit_name).setOnEditorActionListener { view, action, _ ->
			(action == EditorInfo.IME_ACTION_DONE).also {
				if (it)
				{
					saveName()
					view.clearFocus()
				}
			}
		}
		findViewById<View>(R.id.ufg_habit_up).setOnClickListener { move(-1) }
		findViewById<View>(R.id.ufg_habit_down).setOnClickListener { move(1) }
		findViewById<View>(R.id.ufg_habit_by_hand).setOnClickListener { chooseByHand() }
		findViewById<View>(R.id.ufg_habit_by_code).setOnClickListener {
			wantsCode = true
			refresh()
		}
		findViewById<View>(R.id.ufg_habit_test).setOnClickListener {
			testLauncher.launch(StayUpScanActivity.intent(this, StayUpScanActivity.MODE_TEST))
		}
		sheet.findViewById<View>(R.id.ufg_sheet_scan).setOnClickListener {
			saveName()
			problem = 0
			pairLauncher.launch(StayUpScanActivity.intent(this, StayUpScanActivity.MODE_PAIR))
		}
		sheet.findViewById<View>(R.id.ufg_sheet_make).setOnClickListener {
			saveName()
			problem = 0
			startActivity(UfgMakeCodeActivity.habitIntent(this, habitId))
		}
		// It goes at once; the habits page says so, with "Undo". The name typed
		// is kept first, so that "Undo" brings it back; one that is refused
		// does not keep the habit (0.5.0, part B)
		findViewById<View>(R.id.ufg_habit_remove).setOnClickListener {
			saveName()
			store.removeHabit(habitId)?.let { setResult(RESULT_OK, removedResult(it)) }
			finish()
		}
	}

	override fun onResume()
	{
		super.onResume()

		// The habit may have been removed meanwhile
		if (habit() == null)
		{
			finish()
			return
		}

		refresh()
	}

	override fun onPause()
	{
		super.onPause()
		saveName()
	}

	override fun onStop()
	{
		super.onStop()

		// The page is left: an offer of "Undo" ends, and the code stays unpaired
		if (::line.isInitialized)
		{
			line.hide()
		}
	}

	override fun onDestroy()
	{
		if (::line.isInitialized)
		{
			line.hide()
		}

		super.onDestroy()
	}

	override fun onSaveInstanceState(outState: Bundle)
	{
		super.onSaveInstanceState(outState)
		outState.putBoolean(STATE_WANTS_CODE, wantsCode)
		outState.putInt(STATE_PROBLEM, problem)
	}

	private fun habit(): Habit? = store.habits.firstOrNull { it.id == habitId }

	/**
	 * Keep the name typed. One that is refused stays in the field, to be
	 * mended, with the reason beside it; the habit keeps its old name (0.4.0,
	 * part B). Where the page is being left, the reason is said in a toast.
	 */
	private fun saveName()
	{
		val habit = habit() ?: return
		val field = findViewById<EditText>(R.id.ufg_habit_name)
		val typed = StayUpHabitLogic.tidyName(field.text.toString())

		if (typed == habit.name)
		{
			return
		}

		val refusal = store.changeHabits { StayUpHabitLogic.rename(it, habitId, typed) }

		if (refusal != null)
		{
			findViewById<TextView>(R.id.ufg_habit_name_refused).apply {
				setText(habitRefusalText(refusal))
				visibility = View.VISIBLE
			}

			if (isFinishing)
			{
				toast(habitRefusalText(refusal))
			}
		}
		else
		{
			field.setText(typed)
		}

		findViewById<TextView>(R.id.ufg_habit_title).text = habit()?.name ?: habit.name
	}

	private fun move(by: Int)
	{
		saveName()
		store.changeHabits { StayUpHabitLogic.move(it, habitId, by) }
		refresh()
	}

	/**
	 * Back to ticking by hand. A paired code is let go at once, and the line
	 * at the foot offers "Undo" for a few seconds.
	 */
	private fun chooseByHand()
	{
		val habit = habit() ?: return

		problem = 0
		wantsCode = false

		if (habit.hasCode)
		{
			UfgCodes.removeHabitCode(this, habitId)?.let { removed ->
				line.show(R.string.ufg_habit_code_unpaired, undo = { restoreCode(removed) })

				// The page scrolls and the line stands at its end: brought into
				// view, so that its time does not run out unseen (0.5.0, part B)
				ufgShowEnd(findViewById(R.id.ufg_habit_scroll), findViewById(R.id.ufg_undo_line))
			}
		}

		refresh()
	}

	/** "Undo": the same code back, if nothing has taken its place. */
	private fun restoreCode(removed: RemovedHabitCode)
	{
		problem = store.restoreHabitCode(removed)?.let { undoRefusalText(it) } ?: 0
		refresh()
	}

	private fun refresh()
	{
		val habit = habit() ?: return
		val habits = store.habits
		val at = habits.indexOfFirst { it.id == habitId }
		val byCode = habit.hasCode || wantsCode
		val sheet = findViewById<View>(R.id.ufg_habit_sheet)

		findViewById<TextView>(R.id.ufg_habit_title).text = habit.name

		// The ends of the list: shown unavailable, not hidden
		findViewById<View>(R.id.ufg_habit_up).isEnabled = (at > 0)
		findViewById<View>(R.id.ufg_habit_down).isEnabled = (at < habits.size - 1)

		ufgChoose(findViewById(R.id.ufg_habit_by_hand), !byCode)
		ufgChoose(findViewById(R.id.ufg_habit_by_code), byCode)

		findViewById<TextView>(R.id.ufg_habit_problem).apply {
			visibility = if (problem != 0) View.VISIBLE else View.GONE

			if (problem != 0)
			{
				setText(problem)
			}
		}

		// Its code's sheet, or the dashed place where it will lie. A code the
		// person already had keeps only its fingerprint, so it has no sheet
		val made = habit.hasCode && habit.text.isNotEmpty()
		val had = habit.hasCode && !made
		val paper = sheet.findViewById<View>(R.id.ufg_sheet_paper)

		sheet.visibility = if (byCode) View.VISIBLE else View.GONE
		ufgShowMadeHere(sheet, made)
		sheet.findViewById<View>(R.id.ufg_sheet_side).visibility = if (had) View.GONE else View.VISIBLE
		sheet.findViewById<View>(R.id.ufg_sheet_keys).layoutParams.let {
			(it as ViewGroup.MarginLayoutParams).marginStart =
				if (had) 0 else resources.getDimensionPixelSize(R.dimen.ufg_s24)
		}
		paper.visibility = if (made) View.VISIBLE else View.GONE
		sheet.findViewById<TextView>(R.id.ufg_sheet_none).apply {
			visibility = if (habit.hasCode) View.GONE else View.VISIBLE
			setText(R.string.ufg_habit_no_code)
		}
		sheet.findViewById<TextView>(R.id.ufg_sheet_kind).setText(
			if (had) R.string.ufg_code_kind_other else R.string.ufg_habit_until)
		sheet.findViewById<TextView>(R.id.ufg_sheet_says).apply {
			visibility = if (had) View.VISIBLE else View.GONE
			setText(R.string.ufg_code_had_note)
		}

		if (made)
		{
			sheet.findViewById<ImageView>(R.id.ufg_sheet_qr).setImageBitmap(
				UfgCodes.bitmap(this, habit.text, resources.getDimensionPixelSize(R.dimen.ufg_sheet_qr_small)))
			sheet.findViewById<TextView>(R.id.ufg_sheet_name).text =
				StayUpLogic.subtitleOf(habit.text) ?: habit.name
		}

		findViewById<View>(R.id.ufg_habit_test).visibility = if (habit.hasCode) View.VISIBLE else View.GONE
	}

	private fun toast(message: Int)
	{
		Toast.makeText(this, message, Toast.LENGTH_LONG).show()
	}

	companion object
	{
		private const val EXTRA_HABIT = "habit"
		private const val STATE_WANTS_CODE = "wants_code"
		private const val STATE_PROBLEM = "problem"

		/** In the result: the habit removed, its place and its draft, for "Undo" on the habits page. */
		private const val EXTRA_REMOVED_ID = "removed_id"
		private const val EXTRA_REMOVED_NAME = "removed_name"
		private const val EXTRA_REMOVED_HASH = "removed_hash"
		private const val EXTRA_REMOVED_TEXT = "removed_text"
		private const val EXTRA_REMOVED_INDEX = "removed_index"
		private const val EXTRA_REMOVED_DRAFT = "removed_draft"

		fun intent(context: Context, habitId: Long): Intent
		{
			return Intent(context, UfgHabitActivity::class.java).putExtra(EXTRA_HABIT, habitId)
		}

		private fun removedResult(removed: RemovedHabit): Intent
		{
			return Intent()
				.putExtra(EXTRA_REMOVED_ID, removed.habit.id)
				.putExtra(EXTRA_REMOVED_NAME, removed.habit.name)
				.putExtra(EXTRA_REMOVED_HASH, removed.habit.hash)
				.putExtra(EXTRA_REMOVED_TEXT, removed.habit.text)
				.putExtra(EXTRA_REMOVED_INDEX, removed.index)
				.putExtra(EXTRA_REMOVED_DRAFT, removed.draft)
		}

		/** The habit this page removed, from its result, or null. */
		fun removedFrom(data: Intent?): RemovedHabit?
		{
			val id = data?.getLongExtra(EXTRA_REMOVED_ID, 0) ?: 0
			val name = data?.getStringExtra(EXTRA_REMOVED_NAME)

			if ((data == null) || (id <= 0) || name.isNullOrEmpty())
			{
				return null
			}

			return RemovedHabit(
				Habit(id, name, data.getStringExtra(EXTRA_REMOVED_HASH) ?: "",
					data.getStringExtra(EXTRA_REMOVED_TEXT) ?: ""),
				data.getIntExtra(EXTRA_REMOVED_INDEX, Int.MAX_VALUE),
				data.getStringExtra(EXTRA_REMOVED_DRAFT) ?: "")
		}
	}

}
