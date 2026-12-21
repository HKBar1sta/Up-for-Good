/*
 * Up for Good: the morning plan, and the About screen.
 * Added in 2026 to a fork of NFC Alarm Clock. GPL-3.0-or-later.
 */
package com.nfcalarmclock.stayup

import android.os.Bundle
import android.view.View
import android.widget.EditText
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.viewModels
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.lifecycleScope
import com.nfcalarmclock.BuildConfig
import com.nfcalarmclock.R
import com.nfcalarmclock.alarm.NacAlarmViewModel
import com.nfcalarmclock.log.NacLog
import com.nfcalarmclock.system.NacCalendar
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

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

		// The door shows the two lines as they are typed
		wanted.doAfterTextChanged { showPreview() }
		step.doAfterTextChanged { showPreview() }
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

		if (!isLocked())
		{
			store.config = store.config.copy(
				wantedThing = findViewById<EditText>(R.id.ufg_plan_wanted).text.toString().trim(),
				firstStep = findViewById<EditText>(R.id.ufg_plan_first_step).text.toString().trim())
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

		// The first-run guide again, whatever was done since; not while an
		// alarm rings or a window is open. The guide ends on the main screen,
		// so this page goes as it opens. Shown unavailable beforehand
		// (showGuideRow); still checked at the press
		findViewById<TextView>(R.id.ufg_about_guide).apply {
			ufgPressRow(this)
			setOnClickListener {
				if (StayUp.isRinging || StayUpStore(context).window.isOpen)
				{
					findViewById<View>(R.id.ufg_about_guide_locked).visibility = View.VISIBLE
				}
				else
				{
					startActivity(UfgGuideActivity.intent(context))
					finish()
				}
			}
		}

		for ((id, file) in listOf(
			R.id.ufg_about_gpl to "GPL-3.0.txt",
			R.id.ufg_about_apache to "Apache-2.0.txt",
			R.id.ufg_about_ofl_serif to "instrument-serif-OFL.txt",
			R.id.ufg_about_ofl_sans to "jost-OFL.txt"))
		{
			findViewById<TextView>(id).apply {
				ufgPressRow(this)
				setOnClickListener { showLicence(file) }
				setCompoundDrawablesRelativeWithIntrinsicBounds(null, null,
					UfgMarkDrawable(context, ufgColor(context, R.color.ufg_ctl)), null)
			}
		}
	}

	override fun onResume()
	{
		super.onResume()
		showGuideRow()
	}

	/**
	 * "Show the guide again" while an alarm rings or a window is open: shown
	 * unavailable, quiet and with no row mark, its line saying why, before it
	 * is pressed (0.4.0, part B; APPS.md, item 22).
	 */
	private fun showGuideRow()
	{
		val locked = StayUp.isRinging || StayUpStore(this).window.isOpen

		findViewById<TextView>(R.id.ufg_about_guide).apply {
			isEnabled = !locked
			setTextColor(ufgColor(context, if (locked) R.color.ufg_quiet else R.color.ufg_ink))
			setCompoundDrawablesRelativeWithIntrinsicBounds(null, null,
				if (locked) null else UfgMarkDrawable(context, ufgColor(context, R.color.ufg_ctl)), null)
		}
		findViewById<View>(R.id.ufg_about_guide_locked).visibility = if (locked) View.VISIBLE else View.GONE
	}

	/**
	 * Show a licence that is packed into the app.
	 */
	private fun showLicence(file: String)
	{
		val words = try
		{
			assets.open("licenses/$file").bufferedReader().use { it.readText() }
		}
		catch (_: Exception)
		{
			return
		}
		val pad = (20 * resources.displayMetrics.density).toInt()
		val view = TextView(this).apply {
			text = words
			textSize = 12f
			setTextIsSelectable(true)
			setPadding(pad, pad, pad, pad)
		}

		AlertDialog.Builder(this)
			.setView(ScrollView(this).apply { addView(view) })
			.setPositiveButton(R.string.ufg_close, null)
			.show()
	}

}
