/*
 * Up for Good: the two-code "stay-up window".
 * Added in 2026 to a fork of NFC Alarm Clock. GPL-3.0-or-later.
 */
package com.nfcalarmclock.stayup

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat
import com.nfcalarmclock.R

/**
 * Where the codes are paired and the morning's plan is written.
 *
 * Nothing here can be changed while a window is open or an alarm is ringing:
 * the outside code cannot be swapped for a nearer one at 7:35.
 */
class StayUpSetupActivity
	: AppCompatActivity()
{

	private lateinit var store: StayUpStore

	private val pairInside = pairLauncher { hash ->
		val config = store.config

		if (StayUpLogic.isOutsideCode(config, hash))
		{
			toast(R.string.ufg_setup_same_code)
		}
		else
		{
			store.config = config.copy(insideHash = hash)
		}
	}

	private val pairOutside = pairLauncher { hash ->
		val config = store.config

		if (hash == config.insideHash)
		{
			toast(R.string.ufg_setup_same_code)
		}
		else
		{
			store.config = config.copy(outsideHash = hash)
		}
	}

	private val pairBackup = pairLauncher { hash ->
		val config = store.config

		if ((hash == config.insideHash) || (hash == config.outsideHash))
		{
			toast(R.string.ufg_setup_same_code)
		}
		else
		{
			store.config = config.copy(backupHash = hash)
		}
	}

	private val testLauncher =
		registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { }

	private fun pairLauncher(onHash: (String) -> Unit): ActivityResultLauncher<Intent>
	{
		return registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
			val hash = result.data?.getStringExtra(StayUpScanActivity.EXTRA_HASH) ?: ""

			if ((result.resultCode == RESULT_OK) && hash.isNotEmpty() && !isLocked())
			{
				onHash(hash)
			}

			refresh()
		}
	}

	override fun onCreate(savedInstanceState: Bundle?)
	{
		super.onCreate(savedInstanceState)
		setContentView(R.layout.ufg_setup)
		store = StayUpStore(this)

		val pair = StayUpScanActivity.intent(this, StayUpScanActivity.MODE_PAIR)

		findViewById<Button>(R.id.ufg_setup_pair_inside).setOnClickListener { pairInside.launch(pair) }
		findViewById<Button>(R.id.ufg_setup_pair_outside).setOnClickListener { pairOutside.launch(pair) }
		findViewById<Button>(R.id.ufg_setup_pair_backup).setOnClickListener { pairBackup.launch(pair) }

		findViewById<Button>(R.id.ufg_setup_remove_inside).setOnClickListener {
			change { it.copy(insideHash = "") }
		}
		findViewById<Button>(R.id.ufg_setup_remove_backup).setOnClickListener {
			change { it.copy(backupHash = "") }
		}

		findViewById<Button>(R.id.ufg_setup_test).setOnClickListener {
			testLauncher.launch(StayUpScanActivity.intent(this, StayUpScanActivity.MODE_TEST))
		}
		findViewById<Button>(R.id.ufg_setup_diary).setOnClickListener {
			startActivity(Intent(this, StayUpDiaryActivity::class.java))
		}

		findViewById<SwitchCompat>(R.id.ufg_setup_enabled).setOnClickListener { view ->
			val wanted = (view as SwitchCompat).isChecked

			if (wanted && store.config.outsideHash.isEmpty())
			{
				toast(R.string.ufg_setup_need_outside)
			}
			else
			{
				change { it.copy(enabled = wanted) }
			}

			refresh()
		}
	}

	override fun onResume()
	{
		super.onResume()

		val config = store.config

		findViewById<EditText>(R.id.ufg_setup_minutes).setText(config.windowMinutes.toString())
		findViewById<EditText>(R.id.ufg_setup_wanted).setText(config.wantedThing)
		findViewById<EditText>(R.id.ufg_setup_first_step).setText(config.firstStep)
		refresh()
	}

	override fun onPause()
	{
		super.onPause()
		saveText()
	}

	/**
	 * Whether changes are refused for now.
	 */
	private fun isLocked(): Boolean
	{
		return store.window.isOpen || StayUp.isRinging
	}

	/**
	 * Change the settings, unless a window is open or an alarm is ringing.
	 */
	private fun change(edit: (StayUpConfig) -> StayUpConfig)
	{
		if (isLocked())
		{
			toast(R.string.ufg_setup_locked)
		}
		else
		{
			store.config = edit(store.config)
		}

		refresh()
	}

	/**
	 * Keep what was typed.
	 */
	private fun saveText()
	{
		if (isLocked())
		{
			return
		}

		val minutes = findViewById<EditText>(R.id.ufg_setup_minutes).text.toString().toIntOrNull()
			?: StayUpConfig.DEFAULT_WINDOW_MINUTES

		store.config = store.config.copy(
			windowMinutes = StayUpLogic.clampMinutes(minutes),
			wantedThing = findViewById<EditText>(R.id.ufg_setup_wanted).text.toString().trim(),
			firstStep = findViewById<EditText>(R.id.ufg_setup_first_step).text.toString().trim())
	}

	/**
	 * Show what is paired.
	 */
	private fun refresh()
	{
		val config = store.config
		val locked = isLocked()

		fun status(id: Int, hash: String)
		{
			findViewById<TextView>(id).setText(
				if (hash.isEmpty()) R.string.ufg_setup_not_paired else R.string.ufg_setup_paired)
		}

		status(R.id.ufg_setup_inside_status, config.insideHash)
		status(R.id.ufg_setup_outside_status, config.outsideHash)
		status(R.id.ufg_setup_backup_status, config.backupHash)

		findViewById<SwitchCompat>(R.id.ufg_setup_enabled).isChecked = config.enabled
		findViewById<TextView>(R.id.ufg_setup_locked).visibility = if (locked) View.VISIBLE else View.GONE
		findViewById<View>(R.id.ufg_setup_remove_inside).visibility =
			if (config.insideHash.isEmpty()) View.GONE else View.VISIBLE
		findViewById<View>(R.id.ufg_setup_remove_backup).visibility =
			if (config.backupHash.isEmpty()) View.GONE else View.VISIBLE

		for (id in intArrayOf(R.id.ufg_setup_pair_inside, R.id.ufg_setup_pair_outside,
			R.id.ufg_setup_pair_backup, R.id.ufg_setup_remove_inside, R.id.ufg_setup_remove_backup,
			R.id.ufg_setup_enabled, R.id.ufg_setup_minutes, R.id.ufg_setup_wanted,
			R.id.ufg_setup_first_step))
		{
			findViewById<View>(id).isEnabled = !locked
		}
	}

	private fun toast(message: Int)
	{
		Toast.makeText(this, message, Toast.LENGTH_LONG).show()
	}

}
