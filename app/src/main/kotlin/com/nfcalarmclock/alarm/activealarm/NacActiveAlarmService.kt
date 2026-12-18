package com.nfcalarmclock.alarm.activealarm

import android.content.Context
import android.content.Intent
import android.os.Binder
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.PowerManager.WakeLock
import android.os.UserManager
import android.provider.Settings
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.util.UnstableApi
import com.nfcalarmclock.BuildConfig
import com.nfcalarmclock.R
import com.nfcalarmclock.alarm.NacAlarmRepository
import com.nfcalarmclock.alarm.db.NacAlarm
import com.nfcalarmclock.alarm.options.dismissoptions.NacDismissEarlyService
import com.nfcalarmclock.alarm.options.upcomingreminder.NacUpcomingReminderService
import com.nfcalarmclock.alarm.options.volume.NacVolumeManager
import com.nfcalarmclock.log.NacLog
import com.nfcalarmclock.nfc.NacDisableNfcJustScannedFlagService
import com.nfcalarmclock.nfc.toNfcIdList
import com.nfcalarmclock.nfc.shouldUseNfc
import com.nfcalarmclock.shared.NacSharedPreferences
import com.nfcalarmclock.stayup.StayUp
import com.nfcalarmclock.stayup.StayUpGate
import com.nfcalarmclock.stayup.StayUpLogic
import com.nfcalarmclock.stayup.StayUpOutcome
import com.nfcalarmclock.stayup.StayUpSecondRingCheck
import com.nfcalarmclock.stayup.StayUpStore
import com.nfcalarmclock.stayup.UfgAlarmRow
import com.nfcalarmclock.stayup.UfgAlarmRows
import com.nfcalarmclock.statistics.NacAlarmStatisticRepository
import com.nfcalarmclock.system.NacLifecycleService
import com.nfcalarmclock.system.addAlarm
import com.nfcalarmclock.system.disableActivityAlias
import com.nfcalarmclock.system.enableActivityAlias
import com.nfcalarmclock.system.getAlarm
import com.nfcalarmclock.system.scheduler.NacScheduler
import com.nfcalarmclock.view.quickToast
import com.nfcalarmclock.view.toast
import com.nfcalarmclock.widget.refreshAllWidgets
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Calendar
import javax.inject.Inject

/**
 * Service to allow an alarm to be run.
 */
