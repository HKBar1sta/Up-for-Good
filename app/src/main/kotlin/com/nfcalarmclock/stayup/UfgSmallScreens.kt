/*
 * Up for Good: the morning plan, and the About screen.
 * Added in 2026 to a fork of NFC Alarm Clock. GPL-3.0-or-later.
 */
package com.nfcalarmclock.stayup

import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.TextView
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.lifecycleScope
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.nfcalarmclock.BuildConfig
import com.nfcalarmclock.R
import com.nfcalarmclock.alarm.NacAlarmViewModel
import com.nfcalarmclock.log.NacLog
import com.nfcalarmclock.system.NacCalendar
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.io.IOException
import kotlin.math.roundToInt

/**
 * The morning plan: something to look forward to, and the first small step.
 * Both are shown when the alarm rings, and a small door on this page shows
 * where, as they are typed.
 */
@AndroidEntryPoint
class UfgPlanActivity
	: AppCompatActivity()
{

	private val alarmViewModel: NacAlarmViewModel by viewModels()
	private lateinit var store: StayUpStore
	private val handler = Handler(Looper.getMainLooper())
	private val saveLater = Runnable { savePlan() }

	override fun onCreate(savedInstanceState: Bundle?)
	{
		super.onCreate(savedInstanceState)
		ufgEdgeToEdge(this)
		setContentView(R.layout.ufg_plan)
		store = StayUpStore(this)

		ufgBackKey(this, R.id.ufg_plan_back)
		ufgDoorScreen(
			root = findViewById(R.id.ufg_plan_root),
			scroll = findViewById(R.id.ufg_plan_scroll),
			room = findViewById(R.id.ufg_plan_room),
			column = findViewById(R.id.ufg_plan_column),
			bar = findViewById(R.id.ufg_plan_bar),
			withKeyboard = true,
			barInFront = { true })

		val wanted = findViewById<EditText>(R.id.ufg_plan_wanted)
		val step = findViewById<EditText>(R.id.ufg_plan_first_step)

		if (savedInstanceState == null)
		{
			wanted.setText(store.config.wantedThing)
			step.setText(store.config.firstStep)
		}

		// The door shows the two lines as they are typed, and they are kept as
		// typing stops: an alarm that rings now shows them too (0.5.0, part B)
		for (field in listOf(wanted, step))
		{
			field.doAfterTextChanged {
				showPreview()
				saveSoon()
			}
		}

		hintOnlyWhileEmpty(wanted)
		hintOnlyWhileEmpty(step)
		showPreview()
		showNextTime()
	}

	/**
	 * A field is as tall as the taller of its text and its hint, and each hint
	 * here takes two lines: so the hint is there only while the field is
	 * empty, and a plan of one line has a field of one line.
	 */
	private fun hintOnlyWhileEmpty(field: EditText)
	{
		val hint = field.hint

		fun show()
		{
			field.hint = if (field.text.isNullOrEmpty()) hint else null
		}

		field.doAfterTextChanged { show() }
		show()
	}

	override fun onResume()
	{
		super.onResume()

		val locked = isLocked()

		findViewById<View>(R.id.ufg_plan_bar).visibility = if (locked) View.VISIBLE else View.GONE
		findViewById<View>(R.id.ufg_plan_wanted).isEnabled = !locked
		findViewById<View>(R.id.ufg_plan_first_step).isEnabled = !locked
	}

	override fun onPause()
	{
		super.onPause()
		savePlan()
	}

	override fun onDestroy()
	{
		handler.removeCallbacks(saveLater)
		super.onDestroy()
	}

	/** Keep the plan once nothing more has been typed for a moment. */
	private fun saveSoon()
	{
		handler.removeCallbacks(saveLater)
		handler.postDelayed(saveLater, SAVE_AFTER_MS)
	}

	/** Keep the two lines as they stand, unless an alarm rings or a window is open: the plan in use is theirs. */
	private fun savePlan()
	{
		handler.removeCallbacks(saveLater)

		if (isLocked())
		{
			return
		}

		val config = store.config
		val typed = config.copy(
			wantedThing = findViewById<EditText>(R.id.ufg_plan_wanted).text.toString().trim(),
			firstStep = findViewById<EditText>(R.id.ufg_plan_first_step).text.toString().trim())

		if (typed != config)
		{
			store.config = typed
		}
	}

	/**
	 * The two lines where the ringing screen puts them: the thing looked
	 * forward to at the door's foot, the first step under the floor. With
	 * neither written, a line says that nothing shows until one is.
	 */
	private fun showPreview()
	{
		val wanted = findViewById<EditText>(R.id.ufg_plan_wanted).text.toString().trim()
		val step = findViewById<EditText>(R.id.ufg_plan_first_step).text.toString().trim()
		val stepLabel = findViewById<TextView>(R.id.ufg_plan_step_label)

		findViewById<View>(R.id.ufg_plan_wanted_label).visibility = if (wanted.isEmpty()) View.GONE else View.VISIBLE
		findViewById<TextView>(R.id.ufg_plan_wanted_shown).apply {
			text = wanted
			visibility = if (wanted.isEmpty()) View.GONE else View.VISIBLE
		}

		when
		{
			step.isNotEmpty() ->
			{
				stepLabel.setText(R.string.ufg_ring_step_label)
				stepLabel.visibility = View.VISIBLE
			}

			wanted.isEmpty() ->
			{
				stepLabel.setText(R.string.ufg_plan_empty)
				stepLabel.visibility = View.VISIBLE
			}

			else -> stepLabel.visibility = View.INVISIBLE
		}

		// The label of the preview repeats the field's; the line that says
		// nothing shows yet is the screen reader's to read (0.4.0, part B)
		stepLabel.importantForAccessibility = if (step.isEmpty() && wanted.isEmpty())
			View.IMPORTANT_FOR_ACCESSIBILITY_YES else View.IMPORTANT_FOR_ACCESSIBILITY_NO

		findViewById<TextView>(R.id.ufg_plan_step_shown).text = step
	}

	/** The door's time: the next alarm's, as it will ring; none on, no time. */
	private fun showNextTime()
	{
		lifecycleScope.launch {
			val next = try
			{
				NacCalendar.getNextAlarm(alarmViewModel.getAllAlarms())?.calendar
			}
			catch (e: CancellationException)
			{
				// The screen is going: nothing more is drawn
				throw e
			}
			catch (e: Exception)
			{
				NacLog.w("Up for Good: could not work out the next alarm: $e")
				null
			}
			val row = findViewById<View>(R.id.ufg_plan_time_row)

			if (next == null)
			{
				row.visibility = View.INVISIBLE
				return@launch
			}

			val (time, ampm) = ufgTimeParts(this@UfgPlanActivity, next.timeInMillis)

			findViewById<TextView>(R.id.ufg_plan_time).text = time
			findViewById<TextView>(R.id.ufg_plan_ampm).apply {
				text = ufgInkFromStart(this, ampm)
				visibility = if (ampm.isEmpty()) View.GONE else View.VISIBLE
			}
			row.visibility = View.VISIBLE
		}
	}

	private fun isLocked(): Boolean = store.window.isOpen || StayUp.isRinging

	companion object
	{
		/** How long after the last letter the plan is kept. */
		private const val SAVE_AFTER_MS = 500L
	}

}

