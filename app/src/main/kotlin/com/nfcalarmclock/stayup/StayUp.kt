/*
 * Up for Good: the two-code "stay-up window".
 * Added in 2026 to a fork of NFC Alarm Clock. GPL-3.0-or-later.
 */
package com.nfcalarmclock.stayup

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Parcel
import androidx.annotation.OptIn
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.media3.common.util.UnstableApi
import com.nfcalarmclock.R
import com.nfcalarmclock.alarm.activealarm.NacActiveAlarmNotification
import com.nfcalarmclock.alarm.activealarm.NacActiveAlarmService
import com.nfcalarmclock.alarm.db.NacAlarm
import com.nfcalarmclock.log.NacLog
import java.text.DateFormat
import java.util.Date

/**
 * Opens, closes and schedules the stay-up window.
 *
 * The window opens when the alarm is stopped with the inside code. If the
 * outside code is not scanned by the deadline, a soft nudge (vibration and the
 * notification tone) is sent, and two minutes later the alarm rings again.
 */
object StayUp
{

	/** Marks the start intent of the alarm that rings when the window was missed. */
	const val EXTRA_RERING = "com.nfcalarmclock.stayup.EXTRA_RERING"

	/**
	 * The window a delivery was set for: its openedAt (0.4.0). Carried by the
	 * nudge, the second ring and the ringing screen's results, so that one
	 * already on its way when its window closes acts on no other.
	 */
	const val EXTRA_WINDOW = "com.nfcalarmclock.stayup.EXTRA_WINDOW"

	/** True while the alarm service is ringing. Same process, so a plain flag will do. */
	@Volatile
	var isRinging: Boolean = false

	/**
	 * True from the moment the alarm service starts a ring until the service
	 * is destroyed (0.4.0, gate 3). Unlike [isRinging], it stays true while a
	 * dismissal hands the service on to an alarm the ring had displaced: that
	 * alarm's row is still marked as ringing, and nothing else may put it right
	 * in that moment, or it would never ring again.
	 */
	@Volatile
	var ringServiceUp: Boolean = false

	/** The alarm that is ringing, or 0. */
	@Volatile
	var ringingAlarmId: Long = 0

	/**
	 * When the ring in progress started, or 0. Counted on the clock that runs
	 * since the phone was switched on (SystemClock.elapsedRealtime), so that
	 * changing the phone's time changes nothing.
	 */
	@Volatile
	var ringingSince: Long = 0

	/**
	 * The dismissal just asked for came from typing in place of the inside
	 * code. Set by the alarm service as it asks, and taken and cleared by the
	 * dismissal itself, which hands it on to [onAlarmDismissed] (0.4.0).
	 */
	@Volatile
	var typedStop: Boolean = false

	/**
	 * The window whose second ring is the ring in progress (its openedAt), or 0
	 * when the ring in progress is not a second ring (0.4.0). Set only once the
	 * alarm service has accepted the ring for that window.
	 */
	@Volatile
	var reRingWindow: Long = 0

	/** True while the ring in progress is the one scheduled for a window that ran out. */
	val isReRinging: Boolean
		get() = (reRingWindow != 0L)

	/**
	 * When the alarm was set to ring again, and for which window, as [schedule]
	 * set it; kept in memory only, so the window's screen can say the time
	 * (StayUpLogic.secondRingFor, lateLine), or that setting it was refused,
	 * when the screen names no time. Let go when the window's alarms are
	 * cancelled. After a restart it is not known until the window is
	 * scheduled again, and the screen says "shortly".
	 */
	@Volatile
	var secondRing: StayUpSecondRing? = null

	private const val REQUEST_RERING = 918_273
	private const val REQUEST_NUDGE = 918_274
	private const val REQUEST_SHOW = 918_275
	private const val NOTIFICATION_WINDOW = 918_276
	private const val NOTIFICATION_NUDGE = 918_277

	/** The alarm service's notification while it stops without ringing (0.4.0). */
	const val NOTIFICATION_QUIET_SERVICE = 918_278

