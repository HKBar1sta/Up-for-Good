/*
 * Up for Good: one code, and making a code to print.
 * Added in 2026 to a fork of NFC Alarm Clock. GPL-3.0-or-later.
 */
package com.nfcalarmclock.stayup

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.print.PrintAttributes
import android.print.PrintManager
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.nfcalarmclock.R
import com.nfcalarmclock.log.NacLog

private const val EXTRA_SLOT = "slot"
private const val EXTRA_HABIT = "habit"

private fun slotOf(intent: Intent): StayUpSlot
{
	return StayUpSlot.entries.firstOrNull { it.name == intent.getStringExtra(EXTRA_SLOT) }
		?: StayUpSlot.OUTSIDE
}

/**
 * One code: where it is, a test, and the two ways to change it.
 *
 * Nothing here can be changed while a window is open or an alarm is ringing:
 * the outside code cannot be swapped for a nearer one at 7:35.
 */
class UfgCodeActivity
	: AppCompatActivity()
{

	private lateinit var store: StayUpStore
	private lateinit var slot: StayUpSlot

	/** The code the description field was last filled for. */
	private var shownHash = ""

	private val pairLauncher =
		registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
			val hash = result.data?.getStringExtra(StayUpScanActivity.EXTRA_HASH) ?: ""
			val text = result.data?.getStringExtra(StayUpScanActivity.EXTRA_TEXT) ?: ""
			val mode = result.data?.getStringExtra(StayUpScanActivity.EXTRA_MODE)

			if ((result.resultCode == RESULT_OK) && hash.isNotEmpty() && (mode == StayUpScanActivity.MODE_PAIR))
			{
				// What is typed in the field belongs to the code that was there before
				val problem = UfgCodes.pair(this, slot, hash, text)

				findViewById<EditText>(R.id.ufg_code_where_field).setText(store.config.label(slot))
				shownHash = store.config.hash(slot)
				toast(problem ?: R.string.ufg_code_paired_now)
			}

			refresh()
		}

	private val testLauncher =
		registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { }

	override fun onCreate(savedInstanceState: Bundle?)
	{
		super.onCreate(savedInstanceState)
		setContentView(R.layout.ufg_code)
		store = StayUpStore(this)
		slot = slotOf(intent)

		findViewById<View>(R.id.ufg_code_back).setOnClickListener { finish() }
		findViewById<TextView>(R.id.ufg_code_title).setText(UfgMainActivity.slotName(slot))
		findViewById<TextView>(R.id.ufg_code_does).setText(when (slot)
		{
			StayUpSlot.INSIDE -> R.string.ufg_code_inside_does
			StayUpSlot.OUTSIDE -> R.string.ufg_code_outside_does
			StayUpSlot.BACKUP -> R.string.ufg_code_backup_does
		})
		findViewById<EditText>(R.id.ufg_code_where_field).setText(store.config.label(slot))
		shownHash = savedInstanceState?.getString(STATE_HASH) ?: store.config.hash(slot)

		findViewById<View>(R.id.ufg_code_test).setOnClickListener {
			testLauncher.launch(StayUpScanActivity.intent(this, StayUpScanActivity.MODE_TEST))
		}
		findViewById<View>(R.id.ufg_code_scan).setOnClickListener {
			if (isLocked())
			{
				toast(R.string.ufg_setup_locked)
			}
			else
			{
				saveLabel()
				pairLauncher.launch(StayUpScanActivity.intent(this, StayUpScanActivity.MODE_PAIR))
			}
		}
		findViewById<View>(R.id.ufg_code_make).setOnClickListener {
			saveLabel()
			startActivity(UfgMakeCodeActivity.intent(this, slot))
		}
		findViewById<View>(R.id.ufg_code_wait_less).setOnClickListener { changeWait(-1) }
		findViewById<View>(R.id.ufg_code_wait_more).setOnClickListener { changeWait(1) }
		findViewById<View>(R.id.ufg_code_remove).setOnClickListener {
			AlertDialog.Builder(this)
				.setMessage(R.string.ufg_code_remove_ask)
				.setPositiveButton(R.string.ufg_code_remove) { _, _ ->
					if (!UfgCodes.remove(this, slot))
					{
						toast(R.string.ufg_setup_locked)
					}

					findViewById<EditText>(R.id.ufg_code_where_field).setText("")
					shownHash = store.config.hash(slot)
					refresh()
				}
				.setNegativeButton(R.string.ufg_not_today_back, null)
				.show()
		}
	}

	override fun onResume()
	{
		super.onResume()

		// A code may have been paired on the make-a-code screen. What the field
		// held belonged to the code before it
		val field = findViewById<EditText>(R.id.ufg_code_where_field)
		val config = store.config

		if ((config.hash(slot) != shownHash) || field.text.isBlank())
		{
			field.setText(config.label(slot))
			shownHash = config.hash(slot)
		}

		refresh()
	}

	override fun onPause()
	{
		super.onPause()
		saveLabel()
	}

	override fun onSaveInstanceState(outState: Bundle)
	{
		super.onSaveInstanceState(outState)
		outState.putString(STATE_HASH, shownHash)
	}

	private fun isLocked(): Boolean = store.window.isOpen || StayUp.isRinging

	/**
	 * How long the alarm rings before typing may stand in for this code.
	 * Not while an alarm rings: that would be a way round the wait.
	 */
	private fun changeWait(by: Int)
	{
		if (isLocked())
		{
			toast(R.string.ufg_setup_locked)
			return
		}

		store.typingWaitMinutes = store.typingWaitMinutes + by
		refresh()
	}

	/**
	 * Keep the words for where the code is.
	 */
	private fun saveLabel()
	{
		val config = store.config
		val typed = StayUpLogic.tidy(findViewById<EditText>(R.id.ufg_code_where_field).text.toString())

		if (!isLocked() && config.hash(slot).isNotEmpty() && (config.hash(slot) == shownHash)
			&& (typed != config.label(slot)))
		{
			store.config = config.with(slot, config.hash(slot), typed, config.text(slot))
		}
	}

	private fun refresh()
	{
		val config = store.config
		val paired = config.hash(slot).isNotEmpty()
		val locked = isLocked()

		findViewById<View>(R.id.ufg_code_locked).visibility = if (locked) View.VISIBLE else View.GONE
		findViewById<View>(R.id.ufg_code_paired_section).visibility = if (paired) View.VISIBLE else View.GONE
		findViewById<View>(R.id.ufg_code_where_field).isEnabled = !locked
		findViewById<TextView>(R.id.ufg_code_kind).setText(
			if (config.text(slot).isNotEmpty()) R.string.ufg_code_kind_made else R.string.ufg_code_kind_other)
		findViewById<TextView>(R.id.ufg_code_change_label).setText(
			if (paired) R.string.ufg_code_change else R.string.ufg_code_set)
		findViewById<View>(R.id.ufg_code_remove).visibility =
			if (paired && !locked && (slot != StayUpSlot.OUTSIDE)) View.VISIBLE else View.GONE

		findViewById<View>(R.id.ufg_code_wait_section).visibility =
			if ((slot == StayUpSlot.INSIDE) && paired) View.VISIBLE else View.GONE
		findViewById<TextView>(R.id.ufg_code_wait).text =
			getString(R.string.ufg_alarm_minutes, store.typingWaitMinutes)

		// The backup code hangs off the outside code
		val backup = findViewById<View>(R.id.ufg_code_backup_section)

		if ((slot == StayUpSlot.OUTSIDE) && paired)
		{
			val holder = findViewById<LinearLayout>(R.id.ufg_code_backup_holder)

			holder.removeAllViews()
			holder.addView(UfgMainActivity.codeRow(this, holder, config, StayUpSlot.BACKUP))
			backup.visibility = View.VISIBLE
		}
		else
		{
			backup.visibility = View.GONE
		}
	}

	private fun toast(message: Int)
	{
		Toast.makeText(this, message, Toast.LENGTH_LONG).show()
	}

	companion object
	{
		private const val STATE_HASH = "shown_hash"

		fun intent(context: Context, slot: StayUpSlot): Intent
		{
			return Intent(context, UfgCodeActivity::class.java).putExtra(EXTRA_SLOT, slot.name)
		}
	}

}