/**
 * What the app is, its licence, where its source is, and whose work it
 * includes.
 */
class UfgAboutActivity
	: AppCompatActivity()
{

	override fun onCreate(savedInstanceState: Bundle?)
	{
		ufgEdgeToEdge(this)
		super.onCreate(savedInstanceState)
		setContentView(R.layout.ufg_about)

		ufgSidePage(findViewById(R.id.ufg_about_root), findViewById(R.id.ufg_about_column))
		ufgBackKey(this, R.id.ufg_about_back)
		findViewById<TextView>(R.id.ufg_about_version).text =
			getString(R.string.ufg_about_version, BuildConfig.VERSION_NAME)
		findViewById<TextView>(R.id.ufg_about_source).text =
			getString(R.string.ufg_about_source, BuildConfig.VERSION_NAME)

		for ((id, name, file) in listOf(
			Triple(R.id.ufg_about_gpl, R.string.ufg_about_gpl, "GPL-3.0.txt"),
			Triple(R.id.ufg_about_apache, R.string.ufg_about_apache, "Apache-2.0.txt"),
			Triple(R.id.ufg_about_ofl_serif, R.string.ufg_about_ofl_serif, "instrument-serif-OFL.txt"),
			Triple(R.id.ufg_about_ofl_sans, R.string.ufg_about_ofl_sans, "jost-OFL.txt")))
		{
			findViewById<TextView>(id).apply {
				ufgPressRow(this)
				setOnClickListener { showLicence(name, file) }
				setCompoundDrawablesRelativeWithIntrinsicBounds(null, null,
					UfgMarkDrawable(context, ufgColor(context, R.color.ufg_ctl)), null)
			}
		}
	}

	/**
	 * A licence that is packed into the app, on a sheet in front of the page
	 * (0.5.0, part B): its text scrolls and can be selected, and "Close"
	 * stays at the sheet's foot.
	 */
	private fun showLicence(name: Int, file: String)
	{
		val words = try
		{
			assets.open("licenses/$file").bufferedReader().use { it.readText() }
		}
		catch (e: IOException)
		{
			NacLog.w("Up for Good: could not read the licence $file: $e")
			return
		}
		val sheet = BottomSheetDialog(this)
		val view = layoutInflater.inflate(R.layout.ufg_licence_sheet, FrameLayout(this), false)

		view.background = UfgRaisedDrawable(this)
		view.findViewById<TextView>(R.id.ufg_licence_title).setText(name)
		view.findViewById<TextView>(R.id.ufg_licence_text).text = ufgLicenceText(words)
		view.findViewById<View>(R.id.ufg_licence_close).setOnClickListener { sheet.dismiss() }

		sheet.setContentView(view)
		sheet.behavior.maxHeight = resources.displayMetrics.heightPixels -
			(PAGE_ABOVE_DP * resources.displayMetrics.density).roundToInt()
		sheet.behavior.state = BottomSheetBehavior.STATE_EXPANDED
		sheet.behavior.skipCollapsed = true
		sheet.show()
	}

	companion object
	{
		/** How much of the page still shows above a licence's sheet, in dp. */
		private const val PAGE_ABOVE_DP = 56
	}

}

/** A line this long in a licence's file was broken by the file's width, not by its writer. */
private const val WRAPPED_LINE = 55

/** A numbered or lettered item, which keeps a line of its own. */
private val LICENCE_ITEM = Regex("""(\d+[.)]|\(?[a-z]\)|[-*])\s.*""")

/**
 * A licence as it reads on a narrow screen: the file's own line breaks inside a
 * paragraph, and its indents, are taken out; every word stays as it is, in its
 * order, and the packed file is unchanged.
 */
fun ufgLicenceText(file: String): String
{
	val lines = mutableListOf<String>()
	var before = ""

	for (raw in file.lines())
	{
		val line = raw.trim()
		val goesOn = (before.length >= WRAPPED_LINE) && before.any { it.isLetter() } &&
			line.any { it.isLetter() } && !LICENCE_ITEM.matches(line)

		if (goesOn)
		{
			lines[lines.lastIndex] = "${lines.last()} $line"
		}
		else
		{
			lines.add(line)
		}

		before = raw.trimEnd()
	}

	return lines.joinToString("\n").trim()
}
