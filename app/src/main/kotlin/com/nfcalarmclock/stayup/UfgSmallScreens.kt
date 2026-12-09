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
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.nfcalarmclock.BuildConfig
import com.nfcalarmclock.R

/**
 * The morning plan: something to look forward to, and the first small step.
 * Both are shown when the alarm rings.
 */
class UfgPlanActivity
	: AppCompatActivity()
{

	private lateinit var store: StayUpStore

	override fun onCreate(savedInstanceState: Bundle?)
	{
		super.onCreate(savedInstanceState)
		setContentView(R.layout.ufg_plan)
		store = StayUpStore(this)

		findViewById<View>(R.id.ufg_plan_back).setOnClickListener { finish() }

		if (savedInstanceState == null)
		{
			findViewById<EditText>(R.id.ufg_plan_wanted).setText(store.config.wantedThing)
			findViewById<EditText>(R.id.ufg_plan_first_step).setText(store.config.firstStep)
		}
	}

	override fun onResume()
	{
		super.onResume()

		val locked = isLocked()

		findViewById<View>(R.id.ufg_plan_locked).visibility = if (locked) View.VISIBLE else View.GONE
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
		super.onCreate(savedInstanceState)
		setContentView(R.layout.ufg_about)

		findViewById<View>(R.id.ufg_about_back).setOnClickListener { finish() }
		findViewById<TextView>(R.id.ufg_about_version).text =
			getString(R.string.ufg_about_version, BuildConfig.VERSION_NAME)
		findViewById<TextView>(R.id.ufg_about_source).text =
			getString(R.string.ufg_about_source, BuildConfig.VERSION_NAME)

		for ((id, file) in listOf(
			R.id.ufg_about_gpl to "GPL-3.0.txt",
			R.id.ufg_about_apache to "Apache-2.0.txt",
			R.id.ufg_about_ofl_serif to "instrument-serif-OFL.txt",
			R.id.ufg_about_ofl_sans to "jost-OFL.txt"))
		{
			findViewById<View>(id).setOnClickListener { showLicence(file) }
		}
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