/**
 * Make a QR code to print and put somewhere.
 *
 * The code is not a secret. It holds the subtitle typed here and a line
 * saying what it is, so that anyone who scans it reads what it is for. It is
 * paired only once the printed sheet has been scanned.
 */
class UfgMakeCodeActivity
	: AppCompatActivity()
{

	private lateinit var store: StayUpStore

	/** What the code is made for: a slot, or (habitId > 0) a habit. Never both. */
	private var slot: StayUpSlot? = null
	private var habitId: Long = 0
	private var tag = ""
	private var centimetres = 10

	private val pairLauncher =
		registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
			val hash = result.data?.getStringExtra(StayUpScanActivity.EXTRA_HASH) ?: ""
			val text = result.data?.getStringExtra(StayUpScanActivity.EXTRA_TEXT) ?: ""
			val mode = result.data?.getStringExtra(StayUpScanActivity.EXTRA_MODE)
			val slot = slot

			if ((result.resultCode == RESULT_OK) && hash.isNotEmpty() && (mode == StayUpScanActivity.MODE_PAIR))
			{
				val problem = when
				{
					habitId > 0 -> UfgCodes.pairHabit(this, habitId, hash, text)
					slot != null -> UfgCodes.pair(this, slot, hash, text)
					else -> R.string.ufg_habit_gone
				}

				toast(problem ?: R.string.ufg_code_paired_now)

				if ((problem == null) || (problem == R.string.ufg_habit_gone))
				{
					finish()
				}
			}
		}

	override fun onCreate(savedInstanceState: Bundle?)
	{
		super.onCreate(savedInstanceState)
		setContentView(R.layout.ufg_make)
		store = StayUpStore(this)

		// The target is always named. A habit that is gone closes the screen;
		// it is never taken for a slot
		habitId = intent.getLongExtra(EXTRA_HABIT, 0)

		val habit = if (habitId > 0) store.habits.firstOrNull { it.id == habitId } else null

		slot = if (habitId > 0) null
			else StayUpSlot.entries.firstOrNull { it.name == intent.getStringExtra(EXTRA_SLOT) }

		if ((habit == null) && (slot == null))
		{
			finish()
			return
		}

		val field = findViewById<EditText>(R.id.ufg_make_subtitle)

		findViewById<View>(R.id.ufg_make_back).setOnClickListener { finish() }
		findViewById<TextView>(R.id.ufg_make_title).setText(when (slot)
		{
			StayUpSlot.INSIDE -> R.string.ufg_make_inside
			StayUpSlot.OUTSIDE -> R.string.ufg_make_outside
			StayUpSlot.BACKUP -> R.string.ufg_make_backup
			null -> R.string.ufg_make_habit
		})
		findViewById<TextView>(R.id.ufg_make_sheet_kind).setText(when (slot)
		{
			StayUpSlot.INSIDE -> R.string.ufg_sheet_inside
			StayUpSlot.OUTSIDE -> R.string.ufg_sheet_outside
			StayUpSlot.BACKUP -> R.string.ufg_sheet_backup
			null -> R.string.ufg_sheet_habit
		})

		// Carry on with the code that was made last, or with the paired one,
		// so that printing again gives the same code
		val known = savedInstanceState?.getString(STATE_TEXT) ?: draft().ifEmpty {
			habit?.text ?: store.config.text(slot!!)
		}
		val knownSubtitle = if (StayUpLogic.madeKind(known) == kind()) StayUpLogic.subtitleOf(known) else null

		if (knownSubtitle != null)
		{
			tag = StayUpLogic.tagOf(known)
			field.setText(knownSubtitle)
		}
		else
		{
			// A habit's sheet carries the habit's name at first
			tag = StayUpLogic.newTag()
			field.setText(habit?.name ?: store.config.label(slot!!))
		}

		centimetres = savedInstanceState?.getInt(STATE_SIZE) ?: 10

		field.addTextChangedListener(object : TextWatcher
		{
			override fun afterTextChanged(s: Editable?) = show()
			override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
			override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
		})

		for ((id, size) in SIZES)
		{
			findViewById<TextView>(id).apply {
				text = getString(R.string.ufg_make_size_cm, size)
				setOnClickListener {
					centimetres = size
					show()
				}
			}
		}

		findViewById<View>(R.id.ufg_make_print).setOnClickListener { print() }
		findViewById<View>(R.id.ufg_make_pair).setOnClickListener {
			if (subtitle().isEmpty())
			{
				toast(R.string.ufg_make_need_subtitle)
			}
			// A habit's code is not locked: nothing rides on it
			else if ((slot != null) && (store.window.isOpen || StayUp.isRinging))
			{
				toast(R.string.ufg_setup_locked)
			}
			else
			{
				setDraft(text())
				pairLauncher.launch(StayUpScanActivity.intent(this, StayUpScanActivity.MODE_PAIR, text()))
			}
		}
		findViewById<View>(R.id.ufg_make_new).setOnClickListener {
			tag = StayUpLogic.newTag()
			show()
		}

		show()
	}

	override fun onSaveInstanceState(outState: Bundle)
	{
		super.onSaveInstanceState(outState)

		if ((slot != null) || (habitId > 0))
		{
			outState.putString(STATE_TEXT, text())
			outState.putInt(STATE_SIZE, centimetres)
		}
	}

	private fun subtitle(): String
	{
		return StayUpLogic.tidy(findViewById<EditText>(R.id.ufg_make_subtitle).text.toString())
	}

	/** What kind of code is made here. */
	private fun kind(): StayUpMadeKind = slot?.let { StayUpLogic.kindOf(it) } ?: StayUpMadeKind.HABIT

	/** The code made here earlier and not paired yet, kept per slot or per habit. */
	private fun draft(): String = slot?.let { store.draft(it) } ?: store.habitDraft(habitId)

	private fun setDraft(text: String)
	{
		val slot = slot

		if (slot != null)
		{
			store.setDraft(slot, text)
		}
		else if (store.habits.any { it.id == habitId })
		{
			store.setHabitDraft(habitId, text)
		}
	}

	/** The line that says what the code is, with its tag. */
	private fun kindLine(): String = StayUpLogic.kindLine(kind(), tag)

	/** What the code holds. */
	private fun text(): String = StayUpLogic.payload(subtitle(), kindLine())

	private fun show()
	{
		val pixels = (140 * resources.displayMetrics.density).toInt()

		findViewById<ImageView>(R.id.ufg_make_qr).setImageBitmap(UfgCodes.bitmap(text(), pixels))
		findViewById<TextView>(R.id.ufg_make_sheet_subtitle).text = subtitle()
		findViewById<TextView>(R.id.ufg_make_reads_1).text = subtitle()
		findViewById<TextView>(R.id.ufg_make_reads_2).text = kindLine()

		for ((id, size) in SIZES)
		{
			val on = (size == centimetres)

			findViewById<TextView>(id).apply {
				setBackgroundResource(if (on) R.drawable.ufg_seg_on else 0)
				setTextColor(ContextCompat.getColor(context, if (on) R.color.ufg_text else R.color.ufg_quiet))
				paint.isFakeBoldText = on
				isSelected = on
			}
		}
	}

	private fun print()
	{
		if (subtitle().isEmpty())
		{
			toast(R.string.ufg_make_need_subtitle)
			return
		}

		// From here on this is the code on paper: keep it, so that the sheet
		// can still be paired, or printed again, after the app has been closed
		setDraft(text())

		try
		{
			val manager = getSystemService(Context.PRINT_SERVICE) as PrintManager
			val kind = findViewById<TextView>(R.id.ufg_make_sheet_kind).text.toString()

			manager.print(getString(R.string.ufg_nav),
				UfgCodePrintAdapter(this, text(), subtitle(), kind, centimetres),
				PrintAttributes.Builder().build())
		}
		catch (e: Exception)
		{
			NacLog.w("Up for Good: could not print: $e")
			toast(R.string.ufg_make_no_print)
		}
	}

	private fun toast(message: Int)
	{
		Toast.makeText(this, message, Toast.LENGTH_LONG).show()
	}

	companion object
	{
		private const val STATE_TEXT = "text"
		private const val STATE_SIZE = "size"
		private val SIZES = listOf(
			R.id.ufg_make_size_a to 7,
			R.id.ufg_make_size_b to 10,
			R.id.ufg_make_size_c to 13)

		fun intent(context: Context, slot: StayUpSlot): Intent
		{
			return Intent(context, UfgMakeCodeActivity::class.java).putExtra(EXTRA_SLOT, slot.name)
		}

		/** Make a code for one habit. */
		fun habitIntent(context: Context, habitId: Long): Intent
		{
			return Intent(context, UfgMakeCodeActivity::class.java).putExtra(EXTRA_HABIT, habitId)
		}
	}

}
