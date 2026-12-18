package com.nfcalarmclock.alarm.activealarm

import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.PendingIntent
import android.content.Context
import android.os.Build
import androidx.annotation.OptIn
import androidx.annotation.RequiresApi
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.media3.common.util.UnstableApi
import com.nfcalarmclock.R
import com.nfcalarmclock.alarm.db.NacAlarm
import com.nfcalarmclock.nfc.NacNfc
import com.nfcalarmclock.shared.NacSharedPreferences
import com.nfcalarmclock.stayup.StayUpAsk
import com.nfcalarmclock.view.notification.NacBaseNotificationBuilder

/**
 * Active alarm notification.
 *
 * Up for Good 0.4.0: it says what stops this ring, and nothing that is the
 * person's own words (the alarm's name, the plan).
 *
 * @param context Context.
 * @param alarm Alarm.
 * @param asks Up for Good 0.4.0: What this ring asks for.
 */
@SuppressLint("FullScreenIntentPolicy")
class NacActiveAlarmNotification(
	context: Context,
	private val alarm: NacAlarm?,
	private val asks: StayUpAsk
) : NacBaseNotificationBuilder(context, CHANNEL_ID)
{

	/**
	 * @see NacBaseNotificationBuilder.id
	 */
	override val id: Int = 69

	/**
	 * @see NacBaseNotificationBuilder.channelName
	 */
	override val channelName: String = context.getString(R.string.ufg_channel_ringing)

	/**
	 * @see NacBaseNotificationBuilder.channelDescription
	 */
	override val channelDescription: String = context.getString(R.string.ufg_channel_ringing_what)

	/**
	 * @see NacBaseNotificationBuilder.channelImportance
	 */
	override val channelImportance: Int = NotificationManagerCompat.IMPORTANCE_HIGH

	/**
	 * @see NacBaseNotificationBuilder.priorityLevel
	 */
	override val priorityLevel: Int = NotificationCompat.PRIORITY_MAX

	/**
	 * @see NacBaseNotificationBuilder.group
	 */
	override val group: String = "NacNotiGroupActiveAlarm"

	/**
	 * Up for Good 0.4.0: the title, which tells a second ring from a first.
	 */
	private val contentTitle: String
		get() = context.getString(when (asks)
		{
			StayUpAsk.INSIDE_CODE, StayUpAsk.SENTENCE -> R.string.ufg_notification_ring_title
			StayUpAsk.OUTSIDE_CODE -> R.string.ufg_notification_ring_again_title
		})

	/**
	 * @see NacBaseNotificationBuilder.contentText
	 */
	override val contentText: String
		get() = context.getString(when (asks)
		{
			StayUpAsk.INSIDE_CODE -> R.string.ufg_notification_ring_inside
			StayUpAsk.SENTENCE -> R.string.ufg_notification_ring_sentence
			StayUpAsk.OUTSIDE_CODE -> R.string.ufg_notification_ring_outside
		})

	/**
	 * @see NacBaseNotificationBuilder.contentPendingIntent
	 */
	override val contentPendingIntent: PendingIntent
		@OptIn(UnstableApi::class)
		get()
		{
			val id = alarm?.id ?: 0
			val intent = NacActiveAlarmActivity.getStartIntent(context, alarm)

			// Determine the pending intent flags
			val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE

			// Return the pending intent for the activity
			return PendingIntent.getActivity(context, id.toInt(), intent, flags)
		}

	/**
	 * The pending intent to use when dismissing the alarm.
	 */
	private val dismissPendingIntent: PendingIntent
		@OptIn(UnstableApi::class)
		get()
		{
			// Create an intent to dismiss the active alarm service
			val intent = NacActiveAlarmService.getDismissIntent(context, alarm)

			// Determine the pending intent flags
			val flags = PendingIntent.FLAG_CANCEL_CURRENT or PendingIntent.FLAG_IMMUTABLE

			// Create the pending intent
			return PendingIntent.getService(context, 0, intent, flags)
		}

	/**
	 * The pending intent to use when snoozing.
	 */
	private val snoozePendingIntent: PendingIntent
		@OptIn(UnstableApi::class)
		get()
		{
			val intent = NacActiveAlarmService.getSnoozeIntent(context, alarm)

			// Determine the pending intent flags
			val flags = PendingIntent.FLAG_CANCEL_CURRENT or PendingIntent.FLAG_IMMUTABLE

			// Create the pending intent
			return PendingIntent.getService(context, 0, intent, flags)
		}

	/**
	 * Whether the alarm should use NFC or not.
	 */
	private val shouldUseNfc: Boolean
		get() = (alarm != null) && alarm.shouldUseNfc && NacSharedPreferences(context).shouldShowNfcButton

	/**
	 * Constructor.
	 */
	init
	{
		// Get shared preferences
		val sharedPreferences = NacSharedPreferences(context)

		// Create the channel
		setupChannel()

		// Build the notification
		// Note: Added the parentheses so that the custom addAction() can be called
		(this.setPriority(priorityLevel)
			.setCategory(category)
			.setGroup(group)
			.setContentTitle(contentTitle)
			.setContentText(contentText)
			.setContentIntent(contentPendingIntent)
			.setSmallIcon(smallIcon)
			.setTicker(channelName)
			.setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
			.setColor(ContextCompat.getColor(context, R.color.ufg_notification))
			.setAutoCancel(false)
			.setOngoing(true)
			.setShowWhen(true)
			.setSound(null) as NacBaseNotificationBuilder)
			.apply {
				// Up for Good: no snooze or dismiss buttons while the two codes are in use
				// (0.2.0: never, since the ringing screen is the only way to stop an alarm)
				val usesStayUp = true

				if (!usesStayUp)
				{
					addAction(R.drawable.snooze, R.string.action_alarm_snooze, snoozePendingIntent)
				}

				// Check if NFC does not need to be used to dismiss the alarm
				// Note: This evaluates to False on the emulator because the emulator
				// is unable to use NFC
				if (!usesStayUp && (!NacNfc.exists(context) || !shouldUseNfc))
				{
					// Add the dismiss button to the notification
					addAction(R.drawable.dismiss, R.string.action_alarm_dismiss, dismissPendingIntent)
				}

				// Check if battery saver option is disabled
				if (!sharedPreferences.shouldSaveBatteryInAlarmScreen)
				{
					setFullScreenIntent(contentPendingIntent, true)
				}

			}
	}

	/**
	 * @see NacBaseNotificationBuilder.createChannel
	 */
	@RequiresApi(Build.VERSION_CODES.O)
	override fun createChannel(): NotificationChannel
	{
		// Create the channel
		val channel = super.createChannel()

		// Setup the channel
		channel.setShowBadge(true)
		channel.enableLights(true)
		channel.enableVibration(false)
		channel.setSound(null, null)
		channel.setBypassDnd(true)

		return channel
	}

	companion object
	{

		/**
		 * Up for Good 0.4.0: upstream's own id, kept: a channel made anew would
		 * lose what the person set for it.
		 */
		const val CHANNEL_ID = "NacNotiChannelActiveAlarm"

	}

}