	private const val CHANNEL_WINDOW = "up_for_good_window"
	private const val CHANNEL_NUDGE = "up_for_good_nudge"

	/**
	 * What a ringing alarm asks for right now.
	 */
	fun gate(context: Context): StayUpGate = gateFor(context, reRingWindow)

	/**
	 * What a ring asks for, when it is told which window it was accepted for
	 * (0.4.0): the service shows a ring's notification before the ring is in
	 * [reRingWindow].
	 *
	 * @param reRing The window whose second ring it is, or 0.
	 */
	fun gateFor(context: Context, reRing: Long): StayUpGate
	{
		val store = StayUpStore(context)
		val window = store.window

		// Up for Good 0.4.0: a second ring asks for the outside code only for
		// the window it was accepted for
		return StayUpLogic.gate(store.config, window, StayUpLogic.deliveryIsFor(window, reRing))
	}

	/**
	 * An alarm is about to ring. Write off a window that was left open long ago,
	 * so that today's alarm starts with the inside code again.
	 */
	fun onAlarmStarting(context: Context, now: Long = System.currentTimeMillis())
	{
		val window = StayUpStore(context).window

		if (StayUpLogic.isStale(window, now, StayUpLogic.STALE_AT_RING_MS))
		{
			closeWindow(context, StayUpOutcome.LEFT_OPEN, now, openedAt = window.openedAt)
		}
	}

	/**
	 * Judge a second ring that has just been delivered (0.4.0): it rings only
	 * for the window it was set for. A window that was left open long ago is
	 * written off first, and its ring does not go on as an ordinary alarm.
	 *
	 * @param carried The openedAt the ring was set for (EXTRA_WINDOW).
	 */
	fun judgeSecondRing(
		context: Context,
		carried: Long,
		now: Long = System.currentTimeMillis()): StayUpSecondRingCheck
	{
		val window = StayUpStore(context).window

		// A ring for another window must never write off the one that is open
		if (!StayUpLogic.deliveryIsFor(window, carried))
		{
			NacLog.i("Up for Good: a second ring for another window. carried=$carried open=${window.openedAt}")
			return StayUpSecondRingCheck.NOT_THIS_WINDOW
		}

		if (StayUpLogic.isStale(window, now, StayUpLogic.STALE_AT_RING_MS))
		{
			NacLog.i("Up for Good: a second ring for a window left open long ago. carried=$carried")
			closeWindow(context, StayUpOutcome.LEFT_OPEN, now, openedAt = window.openedAt)
			return StayUpSecondRingCheck.WINDOW_STALE
		}

		return StayUpSecondRingCheck.ACCEPTED
	}

	/**
	 * The app was opened. If a window is long past its deadline and nothing
	 * closed it, the app was stopped or the phone was off: say so in the diary.
	 *
	 * If the window is still running, set its nudge and alarm again (a force
	 * stop cancels them) and show the window once.
	 *
	 * @param findAlarm Looks an alarm up by its ID.
	 */
	suspend fun onAppOpened(
		context: Context,
		findAlarm: suspend (Long) -> NacAlarm?,
		now: Long = System.currentTimeMillis())
	{
		val store = StayUpStore(context)
		val window = store.window

		// The alarm's own screen is in charge while it rings
		if (!window.isOpen || isRinging)
		{
			return
		}

		if (StayUpLogic.isStale(window, now, StayUpLogic.STALE_AT_OPEN_MS))
		{
			closeWindow(context, StayUpOutcome.LEFT_OPEN, now, openedAt = window.openedAt)
			return
		}

		val alarm = findAlarm(window.alarmId)

		// The window may have been closed while the alarm was looked up, or
		// another one opened: set nothing again for a window that is gone
		val after = store.window

		if (!after.isOpen || (after.openedAt != window.openedAt) || isRinging)
		{
			return
		}

		// A force stop cancels what was scheduled. Set it again, but leave a
		// ring already set for this window as it is: setting it on every visit
		// would keep pushing a late alarm further back
		if ((alarm != null)
			&& (schedule(context, alarm, window, now, keepWhatIsSet = true) != Scheduled.NOT_NEEDED))
		{
			showWindowNotification(context, window)
		}

		// Show the window once for each window, not every time the app is opened
		if (lastShownWindow != window.openedAt)
		{
			lastShownWindow = window.openedAt

			try
			{
				context.startActivity(StayUpWindowActivity.intent(context))
			}
			catch (e: Exception)
			{
				NacLog.w("Up for Good: could not show the window screen: $e")
			}
		}
	}

