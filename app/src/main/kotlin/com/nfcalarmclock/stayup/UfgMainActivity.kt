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
import android.content.res.ColorStateList
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import android.view.LayoutInflater
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.ActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.viewModelScope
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
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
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
 * 0.4.0 draws it as a room with a door (design/mockups/home.html): the next
 * alarm on the door, or the window's deadline while one is open (the door
 * ajar), or this morning's list in the open doorway; one key pinned at the
 * foot, which changes with the door (UfgMainLogic.door).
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

	/** This morning's list, in the open doorway. */
	private lateinit var morning: UfgMorningPart

	/**
	 * "Not now" put the notices away until this screen is next made. Kept in
	 * memory only: nothing is stored. (run 3: the rule of when they come back,
	 * "When an alarm is next set", replaces this.)
	 */
	private var noticesPutAway = false

	/** The text is at the largest sizes: the layout drawn at 200% (DESIGN.md, section 5). */
	private var large = false

	/** The filled key's words, as its style sets them for the theme in use. */
	private lateinit var filledKeyText: ColorStateList

	private val habitScanLauncher =
		registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { morning.onScanResult(it) }

	/** An alarm's page, which may close having had "Delete" tapped. */
	private val alarmPage =
		registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { onAlarmPageClosed(it) }

	/** The line at the foot, over the key: an alarm just deleted, with "Undo". */
	private lateinit var undoLine: UfgUndoLine

	/**
	 * The alarm deleted on its page and waiting for its offer of "Undo" to
	 * end: nothing is deleted until then (0.4.0). In memory, and kept only
	 * across a turn of the phone.
	 */
	private var waiting: UfgDeleteOffer? = null

	/**
	 * Alarms whose offer has ended and that are being deleted: left out until
	 * the list from the database no longer has them, or they are kept.
	 */
	private val leaving = mutableSetOf<Long>()

	override fun onCreate(savedInstanceState: Bundle?)
	{
		super.onCreate(savedInstanceState)

		NacSharedPreferences.moveToDeviceProtectedStorage(this)
		ufgEdgeToEdge(this)
		setContentView(R.layout.ufg_main)
		store = StayUpStore(this)
		large = ufgLargeText(this)
		filledKeyText = findViewById<TextView>(R.id.ufg_main_add).textColors

		val door = findViewById<UfgDoorView>(R.id.ufg_door)

		door.runsOffTop = true
		ufgDoorScreen(
			root = findViewById(R.id.ufg_main_root),
			scroll = findViewById(R.id.ufg_main_scroll),
			room = findViewById(R.id.ufg_main_room),
			column = findViewById(R.id.ufg_main_column),
			bar = findViewById(R.id.ufg_main_bar),
			door = door,
			besideDoor = findViewById(R.id.ufg_main_links))
		setUpLinks()
		undoLine = UfgUndoLine(findViewById(R.id.ufg_undo_line))
		restoreOffer(savedInstanceState)

		// While a window is open the door says so; a tap on it opens the
		// window's own screen
		door.setOnClickListener { startActivity(StayUpWindowActivity.intent(this)) }
		door.isClickable = false

		registerMyShutdownBroadcastReceiver(this, shutdownReceiver)

		// Switching alarms off with airplane mode has no screen any more
		NacSharedPreferences(this).shouldToggleAlarmsWithAirplaneMode = false

		findViewById<View>(R.id.ufg_main_add_inline).setOnClickListener { addAlarm() }
		findViewById<View>(R.id.ufg_main_habits).setOnClickListener {
			startActivity(Intent(this, UfgHabitsActivity::class.java))
		}
		findViewById<ImageView>(R.id.ufg_main_habits_mark).setImageDrawable(
			UfgMarkDrawable(this, ufgColor(this, R.color.ufg_ctl)))
		findViewById<View>(R.id.ufg_main_typed_pair).setOnClickListener {
			startActivity(UfgCodeActivity.intent(this, StayUpSlot.INSIDE))
		}
		findViewById<View>(R.id.ufg_main_notice_later).setOnClickListener {
			noticesPutAway = true
			refreshNotices()
		}

		morning = UfgMorningPart(this, findViewById(R.id.ufg_main_morning),
			scan = { habitScanLauncher.launch(it) },
			changed = { showMorning() })

		alarmViewModel.allAlarms.observe(this) { list ->
			alarms = list.sortedWith(compareBy({ it.hour }, { it.minute }, { it.id }))
			leaving.retainAll(list.map { it.id }.toSet())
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
		// Not an end of the offer: a turn of the phone keeps it, and any
		// other way out has ended it in onStop already
		undoLine.hide()
		super.onDestroy()
		unregisterMyReceiver(this, shutdownReceiver)
	}

	override fun onStop()
	{
		super.onStop()

		// The screen stopping ends an offer and deletes its alarm; a turn of
		// the phone does not
		if (!isChangingConfigurations)
		{
			endOffer(UfgOfferEnd.STOPPED)
		}
	}

	override fun onSaveInstanceState(outState: Bundle)
	{
		super.onSaveInstanceState(outState)

		// Only for a turn of the phone: anything else that saves this screen
		// has stopped it, which ended the offer
		val offer = waiting

		if ((offer != null) && isChangingConfigurations)
		{
			outState.putLong(STATE_OFFER_ID, offer.alarmId)
			outState.putLong(STATE_OFFER_ENDS, offer.endsAt)
			outState.putString(STATE_OFFER_PROCESS, PROCESS)
		}
	}

	/**
	 * An offer kept across a turn of the phone stands again, with the time it
	 * had left. One from another process, or whose time has passed, is
	 * dropped: the alarm is simply there.
	 */
	private fun restoreOffer(state: Bundle?)
	{
		val id = state?.getLong(STATE_OFFER_ID, 0) ?: 0
		val endsAt = state?.getLong(STATE_OFFER_ENDS, 0) ?: 0

		if ((id > 0) && UfgMainLogic.offerSurvives(state?.getString(STATE_OFFER_PROCESS) == PROCESS, endsAt,
				SystemClock.elapsedRealtime()))
		{
			waiting = UfgDeleteOffer(id, endsAt)
			showOffer()
		}
	}

	/** Back from an alarm's page: if "Delete" was tapped there, it waits here, with "Undo". */
	private fun onAlarmPageClosed(result: ActivityResult)
	{
		val id = result.data?.getLongExtra(UfgAlarmActivity.EXTRA_DELETED, 0) ?: 0

		if ((result.resultCode == RESULT_OK) && (id > 0))
		{
			offerDelete(id)
		}
	}

	/**
	 * An alarm deleted on its page waits, left out of the screen, while the
	 * line at the foot offers "Undo". One offer at a time: one already
	 * waiting ends first, and its alarm is deleted.
	 */
	private fun offerDelete(alarmId: Long)
	{
		endOffer(UfgOfferEnd.DISPLACED)

		val forMs = UfgUndoLine.shownFor(this, withKey = true)

		waiting = UfgDeleteOffer(alarmId,
			if (forMs == UfgUndoLine.UNTIL_LEFT) UfgUndoLine.UNTIL_LEFT else SystemClock.elapsedRealtime() + forMs)
		showOffer()
		showAlarms()
	}

	/** The line for the waiting alarm, for the time its offer has left. */
	private fun showOffer()
	{
		val offer = waiting ?: return
		val left = if (offer.endsAt == UfgUndoLine.UNTIL_LEFT) UfgUndoLine.UNTIL_LEFT
			else (offer.endsAt - SystemClock.elapsedRealtime()).coerceAtLeast(0)

		undoLine.show(R.string.ufg_alarm_deleted, undo = { endOffer(UfgOfferEnd.UNDO) }, forMs = left,
			timedOut = { endOffer(UfgOfferEnd.TIMED_OUT) })
	}

	/**
	 * End the waiting offer, if there is one. "Undo" shows the alarm again;
	 * any other end deletes it by 0.3.0's steps in 0.3.0's order, unless,
	 * read again just before, it rings or its window is open
	 * (UfgMainLogic.offerResult).
	 *
	 * The work runs in the view model's scope, not the screen's: the screen
	 * may be stopping and finishing, and the alarm still has to go. The view
	 * model's scope lasts through a turn of the phone; the reading and the
	 * deleting run as one NonCancellable step, so that they finish also once
	 * the screen has gone for good and the scope is cancelled.
	 */
	private fun endOffer(end: UfgOfferEnd)
	{
		val offer = waiting ?: return
		val context = applicationContext
		val repository = alarmViewModel.alarmRepository
		val store = store

		waiting = null
		leaving.add(offer.alarmId)
		undoLine.hide()

		alarmViewModel.viewModelScope.launch {
			val result = withContext(NonCancellable) {
				val live = repository.findAlarm(offer.alarmId)
				val outcome = UfgMainLogic.offerResult(end, exists = (live != null),
					locked = (live != null) && UfgAlarmActivity.isLocked(live, store))

				if ((outcome == UfgOfferResult.DELETED) && (live != null))
				{
					repository.delete(live)
					NacScheduler.cancel(context, live)
					store.clearMinutesFor(live.id)
				}

				outcome
			}

			afterOffer(offer.alarmId, result)
		}
	}

	/** The screen, if it is still there, after an offer has ended. */
	private fun afterOffer(alarmId: Long, result: UfgOfferResult)
	{
		if (isDestroyed)
		{
			return
		}

		when (result)
		{
			// The list from the database no longer has it: it goes from the
			// waiting ones then
			UfgOfferResult.DELETED, UfgOfferResult.GONE -> {}

			UfgOfferResult.KEPT ->
			{
				leaving.remove(alarmId)
				showAlarms()
			}

			UfgOfferResult.REFUSED ->
			{
				leaving.remove(alarmId)
				showAlarms()

				// In the screen's own words for a switch refused, as toggle() says it
				if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED))
				{
					Toast.makeText(this, R.string.ufg_alarm_ringing, Toast.LENGTH_LONG).show()
				}
			}
		}
	}

	override fun onPause()
	{
		super.onPause()
		morning.stop()
	}

	/**
	 * The house's own pages: beside the door, or at the end of the scroll
	 * while the doorway is open or the text is at its largest. Each opens a
	 * page, so each carries the row mark: beside the door in the words' own
	 * ink, at the end in the outline colour.
	 */
	private fun setUpLinks()
	{
		val pages = listOf(
			Triple(R.id.ufg_main_diary, R.string.ufg_diary, Intent(this, StayUpDiaryActivity::class.java)),
			Triple(R.id.ufg_main_plan, R.string.ufg_plan, Intent(this, UfgPlanActivity::class.java)),
			Triple(R.id.ufg_main_about, R.string.ufg_about, Intent(this, UfgAboutActivity::class.java)))
		val end = findViewById<LinearLayout>(R.id.ufg_main_links_end)
		val ink = ufgColor(this, R.color.ufg_ink)
		val ctl = ufgColor(this, R.color.ufg_ctl)
		val gap = resources.getDimensionPixelSize(R.dimen.ufg_s4)

		for ((id, text, intent) in pages)
		{
			findViewById<TextView>(id).apply {
				setCompoundDrawablesRelativeWithIntrinsicBounds(null, null, UfgMarkDrawable(context, ink), null)
				compoundDrawablePadding = gap
				setOnClickListener { startActivity(intent) }
			}

			val row = LayoutInflater.from(this).inflate(R.layout.ufg_main_link_row, end, false) as TextView

			row.setText(text)
			row.setCompoundDrawablesRelativeWithIntrinsicBounds(null, null, UfgMarkDrawable(this, ctl), null)
			row.setOnClickListener { startActivity(intent) }
			end.addView(row)
		}
	}

	/**
	 * The habits chosen, by name, opening their page: on one line cut at a
	 * whole name, or every name where the text is at its largest.
	 */
	private fun showHabits()
	{
		val names = store.habits.map { it.name }
		val line = findViewById<TextView>(R.id.ufg_main_habits_names)

		if (names.isEmpty())
		{
			line.setText(R.string.ufg_habits_none)
		}
		else if (large)
		{
			line.maxLines = Int.MAX_VALUE
			line.text = names.joinToString(", ")
		}
		else
		{
			// The room the line has once laid out; until then the column's
			line.post {
				val room = line.width - line.paddingLeft - line.paddingRight

				line.text = UfgMainLogic.namesThatFit(names,
					fits = { room <= 0 || line.paint.measureText(it) <= room },
					more = { shown, rest -> getString(R.string.ufg_habits_names_more, shown, rest) })
			}
			line.text = names.joinToString(", ")
		}

		findViewById<View>(R.id.ufg_main_habits).contentDescription = getString(R.string.ufg_habits) + ", " +
			if (names.isEmpty()) getString(R.string.ufg_habits_none) else names.joinToString(", ")
	}

	/**
	 * The door and the key at the foot, which change together: the window's
	 * deadline and "Scan the outside code" while a window is open, this
	 * morning's list in the doorway while one is open, or else the next alarm
	 * and "+ Alarm". Not while an alarm rings: its own screen is in front.
	 */
	private fun showMorning()
	{
		val window = store.window
		val list = if (StayUp.isRinging) null else morning.show()
		val state = UfgMainLogic.door(window.isOpen, StayUp.isRinging, list != null)
		val door = findViewById<UfgDoorView>(R.id.ufg_door)
		val params = door.layoutParams
		val res = resources

		if (state != UfgMainDoor.OPEN)
		{
			morning.stop()
		}

		// The open doorway is as wide as the column and as tall as what stands
		// in it; at 200% the shut door is too
		when
		{
			state == UfgMainDoor.OPEN ->
			{
				params.width = LinearLayout.LayoutParams.MATCH_PARENT
				params.height = LinearLayout.LayoutParams.WRAP_CONTENT
			}
			large ->
			{
				params.width = LinearLayout.LayoutParams.MATCH_PARENT
				params.height = res.getDimensionPixelSize(R.dimen.ufg_door_main_h_large)
			}
			else ->
			{
				params.width = res.getDimensionPixelSize(R.dimen.ufg_door_main_w)
				params.height = res.getDimensionPixelSize(R.dimen.ufg_door_main_h)
			}
		}

		door.layoutParams = params
		door.opening = when (state)
		{
			UfgMainDoor.OPEN -> 2f
			UfgMainDoor.AJAR -> 1f
			UfgMainDoor.SHUT -> 0f
		}
		door.isClickable = (state == UfgMainDoor.AJAR)
		door.importantForAccessibility = if (state == UfgMainDoor.AJAR) View.IMPORTANT_FOR_ACCESSIBILITY_YES
			else View.IMPORTANT_FOR_ACCESSIBILITY_NO
		door.contentDescription = if (state == UfgMainDoor.AJAR)
			getString(R.string.ufg_window_open_spoken, ufgTime(this, window.deadline)) else null

		val beside = (state != UfgMainDoor.OPEN) && !large

		findViewById<View>(R.id.ufg_main_links).visibility = if (beside) View.VISIBLE else View.GONE
		findViewById<View>(R.id.ufg_main_links_end).visibility = if (beside) View.GONE else View.VISIBLE
		findViewById<View>(R.id.ufg_main_next_line).visibility =
			if (state == UfgMainDoor.OPEN) View.VISIBLE else View.GONE

		// The key at the foot: one filled key a screen, and none while the
		// morning is in progress
		val key = findViewById<TextView>(R.id.ufg_main_add)

		when (state)
		{
			UfgMainDoor.AJAR ->
			{
				mainKey(key, filled = true)
				key.setText(R.string.ufg_scan_outside)
				key.setOnClickListener {
					// Through the window screen's own checked path
					startActivity(StayUpWindowActivity.intent(this, scan = true))
				}
			}
			UfgMainDoor.OPEN ->
			{
				mainKey(key, filled = false)
				key.setText(R.string.ufg_alarm_add)
				key.setOnClickListener { addAlarm() }
			}
			UfgMainDoor.SHUT ->
			{
				mainKey(key, filled = true)
				key.setText(R.string.ufg_alarm_add)
				key.setOnClickListener { addAlarm() }
			}
		}

		findViewById<View>(R.id.ufg_main_add_inline).visibility =
			if (state == UfgMainDoor.AJAR) View.VISIBLE else View.GONE

		showDoorWords(state)
	}

	/** The key at the foot: filled in the key tone, or outlined. */
	private fun mainKey(key: TextView, filled: Boolean)
	{
		key.setBackgroundResource(if (filled) R.drawable.ufg_main_key else R.drawable.ufg_pill_key)
		key.setTextColor(if (filled) filledKeyText else ContextCompat.getColorStateList(this, R.color.ufg_ink))
	}

	private fun addAlarm()
	{
		startActivity(UfgAlarmActivity.intent(this, 0))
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

	/** The next alarm, worked out with the list: shown on the door, or under the floor. */
	private var next: Calendar? = null

	/**
	 * One row an alarm: its time, its days in words, its name and window (or
	 * "Off"), and its switch in an area of its own.
	 */
	private fun showAlarms()
	{
		val list = findViewById<LinearLayout>(R.id.ufg_main_alarms)

		// An alarm waiting to be deleted, or being deleted, is left out
		val shown = UfgMainLogic.alarmsShown(alarms, leaving + listOfNotNull(waiting?.alarmId), { it.id }) { rows ->
			try
			{
				NacCalendar.getNextAlarm(rows)
			}
			catch (e: Exception)
			{
				NacLog.w("Up for Good: could not work out the next alarm: $e")
				null
			}
		}

		next = shown.next?.calendar
		list.removeAllViews()
		findViewById<View>(R.id.ufg_main_none).visibility = if (shown.empty) View.VISIBLE else View.GONE
		findViewById<View>(R.id.ufg_main_empty_what).visibility = if (shown.empty) View.VISIBLE else View.GONE

		val order = UfgAlarms.weekFromMonday()
		val names = order.map { UfgAlarms.shortName(it) }
		val words = UfgDayWords(getString(R.string.ufg_alarm_every_day), getString(R.string.ufg_alarm_once_word),
			{ a, b -> getString(R.string.ufg_alarm_days_range, a, b) },
			{ a, b -> getString(R.string.ufg_alarm_days_pair, a, b) })
		val ink = ufgColor(this, R.color.ufg_ink)
		val quiet = ufgColor(this, R.color.ufg_quiet)

		for (alarm in shown.rows)
		{
			val row = LayoutInflater.from(this).inflate(
				if (large) R.layout.ufg_alarm_row_large else R.layout.ufg_alarm_row, list, false)
			val (time, ampm) = ufgTimeParts(this, alarmMillis(alarm))
			val days = UfgMainLogic.daysInWords(order.map { alarm.days.contains(it) }, names, words)
			val minutes = store.minutesFor(alarm.id)
			val label = when
			{
				!alarm.isEnabled -> getString(R.string.ufg_alarm_off)
				alarm.name.isNotBlank() -> getString(R.string.ufg_alarm_named_stay_up, alarm.name.trim(), minutes)
				else -> getString(R.string.ufg_alarm_stay_up_only, minutes)
			}
			val on = row.findViewById<UfgSwitchView>(R.id.ufg_row_on)

			// An alarm that is off says so in words, and its time and days are quiet
			row.findViewById<TextView>(R.id.ufg_row_time).apply {
				text = time
				setTextColor(if (alarm.isEnabled) ink else quiet)
			}
			row.findViewById<TextView>(R.id.ufg_row_ampm).apply {
				text = ampm
				visibility = if (ampm.isEmpty()) View.GONE else View.VISIBLE
				setTextColor(if (alarm.isEnabled) ink else quiet)
			}
			row.findViewById<TextView>(R.id.ufg_row_days).apply {
				text = days
				setTextColor(if (alarm.isEnabled) ink else quiet)
			}
			row.findViewById<TextView>(R.id.ufg_row_label).text = label

			val spoken = ufgTime(this, alarm.hour, alarm.minute)

			row.contentDescription = "$spoken, $days, $label"
			on.isChecked = alarm.isEnabled
			on.contentDescription = getString(R.string.ufg_alarm_on_named, spoken)
			on.setOnClickListener { toggle(alarm) }
			row.setOnClickListener { alarmPage.launch(UfgAlarmActivity.intent(this, alarm.id)) }
			list.addView(row)
		}

		alignTimes(list)
		showDoorWords(UfgMainLogic.door(store.window.isOpen, StayUp.isRinging, store.openMorning() != null))
	}

	/** An alarm's time of day today, to be written as the phone writes times. */
	private fun alarmMillis(alarm: NacAlarm): Long
	{
		return Calendar.getInstance().apply {
			set(Calendar.HOUR_OF_DAY, alarm.hour)
			set(Calendar.MINUTE, alarm.minute)
		}.timeInMillis
	}

	/**
	 * Every row's time column is as wide as the widest time in the list, so
	 * that the rows line up also when a time such as "10:30" is wider than
	 * the room set aside for it.
	 */
	private fun alignTimes(list: LinearLayout)
	{
		val times = (0 until list.childCount).mapNotNull { list.getChildAt(it).findViewById<TextView>(R.id.ufg_row_time) }
		val widest = times.maxOfOrNull { it.paint.measureText(it.text.toString()) } ?: return
		val least = resources.getDimensionPixelSize(if (large) R.dimen.ufg_time_column_large else R.dimen.ufg_time_column)
		val width = maxOf(least, Math.ceil(widest.toDouble()).toInt())

		for (time in times)
		{
			time.width = width
		}
	}

	/**
	 * What the door says: the window's deadline, labelled, while one is open;
	 * otherwise the next alarm's time and when it is, or "None set". While
	 * the doorway is open the next alarm is one line under the floor.
	 */
	private fun showDoorWords(state: UfgMainDoor)
	{
		val label = findViewById<TextView>(R.id.ufg_main_door_label)
		val timeRow = findViewById<UfgTimeRow>(R.id.ufg_main_time_row)
		val noneSet = findViewById<View>(R.id.ufg_main_none_set)
		val foot = findViewById<TextView>(R.id.ufg_main_next_in)
		val calendar = next

		if (state == UfgMainDoor.AJAR)
		{
			label.setText(R.string.ufg_window_by)
			timeRow.visibility = View.VISIBLE
			timeRow.show(this, store.window.deadline)
			noneSet.visibility = View.GONE
			foot.visibility = View.GONE
			return
		}

		label.setText(R.string.ufg_next_alarm)
		timeRow.visibility = if (calendar == null) View.GONE else View.VISIBLE
		noneSet.visibility = if (calendar == null) View.VISIBLE else View.GONE
		foot.visibility = if (calendar == null) View.GONE else View.VISIBLE

		if (calendar == null)
		{
			findViewById<TextView>(R.id.ufg_main_next_text).setText(R.string.ufg_next_none)
			return
		}

		val minutes = ((calendar.timeInMillis - System.currentTimeMillis()) / 60_000L).coerceAtLeast(0)
		val day = SimpleDateFormat("EEE", Locale.getDefault()).format(calendar.time).trimEnd('.')
		val inTime = when
		{
			minutes < 60 -> getString(R.string.ufg_next_in_minutes, minutes)
			minutes < 24 * 60 -> getString(R.string.ufg_next_in_hours, minutes / 60, minutes % 60)
			else -> getString(R.string.ufg_next_in_days, minutes / (24 * 60), (minutes / 60) % 24)
		}

		timeRow.show(this, calendar.timeInMillis)
		foot.text = getString(R.string.ufg_next_door, day, inTime)
		findViewById<TextView>(R.id.ufg_main_next_text).text =
			getString(R.string.ufg_next_line, day, ufgTime(this, calendar.timeInMillis), inTime)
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
	 * The two codes, each named by its place mark: nothing is ticked here. A
	 * paired code's row opens its page and carries the row mark; one not
	 * paired yet says so, with "Pair".
	 */
	private fun showCodes()
	{
		val holder = findViewById<LinearLayout>(R.id.ufg_main_codes)
		val config = store.config
		val ctl = ufgColor(this, R.color.ufg_ctl)

		holder.removeAllViews()

		for (slot in listOf(StayUpSlot.INSIDE, StayUpSlot.OUTSIDE))
		{
			val row = LayoutInflater.from(this).inflate(R.layout.ufg_main_code_row, holder, false)
			val paired = config.hash(slot).isNotEmpty()
			val where = when
			{
				!paired -> getString(R.string.ufg_code_not_paired)
				config.label(slot).isBlank() -> getString(R.string.ufg_code_no_place)
				else -> config.label(slot)
			}

			row.findViewById<UfgPlaceView>(R.id.ufg_place).apply {
				isOutside = (slot == StayUpSlot.OUTSIDE)

				// At the largest text the mark stands by the name's first line
				if (large)
				{
					(layoutParams as LinearLayout.LayoutParams).apply {
						gravity = android.view.Gravity.TOP
						topMargin = resources.getDimensionPixelSize(R.dimen.ufg_s16)
					}
				}
			}
			row.findViewById<TextView>(R.id.ufg_knob_name).setText(slotName(slot))
			row.findViewById<TextView>(R.id.ufg_knob_where).text = where
			row.contentDescription = "${getString(slotName(slot))}, $where"
			row.findViewById<ImageView>(R.id.ufg_code_mark).apply {
				setImageDrawable(UfgMarkDrawable(context, ctl))
				visibility = if (paired) View.VISIBLE else View.GONE
			}
			row.findViewById<View>(R.id.ufg_code_pair).visibility = if (paired) View.GONE else View.VISIBLE
			row.setOnClickListener { startActivity(UfgCodeActivity.intent(this, slot)) }
			holder.addView(row)
		}
	}

	/** What stands in the way of an alarm showing: its words, and what "Allow" does. */
	private class Notice(val text: Int, val allow: () -> Unit)

	/**
	 * What stands in the way of an alarm showing (DESIGN.md, the notices):
	 * the first in full on one panel under the floor, with "Allow" and "Not
	 * now", and a row for the others, which opens them on a sheet. The
	 * typing notice is about the inside code, so it stands on a panel of its
	 * own. "Allow" does what a tap on the notice did in 0.3.0.
	 *
	 * (run 3: Android's own question after "Allow" where it still asks, and
	 * the cold-start request in onCreate, which is left as it is here.)
	 */
	private fun refreshNotices()
	{
		val pkg = Uri.parse("package:$packageName")
		val notices = mutableListOf<Notice>()

		if (!NotificationManagerCompat.from(this).areNotificationsEnabled())
		{
			notices.add(Notice(R.string.ufg_notice_notifications) {
				startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
					.putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
			})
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
				notices.add(Notice(R.string.ufg_notice_exact) {
					startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, pkg))
				})
			}
		}

		if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
		{
			val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

			if (!manager.canUseFullScreenIntent())
			{
				notices.add(Notice(R.string.ufg_notice_full_screen) {
					startActivity(Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, pkg))
				})
			}
		}

		if (!Settings.canDrawOverlays(this))
		{
			notices.add(Notice(R.string.ufg_notice_overlay) {
				startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, pkg))
			})
		}

		showNotices(if (noticesPutAway) emptyList() else notices)

		// Several mornings of typing in a row: the inside code may be gone
		val typed = store.config.insideHash.isNotEmpty()
			&& (StayUpLogic.typedRun(store.entries().filter { it.closedAt > store.insidePairedAt }) { time ->
				// The day here, not in Greenwich
				(time + java.util.TimeZone.getDefault().getOffset(time)) / (24 * 60 * 60 * 1000L)
			} >= StayUpLogic.TYPED_RUN_TO_MENTION)
		val typedPanel = findViewById<View>(R.id.ufg_main_typed)

		typedPanel.visibility = if (typed) View.VISIBLE else View.GONE
		typedPanel.background = UfgRaisedDrawable(this)
	}

	/** Open the phone's settings page a notice asks for. */
	private fun allow(notice: Notice)
	{
		try
		{
			notice.allow()
		}
		catch (e: android.content.ActivityNotFoundException)
		{
			NacLog.w("Up for Good: could not open the phone's settings: $e")
		}
		catch (e: SecurityException)
		{
			NacLog.w("Up for Good: not allowed to open the phone's settings: $e")
		}
	}

	private fun showNotices(notices: List<Notice>)
	{
		val panel = findViewById<View>(R.id.ufg_main_notices)

		panel.visibility = if (notices.isEmpty()) View.GONE else View.VISIBLE

		if (notices.isEmpty())
		{
			return
		}

		val first = notices.first()
		val others = notices.drop(1)
		val more = findViewById<TextView>(R.id.ufg_main_notice_more)

		panel.background = UfgRaisedDrawable(this)
		findViewById<TextView>(R.id.ufg_main_notice_lead).setText(first.text)
		findViewById<View>(R.id.ufg_main_notice_allow).setOnClickListener { allow(first) }

		more.visibility = if (others.isEmpty()) View.GONE else View.VISIBLE
		more.text = resources.getQuantityString(R.plurals.ufg_notice_more, others.size, others.size)
		more.setCompoundDrawablesRelativeWithIntrinsicBounds(null, null,
			UfgMarkDrawable(this, ufgColor(this, R.color.ufg_ctl)), null)
		more.setOnClickListener { showOtherNotices(others) }
	}

	/**
	 * The other notices on a sheet in front: each sentence with its own
	 * "Allow", and "Close", which changes nothing.
	 */
	private fun showOtherNotices(others: List<Notice>)
	{
		val sheet = BottomSheetDialog(this)
		val view = LayoutInflater.from(this).inflate(R.layout.ufg_notices_sheet, null)
		val list = view.findViewById<LinearLayout>(R.id.ufg_notices_list)

		view.background = UfgRaisedDrawable(this)

		others.forEachIndexed { i, notice ->
			val row = LayoutInflater.from(this).inflate(R.layout.ufg_notice_row, list, false)

			if (i > 0)
			{
				(row.layoutParams as LinearLayout.LayoutParams).topMargin =
					resources.getDimensionPixelSize(R.dimen.ufg_s16)
			}

			row.findViewById<TextView>(R.id.ufg_notice_text).setText(notice.text)
			row.findViewById<View>(R.id.ufg_notice_allow).setOnClickListener {
				sheet.dismiss()
				allow(notice)
			}
			list.addView(row)
		}

		view.findViewById<View>(R.id.ufg_notices_close).setOnClickListener { sheet.dismiss() }
		sheet.setContentView(view)
		sheet.behavior.state = BottomSheetBehavior.STATE_EXPANDED
		sheet.behavior.skipCollapsed = true
		sheet.show()
	}

	companion object
	{
		private const val NOTE_EXACT_REFUSED = "exact_alarms_refused"
		private const val STATE_OFFER_ID = "offer_alarm_id"
		private const val STATE_OFFER_ENDS = "offer_ends_at"
		private const val STATE_OFFER_PROCESS = "offer_process"

		/**
		 * This process, told apart from any other: an offer saved by another
		 * process (the app was stopped and opened again) is never restored.
		 */
		private val PROCESS = java.util.UUID.randomUUID().toString()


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
