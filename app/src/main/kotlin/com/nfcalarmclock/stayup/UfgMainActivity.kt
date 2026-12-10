/*
 * Up for Good: the main screen.
 * Added in 2026 to a fork of NFC Alarm Clock. GPL-3.0-or-later.
 */
package com.nfcalarmclock.stayup

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.LayoutInflater
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.nfcalarmclock.R
import com.nfcalarmclock.alarm.NacAlarmViewModel
import com.nfcalarmclock.alarm.activealarm.NacActiveAlarmActivity
import com.nfcalarmclock.alarm.activealarm.NacDismissErroneousActiveAlarmService
import com.nfcalarmclock.alarm.db.NacAlarm
import com.nfcalarmclock.log.NacLog
import com.nfcalarmclock.shared.NacSharedPreferences
import com.nfcalarmclock.system.NacCalendar
import com.nfcalarmclock.system.broadcasts.shutdown.NacShutdownBroadcastReceiver
import com.nfcalarmclock.system.registerMyReceiver
import com.nfcalarmclock.system.registerMyShutdownBroadcastReceiver
import com.nfcalarmclock.system.scheduler.NacScheduler
import com.nfcalarmclock.system.unregisterMyReceiver
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

/**
 * The main screen: the alarms, then the two codes. Nothing else.
 *
 * It also does what the main screen of NFC Alarm Clock did for the alarm
 * engine: it keeps the shutdown receiver registered, asks for what an alarm
 * needs in order to show, and puts a ringing alarm or an open window back in
 * front when the app is opened.
 */