	/** The window that was last brought to the front from the main screen. */
	private var lastShownWindow: Long = 0

	/**
	 * The alarm was dismissed. Called by the alarm service after it has done its
	 * own bookkeeping.
	 *
	 * @param gateBefore The gate as it was when the dismiss was requested.
	 * @param reRingFor The window the ring was accepted for, when it was a
	 *                  second ring, or 0. That window is closed, and no other.
	 * @param outcome Set when the person chose "not today".
	 * @param typed This dismissal came from typing in place of the inside
	 *              code (0.4.0: passed in, so that no dismissal reads
	 *              another's).
	 */
	fun onAlarmDismissed(
		context: Context,
		alarm: NacAlarm,
		wasMissed: Boolean,
		gateBefore: StayUpGate,
		reRingFor: Long,
		outcome: StayUpOutcome? = null,
		typed: Boolean = false,
		now: Long = System.currentTimeMillis())
	{
		when (gateBefore)
		{
			StayUpGate.NONE -> return

			// The alarm rang again because the window was missed
			StayUpGate.OUTSIDE ->
			{
				val result = when
				{
					wasMissed -> StayUpOutcome.RANG_UNANSWERED
					else -> outcome ?: StayUpOutcome.SCANNED_OUTSIDE
				}

				if (closeWindow(context, result, now, openedAt = reRingFor) == StayUpClosed.LIST_STORED)
				{
					showMorning(context)
				}
			}

			// First ring of the morning
			StayUpGate.INSIDE, StayUpGate.INSIDE_OPEN ->
			{
				// Another alarm rang while a window was open: leave the window alone
				if (StayUpStore(context).window.isOpen)
				{
					return
				}

				if (wasMissed)
				{
					StayUpStore(context).addEntry(
						StayUpEntry(0, now, StayUpOutcome.ALARM_UNANSWERED))
				}
				else
				{
					openWindow(context, alarm, now, typed)
				}
			}
		}
	}

	/**
	 * Open the window and schedule what happens if it is missed.
	 *
	 * @param typed The dismissal came from typing in place of the inside code.
	 */
	private fun openWindow(context: Context, alarm: NacAlarm, now: Long, typed: Boolean)
	{
		val store = StayUpStore(context)
		val minutes = store.minutesFor(alarm.id)
		val window = StayUpWindow(
			openedAt = now,
			deadline = now + minutes * 60_000L,
			alarmId = alarm.id,
			typed = typed)

		NacLog.i("Up for Good: opening the stay-up window for $minutes min")

		// One step, so that nothing can close the window between storing it and
		// setting its nudge and second ring
		store.withLock {
			store.window = window
			schedule(context, alarm, window, now, keepWhatIsSet = false)
		}

		lastShownWindow = window.openedAt
		showWindowNotification(context, window)

		// Show the window. The alarm screen is still in front, so the app is
		// allowed to start an activity
		try
		{
			context.startActivity(StayUpWindowActivity.intent(context))
		}
		catch (e: Exception)
		{
			NacLog.w("Up for Good: could not show the window screen: $e")
		}
	}