@UnstableApi
@AndroidEntryPoint
class NacActiveAlarmService
	: NacLifecycleService()
{

	/**
	 * Local binder class that can return the service.
	 */
	inner class NacLocalBinder
		: Binder()
	{

		/**
		 * Return this instance of this service so clients can call public methods.
		 */
		fun getService(): NacActiveAlarmService = this@NacActiveAlarmService

	}

	/**
	 * Alarm repository.
	 */
	@Inject
	lateinit var alarmRepository: NacAlarmRepository

	/**
	 * Statistic view model.
	 */
	@Inject
	lateinit var statisticRepository: NacAlarmStatisticRepository

	/**
	 * Binder given to clients.
	 */
	private val binder: NacLocalBinder = NacLocalBinder()

	/**
	 * Shared preferences.
	 */
	private val sharedPreferences: NacSharedPreferences by lazy { NacSharedPreferences(this) }

	/**
	 * Action of the intent that started the service.
	 */
	private var intentAction: String = ""

	/**
	 * Wakelock.
	 */
	private var wakeLock: WakeLock? = null

	/**
	 * Alarm.
	 */
	private var alarm: NacAlarm? = null

	/**
	 * Wakeup process that: plays music, vibrates the phone, etc.
	 */
	private var wakeupProcess: NacWakeupProcess? = null

	/**
	 * Delay the wakeup process to ensure that the activity is shown before playing
	 * audio.
	 */
	private val wakeupProcessDelayHandler: Handler by lazy { Handler(mainLooper) }

	/**
	 * Automatically dismiss the alarm in case it does not get dismissed.
	 */
	private val autoDismissHandler: Handler by lazy { Handler(mainLooper) }

	/**
	 * Automatically snooze the alarm, if desired by the user.
	 */
	private val autoSnoozeHandler: Handler by lazy { Handler(mainLooper) }

	/**
	 * Time that the service was started, in milliseconds.
	 */
	private var startTime: Long = 0

	/**
	 * Attempt to snooze.
	 */
	/** Up for Good: a dismissal is under way. */
	private var isDismissing: Boolean = false

	/**
	 * Up for Good 0.4.0: the window whose second ring an ordinary alarm took
	 * over, or 0. Its ring is used up, so it is set again when that alarm has
	 * been dismissed, if the window is still open.
	 */
	private var stayUpDisplacedReRing: Long = 0

	/**
	 * Up for Good 0.4.0: the service refused a second ring before it had any
	 * alarm and is stopping without ringing. Nothing to stop on screen, and no
	 * alarm to write.
	 */
	private var isStayUpQuietStop: Boolean = false

	/**
	 * Up for Good 0.4.0: which ring is in hand, raised each time one starts
	 * (gate 3). A dismissal that the next ring has overtaken still does its
	 * own bookkeeping, but leaves the ringing state and the service to that
	 * ring.
	 */
	private var ringSession: Int = 0

	fun attemptSnooze()
	{
		// Up for Good: no snooze while the two codes are in use
		if (StayUp.gate(this) != StayUpGate.NONE)
		{
			quickToast(this, R.string.ufg_ring_no_snooze)
			return
		}

		// Check if can snooze
		if (alarm!!.canSnooze)
		{
			snooze()
		}
		// Unable to snooze the alarm
		else
		{
			// Show a toast saying the alarm could not be snoozed
			lifecycleScope.launch {
				withContext(Dispatchers.Main)
				{
					NacLog.w("Unable to snooze alarm")
					quickToast(this@NacActiveAlarmService, R.string.error_message_snooze)
				}
			}
		}
	}

	/**
	 * Run cleanup.
	 */
	@UnstableApi
	private fun cleanup()
	{
		NacLog.i("Cleaning up active alarm service")

		// Clean the wakeup process
		wakeupProcess?.cleanup()

		// Cleanup the auto dismiss and snooze handler
		wakeupProcessDelayHandler.removeCallbacksAndMessages(null)
		autoDismissHandler.removeCallbacksAndMessages(null)
		autoSnoozeHandler.removeCallbacksAndMessages(null)

		// Check if a wake lock is held
		if (wakeLock?.isHeld == true)
		{
			// Cleanup the wake lock
			wakeLock?.release()
		}

		// Clear the currently playing media in the shared preference
		sharedPreferences.currentPlayingAlarmMedia = ""
		sharedPreferences.isSelectedMediaForAlarmNotAvailable = false
	}

	/**
	 * Dismiss the alarm.
	 *
	 * This will finish the service.
	 */
	@UnstableApi
	fun dismiss(
		usedNfc: Boolean = false,
		wasMissed: Boolean = false,
		viaInside: Boolean = false,
		viaOutside: Boolean = false,
		stayUpOutcome: StayUpOutcome? = null)
	{
		// Up for Good 0.4.0: whether this request came from typing, taken once
		// and cleared at once, whether the request goes through or not: the
		// window this dismissal opens is given this value, and no other
		// dismissal can read it (gate 3)
		val typedStop = StayUp.typedStop
		StayUp.typedStop = false

		// Up for Good: one dismissal at a time
		if (isDismissing)
		{
			return
		}

		// Up for Good: while the two codes are in use, the alarm only stops for
		// the right code (or for "not today" once the window is open). An alarm
		// that rings out unanswered is still let through
		// Up for Good 0.4.0: the window this ring was accepted for, if it is a
		// second ring, read once with the gate
		val stayUpReRing = StayUp.reRingWindow
		val stayUpGate = StayUp.gate(this)

		if (!wasMissed && StayUpLogic.refusesDismiss(stayUpGate,
				alarmUsesNfc = (alarm?.shouldUseNfc(this) == true),
				usedNfc = usedNfc, viaInside = viaInside, viaOutside = viaOutside))
		{
			NacLog.i("Up for Good: dismiss refused. gate=$stayUpGate")
			quickToast(this, R.string.ufg_ring_needs_code)
			return
		}

		// Up for Good 0.4.0: the ring this dismissal is for, taken once. Another
		// alarm may start while the database is written, and replace the
		// service's alarm (gate 3)
		val dismissed = alarm

		if (dismissed == null)
		{
			NacLog.e("Up for Good: no alarm to dismiss")
			return
		}

		val session = ringSession

		isDismissing = true

		// Up for Good: the ring for a window that ran out. The alarm's own
		// bookkeeping was done when it was first stopped; doing it again would
		// move its next time on twice. Close the window and stop
		if (stayUpReRing != 0L)
		{
			lifecycleScope.launch {
				NacLog.i("Up for Good: dismissing the ring for a missed window")

				if (session == ringSession)
				{
					StayUp.isRinging = false; StayUp.ringingAlarmId = 0; StayUp.ringingSince = 0
					StayUp.reRingWindow = 0
				}

				StayUp.onAlarmDismissed(this@NacActiveAlarmService, dismissed, wasMissed,
					stayUpGate, stayUpReRing, stayUpOutcome, typed = typedStop)
				restartOtherActiveAlarmOrStop(R.string.message_alarm_dismiss, session)
			}
			return
		}

		// Up for Good 0.4.0: a second ring this ring took over belongs to this
		// dismissal, not to a ring that starts meanwhile
		val displaced = stayUpDisplacedReRing
		stayUpDisplacedReRing = 0

		// Update the alarm
		lifecycleScope.launch {

			NacLog.i("Dismissing active alarm service")

			// Dismiss the alarm
			dismissed.dismiss()

			// Check if the alarm missed and had to be dismissed via auto
			// dismiss
			if (wasMissed)
			{
				// Write the missed alarm to the statistics table
				statisticRepository.insertMissed(dismissed)
			}
			// Alarm was dismissed normally
			else
			{
				// Write the dismissed alarm to the statistics table (used NFC)
				statisticRepository.insertDismissed(dismissed, usedNfc)
			}

			// Delete the alarm after it is dismissed and cancel any subsequent alarms.
			// This will also write to the stats table
			if (dismissed.shouldDeleteAfterDismissed)
			{
				NacLog.i("Deleting active alarm after dismiss")
				alarmRepository.delete(dismissed)
				statisticRepository.insertDeleted(dismissed)
				NacScheduler.cancel(this@NacActiveAlarmService, dismissed)
			}
			// Update and reschedule the alarm
			// Up for Good 0.4.0: unless it was deleted or switched off while it
			// rang (gate 3)
			else
			{
				storeAfterDismissal(dismissed)
			}

			// Save the next alarm
			saveNextAlarm()

			// Up for Good: open the stay-up window. This alarm is no longer
			// ringing, so the window's screen may show
			// Up for Good 0.4.0: the ringing state is the next ring's, if one
			// has started meanwhile (gate 3)
			if (session == ringSession)
			{
				StayUp.isRinging = false; StayUp.ringingAlarmId = 0; StayUp.ringingSince = 0
			}

			StayUp.onAlarmDismissed(this@NacActiveAlarmService, dismissed, wasMissed,
				stayUpGate, stayUpReRing, stayUpOutcome, typed = typedStop)

			// Up for Good 0.4.0: this alarm took over a second ring and used it
			// up. Set that ring again if its window is still open (a window this
			// dismissal has just opened is another one, and is not touched)
			if (displaced != 0L)
			{
				StayUp.ringAgain(this@NacActiveAlarmService, displaced,
					findAlarm = { alarmRepository.findAlarm(it) })
			}

			// Set the NFC just scanned flag
			sharedPreferences.wasNfcJustScannedToDismiss = usedNfc

			// Clear the dismiss early notification
			NacDismissEarlyService.stopService(this@NacActiveAlarmService, dismissed)

			// Disable the NFC just scanned flag (after a delay)
			if (usedNfc)
			{
				NacDisableNfcJustScannedFlagService.startService(this@NacActiveAlarmService)
			}

			// Restart any other active alarm or stop the service
			restartOtherActiveAlarmOrStop(R.string.message_alarm_dismiss, session)

			// Refresh widgets
			val userManager = getSystemService(USER_SERVICE) as UserManager

			if (userManager.isUserUnlocked)
			{
				refreshAllWidgets(this@NacActiveAlarmService)
			}
			// Device is most likely locked so widgets are unavailable
			else
			{
				NacLog.w("Device is locked so cannot refresh widgets")
			}

		}
	}

	/**
	 * Check if a new service was started.
	 *
	 * @param intentAlarm An alarm from an intent.
	 * @param action The action from an intent.
	 *
	 * @return True if a new service was started, and False otherwise.
	 */
	private fun isNewServiceStarted(
		intentAlarm: NacAlarm?,
		action: String
	): Boolean
	{
		return ((alarm != null)
			&& (intentAlarm != null)
			&& (action == ACTION_START_SERVICE))
	}

	/**
	 * Service is binding.
	 */
	override fun onBind(intent: Intent): IBinder
	{
		// Super
		super.onBind(intent)

		NacLog.i("Binding the active alarm service")

		return binder
	}

	/**
	 * Called when the service is created.
	 */
	@UnstableApi
	override fun onCreate()
	{
		// Super
		super.onCreate()

		NacLog.i("Creating the active alarm service")

		// Enable the activity alias so that tapping an NFC tag will open the main
		// activity
		enableActivityAlias(this)

		// Set the previous app version as the current version, if it is not set
		if (sharedPreferences.previousAppVersion.isEmpty())
		{
			sharedPreferences.previousAppVersion = BuildConfig.VERSION_NAME
		}
	}

	/**
	 * Called when the service is destroyed.
	 */
	@UnstableApi
	override fun onDestroy()
	{
		// Super
		super.onDestroy()

		NacLog.i("Destroying the active alarm service")
		StayUp.isRinging = false; StayUp.ringingAlarmId = 0; StayUp.ringingSince = 0
		StayUp.reRingWindow = 0
		// Up for Good 0.4.0: no ring in hand any more, nor one to hand on to
		// (gate 3)
		StayUp.ringServiceUp = false

		// Disable the activity alias so that tapping an NFC tag will not do anything
		disableActivityAlias(this)

		// Skip the service, so just run the cleanup and return
		// Up for Good 0.4.0: likewise when a second ring was refused before any
		// alarm was taken: no ringing screen to stop, no alarm to write
		if ((intentAction == ACTION_SKIP_SERVICE) || isStayUpQuietStop)
		{
			cleanup()
			return
		}

		// Stop the alarm activity
		NacActiveAlarmActivity.stopAlarmActivity(this)

		// Set the alarm as not active and update the alarm
		// Up for Good 0.4.0: in the row as it stands, never by writing the
		// ringing copy back: after a dismissal that copy would undo an edit or
		// a switch-off made while the alarm rang, which the dismissal kept
		// (gate 3). NonCancellable: this scope is cancelled as the service
		// goes, and a transaction cancelled part way is undone
		lifecycleScope.launch {
			val stopped = alarm ?: return@launch

			stopped.isActive = false

			withContext(NonCancellable) {
				if (UfgAlarmRows.markNotRinging(this@NacActiveAlarmService, stopped.id) == UfgAlarmRow.Unread)
				{
					// Room cannot be read: write the copy, as before. If that
					// fails too, it was logged; the row is put right when the
					// main screen next finds it marked with nothing ringing
					UfgAlarmRows.fallbackWrite(stopped.id) { alarmRepository.update(stopped) }
				}
			}
		}

		// Cleanup everything
		cleanup()
	}

	/**
	 * Called when the service is started.
	 */
	@UnstableApi
	override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int
	{
		// Super
		super.onStartCommand(intent, flags, startId)

		NacLog.i("Starting the active alarm service")

		// Up for Good 0.4.0: a second ring rings only for the window it was set
		// for. Judged before the delivered alarm is taken, so that a refused one
		// touches nothing of a ring in hand
		var stayUpReRing = 0L

		if ((intent != null) && (intent.action == ACTION_START_SERVICE)
			&& intent.getBooleanExtra(StayUp.EXTRA_RERING, false))
		{
			val carried = intent.getLongExtra(StayUp.EXTRA_WINDOW, 0L)
			val check = StayUp.judgeSecondRing(this, carried)

			if (check != StayUpSecondRingCheck.ACCEPTED)
			{
				return refuseSecondRing(check, carried)
			}

			stayUpReRing = carried
		}

		// Setup the service
		setupActiveAlarmService(intent)

		// Up for Good: no option that the screens no longer show may act on a
		// ringing alarm: no NFC tag, no snooze, no dismissal by a volume key
		alarm?.let { com.nfcalarmclock.stayup.UfgAlarms.normalise(it) }

		// Clear the upcoming reminder notification. Normally this would only show up if not
		// skipping, but if airplane mode can skip alarms, it is possible that an upcoming
		// reminder is visible
		NacUpcomingReminderService.stopService(this, alarm)

		// Show active alarm notification when NOT skipping the alarm
		if (intentAction != ACTION_SKIP_SERVICE)
		{
			// Up for Good 0.4.0: told which ring it is for. A start's own window
			// is not in StayUp.reRingWindow yet; every other command is about
			// the ring in hand
			showActiveAlarmNotification(
				if (intentAction == ACTION_START_SERVICE) stayUpReRing else StayUp.reRingWindow)
		}

		NacLog.i("Preparing active alarm service. Action=$intentAction")

		// Check the intent action
		when (intentAction)
		{

			// Alarms are equal. Start the alarm activity
			ACTION_EQUAL_ALARMS ->
			{
				// Up for Good 0.4.0: a second ring swallowed by the ring in hand
				// is used up. Set it again once the ring in hand is dismissed
				// (not when the ring in hand is that window's own second ring)
				if ((stayUpReRing != 0L) && (StayUp.reRingWindow != stayUpReRing))
				{
					stayUpDisplacedReRing = stayUpReRing
				}

				NacActiveAlarmActivity.startAlarmActivity(this, alarm!!)
				return START_STICKY

			}

			// Legacy check to see if the alarm should be skipped
			ACTION_SKIP_SERVICE ->
			{
				// Show the skip notification
				showSkipAlarmNotification()

				lifecycleScope.launch {

					NacLog.i("Skipping alarm")

					// Skip the alarm
					alarm!!.skipAlarm()
					alarmRepository.update(alarm!!)
					NacScheduler.update(this@NacActiveAlarmService, alarm!!)

					// Stop the service
					super.stopSelf()

				}

				return START_NOT_STICKY
			}

			// Start the service
			ACTION_START_SERVICE ->
			{
				startActiveAlarmService(stayUpReRing)
				return START_STICKY
			}

			// Stop the service
			ACTION_STOP_SERVICE -> stopThisService()

			// Dismiss
			ACTION_DISMISS_ALARM -> dismiss()

			// Dismiss with NFC
			ACTION_DISMISS_ALARM_WITH_NFC -> dismiss(usedNfc = true)

			// Up for Good: the right code was scanned, or "not today" was typed
			// It only counts for the alarm that is ringing
			ACTION_DISMISS_ALARM_WITH_CODE ->
			{
				val notToday = (intent?.getBooleanExtra(EXTRA_NOT_TODAY, false) == true)
				val outside = (intent?.getBooleanExtra(EXTRA_OUTSIDE, false) == true)

				val typed = (intent?.getBooleanExtra(EXTRA_TYPED, false) == true)

				// Up for Good 0.4.0: while a second ring is in hand, an outside
				// result or "not today" counts only if it was asked for that
				// ring's window. An older one is ignored and the ring goes on
				val carried = intent?.getLongExtra(StayUp.EXTRA_WINDOW, 0L) ?: 0L

				if ((outside || notToday) && (StayUp.reRingWindow != 0L) && (carried != StayUp.reRingWindow))
				{
					NacLog.i("Up for Good: a result for another ring. carried=$carried ring=${StayUp.reRingWindow}")
					return START_STICKY
				}

				// Typing in place of the inside code counts only once the alarm
				// has rung for the set time, whatever screen asked for it
				if (typed && !outside && !notToday && !StayUpLogic.typingAllowed(StayUp.ringingSince,
						android.os.SystemClock.elapsedRealtime(), StayUpStore(this).typingWaitMinutes))
				{
					NacLog.i("Up for Good: typing is not open yet. Still ringing")
					return START_STICKY
				}

				if ((alarm != null) && (intent?.getAlarm()?.id == alarm!!.id))
				{
					if (!isDismissing)
					{
						StayUp.typedStop = typed && !outside && !notToday
					}

					dismiss(viaInside = !outside && !notToday,
						viaOutside = outside || notToday,
						stayUpOutcome = if (notToday) StayUpOutcome.NOT_TODAY else null)
				}

				return START_STICKY
			}

			// Snooze
			ACTION_SNOOZE_ALARM -> attemptSnooze()

			// The default case if things go wrong
			else -> stopThisService()

		}

		return START_NOT_STICKY
	}

	/**
	 * Up for Good 0.4.0: a second ring that is not to ring. A ring in hand is
	 * left wholly alone. Without one the service still goes to the foreground,
	 * as it was started as a foreground service, but quietly, and stops.
	 */
	private fun refuseSecondRing(check: StayUpSecondRingCheck, carried: Long): Int
	{
		// The ring in hand goes on: its alarm, screen, handlers and action are
		// not touched. Its own notification is shown again, as for every
		// command, in case this start still owes the foreground
		if (alarm != null)
		{
			NacLog.i("Up for Good: second ring refused while a ring is in hand. check=$check carried=$carried")
			showActiveAlarmNotification(StayUp.reRingWindow)
			return START_STICKY
		}

		NacLog.i("Up for Good: second ring refused with no ring in hand. check=$check carried=$carried")

		val notification = StayUp.quietServiceNotification(this)

		showForegroundNotification {
			startForeground(StayUp.NOTIFICATION_QUIET_SERVICE, notification)
		}

		isStayUpQuietStop = true
		stopThisService()

		return START_NOT_STICKY
	}

	/**
	 * Restart any other active alarm that may be set, or show a toast and stop the
	 * service.
	 *
	 * @param session Up for Good 0.4.0: the ring that was dismissed or snoozed.
	 *                If another ring has started since, the service is that
	 *                ring's, and nothing is done here (gate 3).
	 */
	private suspend fun restartOtherActiveAlarmOrStop(messageId: Int, session: Int)
	{
		if (session != ringSession)
		{
			NacLog.i("Up for Good: another ring started during the dismissal. It keeps the service")
			return
		}

		// Try and find an active alarm, ordered by the one that has been active the
		// longest
		val activeAlarm = alarmRepository.getActiveAlarm()

		// Up for Good 0.4.0: likewise if one started while the database was asked
		if (session != ringSession)
		{
			NacLog.i("Up for Good: another ring started during the dismissal. It keeps the service")
			return
		}

		// Active alarm was found
		if (activeAlarm != null)
		{
			NacLog.i("Restarting active alarm service with another alarm")

			// Start the alarm service for the active alarm
			startAlarmService(this, activeAlarm)
		}
		// No other active alarm
		else
		{
			// Show toast that the alarm was snoozed/dismissed and stop the service
			// Up for Good 0.4.0: at once, not in withContext(Dispatchers.Main).
			// Both callers run in lifecycleScope, on Dispatchers.Main.immediate,
			// so this is already the main thread; Dispatchers.Main is another
			// dispatcher and would post the stop to the looper, and a start of
			// the next ring could come in between the check above and the stop
			// (gate 3). With nothing suspended from the check to here, no start
			// can come between
			NacLog.i("No other active alarms. Stopping service")
			quickToast(this@NacActiveAlarmService, messageId)
			stopThisService()
		}
	}

	/**
	 * Up for Good 0.4.0: store a dismissed alarm and set its next time (gate
	 * 3). The row is dismissed as it stands now, in one transaction, and what
	 * is set is that row: an edit, a switch-off or a delete made while the
	 * alarm rang is kept, and the ringing copy is never written over it. One
	 * deleted is not set again: that would make an alarm that rings every day
	 * and that no screen lists.
	 */
	private suspend fun storeAfterDismissal(dismissed: NacAlarm)
	{
		when (val found = UfgAlarmRows.dismissRow(this, dismissed.id, onlyIfActive = false))
		{
			UfgAlarmRow.Gone ->
			{
				NacLog.i("Up for Good: alarm ${dismissed.id} was deleted while it rang. Not set again")
				NacScheduler.cancel(this, dismissed)
			}

			// A row switched off is cancelled here, and not set
			is UfgAlarmRow.Found -> NacScheduler.update(this, found.alarm)

			// Room cannot be read: store and set the ringing copy, as before
			UfgAlarmRow.Unread ->
			{
				when (UfgAlarmRows.fallbackWrite(dismissed.id) { alarmRepository.update(dismissed) })
				{
					// No row was written: the alarm was deleted
					0 ->
					{
						NacLog.i("Up for Good: alarm ${dismissed.id} was deleted while it rang. Not set again")
						NacScheduler.cancel(this, dismissed)
					}

					// Written; or still unwritable (null), and set all the same,
					// so that a repeating alarm is not lost
					else -> NacScheduler.update(this, dismissed)
				}
			}
		}
	}

	/**
	 * Save the next alarm.
	 *
	 * This will only do something if the shared preference to do so is set.
	 */
	private suspend fun saveNextAlarm(snoozeCal: Calendar? = null)
	{
		// Check if should save the app's next alarm or if any system alarm is used
		if (sharedPreferences.appShouldSaveNextAlarm)
		{
			// Save the next alarm information
			val allAlarms = alarmRepository.getAllAlarms()
			sharedPreferences.saveNextAlarm(allAlarms, snoozeCal = snoozeCal)
		}
	}

	/**
	 * Setup the service by getting the action, setting up the alarm, and showing the
	 * notification.
	 */
	@UnstableApi
	private fun setupActiveAlarmService(intent: Intent?)
	{
		// Set the intent action
		intentAction = intent?.action ?: ""

		// Up for Good: skipping an alarm was taken out. A skip that was scheduled
		// by an earlier version rings
		if (intentAction == ACTION_SKIP_SERVICE)
		{
			intentAction = ACTION_START_SERVICE
		}

		// Attempt to get the alarm from the intent
		val intentAlarm = intent?.getAlarm()

		// Up for Good: the scanner's result. It never replaces the alarm that is
		// ringing and is never turned into a skip
		if ((intentAction == ACTION_DISMISS_ALARM_WITH_CODE) && (alarm != null))
		{
			return
		}

		// Airplane mode share preference is set
		// Up for Good: the ring for a window that ran out is not skipped
		// (0.2.0: the setting has no screen any more, so it is never applied)
		@Suppress("SimplifyBooleanWithConstants", "KotlinConstantConditions")
		if (false && (intentAlarm != null) && sharedPreferences.shouldToggleAlarmsWithAirplaneMode
			&& (intent?.getBooleanExtra(StayUp.EXTRA_RERING, false) != true))
		{
			// Get the airplane mode state
			val airplaneModeState = Settings.Global.getInt(contentResolver, Settings.Global.AIRPLANE_MODE_ON) != 0

			NacLog.i("Airplane mode state=$airplaneModeState")

			// Airplane mode is enabled. Skip this alarm
			if (airplaneModeState)
			{
				intentAction = ACTION_SKIP_SERVICE
				alarm = intentAlarm
				alarm!!.shouldSkipNextAlarm = true

				// Show toast
				toast(this, R.string.message_skip_airplane_mode_alarm)
				return
			}
		}

		// New service was started
		if (isNewServiceStarted(intentAlarm, intentAction))
		{
			// Alarms are equal. Set the action to indicate this
			if (intentAlarm!! == alarm)
			{
				intentAction = ACTION_EQUAL_ALARMS
				return
			}
			// Update the active time of the current alarm
			// Up for Good 0.4.0: not for a second ring, whose copy of the alarm
			// was taken when the alarm was first stopped: written back, it would
			// charge the alarm with the time the second ring rang. Nor for a
			// ring that is being dismissed, whose dismissal stores it (gate 3)
			else if (!isDismissing && !StayUp.isReRinging)
			{
				updateTimeActiveOfCurrentAlarm()
			}
		}

		// Set the new alarms for this service
		if (intentAlarm != null)
		{
			alarm = intentAlarm
		}

		// No alarm found, so set the action to stop the service
		if (alarm == null)
		{
			NacLog.w("Unable to find alarm in active alarm service intent")
			intentAction = ACTION_STOP_SERVICE
		}
	}

	/**
	 * Show the notification.
	 *
	 * Note: This can still be run with a null alarm.
	 *
	 * @param stayUpReRing Up for Good 0.4.0: the window whose second ring the
	 *                     notification is for, or 0.
	 */
	private fun showActiveAlarmNotification(stayUpReRing: Long)
	{
		// Create the active alarm notification
		val notification = NacActiveAlarmNotification(this, alarm,
			StayUpLogic.asksFor(StayUp.gateFor(this, stayUpReRing)))

		// Start the service in the foreground
		showForegroundNotification {
			startForeground(notification.id, notification.build())
		}

		NacLog.i("Showing active alarm notification in active alarm service")
	}

	/**
	 * Show the notification when an alarm is skipped.
	 */
	private fun showSkipAlarmNotification()
	{
		// Create the active alarm notification
		val notification = NacSkipAlarmNotification(this, alarm)

		// Start the service in the foreground
		showForegroundNotification {
			startForeground(notification.id, notification.build())
		}

		NacLog.i("Showing skip alarm notification in active alarm service")
	}

	/**
	 * Snooze the alarm.
	 *
	 * This will finish the service.
	 */
	@UnstableApi
	private fun snooze()
	{
		// Up for Good 0.4.0: the ring this is for, taken once, as for a
		// dismissal (gate 3)
		val snoozed = alarm ?: return
		val session = ringSession

		lifecycleScope.launch {

			// Snooze the alarm and get the next time to run the alarm again
			val cal = snoozed.snooze()

			// Update the time the alarm was active
			snoozed.timeActive += System.currentTimeMillis() - startTime
			snoozed.nextAlarmTimeMillis = cal.timeInMillis

			NacLog.i("Snoozing the active alarm service: id=${snoozed.id} | timeActive=${snoozed.timeActive}")

			// Update the alarm, write to the stats table, and reschedule the alarm
			alarmRepository.update(snoozed)
			statisticRepository.insertSnoozed(snoozed, snoozed.snoozeDuration.toLong())
			NacScheduler.update(this@NacActiveAlarmService, snoozed, cal)

			// Save the next alarm
			saveNextAlarm(snoozeCal = cal)

			// Set flag to refresh the main activity
			sharedPreferences.shouldRefreshMainActivity = true

			// Restart any other active alarm or stop the service
			restartOtherActiveAlarmOrStop(R.string.message_alarm_snooze, session)

			// Refresh widgets
			val userManager = getSystemService(USER_SERVICE) as UserManager

			if (userManager.isUserUnlocked)
			{
				refreshAllWidgets(this@NacActiveAlarmService)
			}
			// Device is most likely locked so widgets are unavailable
			else
			{
				NacLog.w("Device is locked so cannot refresh widgets")
			}

		}
	}

	/**
	 * Start the service.
	 *
	 * @param stayUpReRing Up for Good 0.4.0: the window this ring was accepted
	 *                     for, when it is a second ring, or 0.
	 */
	@UnstableApi
	private fun startActiveAlarmService(stayUpReRing: Long)
	{
		// Cleanup any resources
		cleanup()

		// Up for Good 0.4.0: an ordinary alarm that takes over a second ring
		// uses it up. Remember its window, so that it is set again when this
		// alarm is dismissed
		if ((stayUpReRing == 0L) && (StayUp.reRingWindow != 0L))
		{
			stayUpDisplacedReRing = StayUp.reRingWindow
		}

		isStayUpQuietStop = false

		// Up for Good: write off a window that was left open long ago, and let
		// the other screens know that an alarm is ringing
		// Up for Good 0.4.0: for a second ring this was judged when it came in
		if (stayUpReRing == 0L)
		{
			StayUp.onAlarmStarting(this)
		}

		StayUp.isRinging = true
		StayUp.ringingAlarmId = alarm!!.id
		// Up for Good 0.4.0: until the service is destroyed, even while a
		// dismissal hands it on to an alarm this ring displaced (gate 3)
		StayUp.ringServiceUp = true
		StayUp.ringingSince = android.os.SystemClock.elapsedRealtime()

		// Up for Good: an alarm whose sound cannot be read at least vibrates
		if (!com.nfcalarmclock.stayup.UfgAlarms.hasSound(alarm!!))
		{
			alarm!!.shouldVibrate = true
		}
		// Up for Good 0.4.0: a second ring only from the identity accepted
		StayUp.reRingWindow = stayUpReRing
		isDismissing = false

		// Up for Good 0.4.0: a new ring in hand (gate 3)
		ringSession++

		// Acquire the wakelock
		wakeLock = acquireWakeLock(alarm!!.autoDismissTime, WAKELOCK_TAG)

		NacLog.i("Starting active alarm activity from the service")

		// Start the alarm activity
		NacActiveAlarmActivity.startAlarmActivity(this, alarm!!)

		// Wait for auto dismiss and auto snooze
		waitForAutoDismiss()
		waitForAutoSnooze()

		// Start the wakeup process
		startWakeupProcess()

		// Set the active flag and reset the skip flag, then update the alarm
		// Up for Good: the ring for a window that ran out carries a copy of the
		// alarm from when it was first stopped. Do not write that copy back
		// Up for Good 0.4.0: nor switch on a row switched off since this
		// delivery set out, nor write a row deleted since, nor undo an edit:
		// the row as it stands is marked, in one transaction, never the
		// ringing copy. The ring goes on either way and does not wait (gate 3)
		if (stayUpReRing == 0L)
		{
			val ringing = alarm!!

			ringing.isActive = true
			ringing.shouldSkipNextAlarm = false

			lifecycleScope.launch {
				when (val found = UfgAlarmRows.markRinging(this@NacActiveAlarmService, ringing.id))
				{
					UfgAlarmRow.Gone ->
						NacLog.i("Up for Good: alarm ${ringing.id} rings, but it was deleted. Not written")

					is UfgAlarmRow.Found ->
					{
						if (!found.alarm.isEnabled)
						{
							NacLog.i("Up for Good: alarm ${ringing.id} rings, but it was switched off. It stays off")
							ringing.isEnabled = false
						}
					}

					// Room cannot be read: write the ringing copy, as before. A
					// failure of that is logged, and the ring goes on
					UfgAlarmRow.Unread ->
						UfgAlarmRows.fallbackWrite(ringing.id) { alarmRepository.update(ringing) }
				}
			}
		}

		// Alarm live data observer
		alarmRepository.findAlarmLiveData(alarm!!.id).observe(this) { a ->
			if (a?.currentNfcTagsNeededToDismiss?.isNotEmpty() == true)
			{
				NacLog.i("Updating current nfc tags: ${a.currentNfcTagsNeededToDismiss.toNfcIdList().size}")
				alarm!!.currentNfcTagsNeededToDismiss = a.currentNfcTagsNeededToDismiss
			}
		}

	}

	/**
	 * Start the wakeup process.
	 */
	private fun startWakeupProcess()
	{
		// Create the wakeup process
		wakeupProcess = NacWakeupProcess(this, lifecycleScope, alarm!!)

		// Add a volume key press listener so that the volume keys can dismiss/snooze the alarm
		if (alarm!!.shouldVolumeDismiss || alarm!!.shouldVolumeSnooze)
		{
			wakeupProcess!!.volumeManager.onVolumeKeyPressListener = NacVolumeManager.OnVolumeKeyPressListener {

				// Volume dismiss
				if (alarm!!.shouldVolumeDismiss)
				{
					// Unable to dismiss NFC alarm with volume press
					if (alarm!!.shouldUseNfc)
					{
						NacLog.e("Unable to dismiss NFC alarm with a volume press")
						quickToast(this, R.string.error_message_unable_to_volume_dismiss_nfc_alarm)
					}
					// Dismiss regular alarm with volume press
					else
					{
						NacLog.i("Volume press to dismiss the alarm")
						dismissAlarmService(this, alarm)
					}
				}
				// Volume snooze
				else
				{
					NacLog.i("Volume press to (attempt) snooze the alarm")
					snoozeAlarmService(this, alarm)
				}

			}
		}

		// Start the wakeup process after a delay of 1 sec. With Android 15, possibly
		// earlier versions as well, need to ensure that the activity is in focus before
		// trying to request audio focus, otherwise any media or TTS will fail
		wakeupProcessDelayHandler.postDelayed({
			NacLog.i("Starting the wakeup process from the active alarm service")
			wakeupProcess!!.start()
		}, 1000)
	}

	/**
	 * Update the active time of the current alarm.
	 */
	private fun updateTimeActiveOfCurrentAlarm()
	{
		val currentStartTime = startTime
		val currentAlarm = alarm!!

		lifecycleScope.launch {

			// Check if the service has started
			if (currentStartTime != 0L)
			{
				// Set the time that the alarm was active. Do not set the
				// alarm as inactive though because then it will not go off
				// again. It should go off again because the alarm has not
				// been finished being interacted with
				val elapsed = System.currentTimeMillis() - currentStartTime

				currentAlarm.timeActive += elapsed

				// Update the alarm
				// Up for Good 0.4.0: only the time is added, to the row as it
				// stands, never by writing this copy back: that would undo a
				// move or a switch-off made while the alarm rang (gate 3)
				when (UfgAlarmRows.addTimeActive(this@NacActiveAlarmService, currentAlarm.id, elapsed))
				{
					is UfgAlarmRow.Found ->
						NacLog.i("Up for Good: alarm ${currentAlarm.id} displaced. Charged $elapsed ms")

					UfgAlarmRow.Gone ->
						NacLog.i("Up for Good: alarm ${currentAlarm.id} was deleted while it rang. No time charged")

					// Room cannot be read: write the copy, as before
					UfgAlarmRow.Unread ->
						UfgAlarmRows.fallbackWrite(currentAlarm.id) { alarmRepository.update(currentAlarm) }
				}
			}

		}
	}

	/**
	 * Wait in the background until the activity needs to auto dismiss the
	 * alarm.
	 *
	 * Auto dismiss a bit early to avoid the race condition between a new alarm
	 * starting at the same time that the alarm will auto-dismiss.
	 */
	@UnstableApi
	private fun waitForAutoDismiss()
	{
		// Set the start time
		startTime = System.currentTimeMillis()

		// Check if should not auto dismiss
		if (!alarm!!.shouldAutoDismiss || (alarm!!.autoDismissTime == 0))
		{
			return
		}

		// Amount of time until the alarm is automatically dismissed
		val delay = alarm!!.autoDismissTime*1000L - alarm!!.timeActive - 750

		// Automatically dismiss the alarm
		autoDismissHandler.postDelayed({

			// Up for Good 0.4.0: no "missed alarm" notification, whatever the old
			// preference says. The diary has the line
			NacLog.i("Auto dismiss the active alarm service")

			// Auto dismiss the alarm. This will stop the service
			dismiss(wasMissed = true)

		}, delay)
	}

	/**
	 * Wait in the background until the activity needs to auto snooze the
	 * alarm.
	 *
	 * Auto snooze a bit early to avoid the race condition between a new alarm
	 * starting at the same time that the alarm will auto-snooze.
	 */
	@UnstableApi
	private fun waitForAutoSnooze()
	{
		// Up for Good: no snooze of any kind while the two codes are in use
		if (StayUp.gate(this) != StayUpGate.NONE)
		{
			return
		}

		// Check if should not auto snooze or cannot snooze
		if (!alarm!!.shouldAutoSnooze || !alarm!!.canSnooze || (alarm!!.autoSnoozeTime == 0))
		{
			return
		}

		// Amount of time until the alarm is automatically snoozed
		val delay = alarm!!.autoSnoozeTime*1000L - 750

		// Automatically snooze the alarm
		autoSnoozeHandler.postDelayed({
			NacLog.i("Auto snoozing the active alarm service")
			snooze()
		}, delay)
	}

	companion object
	{

		/**
		 * Action to start the service.
		 */
		const val ACTION_START_SERVICE = "com.nfcalarmclock.ACTION_START_SERVICE"

		/**
		 * Action to stop the service.
		 */
		const val ACTION_STOP_SERVICE = "com.nfcalarmclock.ACTION_STOP_SERVICE"

		/**
		 * Action to skip the service.
		 */
		const val ACTION_SKIP_SERVICE = "com.nfcalarmclock.ACTION_SKIP_SERVICE"

		/**
		 * Action to dismiss the alarm.
		 */
		const val ACTION_DISMISS_ALARM = "com.nfcalarmclock.ACTION_DISMISS_ALARM"

		/**
		 * Action to dismiss the alarm with NFC.
		 */
		const val ACTION_DISMISS_ALARM_WITH_NFC = "com.nfcalarmclock.ACTION_DISMISS_ALARM_WITH_NFC"

		/**
		 * Action to snooze the alarm.
		 */
		const val ACTION_SNOOZE_ALARM = "com.nfcalarmclock.ACTION_SNOOZE_ALARM"
		const val ACTION_DISMISS_ALARM_WITH_CODE = "com.nfcalarmclock.ACTION_DISMISS_ALARM_WITH_CODE"
		const val EXTRA_NOT_TODAY = "com.nfcalarmclock.EXTRA_NOT_TODAY"
		const val EXTRA_TYPED = "com.nfcalarmclock.EXTRA_TYPED"
		const val EXTRA_OUTSIDE = "com.nfcalarmclock.EXTRA_OUTSIDE"

		/**
		 * Action to do when alarms are equal. This is to say when the service
		 * is started with the same alarm.
		 */
		private const val ACTION_EQUAL_ALARMS = "com.nfcalarmclock.ACTION_EQUAL_ALARMS"

		/**
		 * Tag for the wakelock.
		 */
		const val WAKELOCK_TAG = "NFC Alarm Clock:NacActiveAlarmService"

		/**
		 * Dismiss the service for the given alarm.
		 */
		/**
		 * Up for Good: dismiss the alarm because the right code was scanned, or
		 * because "not today" was typed while the stay-up window was open.
		 *
		 * The service is not exported, so only this app can send this.
		 *
		 * Up for Good 0.4.0: window is the identity of the second ring the
		 * result was asked for (StayUp.reRingWindow when the scan or "not
		 * today" was started), or 0 on a first ring.
		 */
		fun dismissAlarmServiceWithCode(
			context: Context,
			alarm: NacAlarm?,
			outside: Boolean,
			notToday: Boolean,
			window: Long,
			typed: Boolean = false)
		{
			val intent = Intent(ACTION_DISMISS_ALARM_WITH_CODE, null, context, NacActiveAlarmService::class.java)
				.addAlarm(alarm)
				.putExtra(EXTRA_OUTSIDE, outside)
				.putExtra(EXTRA_NOT_TODAY, notToday)
				.putExtra(EXTRA_TYPED, typed)
				.putExtra(StayUp.EXTRA_WINDOW, window)

			context.startService(intent)
		}

		fun dismissAlarmService(context: Context, alarm: NacAlarm?)
		{
			// TODO: If there are crashes due to foreground, maybe this is causing it?
			// Create an intent with the alarm service
			val intent = getDismissIntent(context, alarm)

			// Start the service. This will not be a foreground service so do
			// not need to call startForegroundService()
			context.startService(intent)
		}

		/**
		 * Get an intent that will be used to dismiss the foreground alarm
		 * service.
		 *
		 * @return An intent that will be used to dismiss the foreground alarm
		 *         service.
		 */
		fun getDismissIntent(context: Context, alarm: NacAlarm?): Intent
		{
			// Create the intent with the alarm service
			return Intent(ACTION_DISMISS_ALARM, null, context, NacActiveAlarmService::class.java)
				.addAlarm(alarm)
		}

		/**
		 * Create an intent that will be used to skip the alarm service.
		 *
		 * @param context A context.
		 * @param alarm   An alarm.
		 *
		 * @return The service intent.
		 */
		fun getSkipIntent(context: Context, alarm: NacAlarm?): Intent
		{
			// Create an intent with the alarm service
			return Intent(ACTION_SKIP_SERVICE, null, context, NacActiveAlarmService::class.java)
				.addAlarm(alarm)
		}

		/**
		 * Get an intent that will be used to snooze the foreground alarm
		 * service.
		 *
		 * @return An intent that will be used to snooze the foreground alarm
		 *         service.
		 */
		fun getSnoozeIntent(context: Context?, alarm: NacAlarm?): Intent
		{
			// Create the intent with the alarm service
			return Intent(ACTION_SNOOZE_ALARM, null, context, NacActiveAlarmService::class.java)
				.addAlarm(alarm)
		}

		/**
		 * Create an intent that will be used to start the foreground alarm
		 * service.
		 *
		 * @param context A context.
		 * @param alarm   An alarm.
		 *
		 * @return The Foreground service intent.
		 */
		fun getStartIntent(context: Context, alarm: NacAlarm?): Intent
		{
			// Create an intent with the alarm service
			return Intent(ACTION_START_SERVICE, null, context, NacActiveAlarmService::class.java)
				.addAlarm(alarm)
		}

		/**
		 * Snooze the alarm service for the given alarm.
		 */
		fun snoozeAlarmService(context: Context, alarm: NacAlarm?)
		{
			// Create an intent with the alarm activity
			val intent = getSnoozeIntent(context, alarm)

			// Start the service. This will not be a foreground service so do
			// not need to call startForegroundService()
			context.startService(intent)
		}

		/**
		 * Start the foreground service.
		 */
		fun startAlarmService(context: Context, alarm: NacAlarm?)
		{
			// Create the intent
			val intent = getStartIntent(context, alarm)

			// Check if the API >= 26
			//
			// Note: Skipped alarms will use the normal startService() since they will stop the
			// service immediately and won't need to be in the foreground
			if ((Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) && (alarm?.shouldSkipNextAlarm != true))
			{
				// Start the foreground service
				context.startForegroundService(intent)
			}
			// API is < 26
			else
			{
				// Start the service
				context.startService(intent)
			}
		}

	}

}