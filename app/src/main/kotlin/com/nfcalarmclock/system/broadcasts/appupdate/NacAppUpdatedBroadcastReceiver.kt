package com.nfcalarmclock.system.broadcasts.appupdate

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.nfcalarmclock.db.NacAlarmDatabase
import com.nfcalarmclock.log.NacLog
import com.nfcalarmclock.shared.NacSharedPreferences
import com.nfcalarmclock.system.goAsync
import com.nfcalarmclock.system.scheduler.NacScheduler
import com.nfcalarmclock.widget.refreshAllWidgets

/**
 * After the app is updated, reapply the alarms.
 *
 * When the app is updated, any alarms that were set are lost. This will attempt to restore those
 * alarms.
 */
class NacAppUpdatedBroadcastReceiver
	: BroadcastReceiver()
{

	/**
	 * It is possible for another actor to send a spoofed intent with no
	 * action string or a different action string and cause undesired behavior.
	 * Ensure that the received Intent's action string matches the expected
	 * value before restoring alarms.
	 */
	override fun onReceive(context: Context, intent: Intent) = goAsync {

		// Intent action is incorrect
		if (intent.action != Intent.ACTION_MY_PACKAGE_REPLACED)
		{
			return@goAsync
		}

		// Move shared preferences to device protected storage
		NacSharedPreferences.moveToDeviceProtectedStorage(context)

		NacLog.i("App update broadcast received")

		// Get the database. Before opening it, a check will run to move the database
		// to device protected storage
		val db = NacAlarmDatabase.getInstance(context)
		val sharedPreferences = NacSharedPreferences(context)

		// Get all the alarms
		val alarmDao = db.alarmDao()
		val allAlarms = alarmDao.getAllAlarms()

		// Up for Good: switch off the options that have no screen any more before
		// anything is scheduled, so that an alarm set to be skipped, or to be
		// dismissed early, rings even if the app is not opened after the update
		for (alarm in allAlarms)
		{
			try
			{
				// Nothing rings across an update, so every row is put right,
				// also one that still says it is ringing
				val normalised = com.nfcalarmclock.stayup.UfgAlarms.normalise(alarm)
				val reset = com.nfcalarmclock.stayup.UfgAlarms.reset(alarm)

				if (normalised || reset)
				{
					alarmDao.update(alarm)
				}
			}
			catch (e: Exception)
			{
				NacLog.e("Up for Good: could not put alarm ${alarm.id} right after the update: $e")
			}
		}

		sharedPreferences.shouldToggleAlarmsWithAirplaneMode = false

		// Reschedule all the alarms. One alarm that cannot be scheduled must
		// not keep the others, or the open window below, from being set
		for (alarm in allAlarms)
		{
			try
			{
				NacScheduler.update(context, alarm)
			}
			catch (e: Exception)
			{
				NacLog.e("Up for Good: could not schedule alarm ${alarm.id} after the update: $e")
			}
		}

		// Up for Good: an update cancels what was scheduled, so set the nudge and
		// the second ring of an open stay-up window again
		com.nfcalarmclock.stayup.StayUp.onBoot(context, allAlarms)

		// Check if should fix any auto dismiss, auto snooze, or snooze duration values
		// that are set to 0 in alarms.
		if (!sharedPreferences.eventFixZeroAutoDismissAndSnooze)
		{
			sharedPreferences.runEventFixZeroAutoDismissAndSnooze(
				allAlarms,
				onAlarmChanged = { alarm ->

					// Update the database and reschedule the alarm
					alarmDao.update(alarm)
					NacScheduler.update(context, alarm)

				})
		}

		// Save the next alarm
		sharedPreferences.saveNextAlarm(allAlarms)

		// App already installed so do not show onboarding screen
		sharedPreferences.shouldShowOnboardingScreen = false

		// Refresh widgets
		refreshAllWidgets(context)

	}

}