	/**
	 * Close the window, write the diary line and cancel what was scheduled.
	 * When the outside code closed it, this morning's list of habits is
	 * stored (if any habit is chosen). The stored list is what counts;
	 * showing it is up to the caller.
	 *
	 * @param openedAt The window this is meant for, or 0 for whichever is
	 *                 open. A result that comes back after another window has
	 *                 opened closes nothing.
	 */
	fun closeWindow(
		context: Context,
		outcome: StayUpOutcome,
		now: Long = System.currentTimeMillis(),
		openedAt: Long = 0): StayUpClosed
	{
		val store = StayUpStore(context)

		// One step, so that two callers cannot both close the same window, and
		// so that nothing can set the window's alarms again once it is closed
		val window = store.withLock {
			val open = store.window

			if (!open.isOpen || ((openedAt != 0L) && (open.openedAt != openedAt)))
			{
				null
			}
			else
			{
				store.window = StayUpWindow()
				store.addEntry(StayUpEntry(open.openedAt, now, outcome, typed = open.typed))
				cancelSchedule(context)
				open
			}
		} ?: return StayUpClosed.NO_WINDOW

		NacLog.i("Up for Good: closed the stay-up window. outcome=$outcome")

		val manager = NotificationManagerCompat.from(context)
		manager.cancel(NOTIFICATION_WINDOW)
		manager.cancel(NOTIFICATION_NUDGE)

		// The morning's habits. Nothing here may keep an alarm from stopping
		if (StayUpHabitLogic.opensList(outcome))
		{
			try
			{
				if (store.startMorning(now))
				{
					NacLog.i("Up for Good: the morning list is open. window=${window.openedAt}")
					return StayUpClosed.LIST_STORED
				}
			}
			catch (e: Exception)
			{
				NacLog.w("Up for Good: could not open the morning list: $e")
			}
		}

		return StayUpClosed.CLOSED
	}

	/**
	 * Show the morning list from the alarm service, after the ring for a
	 * window that ran out. Android may refuse without a word if the ringing
	 * screen has already gone: the card on the main screen is there for that.
	 */
	private fun showMorning(context: Context)
	{
		try
		{
			context.startActivity(UfgMorningActivity.intent(context))
		}
		catch (e: Exception)
		{
			NacLog.w("Up for Good: could not show the morning list: $e")
		}
	}

	/**
	 * The phone has started. Alarms set with the system do not survive a
	 * restart, so set them again if a window is still open. Also used when
	 * exact alarms are given back (0.4.0, UfgExactAlarms).
	 *
	 * @return Whether nothing was refused by the phone.
	 */
	fun onBoot(context: Context, alarms: List<NacAlarm>, now: Long = System.currentTimeMillis()): Boolean
	{
		val store = StayUpStore(context)
		val window = store.window

		if (!window.isOpen)
		{
			return true
		}

		val alarm = alarms.firstOrNull { it.id == window.alarmId }

		if ((alarm == null) || StayUpLogic.isStale(window, now, StayUpLogic.STALE_AT_RING_MS))
		{
			closeWindow(context, StayUpOutcome.LEFT_OPEN, now, openedAt = window.openedAt)
			return true
		}

		NacLog.i("Up for Good: what was set for an open window may be gone. Scheduling it again")
		return schedule(context, alarm, window, now, keepWhatIsSet = true) != Scheduled.REFUSED
	}

	/**
	 * An ordinary alarm used up the second ring of a window that is still open
	 * (it took the ring over, 0.4.0): set that ring again, no sooner than half
	 * a minute on. The window's own alarm is looked up afresh; if it is gone,
	 * nothing is set.
	 *
	 * @param openedAt The window whose second ring was used up.
	 * @param findAlarm Looks an alarm up by its ID.
	 */
	suspend fun ringAgain(
		context: Context,
		openedAt: Long,
		findAlarm: suspend (Long) -> NacAlarm?,
		now: Long = System.currentTimeMillis())
	{
		val window = StayUpStore(context).window

		if (!StayUpLogic.deliveryIsFor(window, openedAt))
		{
			return
		}

		val alarm = findAlarm(window.alarmId) ?: return

		NacLog.i("Up for Good: another alarm used up the second ring. Setting it again")
		schedule(context, alarm, window, now, keepWhatIsSet = false)
	}

	/** What [schedule] did (0.4.0). */
	private enum class Scheduled
	{
		/** The window is gone, or its second ring was set already. */
		NOT_NEEDED,

		/** The nudge and the second ring were set. */
		SET,

		/** The phone refused at least one of them. */
		REFUSED
	}

