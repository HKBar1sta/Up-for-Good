package com.nfcalarmclock.alarm.activealarm

import android.content.Context
import android.content.Intent
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.util.UnstableApi
import com.nfcalarmclock.alarm.NacAlarmRepository
import com.nfcalarmclock.alarm.db.NacAlarm
import com.nfcalarmclock.log.NacLog
import com.nfcalarmclock.stayup.StayUp
import com.nfcalarmclock.stayup.UfgAlarmRow
import com.nfcalarmclock.stayup.UfgAlarmRows
import com.nfcalarmclock.system.NacLifecycleService
import com.nfcalarmclock.system.addAlarm
import com.nfcalarmclock.system.getAlarm
import com.nfcalarmclock.system.scheduler.NacScheduler
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Dismiss an erroneously active alarm.
 *
 * I am not sure how this happens, but an alarm remains active when it should not, so the app
 * (previously) attempted to start the alarm activity. Normally, this would be fine if the
 * service was running, but in this case, the service would not be running.
 *
 * Now, a check is run to ensure the service is running, and if a connection is not made, then
 * this service is started to dismiss the alarm.
 */
@AndroidEntryPoint
class NacDismissErroneousActiveAlarmService
	: NacLifecycleService()
{

	/**
	 * Alarm repository.
	 */
	@Inject
	lateinit var alarmRepository: NacAlarmRepository

	/**
	 * Called when the service is started.
	 */
	@UnstableApi
	override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int
	{
		// Super
		super.onStartCommand(intent, flags, startId)

		// Attempt to get the alarm from the intent
		val alarm = intent?.getAlarm()

		lifecycleScope.launch {

			// Up for Good 0.4.0: not while the alarm service has a ring in
			// hand, or is handing on to an alarm a ring displaced: that alarm
			// is marked as ringing so that it rings again, and is not left
			// ringing in error. The main screen starts this again later (gate 3)
			if (StayUp.isRinging || StayUp.ringServiceUp)
			{
				NacLog.i("Up for Good: the alarm service is up. Alarm ${alarm?.id} is left as it is")
			}
			// Dismiss the active alarm
			// Up for Good 0.4.0: and set it again. Its ring died with the app,
			// so nothing set it when it was dismissed, and a repeating alarm
			// would stay on with nothing set. Only the intent's ID is used: its
			// alarm is the main screen's copy, which may be older than a
			// switch-off or an edit. The row is dismissed as it stands, if it
			// is still marked as ringing, and that row is set. Not if the row
			// is gone; one switched off is not set (gate 3)
			else if (alarm != null)
			{
				val service = this@NacDismissErroneousActiveAlarmService

				when (val found = UfgAlarmRows.dismissRow(service, alarm.id, onlyIfActive = true))
				{
					is UfgAlarmRow.Found -> NacScheduler.update(service, found.alarm)

					UfgAlarmRow.Gone -> NacLog.i("Up for Good: alarm ${alarm.id} left ringing is gone. Nothing to set")

					// Nothing written or set: the main screen starts this again
					UfgAlarmRow.Unread -> NacLog.w("Up for Good: alarm ${alarm.id} left ringing could not be read")
				}
			}

			// Stop the service
			super.stopSelf()

		}

		return START_NOT_STICKY
	}

	companion object
	{

		/**
		 * Start the foreground service.
		 */
		fun startService(context: Context, alarm: NacAlarm?)
		{
			val intent = Intent(Intent.ACTION_DEFAULT, null, context, NacDismissErroneousActiveAlarmService::class.java)
				.addAlarm(alarm)

			context.startService(intent)
		}

	}

}