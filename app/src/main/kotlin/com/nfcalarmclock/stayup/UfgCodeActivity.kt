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
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.res.ResourcesCompat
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
 * One code: where it is, its printed sheet, a test, and the two ways to
 * change it (design/mockups/codes.html).
 *
 * Nothing here can be changed while a window is open or an alarm is ringing:
 * the outside code cannot be swapped for a nearer one at 7:35. The page shows
 * so before anything is tried: every control that cannot be used is drawn
 * unavailable, and the reason stands in front at the foot.
 */
class UfgCodeActivity
	: AppCompatActivity()
{

	private lateinit var store: StayUpStore
	private lateinit var slot: StayUpSlot
	private lateinit var room: UfgRoomLayout

	/** The code the description field was last filled for. */
	private var shownHash = ""

	/** A pairing refused, said on the page until the next try. */
	private var problem = 0

	/**
	 * The line at the foot, over the keys: "Paired.", or a code just removed
	 * with "Undo". Each stands a few seconds, with no countdown. What was
	 * removed is kept by the line's key alone: if the page goes, the removal
	 * stands.
	 */
	private lateinit var line: UfgUndoLine

	private val pairLauncher =
		registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
			val hash = result.data?.getStringExtra(StayUpScanActivity.EXTRA_HASH) ?: ""
			val text = result.data?.getStringExtra(StayUpScanActivity.EXTRA_TEXT) ?: ""
			val mode = result.data?.getStringExtra(StayUpScanActivity.EXTRA_MODE)

			if ((result.resultCode == RESULT_OK) && hash.isNotEmpty() && (mode == StayUpScanActivity.MODE_PAIR))
			{
				// What is typed in the field belongs to the code that was there before
				val refused = UfgCodes.pair(this, slot, hash, text)

				findViewById<EditText>(R.id.ufg_code_where_field).setText(store.config.label(slot))
				shownHash = store.config.hash(slot)
				problem = refused ?: 0
				showPaired(refused == null)
			}

			refresh()
		}

	/** Back from making a code: paired there, so say so here. */
	private val makeLauncher =
		registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
			if ((result.resultCode == RESULT_OK)
				&& (result.data?.getBooleanExtra(UfgMakeCodeActivity.EXTRA_PAIRED, false) == true))
			{
				showPaired(true)
			}
		}

	private val testLauncher =
		registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { }

	override fun onCreate(savedInstanceState: Bundle?)
	{
		super.onCreate(savedInstanceState)
		ufgEdgeToEdge(this)
		setContentView(R.layout.ufg_code)
		store = StayUpStore(this)
		slot = slotOf(intent)
		room = findViewById(R.id.ufg_code_root)
		line = UfgUndoLine(findViewById(R.id.ufg_undo_line))

		ufgSidePage(room, findViewById(R.id.ufg_code_column), findViewById(R.id.ufg_code_bar), withKeyboard = true)
		findViewById<TextView>(R.id.ufg_code_title).setText(UfgMainActivity.slotName(slot))
		findViewById<UfgPlaceView>(R.id.ufg_code_place).isOutside = (slot != StayUpSlot.INSIDE)

		// The backup's page is opened from the outside code's, and returns to it
		if (slot == StayUpSlot.BACKUP)
		{
			findViewById<TextView>(R.id.ufg_code_back).setText(R.string.ufg_code_outside)
		}

		// Once its words are set: they are spoken too
		ufgBackKey(this, R.id.ufg_code_back)

		findViewById<EditText>(R.id.ufg_code_where_field).apply {
			setText(store.config.label(slot))
			setHint(placeHint(slot))
		}
		shownHash = savedInstanceState?.getString(STATE_HASH) ?: store.config.hash(slot)
		problem = savedInstanceState?.getInt(STATE_PROBLEM) ?: 0

		findViewById<View>(R.id.ufg_code_test).setOnClickListener {
			testLauncher.launch(StayUpScanActivity.intent(this, StayUpScanActivity.MODE_TEST))
		}

		ufgShowMadeHere(findViewById(R.id.ufg_code_sheet), made = true)

		// The two ways to change it stand in three places, by state: beside the
		// sheet, under a code the person had, and at the foot when none is paired
		val sheet = findViewById<View>(R.id.ufg_code_sheet)
		val unpaired = findViewById<View>(R.id.ufg_code_unpaired)

		for (key in listOf(sheet.findViewById(R.id.ufg_sheet_scan), findViewById(R.id.ufg_code_had_scan),
			findViewById<View>(R.id.ufg_code_first_scan)))
		{
			key.setOnClickListener { scanOwn() }
		}

		for (key in listOf(sheet.findViewById(R.id.ufg_sheet_make), findViewById(R.id.ufg_code_had_make),
			findViewById<View>(R.id.ufg_code_first_make)))
		{
			key.setOnClickListener {
				saveLabel()
				clearProblem()
				makeLauncher.launch(UfgMakeCodeActivity.intent(this, slot))
			}
		}

		unpaired.findViewById<View>(R.id.ufg_sheet_scan).visibility = View.GONE
		unpaired.findViewById<View>(R.id.ufg_sheet_make).visibility = View.GONE
		unpaired.findViewById<View>(R.id.ufg_sheet_paper).visibility = View.GONE
		unpaired.findViewById<View>(R.id.ufg_sheet_kind).visibility = View.GONE
		unpaired.findViewById<TextView>(R.id.ufg_sheet_none).apply {
			setText(R.string.ufg_code_not_paired)
			visibility = View.VISIBLE
		}
		unpaired.findViewById<TextView>(R.id.ufg_sheet_says).apply {
			setText(R.string.ufg_code_unpaired_note)
			visibility = View.VISIBLE
		}

		// 0.5.0: the typing wait is set in Settings; its row here opens it (plan 4A)
		findViewById<View>(R.id.ufg_code_wait_row).apply {
			ufgPressRow(this)
			setOnClickListener { startActivity(UfgSettingsActivity.intent(this@UfgCodeActivity)) }
		}
		findViewById<ImageView>(R.id.ufg_code_wait_mark).setImageDrawable(
			UfgMarkDrawable(this, ufgColor(this, R.color.ufg_ctl)))
		findViewById<View>(R.id.ufg_code_backup_row).apply {
			ufgPressRow(this)
			setOnClickListener { startActivity(intent(this@UfgCodeActivity, StayUpSlot.BACKUP)) }
		}
		findViewById<ImageView>(R.id.ufg_code_backup_mark).setImageDrawable(
			UfgMarkDrawable(this, ufgColor(this, R.color.ufg_ctl)))
		findViewById<UfgPlaceView>(R.id.ufg_code_backup_place).isOutside = true

		findViewById<View>(R.id.ufg_code_remove).setOnClickListener { removeCode() }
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

	override fun onSaveInstanceState(outState: Bundle)
	{
		super.onSaveInstanceState(outState)
		outState.putString(STATE_HASH, shownHash)
		outState.putInt(STATE_PROBLEM, problem)
	}

	private fun isLocked(): Boolean = store.window.isOpen || StayUp.isRinging

	/** Pair a code the person already has, or a sheet printed earlier. */
	private fun scanOwn()
	{
		if (isLocked())
		{
			refresh()
			return
		}

		saveLabel()
		clearProblem()
		pairLauncher.launch(StayUpScanActivity.intent(this, StayUpScanActivity.MODE_PAIR))
	}

	private fun clearProblem()
	{
		problem = 0
		refresh()
	}

	/** "Paired." at the foot, over the keys; it goes by itself. */
	private fun showPaired(show: Boolean)
	{
		if (show)
		{
			// The page has its panes again: the line takes a pane's width
			line.asPane(true)
			line.show(R.string.ufg_code_paired_now, forMs = PAIRED_SHOWS_MS)
		}
		else
		{
			line.hide()
		}
	}

	/**
	 * "Remove this code" acts at once, and the line at the foot offers
	 * "Undo" for a few seconds. Refused, as before, while the page is locked.
	 */
	private fun removeCode()
	{
		// What is typed for where it is goes with it, and comes back with it
		saveLabel()

		val removed = UfgCodes.remove(this, slot)

		if (removed == null)
		{
			toast(R.string.ufg_setup_locked)
			refresh()
			return
		}

		findViewById<EditText>(R.id.ufg_code_where_field).setText("")
		shownHash = store.config.hash(slot)
		problem = 0

		// The page has no pane now: the line takes the main screen's width
		line.asPane(false)
		line.show(if (slot == StayUpSlot.BACKUP) R.string.ufg_code_removed_backup else R.string.ufg_code_removed_inside,
			undo = { restoreCode(removed) })
		refresh()
	}

	/** "Undo": the same code back in its place, if nothing has taken it. */
	private fun restoreCode(removed: StayUpSlotCode)
	{
		val refusal = UfgCodes.restore(this, slot, removed)

		problem = refusal?.let { undoRefusalText(it) } ?: 0

		if (refusal == null)
		{
			findViewById<EditText>(R.id.ufg_code_where_field).setText(removed.label)
			shownHash = store.config.hash(slot)
		}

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
		val made = config.text(slot).isNotEmpty()
		val locked = isLocked()
		val sheet = findViewById<View>(R.id.ufg_code_sheet)

		findViewById<TextView>(R.id.ufg_code_problem).apply {
			if (problem != 0) setText(problem)
			visibility = if (problem != 0) View.VISIBLE else View.GONE
		}

		// With no outside code paired, no window opens whatever is scanned
		// (0.5.0, part B)
		findViewById<TextView>(R.id.ufg_code_does).setText(when (slot)
		{
			StayUpSlot.INSIDE ->
				if (config.isActive) R.string.ufg_code_inside_does else R.string.ufg_ring_note_no_outside
			StayUpSlot.OUTSIDE -> R.string.ufg_code_outside_does
			StayUpSlot.BACKUP -> R.string.ufg_code_backup_does
		})

		// Paired: where it is, and its sheet or why there is none
		findViewById<View>(R.id.ufg_code_where_pane).visibility = if (paired) View.VISIBLE else View.GONE
		findViewById<View>(R.id.ufg_code_unpaired).visibility = if (paired) View.GONE else View.VISIBLE
		findViewById<View>(R.id.ufg_code_where_field).isEnabled = !locked
		sheet.visibility = if (paired && made) View.VISIBLE else View.GONE
		findViewById<View>(R.id.ufg_code_had).visibility = if (paired && !made) View.VISIBLE else View.GONE

		if (paired && made)
		{
			val text = config.text(slot)

			sheet.findViewById<ImageView>(R.id.ufg_sheet_qr).setImageBitmap(
				UfgCodes.bitmap(this, text, resources.getDimensionPixelSize(R.dimen.ufg_sheet_qr_small)))
			sheet.findViewById<TextView>(R.id.ufg_sheet_name).text =
				StayUpLogic.subtitleOf(text) ?: config.label(slot)
		}

		for (id in listOf(R.id.ufg_code_had_scan, R.id.ufg_code_had_make, R.id.ufg_code_first_scan,
			R.id.ufg_code_first_make))
		{
			findViewById<View>(id).isEnabled = !locked
		}

		sheet.findViewById<View>(R.id.ufg_sheet_scan).isEnabled = !locked
		sheet.findViewById<View>(R.id.ufg_sheet_make).isEnabled = !locked

		// For a paired inside code, the row to where its typing wait is set,
		// in the locked, "had" and paired forms alike
		findViewById<View>(R.id.ufg_code_wait_row).visibility =
			if ((slot == StayUpSlot.INSIDE) && paired) View.VISIBLE else View.GONE

		// The backup code hangs off the outside code
		val backup = findViewById<View>(R.id.ufg_code_backup_row)

		if ((slot == StayUpSlot.OUTSIDE) && paired)
		{
			val where = config.label(StayUpSlot.BACKUP)
			val words = when
			{
				config.backupHash.isEmpty() -> getString(R.string.ufg_code_not_paired)
				where.isNotBlank() -> where
				else -> getString(R.string.ufg_code_no_place)
			}

			findViewById<TextView>(R.id.ufg_code_backup_where).text = words
			backup.contentDescription = getString(R.string.ufg_code_backup) + ", " + words
			backup.visibility = View.VISIBLE
		}
		else
		{
			backup.visibility = View.GONE
		}

		// The keys at the foot: with none paired, the two ways to pair; else the
		// test, and removing (the outside code can be replaced, not removed)
		findViewById<View>(R.id.ufg_code_acts).visibility = if (paired) View.VISIBLE else View.GONE
		findViewById<View>(R.id.ufg_code_first_scan).visibility = if (paired) View.GONE else View.VISIBLE
		findViewById<View>(R.id.ufg_code_first_make).visibility = if (paired) View.GONE else View.VISIBLE

		val canRemove = slot != StayUpSlot.OUTSIDE
		val test = findViewById<TextView>(R.id.ufg_code_test)

		// While locked "Remove this code" is drawn dashed round its words
		// (ufg_remove_key), centred, 16 dp from "Test it": 152 dp at 360 dp
		// (0.5.0; DESIGN.md, "A locked page")
		val sixteen = resources.getDimensionPixelSize(R.dimen.ufg_s16)

		findViewById<TextView>(R.id.ufg_code_remove).apply {
			isEnabled = !locked
			typeface = ResourcesCompat.getFont(context, if (locked) R.font.ufg_sans else R.font.ufg_sans_medium)
			gravity = if (locked) Gravity.CENTER else (Gravity.START or Gravity.CENTER_VERTICAL)

			val side = if (locked) sixteen else 0

			setPaddingRelative(side, paddingTop, side, paddingBottom)
			layoutParams = layoutParams.apply {
				width = if (locked) ViewGroup.LayoutParams.MATCH_PARENT else ViewGroup.LayoutParams.WRAP_CONTENT
			}
		}
		findViewById<View>(R.id.ufg_code_remove_room).apply {
			visibility = if (canRemove) View.VISIBLE else View.GONE
			layoutParams = (layoutParams as LinearLayout.LayoutParams).apply {
				marginEnd = if (locked) sixteen else 0
			}
		}
		test.layoutParams = (test.layoutParams as LinearLayout.LayoutParams).apply {
			width = if (canRemove) LinearLayout.LayoutParams.WRAP_CONTENT else 0
			weight = if (canRemove) 0f else 1f
		}

		findViewById<View>(R.id.ufg_code_locked).visibility = if (locked) View.VISIBLE else View.GONE
		ufgBarFront(room, findViewById(R.id.ufg_code_bar), locked, footDp = 32)
	}

	private fun toast(message: Int)
	{
		Toast.makeText(this, message, Toast.LENGTH_LONG).show()
	}

	companion object
	{
		private const val STATE_HASH = "shown_hash"
		private const val STATE_PROBLEM = "problem"

		/** How long "Paired." stands at the foot. */
		private const val PAIRED_SHOWS_MS = 4000L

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

	/**
	 * 0.4.0, part B: the code this page has sent to the print screen, and the
	 * code kept from before when the page opened. "Print again" stands only
	 * for one of these. Kept across a turn; nothing new is stored.
	 */
	private var printedHere = ""
	private var draftAtOpen = ""

	/** A sheet scanned to pair was refused: said on the page until the next try. */
	private var problem = 0

	private val pairLauncher =
		registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
			val hash = result.data?.getStringExtra(StayUpScanActivity.EXTRA_HASH) ?: ""
			val text = result.data?.getStringExtra(StayUpScanActivity.EXTRA_TEXT) ?: ""
			val mode = result.data?.getStringExtra(StayUpScanActivity.EXTRA_MODE)
			val slot = slot

			if ((result.resultCode == RESULT_OK) && (mode == StayUpScanActivity.MODE_PAIR)
				&& (result.data?.getBooleanExtra(StayUpScanActivity.EXTRA_WRONG, false) == true))
			{
				// Another sheet than the one on this page: nothing changes
				problem = R.string.ufg_make_wrong_sheet
				show()
			}
			else if ((result.resultCode == RESULT_OK) && hash.isNotEmpty() && (mode == StayUpScanActivity.MODE_PAIR))
			{
				val refused = when
				{
					habitId > 0 -> UfgCodes.pairHabit(this, habitId, hash, text)
					slot != null -> UfgCodes.pair(this, slot, hash, text)
					else -> R.string.ufg_habit_gone
				}

				// Paired: the page this was opened from says so
				if (refused == null)
				{
					setResult(RESULT_OK, Intent().putExtra(EXTRA_PAIRED, true))
					finish()
				}
				else if (refused == R.string.ufg_habit_gone)
				{
					toast(refused)
					finish()
				}
				else
				{
					problem = refused
					show()
				}
			}
		}

	override fun onCreate(savedInstanceState: Bundle?)
	{
		super.onCreate(savedInstanceState)
		ufgEdgeToEdge(this)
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

		ufgSidePage(findViewById(R.id.ufg_make_root), findViewById(R.id.ufg_make_column),
			findViewById(R.id.ufg_make_bar), withKeyboard = true)

		// The back key names the page it returns to; the guide has no name (0.5.0, part B)
		val place = slot
		val fromGuide = intent.getBooleanExtra(EXTRA_FROM_GUIDE, false)

		if (place != null)
		{
			field.setHint(placeHint(place))
		}

		findViewById<TextView>(R.id.ufg_make_back).text = when
		{
			fromGuide -> getString(R.string.ufg_scan_cancel)
			place == null -> habit?.name ?: ""
			else -> getString(UfgMainActivity.slotName(place))
		}
		ufgBackKey(this, R.id.ufg_make_back, namesPage = !fromGuide)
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
		problem = savedInstanceState?.getInt(STATE_PROBLEM) ?: 0
		printedHere = savedInstanceState?.getString(STATE_PRINTED) ?: ""
		draftAtOpen = if (savedInstanceState == null) draft() else savedInstanceState.getString(STATE_DRAFT_AT_OPEN) ?: ""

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
			outState.putInt(STATE_PROBLEM, problem)
			outState.putString(STATE_PRINTED, printedHere)
			outState.putString(STATE_DRAFT_AT_OPEN, draftAtOpen)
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

	/** Start the scan that pairs the printed sheet. */
	private fun scanSheet()
	{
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
			// The code is not written down as the draft here (0.5.0, part B): a
			// scan given up would leave a code that is on no paper, and drop one
			// that is. This page keeps it across a turn, and pairing needs none
			problem = 0
			show()
			pairLauncher.launch(StayUpScanActivity.intent(this, StayUpScanActivity.MODE_PAIR, text()))
		}
	}

	private fun show()
	{
		val text = text()
		val printed = UfgMakeLogic.printed(draft(), text, printedHere = printedHere, draftAtOpen = draftAtOpen)
		val first = findViewById<TextView>(R.id.ufg_make_first)
		val second = findViewById<TextView>(R.id.ufg_make_second)

		findViewById<ImageView>(R.id.ufg_make_qr).setImageBitmap(
			UfgCodes.bitmap(this, text, resources.getDimensionPixelSize(R.dimen.ufg_sheet_qr_large)))
		findViewById<TextView>(R.id.ufg_make_reads_2).text = kindLine()
		showSubtitle(R.id.ufg_make_sheet_subtitle, R.id.ufg_make_sheet_kind, R.dimen.ufg_s8)
		showSubtitle(R.id.ufg_make_reads_1, R.id.ufg_make_reads_2, R.dimen.ufg_s4)
		findViewById<TextView>(R.id.ufg_make_problem).apply {
			if (problem != 0) setText(problem)
			visibility = if (problem != 0) View.VISIBLE else View.GONE
		}

		for ((id, size) in SIZES)
		{
			ufgChoose(findViewById(id), size == centimetres)
		}

		// With no subtitle neither key can go on, and the line under the field
		// says why (0.5.0, part B)
		val hasSubtitle = subtitle().isNotEmpty()

		first.isEnabled = hasSubtitle
		second.isEnabled = hasSubtitle
		findViewById<View>(R.id.ufg_make_need).visibility = if (hasSubtitle) View.GONE else View.VISIBLE

		// Once this code has gone to the print screen, scanning its sheet is
		// the next step, and printing again the other
		if (printed)
		{
			first.setText(R.string.ufg_make_print_again)
			first.setOnClickListener { print() }
			second.setText(R.string.ufg_make_pair)
			second.setOnClickListener { scanSheet() }
		}
		else
		{
			first.setText(R.string.ufg_make_pair)
			first.setOnClickListener { scanSheet() }
			second.setText(R.string.ufg_make_print)
			second.setOnClickListener { print() }
		}
	}

	/** The subtitle over the line that says what the code is; while it is empty, that line stands in its place (0.5.0, part B). */
	private fun showSubtitle(id: Int, underId: Int, gap: Int)
	{
		val words = subtitle()
		val under = findViewById<View>(underId)

		findViewById<TextView>(id).apply {
			text = words
			visibility = if (words.isEmpty()) View.GONE else View.VISIBLE
		}
		under.layoutParams = (under.layoutParams as ViewGroup.MarginLayoutParams).apply {
			topMargin = if (words.isEmpty()) resources.getDimensionPixelSize(gap) else 0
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
		// can still be paired, or printed again, after the app has been closed;
		// and "Print again" stands, whatever the print screen does
		val draftBefore = draft()
		val printedBefore = printedHere

		setDraft(text())
		printedHere = text()
		problem = 0
		show()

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
			// No print screen opened, so nothing is on paper: as before the tap
			NacLog.w("Up for Good: could not print: $e")
			setDraft(draftBefore)
			printedHere = printedBefore
			show()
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
		private const val STATE_PROBLEM = "problem"
		private const val STATE_PRINTED = "printed_here"
		private const val STATE_DRAFT_AT_OPEN = "draft_at_open"

		private const val EXTRA_FROM_GUIDE = "from_guide"

		/** In the result: the code made here was paired. */
		const val EXTRA_PAIRED = "paired"
		private val SIZES = listOf(
			R.id.ufg_make_size_a to 7,
			R.id.ufg_make_size_b to 10,
			R.id.ufg_make_size_c to 13)

		/** @param fromGuide Opened by the guide: the back key says "Back". */
		fun intent(context: Context, slot: StayUpSlot, fromGuide: Boolean = false): Intent
		{
			return Intent(context, UfgMakeCodeActivity::class.java).putExtra(EXTRA_SLOT, slot.name)
				.putExtra(EXTRA_FROM_GUIDE, fromGuide)
		}

		/** Make a code for one habit. */
		fun habitIntent(context: Context, habitId: Long): Intent
		{
			return Intent(context, UfgMakeCodeActivity::class.java).putExtra(EXTRA_HABIT, habitId)
		}
	}

}

/** An example of where a code may be: the inside code's is in the home (0.5.0, part B). */
private fun placeHint(slot: StayUpSlot): Int = when (slot)
{
	StayUpSlot.INSIDE -> R.string.ufg_code_where_hint_inside
	StayUpSlot.OUTSIDE, StayUpSlot.BACKUP -> R.string.ufg_code_where_hint
}

/** The making page's rules, kept apart so that they can be tested. */
object UfgMakeLogic
{

	/**
	 * The code on the page has gone to the print screen: it is the draft kept,
	 * unchanged since, and either this page sent it to the print screen or it
	 * was the draft already kept when the page opened (0.4.0, part B).
	 *
	 * @param printedHere The code this page sent to the print screen, or "".
	 * @param draftAtOpen The draft kept when the page opened, or "".
	 */
	fun printed(draft: String, text: String, printedHere: String, draftAtOpen: String): Boolean =
		draft.isNotEmpty() && (draft == text) && ((text == printedHere) || (text == draftAtOpen))

}