	/**
	 * Schedule the nudge at the deadline and the alarm two minutes later, if
	 * the window is still the one stored (0.4.0: checked and set as one step,
	 * so that a late setting can never set a ring for a window just closed).
	 *
	 * @param keepWhatIsSet Setting again (after a restart, an update or the
	 *                      app's opening): leave a second ring already set for
	 *                      this window as it is. One that was refused is tried
	 *                      again.
	 */
	private fun schedule(
		context: Context,
		alarm: NacAlarm,
		window: StayUpWindow,
		now: Long,
		keepWhatIsSet: Boolean): Scheduled
	{
		val store = StayUpStore(context)

		return store.withLock {
			val stored = store.window

			when
			{
				// Closed since it was read, or another window opened
				!stored.isOpen || (stored.openedAt != window.openedAt) -> Scheduled.NOT_NEEDED

				keepWhatIsSet && (StayUpLogic.secondRingFor(stored, secondRing) != null) -> Scheduled.NOT_NEEDED

				else ->
				{
					if (setAlarms(context, alarm, stored, now))
					{
						Scheduled.SET
					}
					else
					{
						// Written down, so that they are set once access is given back
						store.exactAlarmsRefused = true
						Scheduled.REFUSED
					}
				}
			}
		}
	}

	/**
	 * Set the nudge and the second ring with the system, each carrying the
	 * window's identity. Called under the store's lock. Each is tried whatever
	 * became of the other (0.4.0).
	 *
	 * @return Whether neither was refused.
	 */
	@OptIn(UnstableApi::class)
	private fun setAlarms(context: Context, alarm: NacAlarm, window: StayUpWindow, now: Long): Boolean
	{
		val manager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
		val immutable = PendingIntent.FLAG_IMMUTABLE

		// Never schedule in the past: after a restart the deadline may be gone
		val nudgeAt = maxOf(window.deadline, now + 5_000L)
		val ringAt = maxOf(window.deadline + StayUpLogic.NUDGE_LEAD_MS, now + 30_000L)
		var allSet = true

		try
		{
			// The nudge
			val nudge = PendingIntent.getBroadcast(context, REQUEST_NUDGE,
				Intent(context, StayUpNudgeReceiver::class.java)
					.putExtra(EXTRA_WINDOW, window.openedAt),
				PendingIntent.FLAG_CANCEL_CURRENT or immutable)

			// Once the deadline has gone the nudge has been given (or the phone
			// was off): setting things again must not give it a second time
			if (window.deadline > now)
			{
				manager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, nudgeAt, nudge)
			}
		}
		catch (e: SecurityException)
		{
			NacLog.e("Up for Good: not allowed to schedule the window's nudge: $e")
			allSet = false
		}

		try
		{
			// The alarm. Same route as an ordinary alarm: an alarm clock that
			// starts the alarm service in the foreground. Its request code is
			// its own, so it never replaces the alarm's ordinary schedule
			val ringIntent = NacActiveAlarmService.getStartIntent(context, secondRingCopy(alarm))
				.putExtra(EXTRA_RERING, true)
				.putExtra(EXTRA_WINDOW, window.openedAt)
			val flags = PendingIntent.FLAG_CANCEL_CURRENT or immutable
			val ring = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
			{
				PendingIntent.getForegroundService(context, REQUEST_RERING, ringIntent, flags)
			}
			else
			{
				PendingIntent.getService(context, REQUEST_RERING, ringIntent, flags)
			}
			val show = PendingIntent.getActivity(context, REQUEST_SHOW,
				StayUpWindowActivity.intent(context),
				PendingIntent.FLAG_UPDATE_CURRENT or immutable)

			manager.setAlarmClock(AlarmManager.AlarmClockInfo(ringAt, show), ring)

			// Up for Good 0.4.0: only what was set is kept, for the screen to show
			secondRing = StayUpSecondRing(window.openedAt, ringAt)
		}
		catch (e: SecurityException)
		{
			NacLog.e("Up for Good: not allowed to schedule the window's alarm: $e")

			// Up for Good 0.4.0: the screen then names no time for it
			secondRing = StayUpSecondRing(window.openedAt, 0L, refused = true)
			allSet = false
		}

