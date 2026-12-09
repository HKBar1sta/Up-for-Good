/*
 * Up for Good: one alarm.
 * Added in 2026 to a fork of NFC Alarm Clock. GPL-3.0-or-later.
 */
package com.nfcalarmclock.stayup

import android.content.Context
import android.content.Intent
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import androidx.lifecycle.lifecycleScope
import com.google.android.material.timepicker.MaterialTimePicker
import com.google.android.material.timepicker.TimeFormat
import com.nfcalarmclock.R
import com.nfcalarmclock.alarm.NacAlarmViewModel
import com.nfcalarmclock.alarm.db.NacAlarm
import com.nfcalarmclock.log.NacLog
import com.nfcalarmclock.shared.NacSharedPreferences
import com.nfcalarmclock.system.NacCalendar.Day
import com.nfcalarmclock.system.scheduler.NacScheduler
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * One alarm: its time, days, label, sound, vibration and how long to stay
 * up. Everything else an alarm of NFC Alarm Clock could do is switched off
 * when it is saved.
 */
@AndroidEntryPoint
class UfgAlarmActivity
	: AppCompatActivity()
{

	private val alarmViewModel: NacAlarmViewModel by viewModels()
	private lateinit var store: StayUpStore
	private var alarm: NacAlarm? = null
	private var minutes = StayUpConfig.DEFAULT_WINDOW_MINUTES
	private var isNew = false
	private var isSaving = false

	private val soundPicker =
		registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
			val uri: Uri? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU)
			{
				result.data?.getParcelableExtra(RingtoneManager.EXTRA_RINGTONE_PICKED_URI, Uri::class.java)
			}
			else
			{
				@Suppress("deprecation")
				result.data?.getParcelableExtra(RingtoneManager.EXTRA_RINGTONE_PICKED_URI)
			}
			val current = alarm

			if ((result.resultCode == RESULT_OK) && (uri != null) && (current != null))
			{
				lifecycleScope.launch {
					val ok = withContext(Dispatchers.IO) {
						UfgAlarms.setSound(this@UfgAlarmActivity, current, uri)
					}

					if (!ok)
					{
						Toast.makeText(this@UfgAlarmActivity, R.string.ufg_alarm_sound_unreadable,
							Toast.LENGTH_LONG).show()
					}

					show()
				}
			}
		}

	override fun onCreate(savedInstanceState: Bundle?)
	{
		super.onCreate(savedInstanceState)
		setContentView(R.layout.ufg_alarm)
		store = StayUpStore(this)

		val id = intent.getLongExtra(EXTRA_ID, 0)

		isNew = (id == 0L)
		findViewById<View>(R.id.ufg_alarm_back).setOnClickListener { finish() }
		findViewById<View>(R.id.ufg_alarm_delete).visibility = if (isNew) View.GONE else View.VISIBLE

		val saved: NacAlarm? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU)
		{
			savedInstanceState?.getParcelable(STATE_ALARM, NacAlarm::class.java)
		}
		else
		{
			@Suppress("deprecation")
			savedInstanceState?.getParcelable(STATE_ALARM)
		}

		if (saved != null)
		{
			alarm = saved
			minutes = savedInstanceState?.getInt(STATE_MINUTES) ?: minutes
			setup()
			return
		}

		lifecycleScope.launch {
			val loaded = if (isNew) newAlarm() else alarmViewModel.findAlarm(id)

			if (loaded == null)
			{
				finish()
				return@launch
			}

			alarm = loaded
			minutes = if (isNew) store.config.windowMinutes else store.minutesFor(id)
			setup()
		}
	}

	override fun onSaveInstanceState(outState: Bundle)
	{
		super.onSaveInstanceState(outState)

		alarm?.let {
			it.name = findViewById<EditText>(R.id.ufg_alarm_name).text.toString()
			outState.putParcelable(STATE_ALARM, it)
			outState.putInt(STATE_MINUTES, minutes)
		}
	}

	/**
	 * A new alarm: working days at 07:00, with
	 * the phone's own alarm tone.
	 */
	private suspend fun newAlarm(): NacAlarm
	{
		val alarm = NacAlarm.build(NacSharedPreferences(this))

		alarm.name = ""
		alarm.minute = 0
		alarm.hour = 7
		alarm.days = Day.WEEKDAY
		alarm.shouldVibrate = true
		UfgAlarms.normalise(alarm)

		// An alarm with no sound would ring silently
		if (alarm.mediaPath.isEmpty())
		{
			withContext(Dispatchers.IO) {
				UfgAlarms.defaultSound(this@UfgAlarmActivity)?.let {
					UfgAlarms.setSound(this@UfgAlarmActivity, alarm, it)
				}
			}
		}

		return alarm
	}

	/**
	 * Wire the screen up once the alarm is known.
	 */
	private fun setup()
	{
		val alarm = alarm ?: return
		val locked = isLocked(alarm)

		findViewById<EditText>(R.id.ufg_alarm_name).setText(alarm.name)

		// A time picker that was open when the screen was made again has lost
		// what to do with its answer
		(supportFragmentManager.findFragmentByTag(TAG_TIME) as? MaterialTimePicker)?.let { old ->
			old.addOnPositiveButtonClickListener {
				alarm.hour = old.hour
				alarm.minute = old.minute
				show()
			}
		}
		findViewById<View>(R.id.ufg_alarm_locked).visibility = if (locked) View.VISIBLE else View.GONE
		findViewById<View>(R.id.ufg_alarm_save).visibility = if (locked) View.GONE else View.VISIBLE
		findViewById<View>(R.id.ufg_alarm_delete).visibility = if (locked || isNew) View.GONE else View.VISIBLE

		// The keys are wired up even if the alarm is ringing now: this screen
		// may still be open when it has stopped. Saving and deleting look at
		// the alarm afresh
		findViewById<View>(R.id.ufg_alarm_time).setOnClickListener { pickTime(alarm) }
		findViewById<View>(R.id.ufg_alarm_sound).setOnClickListener { pickSound(alarm) }
		findViewById<UfgTickBox>(R.id.ufg_alarm_vibrate).setOnClickListener {
			alarm.shouldVibrate = !alarm.shouldVibrate
			show()
		}
		findViewById<View>(R.id.ufg_alarm_less).setOnClickListener {
			minutes = StayUpLogic.clampMinutes(minutes - 5)
			show()
		}
		findViewById<View>(R.id.ufg_alarm_more).setOnClickListener {
			minutes = StayUpLogic.clampMinutes(minutes + 5)
			show()
		}
		findViewById<View>(R.id.ufg_alarm_save).setOnClickListener { save(alarm) }
		findViewById<View>(R.id.ufg_alarm_delete).setOnClickListener { delete(alarm) }

		show()
	}

	/**
	 * An alarm that is ringing, or whose window is open, is left alone.
	 */
	private fun isLocked(alarm: NacAlarm): Boolean
	{
		return alarm.isActive
			|| (!isNew && StayUp.isRinging)
			|| (store.window.isOpen && (store.window.alarmId == alarm.id) && !isNew)
	}

	/**
	 * Draw the alarm as it stands.
	 */
	private fun show()
	{
		val alarm = alarm ?: return
		val days = findViewById<LinearLayout>(R.id.ufg_alarm_days)
		val density = resources.displayMetrics.density
		val locked = isLocked(alarm)

		findViewById<TextView>(R.id.ufg_alarm_time).text = ufgTime(this, alarm.hour, alarm.minute)
		findViewById<TextView>(R.id.ufg_alarm_sound).text = when
		{
			alarm.mediaPath.isEmpty() -> getString(R.string.ufg_alarm_sound_none)
			else -> alarm.mediaTitle.ifBlank { getString(R.string.ufg_alarm_sound_default) }
		}
		findViewById<View>(R.id.ufg_alarm_locked).visibility = if (locked) View.VISIBLE else View.GONE
		findViewById<View>(R.id.ufg_alarm_save).visibility = if (locked) View.GONE else View.VISIBLE
		findViewById<View>(R.id.ufg_alarm_delete).visibility = if (locked || isNew) View.GONE else View.VISIBLE
		findViewById<UfgTickBox>(R.id.ufg_alarm_vibrate).isChecked = alarm.shouldVibrate
		findViewById<TextView>(R.id.ufg_alarm_minutes).text = getString(R.string.ufg_alarm_minutes, minutes)

		days.removeAllViews()

		UfgAlarms.weekOrder().forEachIndexed { i, day ->
			val on = alarm.days.contains(day)
			val key = TextView(this)
			val params = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)

			params.marginStart = if (i == 0) 0 else (3 * density).toInt()
			key.layoutParams = params
			key.gravity = android.view.Gravity.CENTER
			key.minHeight = (48 * density).toInt()
			key.maxLines = 1
			key.text = UfgAlarms.shortName(day)
			key.textSize = 13f
			key.typeface = androidx.core.content.res.ResourcesCompat.getFont(this, R.font.ufg_sans)
			key.paint.isFakeBoldText = on
			key.setTextColor(ContextCompat.getColor(this, if (on) R.color.ufg_ground else R.color.ufg_quiet))
			key.setBackgroundResource(if (on) R.drawable.ufg_key_on else R.drawable.ufg_key_dashed)
			key.isSelected = on
			key.contentDescription = java.text.DateFormatSymbols.getInstance().weekdays[
				listOf(Day.SUNDAY, Day.MONDAY, Day.TUESDAY, Day.WEDNESDAY, Day.THURSDAY, Day.FRIDAY,
					Day.SATURDAY).indexOf(day) + 1]

			if (!locked)
			{
				key.setOnClickListener {
					if (on) alarm.days.remove(day) else alarm.days.add(day)
					show()
				}
			}

			days.addView(key)
		}
	}

	private fun pickTime(alarm: NacAlarm)
	{
		val is24 = android.text.format.DateFormat.is24HourFormat(this)
		val picker = MaterialTimePicker.Builder()
			.setTimeFormat(if (is24) TimeFormat.CLOCK_24H else TimeFormat.CLOCK_12H)
			.setHour(alarm.hour)
			.setMinute(alarm.minute)
			.build()

		picker.addOnPositiveButtonClickListener {
			alarm.hour = picker.hour
			alarm.minute = picker.minute
			show()
		}
		picker.show(supportFragmentManager, TAG_TIME)
	}

	private fun pickSound(alarm: NacAlarm)
	{
		val intent = Intent(RingtoneManager.ACTION_RINGTONE_PICKER)
			.putExtra(RingtoneManager.EXTRA_RINGTONE_TYPE, RingtoneManager.TYPE_ALARM)
			.putExtra(RingtoneManager.EXTRA_RINGTONE_TITLE, getString(R.string.ufg_alarm_sound_pick))
			.putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_SILENT, false)
			.putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_DEFAULT, false)

		if (alarm.mediaPath.isNotEmpty())
		{
			intent.putExtra(RingtoneManager.EXTRA_RINGTONE_EXISTING_URI, alarm.mediaPath.toUri())
		}

		try
		{
			soundPicker.launch(intent)
		}
		catch (e: Exception)
		{
			NacLog.w("Up for Good: this phone has no ringtone picker: $e")
		}
	}

	/**
	 * Save, and only then schedule: a new alarm has no ID until it is in the
	 * database.
	 */
	private fun save(alarm: NacAlarm)
	{
		if (isSaving)
		{
			return
		}

		isSaving = true

		val context = applicationContext
		val repository = alarmViewModel.alarmRepository
		val wasNew = isNew
		val name = findViewById<EditText>(R.id.ufg_alarm_name).text.toString().trim()

		lifecycleScope.launch {
			// What is in the database now, not what this screen loaded: the
			// alarm may have rung, or been switched off, since
			val target = if (wasNew) alarm else current(alarm)

			if (target == null)
			{
				isSaving = false
				return@launch
			}

			target.name = name
			target.hour = alarm.hour
			target.minute = alarm.minute
			target.days = alarm.days
			target.shouldVibrate = alarm.shouldVibrate
			target.mediaPath = alarm.mediaPath
			target.mediaArtist = alarm.mediaArtist
			target.mediaTitle = alarm.mediaTitle
			target.mediaType = alarm.mediaType
			target.localMediaPath = alarm.localMediaPath
			target.shouldShuffleMedia = alarm.shouldShuffleMedia
			target.shouldRecursivelyPlayMedia = alarm.shouldRecursivelyPlayMedia

			// A new alarm is on. An alarm that was off stays off
			if (wasNew)
			{
				target.isEnabled = true
			}

			// The alarm starts afresh from the time on this screen
			target.date = ""
			target.snoozeCount = 0
			target.nextAlarmTimeMillis = 0
			target.timeActive = 0
			target.timeOfDismissEarlyAlarm = 0

			// With no day chosen it rings once, whatever it did before
			target.shouldRepeat = target.days.isNotEmpty()
			UfgAlarms.normalise(target)

			// Without a sound the alarm at least vibrates
			if (!UfgAlarms.hasSound(target))
			{
				target.shouldVibrate = true
			}

			val ok = withContext(NonCancellable) {
				if (wasNew)
				{
					val rowId = repository.insert(target)

					if ((rowId > 0) && (target.id == 0L))
					{
						target.id = rowId
					}

					target.id > 0
				}
				else
				{
					repository.update(target) > 0
				}
			}

			if (ok)
			{
				store.setMinutesFor(target.id, minutes)
				NacScheduler.update(context, target)
				finish()
			}
			else
			{
				NacLog.e("Up for Good: the alarm could not be saved")
				isSaving = false
				Toast.makeText(context, R.string.ufg_alarm_not_saved, Toast.LENGTH_LONG).show()
			}
		}
	}

	/**
	 * The alarm as the database has it now, or null (with a word to the
	 * person) if it is gone, ringing, or its window is open.
	 */
	private suspend fun current(alarm: NacAlarm): NacAlarm?
	{
		val live = alarmViewModel.alarmRepository.findAlarm(alarm.id)

		if (live == null)
		{
			finish()
			return null
		}

		if (isLocked(live))
		{
			alarm.isActive = live.isActive
			Toast.makeText(this, R.string.ufg_alarm_ringing, Toast.LENGTH_LONG).show()
			show()
			return null
		}

		return live
	}

	override fun onResume()
	{
		super.onResume()

		// The alarm may have rung while this screen was in the background
		val alarm = alarm ?: return

		if (isNew)
		{
			return
		}

		lifecycleScope.launch {
			alarmViewModel.alarmRepository.findAlarm(alarm.id)?.let { alarm.isActive = it.isActive }
			show()
		}
	}

	private fun delete(alarm: NacAlarm)
	{
		if (isSaving)
		{
			return
		}

		isSaving = true

		val context = applicationContext
		val repository = alarmViewModel.alarmRepository

		lifecycleScope.launch {
			val target = current(alarm)

			if (target == null)
			{
				isSaving = false
				return@launch
			}

			withContext(NonCancellable) {
				repository.delete(target)
			}

			NacScheduler.cancel(context, target)
			store.clearMinutesFor(target.id)
			finish()
		}
	}

	companion object
	{
		private const val EXTRA_ID = "alarm_id"
		private const val STATE_ALARM = "alarm"
		private const val STATE_MINUTES = "minutes"
		private const val TAG_TIME = "time"

		/**
		 * @param id The alarm to change, or 0 for a new one.
		 */
		fun intent(context: Context, id: Long): Intent
		{
			return Intent(context, UfgAlarmActivity::class.java).putExtra(EXTRA_ID, id)
		}
	}

}
