/*
 * Up for Good: the main screen.
 * Added in 2026 to a fork of NFC Alarm Clock. GPL-3.0-or-later.
 */
package com.nfcalarmclock.stayup

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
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
import android.view.ViewGroup
import android.widget.FrameLayout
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
import androidx.core.view.ViewCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.viewModelScope
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.nfcalarmclock.R
import com.nfcalarmclock.alarm.NacAlarmViewModel
import com.nfcalarmclock.alarm.activealarm.NacActiveAlarmActivity
import com.nfcalarmclock.alarm.activealarm.NacDismissErroneousActiveAlarmService
import com.nfcalarmclock.alarm.db.NacAlarm
import com.nfcalarmclock.log.NacLog
import com.nfcalarmclock.shared.NacSharedPreferences
import com.nfcalarmclock.system.broadcasts.shutdown.NacShutdownBroadcastReceiver
import com.nfcalarmclock.system.registerMyReceiver
import com.nfcalarmclock.system.registerMyShutdownBroadcastReceiver
import com.nfcalarmclock.system.scheduler.NacScheduler
import com.nfcalarmclock.system.unregisterMyReceiver
import dagger.hilt.android.AndroidEntryPoint
import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

/**
 * The main screen: the alarms, then the two codes. Nothing else.
 *
 * 0.4.0 draws it as a room with a door (design/mockups/home.html): the next
 * alarm on the door, or the window's deadline while one is open (the door
 * ajar), or this morning's list in the open doorway; one key pinned at the
 * foot, which changes with the door (UfgMainLogic.door).
 *
 * 0.5.0: the shut door says the time now, with the next alarm at its foot,
 * redrawn each minute by the phone's time tick while the screen is started
 * ([timeReceiver]); the house's pages gain "Settings".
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

	/** An alarm is on, among those shown: what it needs is worth a row even after "Not now". */
	private var anyAlarmOn = false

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

	/** Why a deletion was refused while the screen was away, to say on its return. */
	private var refusedWhileAway: Int? = null

	/**
	 * Alarms whose offer has ended and that are being deleted: left out until
	 * the list from the database no longer has them, or they are kept.
	 */
	private val leaving = mutableSetOf<Long>()

	/** This main screen has opened the first-run guide (0.4.0); kept across a turn. */
	private var guideOpened = false

	/**
	 * While the screen is in front: a window opening or closing draws the
	 * alarms and the door again (0.4.0, part B). A ring starting or stopping
	 * marks its alarm in the database, which the list's observer draws.
	 */
	private var windowWatch: android.content.SharedPreferences.OnSharedPreferenceChangeListener? = null

	override fun onCreate(savedInstanceState: Bundle?)
	{
		super.onCreate(savedInstanceState)
		guideOpened = savedInstanceState?.getBoolean(STATE_GUIDE_OPENED) == true

		NacSharedPreferences.moveToDeviceProtectedStorage(this)
		ufgEdgeToEdge(this)
		setContentView(R.layout.ufg_main)
		store = StayUpStore(this)
		large = ufgLargeText(this)
		filledKeyText = findViewById<TextView>(R.id.ufg_main_add).textColors

		val door = findViewById<UfgDoorView>(R.id.ufg_door)

		door.runsOffTop = true

		// In dark, "Alarms" is read across the shaft while the door is ajar
		findViewById<UfgRoomLayout>(R.id.ufg_main_room).room.ajarShaft = UfgRoomDrawable.AJAR_SHAFT_MAIN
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
		findViewById<View>(R.id.ufg_main_habits).apply {
			ufgPressRow(this)
			setOnClickListener { startActivity(Intent(this@UfgMainActivity, UfgHabitsActivity::class.java)) }
		}
		ufgPressRow(findViewById(R.id.ufg_main_notice_more))
		findViewById<ImageView>(R.id.ufg_main_habits_mark).setImageDrawable(
			UfgMarkDrawable(this, ufgColor(this, R.color.ufg_ctl)))
		findViewById<View>(R.id.ufg_main_typed_pair).setOnClickListener {
			// Checked again here: an alarm may have started ringing, or a
			// window opened, since the key was drawn
			if (codesLocked())
			{
				Toast.makeText(this, R.string.ufg_setup_locked, Toast.LENGTH_LONG).show()
				showTypedPair()
			}
			else
			{
				startActivity(UfgCodeActivity.intent(this, StayUpSlot.INSIDE))
			}
		}
		findViewById<View>(R.id.ufg_main_notice_later).setOnClickListener {
			// Every kind at once; they come back when an alarm is next set
			store.noticesPutAway = kindsNotAllowed().toSet()
			refreshNotices()
		}

		morning = UfgMorningPart(this, findViewById(R.id.ufg_main_morning),
			scan = { habitScanLauncher.launch(it) },
			changed = { showMorning() })

		alarmViewModel.allAlarms.observe(this) { list ->
			alarms = list.sortedWith(compareBy({ it.hour }, { it.minute }, { it.id }))
			leaving.retainAll(list.map { it.id }.toSet())
			showAlarms()

			// Only once the database has answered: an alarm list that cannot be
			// read never comes, and the guide is not shown
			openGuide(list.size)
		}

		// Alarms made with an earlier version may carry options that no screen
		// shows any more
		lifecycleScope.launch { normaliseAlarms() }
	}

	override fun onDestroy()
	{
		// Not an end of the offer: a turn of the phone keeps it, and any
		// other way out has ended it in onStop already
		undoLine.hide()
		super.onDestroy()
		unregisterMyReceiver(this, shutdownReceiver)
	}

	/**
	 * The time now on the door (0.5.0): the phone's tick each minute, and a
	 * change of the time or the zone, redraw the door's words and nothing
	 * else ([refreshClock]). Registered while the screen is started only, so
	 * nothing polls and nothing is delivered while it is out of sight; the
	 * manifest's own receiver still does any rescheduling.
	 */
	internal val timeReceiver = object : BroadcastReceiver()
	{
		override fun onReceive(context: Context, intent: Intent)
		{
			refreshClock()
		}
	}

	/** Whether [timeReceiver] is registered (read by the screens test). */
	internal var timeReceiverOn = false
		private set

	override fun onStart()
	{
		super.onStart()

		val filter = IntentFilter().apply {
			addAction(Intent.ACTION_TIME_TICK)
			addAction(Intent.ACTION_TIME_CHANGED)
			addAction(Intent.ACTION_TIMEZONE_CHANGED)
		}

		// The system's broadcasts still arrive at a receiver not exported
		ContextCompat.registerReceiver(this, timeReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
		timeReceiverOn = true
		refreshClock()
	}

	override fun onStop()
	{
		if (timeReceiverOn)
		{
			unregisterReceiver(timeReceiver)
			timeReceiverOn = false
		}

		super.onStop()

		// The screen stopping ends an offer and deletes its alarm; a turn of
		// the phone does not
		if (!isChangingConfigurations)
		{
			endOffer(UfgOfferEnd.STOPPED)
		}
	}

	/**
	 * The first-run guide, by itself, on a phone with nothing set up (0.4.0):
	 * no alarm, no code, no habit and nothing in the diary; never while an
	 * alarm rings or a window is open; once.
	 */
	private fun openGuide(alarmCount: Int)
	{
		val config = store.config
		val codePaired = StayUpSlot.entries.any { config.hash(it).isNotEmpty() }

		// A phone found set up is never offered the guide by itself again, so
		// that removing its last alarm later does not bring the guide up
		if (!store.guideDone && UfgMainLogic.setUpAlready(alarmCount, codePaired, store.habits.size, store.hasDiary))
		{
			store.guideDone = true
			return
		}

		val shows = UfgMainLogic.showsGuide(
			done = store.guideDone,
			openedHere = guideOpened,
			alarms = alarmCount,
			codePaired = codePaired,
			habits = store.habits.size,
			hasDiary = store.hasDiary,
			ringing = StayUp.isRinging,
			windowOpen = store.window.isOpen)

		if (shows)
		{
			guideOpened = true
			startActivity(UfgGuideActivity.intent(this))
		}
	}

	override fun onSaveInstanceState(outState: Bundle)
	{
		super.onSaveInstanceState(outState)
		outState.putBoolean(STATE_GUIDE_OPENED, guideOpened)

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
			val (result, reason) = withContext(NonCancellable) {
				val live = repository.findAlarm(offer.alarmId)
				val reason = live?.let { UfgAlarmActivity.lockReason(it, store) }
				val outcome = UfgMainLogic.offerResult(end, exists = (live != null), locked = (reason != null))

				if ((outcome == UfgOfferResult.DELETED) && (live != null))
				{
					repository.delete(live)
					NacScheduler.cancel(context, live)
					store.clearMinutesFor(live.id)
				}

				outcome to reason
			}

			afterOffer(offer.alarmId, result, reason ?: R.string.ufg_alarm_ringing)
		}
	}

	/**
	 * The screen, if it is still there, after an offer has ended.
	 *
	 * @param reason Why a refused alarm was kept, in words.
	 */
	private fun afterOffer(alarmId: Long, result: UfgOfferResult, reason: Int)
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
					Toast.makeText(this, reason, Toast.LENGTH_LONG).show()
				}
				else
				{
					// Up for Good 0.4.0, push review: refused while the screen
					// was away (another alarm's ringing screen took over), said
					// when the person comes back
					refusedWhileAway = reason
				}
			}
		}
	}

	override fun onPause()
	{
		super.onPause()
		morning.stop()
		windowWatch?.let { store.stopWatching(it) }
		windowWatch = null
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
			// 0.5.0: a bare page until run 2 fills it
			Triple(R.id.ufg_main_settings, R.string.ufg_settings, Intent(this, UfgSettingsActivity::class.java)),
			Triple(R.id.ufg_main_about, R.string.ufg_about, Intent(this, UfgAboutActivity::class.java)))
		val end = findViewById<LinearLayout>(R.id.ufg_main_links_end)
		val ink = ufgColor(this, R.color.ufg_ink)
		val ctl = ufgColor(this, R.color.ufg_ctl)
		val gap = resources.getDimensionPixelSize(R.dimen.ufg_mark_after_word)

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
			ufgPressRow(row)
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

		ufgSpaceRow(findViewById(R.id.ufg_main_habits))

		if (names.isEmpty())
		{
			line.setText(R.string.ufg_habits_none)
		}
		else if (large)
		{
			line.maxLines = Int.MAX_VALUE
			line.text = names.joinToString(", ") { UfgMainLogic.keepLetterWithNext(it) }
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
				params.height = res.getDimensionPixelSize(if (state == UfgMainDoor.AJAR)
					R.dimen.ufg_door_main_h_ajar_large else R.dimen.ufg_door_main_h_large)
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
		doorState = state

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
		// The platform's own call, as for the alarm rows: ContextCompat's cache
		// can give a list made for the other look after a change of look
		key.setTextColor(if (filled) filledKeyText else getColorStateList(R.color.ufg_ink))
	}

	private fun addAlarm()
	{
		startActivity(UfgAlarmActivity.intent(this, 0))
	}

	override fun onResume()
	{
		super.onResume()

		refusedWhileAway?.let {
			refusedWhileAway = null
			Toast.makeText(this, it, Toast.LENGTH_LONG).show()
		}

		if (windowWatch == null)
		{
			windowWatch = store.watchWindow {
				showAlarms()
				showMorning()
			}
		}

		showAlarms()
		showCodes()
		showTypedNotice()

		// A morning list whose time is up is written to the diary and let go
		store.settleMorning()
		showHabits()
		showMorning()

		val settled = lifecycleScope.launch {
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
			showTypedNotice()
			showMorning()
		}

		// Exact alarms may have been given back. After the above, which may
		// write off a window that was left open
		lifecycleScope.launch {
			settled.join()
			UfgExactAlarms.setAgain(applicationContext)
		}
	}

	/**
	 * Switch off the options of NFC Alarm Clock that this app no longer shows,
	 * clear what an earlier ring or version left behind, and give an alarm
	 * whose sound can no longer be read the phone's tone. Each on its row as
	 * it is at the write (0.5.0, gate 3, finding 1: never the copy read here).
	 */
	private suspend fun normaliseAlarms()
	{
		val now = System.currentTimeMillis()

		for (alarm in alarmViewModel.getAllAlarms())
		{
			UfgAlarms.upkeep(this, alarm, now)
		}
	}

	/**
	 * The alarms as the list shows them (0.5.0): the next alarm is chosen
	 * among these, again each minute, by [showDoorWords].
	 */
	private var shownRows: List<NacAlarm> = emptyList()

	/** The door's state as last drawn ([showMorning]): the tick redraws its words, not the door. */
	private var doorState = UfgMainDoor.SHUT

	/**
	 * One row an alarm: its time, its days in words, its name and window (or
	 * "Off"), and its switch in an area of its own.
	 */
	private fun showAlarms()
	{
		val list = findViewById<LinearLayout>(R.id.ufg_main_alarms)

		// An alarm waiting to be deleted, or being deleted, is left out
		// The next alarm is chosen among these rows with the door's words
		// (0.5.0), against the one clock read there
		val shown = UfgMainLogic.alarmsShown<NacAlarm, Unit>(alarms, leaving + listOfNotNull(waiting?.alarmId),
			{ it.id }) { null }

		// The list is drawn anew: a keyboard's focus on an alarm goes back to
		// it, on its switch or its row (0.5.0, part B)
		val focused = list.focusedChild
		val focusedId = focused?.tag
		val focusOnSwitch = (focused?.findViewById<View>(R.id.ufg_row_on)?.isFocused == true)

		shownRows = shown.rows
		anyAlarmOn = shown.rows.any { it.isEnabled }
		list.removeAllViews()
		findViewById<View>(R.id.ufg_main_none).visibility = if (shown.empty) View.VISIBLE else View.GONE
		findViewById<View>(R.id.ufg_main_empty_what).visibility = if (shown.empty) View.VISIBLE else View.GONE

		val order = UfgAlarms.weekFromMonday()
		val names = order.map { UfgAlarms.shortName(it) }
		val words = UfgDayWords(getString(R.string.ufg_alarm_every_day), getString(R.string.ufg_alarm_once_word),
			{ a, b -> getString(R.string.ufg_alarm_days_range, a, b) },
			{ a, b -> getString(R.string.ufg_alarm_days_pair, a, b) })
		val ink = ColorStateList.valueOf(ufgColor(this, R.color.ufg_ink))

		// Quiet, and ink while the row is pressed, in light (0.5.0). The
		// platform's own call: ContextCompat's cache of state lists gave a
		// list made for the other look after the look changed (seen in
		// UfgScreensTest.anOffAlarmIsQuietInEitherLook)
		val quiet = getColorStateList(R.color.ufg_quiet_pressable)
		val ctl = ufgColor(this, R.color.ufg_ctl)
		val outsidePaired = store.config.isActive

		for (alarm in shown.rows)
		{
			val row = LayoutInflater.from(this).inflate(
				if (large) R.layout.ufg_alarm_row_large else R.layout.ufg_alarm_row, list, false)
			val (time, ampm) = ufgTimeParts(this, alarmMillis(alarm))
			val days = UfgMainLogic.daysInWords(order.map { alarm.days.contains(it) }, names, words)
			val minutes = store.minutesFor(alarm.id)
			val name = alarm.name.trim()
			val line = UfgMainLogic.alarmLine(isOn = alarm.isEnabled, isNamed = name.isNotEmpty(),
				outsidePaired = outsidePaired)
			val label = when (line)
			{
				UfgAlarmLine.OFF -> getString(R.string.ufg_alarm_off)
				UfgAlarmLine.NAME_AND_STAY_UP -> getString(R.string.ufg_alarm_named_stay_up, name, minutes)
				UfgAlarmLine.STAY_UP -> getString(R.string.ufg_alarm_stay_up_only, minutes)
				UfgAlarmLine.NAME -> name
				UfgAlarmLine.NONE -> ""
			}
			val on = row.findViewById<UfgSwitchView>(R.id.ufg_row_on)

			// An alarm that is off says so in words, and its time and days are quiet
			row.findViewById<TextView>(R.id.ufg_row_time).apply {
				text = time
				setTextColor(if (alarm.isEnabled) ink else quiet)
			}
			row.findViewById<TextView>(R.id.ufg_row_ampm).apply {
				text = ufgInkFromStart(this, ampm)
				visibility = if (ampm.isEmpty()) View.GONE else View.VISIBLE
				setTextColor(if (alarm.isEnabled) ink else quiet)

				// The margin that keeps the "A" whole widens the column
				// ([alignTimes]) and stands it as much further left, so that the
				// letters and the days after them stay where they were (0.5.0,
				// run 1a)
				(layoutParams as ViewGroup.MarginLayoutParams).marginStart -= ufgInkMargin(this)
			}
			row.findViewById<TextView>(R.id.ufg_row_days).apply {
				text = days
				setTextColor(if (alarm.isEnabled) ink else quiet)
			}

			// A label and how long to stay up that do not fit one line take two,
			// the label whole on the first where it fits (0.5.0); the whole
			// label is still spoken, from the row's description below
			row.findViewById<UfgAlarmLabelView>(R.id.ufg_row_label).apply {
				when (line)
				{
					UfgAlarmLine.NAME_AND_STAY_UP -> showLabel(label, name,
						getString(R.string.ufg_alarm_named_head, name),
						getString(R.string.ufg_alarm_stay_up_tail, minutes))
					UfgAlarmLine.NAME -> showName(label)
					UfgAlarmLine.OFF, UfgAlarmLine.STAY_UP, UfgAlarmLine.NONE -> showPlain(label)
				}

				visibility = if (label.isEmpty()) View.GONE else View.VISIBLE
			}
			row.findViewById<ImageView>(R.id.ufg_row_mark).setImageDrawable(UfgMarkDrawable(this, ctl))
			ufgPressRow(row, switchArea = on)

			val spoken = ufgTime(this, alarm.hour, alarm.minute)

			row.contentDescription = listOf(spoken, days, label).filter { it.isNotEmpty() }.joinToString(", ")
			on.isChecked = alarm.isEnabled

			// An alarm that cannot be changed now shows its switch unavailable
			// before it is tried (APPS.md, item 22; 0.4.0, part B)
			on.isEnabled = !UfgAlarmActivity.isLocked(alarm, store)
			on.contentDescription = getString(R.string.ufg_alarm_on_named, spoken)
			on.setOnClickListener { toggle(alarm) }
			row.setOnClickListener { alarmPage.launch(UfgAlarmActivity.intent(this, alarm.id)) }
			row.tag = alarm.id
			list.addView(row)

			if (alarm.id == focusedId)
			{
				(if (focusOnSwitch) on else row).requestFocus()
			}
		}

		alignTimes(list)
		showTypedPair()
		showDoorWords(doorState)

		// Which notices show depends on whether an alarm is on
		refreshNotices()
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
	 * the room set aside for it; and so is the AM column (0.5.0: AM is
	 * tracked, and may be wider than its 20 dp), so that the words after it
	 * start alike. Each AM's view is wider by the margin that keeps its "A"
	 * whole, as it stands that much further left ([ufgInkFromStart]). At the
	 * largest text each time stands alone on its line, from the margin, with
	 * AM after it (main-200): only that margin is added.
	 */
	private fun alignTimes(list: LinearLayout)
	{
		val rows = (0 until list.childCount).map(list::getChildAt)
		val times = rows.mapNotNull { it.findViewById<TextView>(R.id.ufg_row_time) }
		val ampms = rows.mapNotNull { it.findViewById<TextView>(R.id.ufg_row_ampm) }
		fun width(view: TextView): Int = ceil(view.paint.measureText(view.text.toString())).toInt()

		if (large)
		{
			ampms.forEach { it.minWidth = width(it) + ufgInkMargin(it) }
			return
		}

		val timeColumn = maxOf(resources.getDimensionPixelSize(R.dimen.ufg_time_column), times.maxOfOrNull(::width) ?: 0)
		val ampmColumn = maxOf(resources.getDimensionPixelSize(R.dimen.ufg_ampm_column), ampms.maxOfOrNull(::width) ?: 0)

		times.forEach { it.width = timeColumn }
		ampms.forEach { it.minWidth = ampmColumn + ufgInkMargin(it) }
	}

	/**
	 * What the door says: the window's deadline, labelled, while one is open;
	 * otherwise the time now, with "Next alarm" and when at the leaf's foot,
	 * or "No alarm set". While the doorway is open, the time now and the next
	 * alarm are one line under the floor (0.5.0, 4D).
	 *
	 * The next alarm is chosen among the rows shown, and its words written,
	 * against one moment and one zone read here ([UfgMainClock]). Read-only:
	 * it redraws these words and nothing else, so the tick may call it.
	 *
	 * The door speaks for all of it as one sentence (its time row, label and
	 * lines are not read apart), and is not a live region, so that a new
	 * minute is not read out.
	 */
	private fun showDoorWords(state: UfgMainDoor)
	{
		val now = UfgMainClock.now()
		val zone = TimeZone.getDefault()
		val next = try
		{
			UfgMainClock.next(shownRows, now, zone)
		}
		catch (e: Exception)
		{
			NacLog.w("Up for Good: could not work out the next alarm: $e")
			null
		}
		val door = findViewById<UfgDoorView>(R.id.ufg_door)
		val label = findViewById<TextView>(R.id.ufg_main_door_label)
		val timeRow = findViewById<UfgTimeRow>(R.id.ufg_main_time_row)
		val nextLabel = findViewById<TextView>(R.id.ufg_main_next_label)
		val foot = findViewById<TextView>(R.id.ufg_main_next_in)
		val words = UfgMainLogic.doorWords(state, next != null,
			isLate = StayUpLogic.minutesLeft(store.window, now) <= 0)
		val isAjar = (state == UfgMainDoor.AJAR)
		val nowText = ufgTime(this, now, zone)
		val inText = next?.let {
			UfgMainLogic.nextIn(it.timeInMillis, now, zone, UfgNextWords(
				minutes = { m -> getString(R.string.ufg_next_in_minutes, m) },
				hours = { h, m -> getString(R.string.ufg_next_in_hours, h, m) },
				day = { at -> getString(R.string.ufg_next_on_day, dayName(at, zone), ufgTime(this, at, zone)) }))
		}
		val sentence = if (inText != null) getString(R.string.ufg_now_next_in, nowText, inText)
			else getString(R.string.ufg_now_none, nowText)

		// Main's time row is read by the door, not as a heading of its own
		timeRow.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
		ViewCompat.setAccessibilityHeading(timeRow, false)

		label.visibility = if (words == UfgDoorWords.DEADLINE) View.VISIBLE else View.GONE
		timeRow.visibility = if (words == UfgDoorWords.TIME_UP) View.GONE else View.VISIBLE
		findViewById<View>(R.id.ufg_main_time_up).visibility =
			if (words == UfgDoorWords.TIME_UP) View.VISIBLE else View.GONE
		nextLabel.visibility = if (isAjar) View.GONE else View.VISIBLE
		foot.visibility = if (isAjar) View.GONE else View.VISIBLE
		(timeRow.layoutParams as LinearLayout.LayoutParams).let {
			val top = if (words == UfgDoorWords.DEADLINE) resources.getDimensionPixelSize(R.dimen.ufg_s4) else 0

			if (it.topMargin != top)
			{
				it.topMargin = top
				timeRow.layoutParams = it
			}
		}

		door.importantForAccessibility = if (state == UfgMainDoor.OPEN) View.IMPORTANT_FOR_ACCESSIBILITY_NO
			else View.IMPORTANT_FOR_ACCESSIBILITY_YES

		when (words)
		{
			UfgDoorWords.DEADLINE ->
			{
				val deadline = store.window.deadline

				timeRow.show(this, deadline, moves = false)
				door.contentDescription = getString(R.string.ufg_window_open_spoken, ufgTime(this, deadline))
			}
			UfgDoorWords.TIME_UP ->
			{
				door.contentDescription = getString(R.string.ufg_time_is_up) + ". " + getString(R.string.ufg_window_closes)
			}
			UfgDoorWords.NOW_AND_NEXT, UfgDoorWords.NOW_AND_NONE ->
			{
				timeRow.show(this, now, zone)
				nextLabel.setText(if (inText != null) R.string.ufg_next_alarm else R.string.ufg_next_none)

				// "No alarm set" over an empty line: the leaf keeps its shape
				foot.text = inText ?: ""
				foot.visibility = if (inText != null) View.VISIBLE else View.INVISIBLE
				door.contentDescription = sentence
			}
			UfgDoorWords.NOW_UNDER_FLOOR ->
			{
				door.contentDescription = null
			}
		}

		findViewById<TextView>(R.id.ufg_main_next_text).text = sentence
	}

	/** The short name of the day [millis] falls on, in [zone], as the phone writes it ("Sat"). */
	private fun dayName(millis: Long, zone: TimeZone): String =
		SimpleDateFormat("EEE", Locale.getDefault()).apply { timeZone = zone }.format(java.util.Date(millis)).trimEnd('.')

	/**
	 * The door's words drawn again for the time now (0.5.0): on the tick, a
	 * change of the time or the zone, and when the screen starts. The alarm
	 * rows are not drawn again and nothing is scheduled.
	 */
	private fun refreshClock()
	{
		showDoorWords(doorState)
	}

	/**
	 * Switch an alarm on or off.
	 */
	private fun toggle(alarm: NacAlarm)
	{
		// Not while it rings, not while another rings, and not while its
		// window is open
		val reason = UfgAlarmActivity.lockReason(alarm, store)

		if (reason != null)
		{
			Toast.makeText(this, reason, Toast.LENGTH_LONG).show()
			return
		}

		alarm.shouldSkipNextAlarm = false
		alarm.snoozeCount = 0
		alarm.nextAlarmTimeMillis = 0
		alarm.timeOfDismissEarlyAlarm = 0
		alarm.isEnabled = !alarm.isEnabled
		UfgAlarms.normalise(alarm)

		val on = alarm.isEnabled

		lifecycleScope.launch {
			withContext(NonCancellable) {
				// Switched on: what it needs is asked for again
				if ((alarmViewModel.alarmRepository.update(alarm) > 0) && on)
				{
					store.clearNoticesPutAway()
				}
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

			ufgPressRow(row)
			ufgSpaceRow(row)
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

	/** What an alarm needs that the phone does not allow now, in the order it is asked for. */
	private fun kindsNotAllowed(): List<UfgNoticeKind> = UfgNoticeKind.entries.filter { !isAllowed(it) }

	private fun isAllowed(kind: UfgNoticeKind): Boolean = when (kind)
	{
		UfgNoticeKind.NOTIFICATIONS -> notificationsOn() && (StayUp.blockedChannel(this) == null)

		UfgNoticeKind.EXACT_ALARMS -> (Build.VERSION.SDK_INT < Build.VERSION_CODES.S)
			|| (getSystemService(Context.ALARM_SERVICE) as AlarmManager).canScheduleExactAlarms()

		UfgNoticeKind.FULL_SCREEN -> (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
			|| (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).canUseFullScreenIntent()

		UfgNoticeKind.OVERLAY -> Settings.canDrawOverlays(this)
	}

	private fun notificationsOn(): Boolean = NotificationManagerCompat.from(this).areNotificationsEnabled()

	/**
	 * What stands in the way of an alarm showing (DESIGN.md, the notices):
	 * the first in full on one panel under the floor, with "Allow" and "Not
	 * now", and a row for the others, which opens them on a sheet. Which of
	 * them show is UfgMainLogic.notices.
	 */
	private fun refreshNotices()
	{
		val notAllowed = kindsNotAllowed()

		// Written down, so that the alarms are set again once access is back,
		// also if it comes back while the app is closed
		if ((UfgNoticeKind.EXACT_ALARMS in notAllowed) && !store.exactAlarmsRefused)
		{
			store.exactAlarmsRefused = true
		}

		showNotices(UfgMainLogic.notices(notAllowed, store.keepNoticesPutAway(notAllowed),
			inUse = anyAlarmOn || store.window.isOpen))
	}

	/**
	 * Several mornings of typing in a row: the inside code may be gone. It is
	 * about the inside code, so it stands on a panel of its own.
	 */
	private fun showTypedNotice()
	{
		val typed = store.config.insideHash.isNotEmpty()
			&& (StayUpLogic.typedRun(store.entries().filter { it.closedAt > store.insidePairedAt }) { time ->
				// The day here, not in Greenwich
				(time + java.util.TimeZone.getDefault().getOffset(time)) / (24 * 60 * 60 * 1000L)
			} >= StayUpLogic.TYPED_RUN_TO_MENTION)
		val typedPanel = findViewById<View>(R.id.ufg_main_typed)

		typedPanel.visibility = if (typed) View.VISIBLE else View.GONE
		typedPanel.background = UfgRaisedDrawable(this)

		// At 200% the panel is a little tighter round its sentence and key, as drawn (main-notices-200)
		if (large)
		{
			typedPanel.setPadding(typedPanel.paddingLeft, resources.getDimensionPixelSize(R.dimen.ufg_s12),
				typedPanel.paddingRight, resources.getDimensionPixelSize(R.dimen.ufg_s8))
		}

		showTypedPair()
	}

	/** No code can be changed while a window is open or an alarm rings, as on the codes' own pages. */
	private fun codesLocked(): Boolean = store.window.isOpen || StayUp.isRinging

	/**
	 * "Pair again" shows itself unavailable while its page would refuse it
	 * (0.5.0, part B). Drawn with the notice and, as a window or a ring
	 * starts or ends in front, with the alarms' own switches ([showAlarms]).
	 * The sentence over it says when it can be used.
	 */
	private fun showTypedPair()
	{
		val locked = codesLocked()

		findViewById<View>(R.id.ufg_main_typed_pair).isEnabled = !locked
		findViewById<TextView>(R.id.ufg_main_typed_text).setText(
			if (locked) R.string.ufg_notice_typed_locked else R.string.ufg_notice_typed)
	}

	/** What a notice says. */
	private fun noticeText(kind: UfgNoticeKind): Int = when (kind)
	{
		// With the app's notifications on, only one of its channels is off
		UfgNoticeKind.NOTIFICATIONS ->
			if (notificationsOn()) R.string.ufg_notice_channel else R.string.ufg_notice_notifications
		UfgNoticeKind.EXACT_ALARMS -> R.string.ufg_notice_exact
		UfgNoticeKind.FULL_SCREEN -> R.string.ufg_notice_full_screen
		UfgNoticeKind.OVERLAY -> R.string.ufg_notice_overlay
	}

	/**
	 * "Allow": Android's own question for notifications, while it will still
	 * put it; otherwise the page of the phone's settings where it is allowed.
	 */
	private fun allow(kind: UfgNoticeKind)
	{
		val pkg = Uri.parse("package:$packageName")

		when (kind)
		{
			UfgNoticeKind.NOTIFICATIONS -> allowNotifications()
			UfgNoticeKind.EXACT_ALARMS -> openSettings(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, pkg))
			UfgNoticeKind.FULL_SCREEN -> openSettings(Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, pkg))
			UfgNoticeKind.OVERLAY -> openSettings(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, pkg))
		}
	}

	private fun allowNotifications()
	{
		val permission = Manifest.permission.POST_NOTIFICATIONS
		val channel = StayUp.blockedChannel(this)
		val appPage = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
			.putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
		val does = UfgMainLogic.allowNotifications(
			sdk = Build.VERSION.SDK_INT,
			granted = (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU)
				|| (ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED),
			askedBefore = store.notificationsAsked,
			rationale = shouldShowRequestPermissionRationale(permission),
			appOn = notificationsOn(),
			channelBlocked = (channel != null))

		when (does)
		{
			UfgAllowNotifications.ASK ->
			{
				store.notificationsAsked = true
				notificationPermission.launch(permission)
			}

			UfgAllowNotifications.APP_SETTINGS -> openSettings(appPage)

			// The details page is what openSettings falls back on
			UfgAllowNotifications.APP_DETAILS -> openSettings()

			UfgAllowNotifications.CHANNEL_SETTINGS -> openSettings(
				Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
					.putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
					.putExtra(Settings.EXTRA_CHANNEL_ID, channel),
				appPage)

			UfgAllowNotifications.NOTHING -> refreshNotices()
		}
	}

	/**
	 * Open the first of these pages of the phone's settings that opens, or
	 * else the app's details page. If none does, say where to look.
	 */
	private fun openSettings(vararg pages: Intent)
	{
		val details = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))

		if ((pages.toList() + details).none { opens(it) })
		{
			Toast.makeText(this, R.string.ufg_notice_no_page, Toast.LENGTH_LONG).show()
		}
	}

	private fun opens(page: Intent): Boolean
	{
		try
		{
			startActivity(page)
			return true
		}
		catch (e: ActivityNotFoundException)
		{
			NacLog.w("Up for Good: could not open the phone's settings: $e")
		}
		catch (e: SecurityException)
		{
			NacLog.w("Up for Good: not allowed to open the phone's settings: $e")
		}

		return false
	}

	private fun showNotices(notices: UfgNotices)
	{
		val panel = findViewById<View>(R.id.ufg_main_notices)

		panel.visibility = if (notices.isEmpty) View.GONE else View.VISIBLE

		if (notices.isEmpty)
		{
			return
		}

		val lead = findViewById<TextView>(R.id.ufg_main_notice_lead)
		val more = findViewById<TextView>(R.id.ufg_main_notice_more)
		val full = notices.full
		val count = notices.sheet.size

		panel.background = UfgRaisedDrawable(this)
		lead.visibility = if (full == null) View.GONE else View.VISIBLE
		findViewById<View>(R.id.ufg_main_notice_keys).visibility = lead.visibility

		if (full != null)
		{
			lead.setText(noticeText(full))
			findViewById<View>(R.id.ufg_main_notice_allow).setOnClickListener { allow(full) }
		}

		when (notices.row)
		{
			UfgNoticeRow.NONE -> more.visibility = View.GONE
			UfgNoticeRow.MORE -> showNoticeRow(more, R.plurals.ufg_notice_more, count, R.dimen.ufg_s16)

			// Alone on the panel: as much room above it as the panel has below
			UfgNoticeRow.QUIET -> showNoticeRow(more, R.plurals.ufg_notice_quiet, count, R.dimen.ufg_s4)
		}

		more.setOnClickListener { showNoticeSheet(notices) }
	}

	private fun showNoticeRow(row: TextView, words: Int, count: Int, above: Int)
	{
		row.visibility = View.VISIBLE
		row.text = resources.getQuantityString(words, count, count)
		row.setCompoundDrawablesRelativeWithIntrinsicBounds(null, null,
			UfgMarkDrawable(this, ufgColor(this, R.color.ufg_ctl)), null)
		row.layoutParams = (row.layoutParams as LinearLayout.LayoutParams).apply {
			topMargin = resources.getDimensionPixelSize(above)
		}
	}

	/**
	 * The notices the row counts, on a sheet in front: each sentence with its
	 * own "Allow", and "Close", which changes nothing.
	 */
	private fun showNoticeSheet(notices: UfgNotices)
	{
		val sheet = BottomSheetDialog(this)
		val view = layoutInflater.inflate(R.layout.ufg_notices_sheet, FrameLayout(this), false)
		val list = view.findViewById<LinearLayout>(R.id.ufg_notices_list)

		view.findViewById<TextView>(R.id.ufg_notices_title).setText(
			if (notices.full == null) R.string.ufg_notice_not_yet else R.string.ufg_notice_others)

		notices.sheet.forEachIndexed { i, kind ->
			val row = LayoutInflater.from(this).inflate(R.layout.ufg_notice_row, list, false)

			if (i > 0)
			{
				(row.layoutParams as LinearLayout.LayoutParams).topMargin =
					resources.getDimensionPixelSize(R.dimen.ufg_s16)
			}

			row.findViewById<TextView>(R.id.ufg_notice_text).setText(noticeText(kind))
			row.findViewById<View>(R.id.ufg_notice_allow).setOnClickListener {
				sheet.dismiss()
				allow(kind)
			}
			list.addView(row)
		}

		view.findViewById<View>(R.id.ufg_notices_close).setOnClickListener { sheet.dismiss() }
		view.background = UfgRaisedDrawable(this)

		// No higher than 88 dp from the top: past that the list scrolls between
		// its title and "Close", which stay (0.5.0, part B)
		sheet.setContentView(view)
		sheet.behavior.maxHeight = resources.displayMetrics.heightPixels -
			(PAGE_ABOVE_NOTICES_DP * resources.displayMetrics.density).roundToInt()
		sheet.behavior.state = BottomSheetBehavior.STATE_EXPANDED
		sheet.behavior.skipCollapsed = true
		sheet.show()
	}

	companion object
	{
		/** The least of the page that shows above the notices' sheet, in dp. */
		private const val PAGE_ABOVE_NOTICES_DP = 88

		private const val STATE_OFFER_ID = "offer_alarm_id"
		private const val STATE_OFFER_ENDS = "offer_ends_at"
		private const val STATE_OFFER_PROCESS = "offer_process"
		private const val STATE_GUIDE_OPENED = "guide_opened"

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