		return allSet
	}

	/**
	 * The alarm as its second ring carries it (gate 3): a copy with no time
	 * charged, so that the second ring always gets its full time before it
	 * stops by itself. The alarm itself is not changed.
	 */
	private fun secondRingCopy(alarm: NacAlarm): NacAlarm
	{
		val parcel = Parcel.obtain()

		return try
		{
			alarm.writeToParcel(parcel, 0)
			parcel.setDataPosition(0)
			NacAlarm.CREATOR.createFromParcel(parcel).also { it.timeActive = 0 }
		}
		finally
		{
			parcel.recycle()
		}
	}

	/**
	 * Cancel the nudge and the alarm.
	 */
	@OptIn(UnstableApi::class)
	private fun cancelSchedule(context: Context)
	{
		// Up for Good 0.4.0: the time kept for the screen goes with them
		secondRing = null

		val manager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
		val flags = PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE

		PendingIntent.getBroadcast(context, REQUEST_NUDGE,
			Intent(context, StayUpNudgeReceiver::class.java), flags)?.let {
			manager.cancel(it)
			it.cancel()
		}

		val ringIntent = NacActiveAlarmService.getStartIntent(context, null)
		val ring = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
		{
			PendingIntent.getForegroundService(context, REQUEST_RERING, ringIntent, flags)
		}
		else
		{
			PendingIntent.getService(context, REQUEST_RERING, ringIntent, flags)
		}

		ring?.let {
			manager.cancel(it)
			it.cancel()
		}
	}

	/**
	 * The quiet notification that stays while the window is open.
	 */
	private fun showWindowNotification(context: Context, window: StayUpWindow)
	{
		createChannels(context)

		val time = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(window.deadline))
		val tap = PendingIntent.getActivity(context, REQUEST_SHOW,
			StayUpWindowActivity.intent(context),
			PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
		val notification = NotificationCompat.Builder(context, CHANNEL_WINDOW)
			.setSmallIcon(R.drawable.alarm)
			.setContentTitle(context.getString(R.string.ufg_notification_window_title))
			.setContentText(context.getString(R.string.ufg_notification_window_text, time))
			.setContentIntent(tap)
			.setOngoing(true)
			.setOnlyAlertOnce(true)
			.setPriority(NotificationCompat.PRIORITY_LOW)
			.build()

		notify(context, NOTIFICATION_WINDOW, notification)
	}

	/**
	 * The nudge: vibration and the phone's notification tone. It names the time
	 * the alarm rings again (0.4.0), or, if the phone refused to set that ring,
	 * says what closes the window.
	 */
	fun showNudgeNotification(context: Context, window: StayUpWindow)
	{
		createChannels(context)

		val text = StayUpLogic.nudgeNames(window, secondRing)?.let { at ->
			context.getString(R.string.ufg_notification_nudge_text,
				DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(at)))
		} ?: context.getString(R.string.ufg_window_closes)

		val tap = PendingIntent.getActivity(context, REQUEST_SHOW,
			StayUpWindowActivity.intent(context),
			PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
		val notification = NotificationCompat.Builder(context, CHANNEL_NUDGE)
			.setSmallIcon(R.drawable.alarm)
			.setContentTitle(context.getString(R.string.ufg_notification_nudge_title))
			.setContentText(text)
			.setContentIntent(tap)
			.setCategory(NotificationCompat.CATEGORY_REMINDER)
			.setPriority(NotificationCompat.PRIORITY_HIGH)
			.setDefaults(NotificationCompat.DEFAULT_SOUND)
			.setVibrate(NUDGE_VIBRATION)
			.setAutoCancel(true)
			.build()

		notify(context, NOTIFICATION_NUDGE, notification)
	}

	/**
	 * The notification the alarm service shows while it stops at once, having
	 * refused a second ring for another window (0.4.0). It must go to the
	 * foreground, as it was started as a foreground service; deferred, so that
	 * on Android 12 and later it is in practice never seen.
	 */
	fun quietServiceNotification(context: Context): android.app.Notification
	{
		createChannels(context)

		return NotificationCompat.Builder(context, CHANNEL_WINDOW)
			.setSmallIcon(R.drawable.alarm)
			.setContentTitle(context.getString(R.string.app_name))
			.setPriority(NotificationCompat.PRIORITY_LOW)
			.setSilent(true)
			.setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_DEFERRED)
			.build()
	}

	private val NUDGE_VIBRATION = longArrayOf(0, 300, 400, 300, 400, 300)

	private fun notify(context: Context, id: Int, notification: android.app.Notification)
	{
		try
		{
			val manager = NotificationManagerCompat.from(context)

			if (manager.areNotificationsEnabled())
			{
				manager.notify(id, notification)
			}
		}
		catch (e: SecurityException)
		{
			NacLog.w("Up for Good: not allowed to show a notification: $e")
		}
	}

	private fun createChannels(context: Context)
	{
		if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O)
		{
			return
		}

		val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

		manager.createNotificationChannel(NotificationChannel(CHANNEL_WINDOW,
			context.getString(R.string.ufg_channel_window),
			NotificationManager.IMPORTANCE_LOW))

		manager.createNotificationChannel(NotificationChannel(CHANNEL_NUDGE,
			context.getString(R.string.ufg_channel_nudge),
			NotificationManager.IMPORTANCE_HIGH).apply {
				enableVibration(true)
				vibrationPattern = NUDGE_VIBRATION
			})
	}

	/**
	 * The first of the app's own channels that is switched off, or null
	 * (0.4.0). One that has not been made yet is not off.
	 */
	fun blockedChannel(context: Context): String?
	{
		if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O)
		{
			return null
		}

		val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

		return listOf(NacActiveAlarmNotification.CHANNEL_ID, CHANNEL_WINDOW, CHANNEL_NUDGE).firstOrNull {
			manager.getNotificationChannel(it)?.importance == NotificationManager.IMPORTANCE_NONE
		}
	}

	/**
	 * Take away the channels of NFC Alarm Clock that nothing here posts to any
	 * more (0.4.0): missed alarms, skipped alarms and timers. The "upcoming"
	 * and "dismiss early" ones stay: a start set before the update may still
	 * come once. Deleting a channel that is not there does nothing.
	 */
	fun deleteUnusedChannels(context: Context)
	{
		val manager = NotificationManagerCompat.from(context)

		for (id in listOf("NacNotiChannelMissed", "NacNotiChannelSkipAlarm", "NacNotiChannelActiveTimer"))
		{
			manager.deleteNotificationChannel(id)
		}
	}

}

