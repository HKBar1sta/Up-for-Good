/*
 * Up for Good: choosing the morning habits, and one habit.
 * Added in 2026 to a fork of NFC Alarm Clock. GPL-3.0-or-later.
 */
package com.nfcalarmclock.stayup

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.text.InputFilter
import android.text.InputType
import android.view.LayoutInflater
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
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
 * The morning habits: the list, adding one, and how long the morning list
 * stays after the outside code.
 */
class UfgHabitsActivity
	: AppCompatActivity()
{

	private lateinit var store: StayUpStore

	override fun onCreate(savedInstanceState: Bundle?)
	{
		super.onCreate(savedInstanceState)
		setContentView(R.layout.ufg_habits)
		store = StayUpStore(this)

		findViewById<View>(R.id.ufg_habits_back).setOnClickListener { finish() }
		findViewById<View>(R.id.ufg_habits_add).setOnClickListener { add() }
		findViewById<View>(R.id.ufg_habits_less).setOnClickListener { changeMinutes(-1) }
		findViewById<View>(R.id.ufg_habits_more).setOnClickListener { changeMinutes(1) }
	}

	override fun onResume()
	{
		super.onResume()
		refresh()
	}

	private fun refresh()
	{
		val habits = store.habits
		val list = findViewById<LinearLayout>(R.id.ufg_habits_list)

		list.removeAllViews()

		for (habit in habits)
		{
			val row = LayoutInflater.from(this).inflate(R.layout.ufg_habit_row, list, false)

			row.findViewById<TextView>(R.id.ufg_habit_row_name).text = habit.name
			row.findViewById<TextView>(R.id.ufg_habit_row_how).setText(
				if (habit.hasCode) R.string.ufg_habit_by_code_short else R.string.ufg_habit_by_hand_short)
			row.setOnClickListener { startActivity(UfgHabitActivity.intent(this, habit.id)) }
			list.addView(row)
		}

		findViewById<View>(R.id.ufg_habits_none).visibility = if (habits.isEmpty()) View.VISIBLE else View.GONE
		findViewById<TextView>(R.id.ufg_habits_minutes).text = ufgHoursMinutes(this, store.morningMinutes)
	}

	private fun changeMinutes(by: Int)
	{
		store.morningMinutes = StayUpHabitLogic.stepMorningMinutes(store.morningMinutes, by)
		refresh()
	}

	/**
	 * The suggestions not chosen yet, and "Something else".
	 */
	private fun add()
	{
		val habits = store.habits

		if (habits.size >= StayUpHabitLogic.MAX_HABITS)
		{
			toast(R.string.ufg_habits_full)
			return
		}

		val offered = resources.getStringArray(R.array.ufg_habit_suggestions)
			.filter { name -> habits.none { it.name.equals(name, ignoreCase = true) } }
		val items = offered + getString(R.string.ufg_habit_something_else)

		AlertDialog.Builder(this)
			.setTitle(R.string.ufg_habits_add_title)
			.setItems(items.toTypedArray()) { _, which ->
				if (which < offered.size)
				{
					addNamed(offered[which])
				}
				else
				{
					askName()
				}
			}
			.setNegativeButton(R.string.ufg_not_today_back, null)
			.show()
	}

	/**
	 * A name of the person's own.
	 */
	private fun askName()
	{
		val pad = (20 * resources.displayMetrics.density).toInt()
		val input = EditText(this).apply {
			inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
			filters = arrayOf(InputFilter.LengthFilter(StayUpHabitLogic.MAX_NAME))
			hint = getString(R.string.ufg_habit_name_hint)
		}
		val holder = FrameLayout(this).apply {
			setPadding(pad, pad / 2, pad, 0)
			addView(input)
		}

		AlertDialog.Builder(this)
			.setTitle(R.string.ufg_habit_something_else)
			.setView(holder)
			.setPositiveButton(R.string.ufg_habit_add_confirm) { _, _ -> addNamed(input.text.toString()) }
			.setNegativeButton(R.string.ufg_not_today_back, null)
			.show()
	}

	private fun addNamed(name: String)
	{
		store.addHabit(name)?.let { toast(habitRefusalText(it)) }
		refresh()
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

	private val pairLauncher =
		registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
			val hash = result.data?.getStringExtra(StayUpScanActivity.EXTRA_HASH) ?: ""
			val text = result.data?.getStringExtra(StayUpScanActivity.EXTRA_TEXT) ?: ""
			val mode = result.data?.getStringExtra(StayUpScanActivity.EXTRA_MODE)

			if ((result.resultCode == RESULT_OK) && hash.isNotEmpty() && (mode == StayUpScanActivity.MODE_PAIR))
			{
				toast(UfgCodes.pairHabit(this, habitId, hash, text) ?: R.string.ufg_code_paired_now)
			}

			refresh()
		}

	private val testLauncher =
		registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { }

	override fun onCreate(savedInstanceState: Bundle?)
	{
		super.onCreate(savedInstanceState)
		setContentView(R.layout.ufg_habit)
		store = StayUpStore(this)
		habitId = intent.getLongExtra(EXTRA_HABIT, 0)
		wantsCode = savedInstanceState?.getBoolean(STATE_WANTS_CODE) ?: false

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

		findViewById<View>(R.id.ufg_habit_back).setOnClickListener { finish() }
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
		findViewById<View>(R.id.ufg_habit_scan).setOnClickListener {
			saveName()
			pairLauncher.launch(StayUpScanActivity.intent(this, StayUpScanActivity.MODE_PAIR))
		}
		findViewById<View>(R.id.ufg_habit_make).setOnClickListener {
			saveName()
			startActivity(UfgMakeCodeActivity.habitIntent(this, habitId))
		}
		findViewById<View>(R.id.ufg_habit_remove).setOnClickListener {
			AlertDialog.Builder(this)
				.setMessage(R.string.ufg_habit_remove_ask)
				.setPositiveButton(R.string.ufg_habit_remove) { _, _ ->
					store.removeHabit(habitId)
					finish()
				}
				.setNegativeButton(R.string.ufg_not_today_back, null)
				.show()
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

	override fun onSaveInstanceState(outState: Bundle)
	{
		super.onSaveInstanceState(outState)
		outState.putBoolean(STATE_WANTS_CODE, wantsCode)
	}

	private fun habit(): Habit? = store.habits.firstOrNull { it.id == habitId }

	/**
	 * Keep the name typed. One that is refused is put back.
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
			toast(habitRefusalText(refusal))
			field.setText(habit.name)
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
	 * Back to ticking by hand. A paired code is let go, after asking.
	 */
	private fun chooseByHand()
	{
		val habit = habit() ?: return

		if (!habit.hasCode)
		{
			wantsCode = false
			refresh()
			return
		}

		AlertDialog.Builder(this)
			.setMessage(R.string.ufg_habit_code_remove_ask)
			.setPositiveButton(R.string.ufg_habit_code_remove) { _, _ ->
				UfgCodes.removeHabitCode(this, habitId)
				wantsCode = false
				refresh()
			}
			.setNegativeButton(R.string.ufg_not_today_back, null)
			.show()
	}

	private fun refresh()
	{
		val habit = habit() ?: return
		val habits = store.habits
		val at = habits.indexOfFirst { it.id == habitId }
		val byCode = habit.hasCode || wantsCode

		findViewById<TextView>(R.id.ufg_habit_title).text = habit.name
		findViewById<View>(R.id.ufg_habit_up).isEnabled = (at > 0)
		findViewById<View>(R.id.ufg_habit_up).alpha = if (at > 0) 1f else 0.4f
		findViewById<View>(R.id.ufg_habit_down).isEnabled = (at < habits.size - 1)
		findViewById<View>(R.id.ufg_habit_down).alpha = if (at < habits.size - 1) 1f else 0.4f

		for ((id, on) in listOf(R.id.ufg_habit_by_hand to !byCode, R.id.ufg_habit_by_code to byCode))
		{
			findViewById<TextView>(id).apply {
				setBackgroundResource(if (on) R.drawable.ufg_seg_on else 0)
				setTextColor(ContextCompat.getColor(context, if (on) R.color.ufg_text else R.color.ufg_quiet))
				paint.isFakeBoldText = on
				isSelected = on
				invalidate()
			}
		}

		findViewById<View>(R.id.ufg_habit_code_section).visibility = if (byCode) View.VISIBLE else View.GONE
		findViewById<TextView>(R.id.ufg_habit_code_state).setText(when
		{
			!habit.hasCode -> R.string.ufg_habit_code_none
			habit.text.isNotEmpty() -> R.string.ufg_code_kind_made
			else -> R.string.ufg_code_kind_other
		})
		findViewById<View>(R.id.ufg_habit_test).visibility = if (habit.hasCode) View.VISIBLE else View.GONE
		findViewById<TextView>(R.id.ufg_habit_change_label).setText(
			if (habit.hasCode) R.string.ufg_code_change else R.string.ufg_code_set)
	}

	private fun toast(message: Int)
	{
		Toast.makeText(this, message, Toast.LENGTH_LONG).show()
	}

	companion object
	{
		private const val EXTRA_HABIT = "habit"
		private const val STATE_WANTS_CODE = "wants_code"

		fun intent(context: Context, habitId: Long): Intent
		{
			return Intent(context, UfgHabitActivity::class.java).putExtra(EXTRA_HABIT, habitId)
		}
	}

}