@AndroidEntryPoint
class UfgMainActivity
	: AppCompatActivity()
{

	private val alarmViewModel: NacAlarmViewModel by viewModels()
	private lateinit var store: StayUpStore
	private val shutdownReceiver = NacShutdownBroadcastReceiver()
	private var alarms: List<NacAlarm> = emptyList()

	private val notificationPermission =
		registerForActivityResult(ActivityResultContracts.RequestPermission()) { refreshNotices() }

	/** This morning's list, as a card under the notices. */
	private lateinit var morning: UfgMorningPart

	private val habitScanLauncher =
		registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { morning.onScanResult(it) }

	override fun onCreate(savedInstanceState: Bundle?)
	{
		super.onCreate(savedInstanceState)

		NacSharedPreferences.moveToDeviceProtectedStorage(this)
		setContentView(R.layout.ufg_main)
		store = StayUpStore(this)

		registerMyShutdownBroadcastReceiver(this, shutdownReceiver)

		// Switching alarms off with airplane mode has no screen any more
		NacSharedPreferences(this).shouldToggleAlarmsWithAirplaneMode = false

		findViewById<View>(R.id.ufg_main_add).setOnClickListener {
			startActivity(UfgAlarmActivity.intent(this, 0))
		}
		findViewById<View>(R.id.ufg_main_diary).setOnClickListener {
			startActivity(Intent(this, StayUpDiaryActivity::class.java))
		}
		findViewById<View>(R.id.ufg_main_plan).setOnClickListener {
			startActivity(Intent(this, UfgPlanActivity::class.java))
		}
		findViewById<View>(R.id.ufg_main_about).setOnClickListener {
			startActivity(Intent(this, UfgAboutActivity::class.java))
		}
		findViewById<View>(R.id.ufg_main_habits).setOnClickListener {
			startActivity(Intent(this, UfgHabitsActivity::class.java))
		}

		morning = UfgMorningPart(this, findViewById(R.id.ufg_main_morning),
			scan = { habitScanLauncher.launch(it) },
			changed = { showMorning() })

		alarmViewModel.allAlarms.observe(this) { list ->
			alarms = list.sortedWith(compareBy({ it.hour }, { it.minute }, { it.id }))
			showAlarms()
		}

		// Alarms made with an earlier version may carry options that no screen
		// shows any more
		lifecycleScope.launch { normaliseAlarms() }

		// An alarm cannot show without notifications
		if ((Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU)
			&& (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
				!= PackageManager.PERMISSION_GRANTED)
			&& (savedInstanceState == null))
		{
			notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
		}
	}

	override fun onDestroy()
	{
		super.onDestroy()
		unregisterMyReceiver(this, shutdownReceiver)
	}

	override fun onPause()
	{
		super.onPause()
		morning.stop()
	}

	/**
	 * The habits chosen, by name, opening their page.
	 */
	private fun showHabits()
	{
		val names = store.habits.map { it.name }

		val text = if (names.isEmpty()) getString(R.string.ufg_habits_none) else names.joinToString(" · ")

		findViewById<TextView>(R.id.ufg_main_habits_names).text = text
		findViewById<View>(R.id.ufg_main_habits).contentDescription = getString(R.string.ufg_habits) + ", " + text
	}

	/**
	 * This morning's list, while it is open. Not while an alarm rings: its
	 * own screen is the one in front then.
	 */
	private fun showMorning()
	{
		val card = findViewById<View>(R.id.ufg_main_morning)
		val shown = !StayUp.isRinging && (morning.show() != null)

		card.visibility = if (shown) View.VISIBLE else View.GONE

		if (!shown)
		{
			morning.stop()
		}
	}

	override fun onResume()
	{
		super.onResume()

		showAlarms()
		showCodes()
		refreshNotices()

		// A morning list whose time is up is written to the diary and let go
		store.settleMorning()
		showHabits()
		showMorning()

		lifecycleScope.launch {
			// An alarm that is ringing belongs in front. A row that says it is
			// ringing when nothing is, is put right
			val active = alarmViewModel.getActiveAlarm()

			// The ring for a window that ran out marks no row as ringing. Its
			// screen is still the only way to stop it
			// and the alarm that rings need not be the row marked active
			if (StayUp.isRinging && (StayUp.ringingAlarmId != 0L) && (active?.id != StayUp.ringingAlarmId))
			{
				val ringing = alarmViewModel.findAlarm(StayUp.ringingAlarmId)

				if ((ringing != null) && StayUp.isRinging)
				{
					NacActiveAlarmActivity.startAlarmActivity(this@UfgMainActivity, ringing)
					return@launch
				}
			}

			if (active != null)
			{
				if (StayUp.isRinging)
				{
					NacActiveAlarmActivity.startAlarmActivity(this@UfgMainActivity, active)
				}
				else
				{
					NacLog.w("Up for Good: an alarm is marked as ringing but nothing rings. Putting it right")
					NacDismissErroneousActiveAlarmService.startService(this@UfgMainActivity, active)
				}

				return@launch
			}

			// Note in the diary if a window was left open, and set its alarm
			// again if it is still running
			StayUp.onAppOpened(this@UfgMainActivity, findAlarm = { id -> alarmViewModel.findAlarm(id) })
			refreshNotices()
			showMorning()
		}
	}

	/**
	 * Switch off the options of NFC Alarm Clock that this app no longer shows.
	 */
	private suspend fun normaliseAlarms()
	{
		val now = System.currentTimeMillis()

		for (alarm in alarmViewModel.getAllAlarms())
		{
			if (alarm.isActive)
			{
				continue
			}

			var changed = UfgAlarms.normalise(alarm)

			// What an earlier ring, or an earlier version, left behind
			if (UfgAlarms.reset(alarm, now))
			{
				changed = true
			}

			// An alarm whose sound can no longer be read gets the phone's tone
			if (withContext(Dispatchers.IO) { UfgAlarms.ensureSound(this@UfgMainActivity, alarm) })
			{
				changed = true
			}

			// It may have started to ring in the meantime
			if (changed && !StayUp.isRinging
				&& (alarmViewModel.findAlarm(alarm.id)?.isActive == false))
			{
				NacLog.i("Up for Good: switching off hidden options of alarm ${alarm.id}")

				withContext(NonCancellable) {
					alarmViewModel.alarmRepository.update(alarm)
				}

				NacScheduler.update(this, alarm)
			}
		}
	}

	/**
	 * The next alarm as the headline, then one row an alarm.
	 */
	private fun showAlarms()
	{
		val list = findViewById<LinearLayout>(R.id.ufg_main_alarms)
		val next = try
		{
			NacCalendar.getNextAlarm(alarms)
		}
		catch (e: Exception)
		{
			NacLog.w("Up for Good: could not work out the next alarm: $e")
			null
		}

		showNext(next?.calendar)
		list.removeAllViews()
		findViewById<View>(R.id.ufg_main_none).visibility = if (alarms.isEmpty()) View.VISIBLE else View.GONE

		for (alarm in alarms)
		{
			val row = LayoutInflater.from(this).inflate(R.layout.ufg_alarm_row, list, false)
			val time = row.findViewById<TextView>(R.id.ufg_row_time)
			val box = row.findViewById<UfgTickBox>(R.id.ufg_row_on)
			val quiet = ContextCompat.getColor(this, if (alarm.isEnabled) R.color.ufg_quiet else R.color.ufg_faint)

			time.text = ufgTime(this, alarm.hour, alarm.minute)
			time.setTextColor(ContextCompat.getColor(this, if (alarm.isEnabled) R.color.ufg_text else R.color.ufg_faint))
			row.findViewById<TextView>(R.id.ufg_row_days).text = UfgAlarms.dayStrip(this, alarm)
			row.findViewById<TextView>(R.id.ufg_row_label).apply {
				text = UfgAlarms.summary(this@UfgMainActivity, alarm, store.minutesFor(alarm.id))
				setTextColor(quiet)
			}
			row.findViewById<View>(R.id.ufg_row_next).visibility =
				if (alarm.isEnabled && (next?.alarm?.id == alarm.id)) View.VISIBLE else View.GONE

			box.isChecked = alarm.isEnabled
			box.contentDescription = getString(R.string.ufg_alarm_on_named, time.text)
			box.setOnClickListener { toggle(alarm) }
			row.setOnClickListener { startActivity(UfgAlarmActivity.intent(this, alarm.id)) }
			list.addView(row)
		}

		alignTimes(list)
	}

	/**
	 * Every row's time column is as wide as the widest time in the list, so
	 * that the rows line up also when a time such as "10:30 AM" is wider
	 * than the room set aside for it.
	 */
	private fun alignTimes(list: LinearLayout)
	{
		val density = resources.displayMetrics.density
		val times = (0 until list.childCount).mapNotNull { list.getChildAt(it).findViewById<TextView>(R.id.ufg_row_time) }
		val widest = times.maxOfOrNull { it.paint.measureText(it.text.toString()) } ?: return
		val width = maxOf((104 * density).toInt(), Math.ceil(widest.toDouble()).toInt() + (14 * density).toInt())

		for (time in times)
		{
			time.width = width
		}
	}

	private fun showNext(calendar: Calendar?)
	{
		val head = findViewById<TextView>(R.id.ufg_main_next)
		val sub = findViewById<TextView>(R.id.ufg_main_next_in)

		if (calendar == null)
		{
			head.setText(R.string.ufg_next_none)
			sub.text = ""
			return
		}

		val minutes = ((calendar.timeInMillis - System.currentTimeMillis()) / 60_000L).coerceAtLeast(0)

		head.text = getString(R.string.ufg_next_day_time,
			SimpleDateFormat("EEE", Locale.getDefault()).format(calendar.time).trimEnd('.'),
			ufgTime(this, calendar.timeInMillis))
		sub.text = when
		{
			minutes < 60 -> getString(R.string.ufg_next_in_minutes, minutes)
			minutes < 24 * 60 -> getString(R.string.ufg_next_in_hours, minutes / 60, minutes % 60)
			else -> getString(R.string.ufg_next_in_days, minutes / (24 * 60), (minutes / 60) % 24)
		}
	}

	/**
	 * Switch an alarm on or off.
	 */
	private fun toggle(alarm: NacAlarm)
	{
		// Not while it rings, and not while its window is open
		if (alarm.isActive || StayUp.isRinging || (store.window.isOpen && (store.window.alarmId == alarm.id)))
		{
			Toast.makeText(this, R.string.ufg_alarm_ringing, Toast.LENGTH_LONG).show()
			return
		}

		alarm.shouldSkipNextAlarm = false
		alarm.snoozeCount = 0
		alarm.nextAlarmTimeMillis = 0
		alarm.timeOfDismissEarlyAlarm = 0
		alarm.isEnabled = !alarm.isEnabled
		UfgAlarms.normalise(alarm)

		lifecycleScope.launch {
			withContext(NonCancellable) {
				alarmViewModel.alarmRepository.update(alarm)
			}

			NacScheduler.update(this@UfgMainActivity, alarm)
			showAlarms()
		}
	}

	/**
	 * The two codes.
	 */
	private fun showCodes()
	{
		val holder = findViewById<LinearLayout>(R.id.ufg_main_codes)

		holder.removeAllViews()

		for (slot in listOf(StayUpSlot.INSIDE, StayUpSlot.OUTSIDE))
		{
			holder.addView(codeRow(this, holder, store.config, slot))
		}
	}

	/**
	 * What stands in the way of an alarm showing, one line each.
	 */
	private fun refreshNotices()
	{
		val holder = findViewById<LinearLayout>(R.id.ufg_main_notices)
		val pkg = Uri.parse("package:$packageName")

		holder.removeAllViews()

		fun add(text: Int, action: () -> Unit)
		{
			val line = LayoutInflater.from(this).inflate(R.layout.ufg_notice, holder, false) as TextView

			line.setText(text)
			line.setOnClickListener {
				try
				{
					action()
				}
				catch (e: Exception)
				{
					NacLog.w("Up for Good: could not open the phone's settings: $e")
				}
			}
			holder.addView(line)
		}

		if (store.window.isOpen && !StayUp.isRinging)
		{
			add(R.string.ufg_notice_window) { startActivity(StayUpWindowActivity.intent(this)) }
		}

		if (!NotificationManagerCompat.from(this).areNotificationsEnabled())
		{
			add(R.string.ufg_notice_notifications) {
				startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
					.putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
			}
		}

		if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
		{
			val manager = getSystemService(Context.ALARM_SERVICE) as AlarmManager

			val can = manager.canScheduleExactAlarms()

			// Alarms saved while the phone refused exact alarms were never set
			// with the system. Set them once access is back
			// (That it was refused is written down, so that this also works when
			// access comes back while the app is closed.)
			val notes = getPreferences(Context.MODE_PRIVATE)

			if (!can)
			{
				notes.edit().putBoolean(NOTE_EXACT_REFUSED, true).apply()
			}
			else if (notes.getBoolean(NOTE_EXACT_REFUSED, false))
			{
				notes.edit().remove(NOTE_EXACT_REFUSED).apply()
				NacLog.i("Up for Good: exact alarms are allowed again. Scheduling the alarms")

				lifecycleScope.launch {
					for (alarm in alarmViewModel.getAllAlarms())
					{
						if (!alarm.isActive)
						{
							NacScheduler.update(this@UfgMainActivity, alarm)
						}
					}
				}
			}

			if (!can)
			{
				add(R.string.ufg_notice_exact) {
					startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, pkg))
				}
			}
		}

		// Several mornings of typing in a row: the inside code may be gone
		if (store.config.insideHash.isNotEmpty()
			&& (StayUpLogic.typedRun(store.entries().filter { it.closedAt > store.insidePairedAt }) { time ->
				// The day here, not in Greenwich
				(time + java.util.TimeZone.getDefault().getOffset(time)) / (24 * 60 * 60 * 1000L)
			} >= StayUpLogic.TYPED_RUN_TO_MENTION))
		{
			add(R.string.ufg_notice_typed) {
				startActivity(UfgCodeActivity.intent(this, StayUpSlot.INSIDE))
			}
		}

		if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
		{
			val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

			if (!manager.canUseFullScreenIntent())
			{
				add(R.string.ufg_notice_full_screen) {
					startActivity(Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, pkg))
				}
			}
		}

		if (!Settings.canDrawOverlays(this))
		{
			add(R.string.ufg_notice_overlay) {
				startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, pkg))
			}
		}
	}

	companion object
	{
		private const val NOTE_EXACT_REFUSED = "exact_alarms_refused"


		/**
		 * The row for one code: its mark, its name and where it is. A tap opens
		 * the code's page.
		 */
		fun codeRow(activity: AppCompatActivity, parent: LinearLayout, config: StayUpConfig, slot: StayUpSlot): View
		{
			val row = LayoutInflater.from(activity).inflate(R.layout.ufg_code_row, parent, false)
			val paired = config.hash(slot).isNotEmpty()

			row.findViewById<UfgGlyphView>(R.id.ufg_code_glyph).isPaired = paired
			row.findViewById<TextView>(R.id.ufg_code_name).setText(slotName(slot))
			row.findViewById<TextView>(R.id.ufg_code_where).text = when
			{
				!paired -> activity.getString(R.string.ufg_code_not_paired)
				config.label(slot).isBlank() -> activity.getString(R.string.ufg_code_no_place)
				else -> config.label(slot)
			}
			row.findViewById<View>(R.id.ufg_code_more).visibility = if (paired) View.VISIBLE else View.GONE
			row.findViewById<View>(R.id.ufg_code_pair).visibility = if (paired) View.GONE else View.VISIBLE
			row.setOnClickListener { activity.startActivity(UfgCodeActivity.intent(activity, slot)) }

			return row
		}

		fun slotName(slot: StayUpSlot): Int = when (slot)
		{
			StayUpSlot.INSIDE -> R.string.ufg_code_inside
			StayUpSlot.OUTSIDE -> R.string.ufg_code_outside
			StayUpSlot.BACKUP -> R.string.ufg_code_backup
		}

		fun intent(context: Context): Intent
		{
			return Intent(context, UfgMainActivity::class.java)
				.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
		}

		/**
		 * What an alarm clock entry or a notification opens when it is tapped.
		 */
		fun pendingIntent(context: Context): PendingIntent
		{
			return PendingIntent.getActivity(context, 0, intent(context),
				PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
		}

	}

}