/**
 * What closing the window did.
 */
enum class StayUpClosed
{
	/** No window was open, or not the one named. */
	NO_WINDOW,

	/** The window was closed, and no morning list was stored. */
	CLOSED,

	/** The window was closed, and this morning's list was stored. */
	LIST_STORED
}

/**
 * What the alarm service is to do with a second ring just delivered (0.4.0).
 */
enum class StayUpSecondRingCheck
{
	/** It was set for the window that is open: it rings. */
	ACCEPTED,

	/** It was set for another window, or for none: it does not ring. */
	NOT_THIS_WINDOW,

	/** Its window was left open long ago and has just been written off: it does not ring. */
	WINDOW_STALE
}

/**
 * Receives the nudge at the window's deadline.
 */
class StayUpNudgeReceiver
	: BroadcastReceiver()
{

	override fun onReceive(context: Context, intent: Intent)
	{
		// Only nudge for the window it was set for (0.4.0)
		val store = StayUpStore(context)
		val carried = intent.getLongExtra(StayUp.EXTRA_WINDOW, 0L)

		// Checked and posted as one step under the store's lock: closeWindow
		// closes the window under the same lock and takes the nudge away only
		// after it, so a nudge can never be posted for a window just closed
		// (gate 3 of 0.4.0, finding 8)
		store.withLock {
			val window = store.window

			if (StayUpLogic.deliveryIsFor(window, carried))
			{
				StayUp.showNudgeNotification(context, window)
			}
		}
	}

}
