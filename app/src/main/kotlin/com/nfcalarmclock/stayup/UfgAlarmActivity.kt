/*
 * Up for Good: one alarm.
 * Added in 2026 to a fork of NFC Alarm Clock. GPL-3.0-or-later.
 */
package com.nfcalarmclock.stayup

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.res.ResourcesCompat
import androidx.core.net.toUri
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.viewModelScope
import com.google.android.material.timepicker.MaterialTimePicker
import com.google.android.material.timepicker.TimeFormat
import com.nfcalarmclock.R
import com.nfcalarmclock.alarm.NacAlarmViewModel
import com.nfcalarmclock.alarm.db.NacAlarm
import com.nfcalarmclock.log.NacLog
import com.nfcalarmclock.system.NacCalendar.Day
import com.nfcalarmclock.system.scheduler.NacScheduler
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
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

	/** Text at its largest: the door stands under the back key, its head showing (DESIGN.md, section 8). */
	private var large = false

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
		ufgEdgeToEdge(this)
		setContentView(R.layout.ufg_alarm)
		store = StayUpStore(this)
		large = ufgLargeText(this)

		val id = intent.getLongExtra(EXTRA_ID, 0)

		isNew = (id == 0L)

		// Up for Good 0.4.0: a new alarm's save begun before this screen was
		// made again is waited for, not offered again (gate 3)
		val saving = if (isNew) alarmViewModel.ufgNewAlarmSave else null

		if (saving != null)
		{
			isSaving = true
			finishWhenSaved(saving)
		}

		ufgBackKey(this, R.id.ufg_alarm_back)
		setUpDoor()
		findViewById<View>(R.id.ufg_alarm_delete).visibility = if (isNew) View.GONE else View.VISIBLE

		// 0.5.0: the press shade, not the platform's ripple, on the two rows that open something
		ufgPressRow(findViewById(R.id.ufg_alarm_time))
		ufgPressRow(findViewById(R.id.ufg_alarm_sound_row))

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
	 * The door: under the top line ("‹ Alarms" and "Delete"), its head shown,
	 * at the right (0.5.0); at the largest text, the column's width. The rows
	 * under the floor in three groups (DESIGN.md, section 5): at 200% "Label"
	 * stands 40 dp under the days, and the stepper's row 24 under the
	 * vibration row, with no padding of its own (large2.html).
	 */
	private fun setUpDoor()
	{
		val door = findViewById<UfgDoorView>(R.id.ufg_door)

		if (large)
		{
			door.layoutParams = (door.layoutParams as LinearLayout.LayoutParams).apply {
				width = ViewGroup.LayoutParams.MATCH_PARENT
				height = resources.getDimensionPixelSize(R.dimen.ufg_door_alarm_h_large)
			}
			(findViewById<View>(R.id.ufg_alarm_label_label).layoutParams as LinearLayout.LayoutParams).topMargin =
				resources.getDimensionPixelSize(R.dimen.ufg_s40)

			// The stepper takes a line of its own under its words, its round
			// keys drawn 68 in 76 so their 40 sp glyphs stand clear of the ring
			val area = resources.getDimensionPixelSize(R.dimen.ufg_round_area_large)

			findViewById<LinearLayout>(R.id.ufg_alarm_stay_row).apply {
				orientation = LinearLayout.VERTICAL
				gravity = android.view.Gravity.NO_GRAVITY
				(layoutParams as LinearLayout.LayoutParams).topMargin = resources.getDimensionPixelSize(R.dimen.ufg_s24)
			}
			findViewById<TextView>(R.id.ufg_alarm_stay_label).layoutParams =
				LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
			(findViewById<View>(R.id.ufg_alarm_stepper).layoutParams as LinearLayout.LayoutParams).topMargin =
				resources.getDimensionPixelSize(R.dimen.ufg_s4)
			findViewById<TextView>(R.id.ufg_alarm_minutes).minWidth =
				resources.getDimensionPixelSize(R.dimen.ufg_value_box_large)

			for (id in listOf(R.id.ufg_alarm_less, R.id.ufg_alarm_more))
			{
				findViewById<TextView>(id).apply {
					layoutParams = LinearLayout.LayoutParams(area, area)
					setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 40f)
				}
			}
		}

		ufgDoorScreen(
			root = findViewById(R.id.ufg_alarm_root),
			scroll = findViewById(R.id.ufg_alarm_scroll),
			room = findViewById(R.id.ufg_alarm_room),
			column = findViewById(R.id.ufg_alarm_column),
			bar = findViewById(R.id.ufg_alarm_bar),
			door = door,
			withKeyboard = true,
			barInFront = { findViewById<View>(R.id.ufg_alarm_locked).visibility == View.VISIBLE },
			// The days' reach depends on the side gesture areas
			onInsets = { show() })
	}

	/**
	 * A new alarm: working days at 07:00, with
	 * the phone's own alarm tone.
	 */
	private suspend fun newAlarm(): NacAlarm = UfgAlarms.newAlarm(this, hour = 7, minute = 0, days = Day.WEEKDAY)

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

		// The keys are wired up even if the alarm is ringing now: this screen
		// may still be open when it has stopped. Saving and deleting look at
		// the alarm afresh
		findViewById<View>(R.id.ufg_alarm_time).setOnClickListener { pickTime(alarm) }
		findViewById<View>(R.id.ufg_alarm_sound_row).setOnClickListener { pickSound(alarm) }
		// The whole row turns vibration on and off: one target, which a
		// screen reader reads as a switch with its state (0.4.0, part B)
		findViewById<View>(R.id.ufg_alarm_vibrate_row).apply {
			setOnClickListener {
				if (!onlyVibrates(alarm))
				{
					alarm.shouldVibrate = !alarm.shouldVibrate
				}

				show()
			}
			androidx.core.view.ViewCompat.setAccessibilityDelegate(this, object : androidx.core.view.AccessibilityDelegateCompat()
			{
				override fun onInitializeAccessibilityNodeInfo(host: View,
					info: androidx.core.view.accessibility.AccessibilityNodeInfoCompat)
				{
					super.onInitializeAccessibilityNodeInfo(host, info)
					info.className = android.widget.Switch::class.java.name
					info.isCheckable = true
					info.isChecked = alarm.shouldVibrate || onlyVibrates(alarm)
				}
			})
		}
		findViewById<View>(R.id.ufg_alarm_less).setOnClickListener {
			minutes = StayUpLogic.clampMinutes(minutes - WINDOW_STEP)
			show()
		}
		findViewById<View>(R.id.ufg_alarm_more).setOnClickListener {
			minutes = StayUpLogic.clampMinutes(minutes + WINDOW_STEP)
			show()
		}
		findViewById<View>(R.id.ufg_alarm_save).setOnClickListener { save(alarm) }
		findViewById<View>(R.id.ufg_alarm_delete).setOnClickListener { delete(alarm) }

		show()
	}

	private fun isLocked(alarm: NacAlarm): Boolean = isLocked(alarm, store, isNew = isNew)

	/**
	 * With no sound the alarm vibrates whatever was chosen (0.5.0, part B):
	 * the page shows it on and unavailable. The choice itself is not written,
	 * so that it stands again once a sound is chosen.
	 */
	private fun onlyVibrates(alarm: NacAlarm): Boolean = alarm.mediaPath.isEmpty()

	/**
	 * Draw the alarm as it stands. While it is locked, every control is drawn
	 * unavailable and does nothing, and the reason stands in front at the foot
	 * with the two keys (DESIGN.md, section 8; plan, section 5).
	 */
	private fun show()
	{
		val alarm = alarm ?: return
		val reason = lockReason(alarm, store, isNew = isNew)
		val locked = (reason != null)
		val ink = ufgColor(this, R.color.ufg_ink)
		val quiet = ufgColor(this, R.color.ufg_quiet)
		val (time, ampm) = ufgTimeParts(this, alarm.hour, alarm.minute)
		val name = alarm.name.trim()

		findViewById<TextView>(R.id.ufg_alarm_time_text).text = time
		findViewById<TextView>(R.id.ufg_alarm_ampm).apply {
			text = ufgInkFromStart(this, ampm)
			visibility = if (ampm.isEmpty()) View.GONE else View.VISIBLE
		}
		findViewById<View>(R.id.ufg_alarm_time).apply {
			isEnabled = !locked
			contentDescription = getString(R.string.ufg_alarm_change_time, ufgTime(this@UfgAlarmActivity, alarm.hour, alarm.minute))
		}
		findViewById<ImageView>(R.id.ufg_alarm_time_mark).apply {
			setImageDrawable(if (locked) null else UfgMarkDrawable(context, ink))
			visibility = if (locked) View.GONE else View.VISIBLE
		}
		findViewById<TextView>(R.id.ufg_alarm_door_name).apply {
			text = name
			visibility = if (name.isEmpty()) View.INVISIBLE else View.VISIBLE
		}

		// Its days, in words over the keys
		findViewById<TextView>(R.id.ufg_alarm_days_label).text = daysInWords(this, alarm.days)
		showDays(alarm, locked)

		findViewById<EditText>(R.id.ufg_alarm_name).isEnabled = !locked
		findViewById<TextView>(R.id.ufg_alarm_sound).apply {
			text = when
			{
				onlyVibrates(alarm) -> getString(R.string.ufg_alarm_sound_none)
				else -> alarm.mediaTitle.ifBlank { getString(R.string.ufg_alarm_sound_default) }
			}
			setTextColor(if (locked) quiet else ink)
		}
		findViewById<View>(R.id.ufg_alarm_sound_row).isEnabled = !locked
		findViewById<ImageView>(R.id.ufg_alarm_sound_mark).apply {
			setImageDrawable(if (locked) null else UfgMarkDrawable(context, ufgColor(context, R.color.ufg_ctl)))
			visibility = if (locked) View.GONE else View.VISIBLE
		}
		showSoundLocked(locked)

		val vibrationSet = locked || onlyVibrates(alarm)

		findViewById<View>(R.id.ufg_alarm_vibrate_row).isEnabled = !vibrationSet
		findViewById<TextView>(R.id.ufg_alarm_vibrate_label).setTextColor(if (vibrationSet) quiet else ink)
		findViewById<UfgSwitchView>(R.id.ufg_alarm_vibrate).apply {
			isChecked = alarm.shouldVibrate || onlyVibrates(alarm)
			isEnabled = !vibrationSet
		}

		// One step of five minutes; an end that cannot go further is unavailable
		findViewById<TextView>(R.id.ufg_alarm_stay_label).setTextColor(if (locked) quiet else ink)
		findViewById<TextView>(R.id.ufg_alarm_minutes).apply {
			text = getString(R.string.ufg_alarm_minutes, minutes)
			setTextColor(if (locked) quiet else ink)
		}
		findViewById<View>(R.id.ufg_alarm_less).isEnabled =
			!locked && (StayUpLogic.clampMinutes(minutes - WINDOW_STEP) != minutes)
		findViewById<View>(R.id.ufg_alarm_more).isEnabled =
			!locked && (StayUpLogic.clampMinutes(minutes + WINDOW_STEP) != minutes)

		// What stops it, by the codes paired, as the guide says it (0.4.0, part B)
		findViewById<TextView>(R.id.ufg_alarm_note).setText(stopNote(store.config))

		findViewById<TextView>(R.id.ufg_alarm_locked).apply {
			reason?.let { setText(it) }
			visibility = if (locked) View.VISIBLE else View.GONE
		}
		findViewById<View>(R.id.ufg_alarm_save).isEnabled = !locked
		showDeleteKey(locked)
	}

	/**
	 * "Delete" on the top line (0.5.0): hidden for a new alarm; while locked,
	 * dashed round its words, in the regular weight, and it does nothing
	 * (ufg_delete_key, ufg_control_text_unlit; DESIGN.md, "A locked page").
	 * Its words stand 4 dp from the column's edge, and 16 dp inside the
	 * dashes while locked, as drawn.
	 */
	private fun showDeleteKey(locked: Boolean)
	{
		val inside = resources.getDimensionPixelSize(R.dimen.ufg_s16)
		val end = if (locked) inside else resources.getDimensionPixelSize(R.dimen.ufg_s4)

		findViewById<TextView>(R.id.ufg_alarm_delete).apply {
			isEnabled = !locked
			visibility = if (isNew) View.GONE else View.VISIBLE
			typeface = ResourcesCompat.getFont(context, if (locked) R.font.ufg_sans else R.font.ufg_sans_medium)
			setPaddingRelative(inside, paddingTop, end, paddingBottom)
		}
	}

	/**
	 * "Sound" while locked (0.5.0): a dashed outline round its words, as tall
	 * and as round as a field (52 dp), on the column's edge, its words 20 dp
	 * in, as a field's are (DESIGN.md, "A locked page"); otherwise its words
	 * on the column's edge with the row mark at the right end.
	 */
	private fun showSoundLocked(locked: Boolean)
	{
		val inside = if (locked) resources.getDimensionPixelSize(R.dimen.ufg_s20) else 0

		findViewById<LinearLayout>(R.id.ufg_alarm_sound_words).apply {
			background = if (locked) ContextCompat.getDrawable(context, R.drawable.ufg_off_box) else null
			minimumHeight = if (locked) resources.getDimensionPixelSize(R.dimen.ufg_field_height) else 0
			setPaddingRelative(inside, 0, inside, 0)
			layoutParams = (layoutParams as LinearLayout.LayoutParams).apply {
				width = if (locked) ViewGroup.LayoutParams.WRAP_CONTENT else 0
				weight = if (locked) 0f else 1f
			}
		}

		// Its words set the outline's width while locked: a vertical layout
		// as wide as its content counts a child that fills it as nothing, so
		// the sound's name would be cut to the width of "Sound"
		findViewById<TextView>(R.id.ufg_alarm_sound).apply {
			layoutParams = layoutParams.apply {
				width = if (locked) ViewGroup.LayoutParams.WRAP_CONTENT else ViewGroup.LayoutParams.MATCH_PARENT
			}
		}
	}

	/** The seven days; one tapped is chosen or let go, and the page drawn again. */
	private fun showDays(alarm: NacAlarm, locked: Boolean)
	{
		showDays(findViewById(R.id.ufg_alarm_days), alarm.days, large, locked) { day ->
			if (alarm.days.contains(day)) alarm.days.remove(day) else alarm.days.add(day)
			show()
		}
	}

	private fun pickTime(alarm: NacAlarm)
	{
		val picker = timePicker(this, alarm.hour, alarm.minute)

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
		catch (e: ActivityNotFoundException)
		{
			// Said in view, not only in the log (0.4.0, part B)
			NacLog.w("Up for Good: this phone has no ringtone picker: $e")
			Toast.makeText(this, R.string.ufg_alarm_no_sound_picker, Toast.LENGTH_LONG).show()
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
		val name = findViewById<EditText>(R.id.ufg_alarm_name).text.toString().trim()

		// A new alarm is stored and scheduled as the first-run guide's is
		// (0.4.0): on, and started afresh from the time on this screen
		// Up for Good 0.4.0: in the view model's scope, where an editor made
		// again while it runs finds it (gate 3)
		if (isNew)
		{
			val store = store
			val minutes = minutes

			alarm.name = name

			val saving = alarmViewModel.viewModelScope.async {
				if (UfgAlarms.addNew(context, repository, store, alarm, minutes)) alarm.id else 0L
			}

			alarmViewModel.ufgNewAlarmSave = saving
			finishWhenSaved(saving)
			return
		}

		lifecycleScope.launch {
			// What is in the database now, not what this screen loaded: the
			// alarm may have rung, or been switched off, since
			val target = current(alarm)

			if (target == null)
			{
				isSaving = false
				return@launch
			}

			if (saveChanged(target, alarm, name))
			{
				finish()
			}
			else
			{
				notSaved()
			}
		}
	}

	/**
	 * Up for Good 0.4.0: close once the new alarm is stored, or say that it
	 * could not be and offer "Save" again (gate 3).
	 */
	private fun finishWhenSaved(saving: Deferred<Long>)
	{
		lifecycleScope.launch {
			if (saving.await() > 0L)
			{
				finish()
				return@launch
			}

			if (alarmViewModel.ufgNewAlarmSave === saving)
			{
				alarmViewModel.ufgNewAlarmSave = null
			}

			notSaved()
		}
	}

	/** The alarm could not be stored: say so, and offer "Save" again. */
	private fun notSaved()
	{
		NacLog.e("Up for Good: the alarm could not be saved")
		isSaving = false
		Toast.makeText(applicationContext, R.string.ufg_alarm_not_saved, Toast.LENGTH_LONG).show()
	}

	/**
	 * Store what this screen changed on an alarm that is already saved, then
	 * schedule it again. An alarm that was off stays off.
	 *
	 * @return Whether it was stored.
	 */
	private suspend fun saveChanged(target: NacAlarm, alarm: NacAlarm, name: String): Boolean
	{
		val context = applicationContext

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

		// The alarm starts afresh from the time on this screen
		UfgAlarms.startAfresh(target)

		val ok = withContext(NonCancellable) {
			alarmViewModel.alarmRepository.update(target) > 0
		}

		if (ok)
		{
			store.setMinutesFor(target.id, minutes)

			// What an alarm needs is asked for again on the main screen (0.4.0)
			store.clearNoticesPutAway()
			NacScheduler.update(context, target)
		}

		return ok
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

		val reason = lockReason(live, store, isNew = isNew)

		if (reason != null)
		{
			alarm.isActive = live.isActive
			Toast.makeText(this, reason, Toast.LENGTH_LONG).show()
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

	/**
	 * "Delete" changes nothing stored here (0.4.0): the page closes with the
	 * alarm's id, and the main screen offers "Undo" and deletes it once that
	 * offer ends. An alarm that is gone, ringing or has its window open is
	 * refused, as before.
	 */
	private fun delete(alarm: NacAlarm)
	{
		if (isSaving)
		{
			return
		}

		isSaving = true

		lifecycleScope.launch {
			val target = current(alarm)

			if (target == null)
			{
				isSaving = false
				return@launch
			}

			setResult(RESULT_OK, Intent().putExtra(EXTRA_DELETED, target.id))
			finish()
		}
	}

	companion object
	{
		private const val EXTRA_ID = "alarm_id"

		/** In the result: the alarm whose "Delete" was tapped, to be deleted by the main screen. */
		const val EXTRA_DELETED = "deleted_alarm_id"
		private const val STATE_ALARM = "alarm"
		private const val STATE_MINUTES = "minutes"
		const val TAG_TIME = "time"

		/** The stay-up window changes five minutes at a time (here and on the first-run guide). */
		const val WINDOW_STEP = 5

		/** The week as DateFormatSymbols numbers it, from 1. */
		private val SUNDAY_FIRST = listOf(Day.SUNDAY, Day.MONDAY, Day.TUESDAY, Day.WEDNESDAY, Day.THURSDAY,
			Day.FRIDAY, Day.SATURDAY)

		/** The time picker, on the phone's clock: an alarm's page and the first-run guide (0.4.0) open the same. */
		fun timePicker(context: Context, hour: Int, minute: Int): MaterialTimePicker
		{
			val is24 = android.text.format.DateFormat.is24HourFormat(context)

			return MaterialTimePicker.Builder()
				.setTimeFormat(if (is24) TimeFormat.CLOCK_24H else TimeFormat.CLOCK_12H)
				.setHour(hour)
				.setMinute(minute)
				.build()
		}

		/**
		 * When an alarm rings, in words over its day keys: "Rings on Mon to Fri".
		 * An alarm's page and the first-run guide (0.4.0) say it alike.
		 */
		fun daysInWords(context: Context, days: Set<Day>): String
		{
			val order = UfgAlarms.weekFromMonday()
			val chosen = order.map { days.contains(it) }
			val words = UfgDayWords(context.getString(R.string.ufg_alarm_every_day),
				context.getString(R.string.ufg_alarm_once_word),
				{ a, b -> context.getString(R.string.ufg_alarm_days_range, a, b) },
				{ a, b -> context.getString(R.string.ufg_alarm_days_pair, a, b) })

			return when (chosen.count { it })
			{
				0 -> context.getString(R.string.ufg_alarm_rings_once)
				7 -> context.getString(R.string.ufg_alarm_rings_every_day)
				else -> context.getString(R.string.ufg_alarm_rings_on, UfgMainLogic.daysInWords(chosen,
					order.map { UfgAlarms.shortName(it) }, words))
			}
		}

		/**
		 * The seven days, each a round key drawn 40 in an area of 48, in one row
		 * from the week's first day, reaching 12 dp past the column's margin on
		 * each side; at the largest text, 56 in 64, in as many rows as the
		 * column and that reach hold (four, as drawn). An alarm's page and the first-run guide's fourth step
		 * (0.4.0) draw them alike.
		 *
		 * 0.4.0, part B: a day pressed is changed in place, so that it keeps
		 * the keyboard's and the screen reader's focus; the row reaches past
		 * the margin only as far as a side gesture area leaves clear (APPS.md,
		 * item 29), and where seven keys of 48 then no longer fit, the days
		 * take two rows, as at the largest text.
		 *
		 * @param toggle A day was tapped.
		 */
		fun showDays(holder: LinearLayout, chosen: Set<Day>, large: Boolean, locked: Boolean, toggle: (Day) -> Unit)
		{
			val resources = holder.resources
			val days = UfgAlarms.weekOrder()
			val area = resources.getDimensionPixelSize(if (large) R.dimen.ufg_day_area_large else R.dimen.ufg_day_area)
			val gap = if (large) resources.getDimensionPixelSize(R.dimen.ufg_s8) else 0
			val names = java.text.DateFormatSymbols.getInstance().weekdays
			val (before, after) = dayReach(holder)
			val perRow = daysPerRow(holder, area, gap, before + after)
			val shape = listOf(perRow, area, before, after)

			// Set again, so that margins at the start and end are resolved anew
			holder.layoutParams = (holder.layoutParams as ViewGroup.MarginLayoutParams).apply {
				marginStart = -before
				marginEnd = -after
			}

			if (holder.getTag(R.id.ufg_tag_days) != shape)
			{
				buildDays(holder, days, area, gap, perRow)
				holder.setTag(R.id.ufg_tag_days, shape)
			}

			for (day in days)
			{
				val key = holder.findViewWithTag<TextView>(day) ?: continue

				// Two letters, as drawn: the whole name is read out
				key.text = UfgAlarms.shortName(day).take(2)
				key.isSelected = chosen.contains(day)
				key.isEnabled = !locked
				key.contentDescription = names[SUNDAY_FIRST.indexOf(day) + 1]
				key.setOnClickListener { toggle(day) }
			}
		}

		/** The day keys, laid out afresh: each tagged with its day. */
		private fun buildDays(holder: LinearLayout, days: List<Day>, area: Int, gap: Int, perRow: Int)
		{
			val inflater = android.view.LayoutInflater.from(holder.context)
			var row: LinearLayout? = null

			holder.removeAllViews()

			days.forEachIndexed { i, day ->
				if (i % perRow == 0)
				{
					row = LinearLayout(holder.context).apply { orientation = LinearLayout.HORIZONTAL }
					holder.addView(row)
				}

				val key = inflater.inflate(R.layout.ufg_day_key, row, false) as TextView

				key.layoutParams = LinearLayout.LayoutParams(area, area).apply {
					marginStart = if (i % perRow == 0) 0 else gap
				}
				key.tag = day
				row?.addView(key)
			}
		}

		/**
		 * How far the days may reach past the column's margin at its start and
		 * at its end: 12 dp, or less where a side gesture area comes nearer.
		 * The column's side padding already keeps clear of the gesture area.
		 */
		private fun dayReach(holder: View): Pair<Int, Int>
		{
			val most = holder.resources.getDimensionPixelSize(R.dimen.ufg_s12)
			val column = columnOf(holder) ?: return most to most
			val gestures = ufgGestureSides(holder)

			return (column.paddingStart - gestures.left).coerceIn(0, most) to
				(column.paddingEnd - gestures.right).coerceIn(0, most)
		}

		/**
		 * The column the days stand in. Where they stand in a group of their
		 * own (the guide's), that group's own reach and padding cancel out.
		 */
		private fun columnOf(holder: View): View? =
			generateSequence(holder.parent as? View) { it.parent as? View }.firstOrNull { it is UfgColumnLayout }

		/** How many days stand in a row: as many as the column holds, with the reach past its margin. */
		private fun daysPerRow(holder: View, area: Int, gap: Int, reach: Int): Int
		{
			val resources = holder.resources
			val margin = resources.getDimensionPixelSize(R.dimen.ufg_margin)
			val column = columnOf(holder)
			val sides = if (column == null) 2 * margin else column.paddingStart + column.paddingEnd
			val screen = (resources.configuration.screenWidthDp * resources.displayMetrics.density).toInt()
			val width = (resources.getDimensionPixelSize(R.dimen.ufg_column_max) + sides - 2 * margin)
				.coerceAtMost(screen) - sides + reach

			return ((width + gap) / (area + gap)).coerceIn(1, 7)
		}

		/**
		 * An alarm that is ringing, or whose window is open, is left alone:
		 * by its page, and by the main screen just before it deletes it.
		 *
		 * @param isNew An alarm not saved yet, which nothing can be ringing for.
		 */
		fun isLocked(alarm: NacAlarm, store: StayUpStore, isNew: Boolean = false): Boolean =
			lockReason(alarm, store, isNew) != null

		/**
		 * Why an alarm is left alone now, in words, or null if it is not
		 * (0.4.0, part B): this alarm rings or has its window open, or another
		 * alarm rings. The same test as [isLocked].
		 */
		fun lockReason(alarm: NacAlarm, store: StayUpStore, isNew: Boolean = false): Int?
		{
			val window = store.window

			return when
			{
				alarm.isActive -> R.string.ufg_alarm_ringing
				isNew -> null
				window.isOpen && (window.alarmId == alarm.id) -> R.string.ufg_alarm_ringing
				StayUp.isRinging && (StayUp.ringingAlarmId == alarm.id) -> R.string.ufg_alarm_ringing
				StayUp.isRinging -> R.string.ufg_alarm_other_ringing
				else -> null
			}
		}

		/**
		 * What stops an alarm, by the codes paired and the engine's own rule
		 * (UfgMainLogic.guideStop): an alarm's page and the guide's fourth
		 * step say it alike (0.4.0, part B).
		 */
		fun stopNote(config: StayUpConfig): Int = when (UfgMainLogic.guideStop(config))
		{
			UfgGuideStop.INSIDE_CODE -> R.string.ufg_alarm_note
			UfgGuideStop.SENTENCE -> R.string.ufg_guide_alarm_typed
			UfgGuideStop.NO_OUTSIDE -> R.string.ufg_ring_note_no_outside
			UfgGuideStop.NO_CODES -> R.string.ufg_guide_alarm_no_codes
		}

		/**
		 * @param id The alarm to change, or 0 for a new one.
		 */
		fun intent(context: Context, id: Long): Intent
		{
			return Intent(context, UfgAlarmActivity::class.java).putExtra(EXTRA_ID, id)
		}
	}

}
