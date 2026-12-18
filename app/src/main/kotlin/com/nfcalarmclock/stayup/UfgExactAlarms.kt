/*
 * Up for Good 0.4.0: exact alarms taken away and given back (Android 12 and
 * 12L; from Android 13 on the app always has them).
 * Added in 2026 to a fork of NFC Alarm Clock. GPL-3.0-or-later.
 */
package com.nfcalarmclock.stayup

import android.app.AlarmManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import com.nfcalarmclock.alarm.db.NacAlarm
import com.nfcalarmclock.db.NacAlarmDatabase
import com.nfcalarmclock.log.NacLog
import com.nfcalarmclock.system.goAsync
import com.nfcalarmclock.system.scheduler.NacScheduler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Sets again what the phone refused, or threw away, while exact alarms were
 * not allowed. One way for both who notice that they are back: the main screen
 * and the receiver below.
 */
object UfgExactAlarms
{

	/** One run at a time: the screen and the receiver may both notice. */
	private val mutex = Mutex()

	/**
	 * If something was refused and exact alarms are allowed now, set every
	 * alarm again, and the nudge and second ring of an open window.
	 *
	 * The mark that something was refused is cleared only at the very end, and
	 * only if nothing was refused this time: a run that fails or is cancelled
	 * part way is made again at the next chance.
	 */
	suspend fun setAgain(context: Context)
	{
		if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S)
		{
			return
		}

		mutex.withLock {
			val store = StayUpStore(context)
			val manager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager

			if (!store.exactAlarmsRefused || !manager.canScheduleExactAlarms())
			{
				return
			}

			NacLog.i("Up for Good: exact alarms are allowed again. Scheduling the alarms")

			val dao = NacAlarmDatabase.getInstance(context).alarmDao()
			val found = mutableListOf<NacAlarm>()
			var allSet = true

			for (id in dao.getAllAlarms().map { it.id })
			{
				// As it is now: it may have been changed, or deleted, since the
				// list was read
				val read = dao.findAlarm(id) ?: continue

				// A row marked as ringing while a ring is in hand is that ring's,
				// or one it took over, which rings again when the ring in hand
				// is dismissed: either is set when it is dismissed, and is left
				// alone. Likewise while the service is up between a dismissal
				// and ringing the one it took over again, when nothing is ringing
				// for a moment. The mark stays, so this is done again later, even
				// if the ring ends before this run does (gate 3)
				if (read.isActive && (StayUp.isRinging || StayUp.ringServiceUp))
				{
					found.add(read)
					allSet = false
					continue
				}

				// A row marked as ringing with no ring in hand: the ring died
				// with the app. Dismiss the row as it stands, as the clean-up
				// service does, so that a once-only alarm whose ring had started
				// is not set for tomorrow, and a ring's time is not charged to
				// the next one (gate 3)
				val alarm = if (read.isActive)
				{
					when (val row = UfgAlarmRows.dismissRow(context, id, onlyIfActive = true))
					{
						is UfgAlarmRow.Found -> row.alarm
						UfgAlarmRow.Gone -> continue

						// Done again at the next chance. The open window is still
						// to find its alarm, or it would be written off
						UfgAlarmRow.Unread ->
						{
							found.add(read)
							allSet = false
							continue
						}
					}
				}
				else
				{
					read
				}

				found.add(alarm)

				// The one ringing now is set again when it is dismissed. Left
				// alone, it is done again later too (gate 3)
				val ringingNow = StayUp.isRinging && (StayUp.ringingAlarmId == alarm.id)

				if (ringingNow || !setAgain(context, alarm))
				{
					allSet = false
				}
			}

			// A ring in hand settles its own window; what is left is done at the
			// next chance
			if (StayUp.isRinging || StayUp.ringServiceUp || !StayUp.onBoot(context, found))
			{
				allSet = false
			}

			if (allSet)
			{
				store.exactAlarmsRefused = false
			}
		}
	}

	/**
	 * Set one alarm again. One that cannot be set must not keep the others, or
	 * the open window, from being set.
	 *
	 * @return Whether it was set.
	 */
	private fun setAgain(context: Context, alarm: NacAlarm): Boolean
	{
		return try
		{
			NacScheduler.update(context, alarm)
		}
		catch (e: Exception)
		{
			NacLog.e("Up for Good: could not schedule alarm ${alarm.id} again: $e")
			false
		}
	}

}

/**
 * Exact alarms were given back, perhaps while the app was closed. The system
 * sends this on granting only.
 */
class UfgExactAlarmReceiver
	: BroadcastReceiver()
{

	// On the main thread, where the screens and the alarm service set alarms too
	override fun onReceive(context: Context, intent: Intent) = goAsync(Dispatchers.Main) {

		if ((Build.VERSION.SDK_INT < Build.VERSION_CODES.S)
			|| (intent.action != AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED))
		{
			return@goAsync
		}

		// Taking the access away stopped the app and deleted its alarms without
		// anything being refused, so nobody may have written it down yet. That
		// the access is given back says it was gone
		StayUpStore(context).exactAlarmsRefused = true
		UfgExactAlarms.setAgain(context)
	}

}
