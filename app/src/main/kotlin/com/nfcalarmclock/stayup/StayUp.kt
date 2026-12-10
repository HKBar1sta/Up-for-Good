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
import androidx.annotation.OptIn
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.media3.common.util.UnstableApi
import com.nfcalarmclock.R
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

	/** True while the alarm service is ringing. Same process, so a plain flag will do. */
	@Volatile
	var isRinging: Boolean = false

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

	/** The dismissal in progress came from typing in place of the inside code. */
	@Volatile
	var typedStop: Boolean = false

	/** True while the ring in progress is the one scheduled for a window that ran out. */
	@Volatile
	var isReRinging: Boolean = false

	/** The window whose alarm was set again after the app was reopened. Once per process. */
	private var rearmedWindow: Long = 0

	private const val REQUEST_RERING = 918_273
	private const val REQUEST_NUDGE = 918_274
	private const val REQUEST_SHOW = 918_275
	private const val NOTIFICATION_WINDOW = 918_276
	private const val NOTIFICATION_NUDGE = 918_277
	private const val CHANNEL_WINDOW = "up_for_good_window"
	private const val CHANNEL_NUDGE = "up_for_good_nudge"

	/**
	 * What a ringing alarm asks for right now.
	 */
	fun gate(context: Context): StayUpGate
	{
		val store = StayUpStore(context)
		return StayUpLogic.gate(store.config, store.window, isReRinging)
	}

	/**
	 * An alarm is about to ring. Write off a window that was left open long ago,
	 * so that today's alarm starts with the inside code again.
	 */
	fun onAlarmStarting(context: Context, now: Long = System.currentTimeMillis())
	{
		val store = StayUpStore(context)

		if (StayUpLogic.isStale(store.window, now, StayUpLogic.STALE_AT_RING_MS))
		{
			closeWindow(context, StayUpOutcome.LEFT_OPEN, now)
		}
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
			closeWindow(context, StayUpOutcome.LEFT_OPEN, now)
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

		// A force stop cancels what was scheduled. Set it again, once: doing it
		// on every visit would keep pushing a late alarm further back
		if ((alarm != null) && (rearmedWindow != window.openedAt))
		{
			rearmedWindow = window.openedAt
			schedule(context, alarm, window, now)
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
	 * @param outcome Set when the person chose "not today".
	 */
	fun onAlarmDismissed(
		context: Context,
		alarm: NacAlarm,
		wasMissed: Boolean,
		gateBefore: StayUpGate,
		outcome: StayUpOutcome? = null,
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

				if (closeWindow(context, result, now) == StayUpClosed.LIST_STORED)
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
					openWindow(context, alarm, now)
				}
			}
		}
	}

	/**
	 * Open the window and schedule what happens if it is missed.
	 */
	private fun openWindow(context: Context, alarm: NacAlarm, now: Long)
	{
		val store = StayUpStore(context)
		val minutes = store.minutesFor(alarm.id)
		val window = StayUpWindow(
			openedAt = now,
			deadline = now + minutes * 60_000L,
			alarmId = alarm.id,
			typed = typedStop)

		typedStop = false

		NacLog.i("Up for Good: opening the stay-up window for $minutes min")

		store.window = window
		lastShownWindow = window.openedAt
		rearmedWindow = window.openedAt
		schedule(context, alarm, window, now)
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

		// One step, so that two callers cannot both close the same window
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
				open
			}
		} ?: return StayUpClosed.NO_WINDOW

		NacLog.i("Up for Good: closed the stay-up window. outcome=$outcome")

		cancelSchedule(context)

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
	 * restart, so set them again if a window is still open.
	 */
	fun onBoot(context: Context, alarms: List<NacAlarm>, now: Long = System.currentTimeMillis())
	{
		val store = StayUpStore(context)
		val window = store.window

		if (!window.isOpen)
		{
			return
		}

		val alarm = alarms.firstOrNull { it.id == window.alarmId }

		if ((alarm == null) || StayUpLogic.isStale(window, now, StayUpLogic.STALE_AT_RING_MS))
		{
			closeWindow(context, StayUpOutcome.LEFT_OPEN, now)
			return
		}

		NacLog.i("Up for Good: restart during an open window. Scheduling the alarm again")
		schedule(context, alarm, window, now)
	}

	/**
	 * Schedule the nudge at the deadline and the alarm two minutes later.
	 */
	@OptIn(UnstableApi::class)
	private fun schedule(context: Context, alarm: NacAlarm, window: StayUpWindow, now: Long)
	{
		val manager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
		val immutable = PendingIntent.FLAG_IMMUTABLE

		// Never schedule in the past: after a restart the deadline may be gone
		val nudgeAt = maxOf(window.deadline, now + 5_000L)
		val ringAt = maxOf(window.deadline + StayUpLogic.NUDGE_LEAD_MS, now + 30_000L)

		try
		{
			// The nudge
			val nudge = PendingIntent.getBroadcast(context, REQUEST_NUDGE,
				Intent(context, StayUpNudgeReceiver::class.java),
				PendingIntent.FLAG_CANCEL_CURRENT or immutable)

			// Once the deadline has gone the nudge has been given (or the phone
			// was off): setting things again must not give it a second time
			if (window.deadline > now)
			{
				manager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, nudgeAt, nudge)
			}

			// The alarm. Same route as an ordinary alarm: an alarm clock that
			// starts the alarm service in the foreground. Its request code is
			// its own, so it never replaces the alarm's ordinary schedule
			val ringIntent = NacActiveAlarmService.getStartIntent(context, alarm)
				.putExtra(EXTRA_RERING, true)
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
		}
		catch (e: SecurityException)
		{
			NacLog.e("Up for Good: not allowed to schedule the window's alarm: $e")
		}
	}

	/**
	 * Cancel the nudge and the alarm.
	 */
	@OptIn(UnstableApi::class)
	private fun cancelSchedule(context: Context)
	{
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
	 * The nudge: vibration and the phone's notification tone.
	 */
	fun showNudgeNotification(context: Context)
	{
		createChannels(context)

		val tap = PendingIntent.getActivity(context, REQUEST_SHOW,
			StayUpWindowActivity.intent(context),
			PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
		val notification = NotificationCompat.Builder(context, CHANNEL_NUDGE)
			.setSmallIcon(R.drawable.alarm)
			.setContentTitle(context.getString(R.string.ufg_notification_nudge_title))
			.setContentText(context.getString(R.string.ufg_notification_nudge_text))
			.setContentIntent(tap)
			.setCategory(NotificationCompat.CATEGORY_REMINDER)
			.setPriority(NotificationCompat.PRIORITY_HIGH)
			.setDefaults(NotificationCompat.DEFAULT_SOUND)
			.setVibrate(NUDGE_VIBRATION)
			.setAutoCancel(true)
			.build()

		notify(context, NOTIFICATION_NUDGE, notification)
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
 * Receives the nudge at the window's deadline.
 */
class StayUpNudgeReceiver
	: BroadcastReceiver()
{

	override fun onReceive(context: Context, intent: Intent)
	{
		// Only nudge while a window is open
		if (StayUpStore(context).window.isOpen)
		{
			StayUp.showNudgeNotification(context)
		}
	}

}
