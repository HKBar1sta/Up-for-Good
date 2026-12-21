package com.nfcalarmclock

import android.app.Application
import android.os.Build
import com.nfcalarmclock.log.NacLog
import com.nfcalarmclock.shared.NacSharedPreferences
import com.nfcalarmclock.stayup.StayUp
import com.nfcalarmclock.stayup.UfgLook
import dagger.hilt.android.HiltAndroidApp

/**
 * NFC Alarm Clock application.
 */
@HiltAndroidApp
class NacNfcAlarmClockApplication : Application()
{

	/**
	 * Application is created.
	 */
	override fun onCreate()
	{
		// Super
		super.onCreate()

		// Move the shared preference to device protected storage
		NacSharedPreferences.moveToDeviceProtectedStorage(this)

		// Create shared preferences
		val sharedPreferences = NacSharedPreferences(this)

		// Initialize logger
		NacLog.init(this, sharedPreferences)
		NacLog.i("Starting app v${BuildConfig.VERSION_NAME} (Android API ${Build.VERSION.SDK_INT})")

		// Up for Good 0.4.0: the app sends three kinds of notification and no other
		StayUp.deleteUnusedChannels(this)

		// Up for Good 0.5.0: the look chosen on Settings, in force before any
		// screen is made, also in a process an alarm starts before the first
		// unlock. It never stops the start
		UfgLook.atStart(this)
	}

}