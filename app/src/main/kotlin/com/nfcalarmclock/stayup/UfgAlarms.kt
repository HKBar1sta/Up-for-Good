/*
 * Up for Good: what the simplified screens do to an alarm.
 * Added in 2026 to a fork of NFC Alarm Clock. GPL-3.0-or-later.
 */
package com.nfcalarmclock.stayup

import android.content.Context
import android.media.RingtoneManager
import android.net.Uri
import androidx.core.net.toUri
import com.nfcalarmclock.R
import com.nfcalarmclock.alarm.NacAlarmRepository
import com.nfcalarmclock.alarm.db.NacAlarm
import com.nfcalarmclock.log.NacLog
import com.nfcalarmclock.shared.NacSharedPreferences
import com.nfcalarmclock.system.NacCalendar
import com.nfcalarmclock.system.NacCalendar.Day
import com.nfcalarmclock.system.getDeviceProtectedStorageContext
import com.nfcalarmclock.system.scheduler.NacScheduler
import com.nfcalarmclock.system.media.NacMedia
import com.nfcalarmclock.system.media.buildLocalMediaPath
import com.nfcalarmclock.system.media.isMediaDirectory
import com.nfcalarmclock.system.media.copyMediaToDeviceEncryptedStorage
import com.nfcalarmclock.system.media.getMediaArtist
import com.nfcalarmclock.system.media.getMediaTitle
import java.io.File
import java.text.DateFormatSymbols
import java.util.Calendar
import java.util.EnumSet
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

object UfgAlarms
{

	/** How long an alarm rings if nobody answers it. */
	const val AUTO_STOP_SECONDS = 900

	/**
	 * Switch off every inherited option that the screens no longer show, so
	 * that nothing hidden can skip, snooze, silence or delete an alarm.
	 *
	 * An alarm rings weekly on its days, or once if it has none. It still
	 * stops by itself after its auto-dismiss time if nobody answers.
	 *
	 * @return Whether anything was changed.
	 */
	fun normalise(alarm: NacAlarm): Boolean
	{
		val before = signature(alarm)

		// An alarm that repeated without days of the week (every so many days)
		// becomes an alarm for every day, not one that rings once
		if (alarm.shouldRepeat && alarm.days.isEmpty())
		{
			alarm.days = java.util.EnumSet.allOf(Day::class.java)
		}

		alarm.shouldRepeat = alarm.days.isNotEmpty()
		alarm.repeatFrequency = 1
		alarm.repeatFrequencyUnits = 4

		// The date of an alarm set for one day is kept until the alarm is
		// edited: clearing it here would move that alarm to today or tomorrow
		alarm.excludeStartDateTime = ""
		alarm.excludeEndDateTime = ""
		alarm.shouldSkipNextAlarm = false

		alarm.shouldUseNfc = false
		alarm.nfcTagId = ""
		alarm.shouldUseNfcTagDismissOrder = false
		alarm.currentNfcTagsNeededToDismiss = ""

		alarm.shouldUseFlashlight = false
		alarm.shouldSayCurrentTime = false
		alarm.shouldSayName = false
		alarm.shouldUseTtsForReminder = false

		alarm.shouldAutoSnooze = false
		alarm.maxSnooze = 0
		alarm.shouldEasySnooze = false
		alarm.shouldVolumeSnooze = false
		alarm.shouldVolumeDismiss = false
		alarm.canDismissEarly = false
		alarm.shouldShowDismissEarlyNotification = false
		alarm.shouldShowReminder = false
		alarm.shouldDeleteAfterDismissed = false

		alarm.timeOfDismissEarlyAlarm = 0

		// A volume that creeps up from nothing, or is held down, could keep an
		// alarm silent until it stops by itself
		alarm.shouldGraduallyIncreaseVolume = false
		alarm.shouldRestrictVolume = false

		// Sound goes out the ordinary way and vibration is the ordinary one
		alarm.shouldPlayAudioThroughSpeakersAndBluetooth = false
		alarm.shouldVibratePattern = false

		// Unanswered, an alarm rings for a quarter of an hour: never less, so a
		// short time left over from an earlier version cannot end it early
		alarm.shouldAutoDismiss = true
		alarm.autoDismissTime = AUTO_STOP_SECONDS

		if (alarm.volume <= 0)
		{
			alarm.volume = 75
		}

		return before != signature(alarm)
	}

	/**
	 * A new alarm, not stored yet: at this time on these days, vibrating, with
	 * the phone's own alarm tone. The editor starts one at 07:00 on working
	 * days; the first-run guide at 6:30 (0.4.0: taken out of the editor, so
	 * that the two make an alarm the same way).
	 */
	suspend fun newAlarm(context: Context, hour: Int, minute: Int, days: EnumSet<Day>): NacAlarm
	{
		val alarm = NacAlarm.build(NacSharedPreferences(context))

		alarm.name = ""
		alarm.minute = minute
		alarm.hour = hour
		alarm.days = days
		alarm.shouldVibrate = true

		// With no day chosen it rings once: the default preference would
		// otherwise make it repeat, and normalise would then give it every day
		alarm.shouldRepeat = days.isNotEmpty()
		normalise(alarm)

		// An alarm with no sound would ring silently
		if (alarm.mediaPath.isEmpty())
		{
			withContext(Dispatchers.IO) {
				defaultSound(context)?.let {
					setSound(context, alarm, it)
				}
			}
		}

		return alarm
	}

	/**
	 * What saving does to an alarm before it is stored, new or changed: it
	 * starts afresh from the time it is given, rings once with no day chosen,
	 * has every hidden option switched off, and at least vibrates without a
	 * sound.
	 */
	fun startAfresh(alarm: NacAlarm)
	{
		alarm.date = ""
		alarm.snoozeCount = 0
		alarm.nextAlarmTimeMillis = 0
		alarm.timeActive = 0
		alarm.timeOfDismissEarlyAlarm = 0

		// With no day chosen it rings once, whatever it did before
		alarm.shouldRepeat = alarm.days.isNotEmpty()
		normalise(alarm)

		// Without a sound the alarm at least vibrates
		if (!hasSound(alarm))
		{
			alarm.shouldVibrate = true
		}
	}

	/**
	 * Store a new alarm, switched on, and only then schedule it: it has no ID
	 * until it is in the database. Its window is this many minutes, and what an
	 * alarm needs is asked for again on the main screen. The editor's "Save"
	 * and the first-run guide's "Set this alarm" both come this way (0.4.0).
	 *
	 * @return Whether it was stored (and so scheduled).
	 */
	suspend fun addNew(context: Context, repository: NacAlarmRepository, store: StayUpStore, alarm: NacAlarm,
		minutes: Int): Boolean
	{
		alarm.isEnabled = true
		startAfresh(alarm)

		val ok = withContext(NonCancellable) {
			val rowId = repository.insert(alarm)

			if ((rowId > 0) && (alarm.id == 0L))
			{
				alarm.id = rowId
			}

			alarm.id > 0
		}

		if (ok)
		{
			store.setMinutesFor(alarm.id, minutes)
			store.clearNoticesPutAway()
			NacScheduler.update(context, alarm)
		}

		return ok
	}

	/**
	 * Clear what an earlier ring left behind on an alarm that is not ringing:
	 * a snooze (there is no snooze any more), the time it has rung for (which
	 * would be taken off the quarter of an hour it may ring), and a date that
	 * has gone by.
	 *
	 * @return Whether anything was changed.
	 */
	fun reset(alarm: NacAlarm, now: Long = System.currentTimeMillis()): Boolean
	{
		var changed = false

		if ((alarm.nextAlarmTimeMillis != 0L) || (alarm.snoozeCount != 0) || (alarm.timeActive != 0L))
		{
			alarm.nextAlarmTimeMillis = 0
			alarm.snoozeCount = 0
			alarm.timeActive = 0
			changed = true
		}

		if (alarm.date.isNotEmpty())
		{
			val next = try
			{
				NacCalendar.getNextAlarmDay(alarm, ignoreSkip = true)?.timeInMillis
			}
			catch (_: Exception)
			{
				null
			}

			// With a margin: an alarm that is due this very minute keeps its date
			if (alarm.days.isNotEmpty() || (next == null) || (next < now - 10 * 60_000L))
			{
				alarm.date = ""
				changed = true
			}
		}

		return changed
	}

	private fun signature(a: NacAlarm): String
	{
		return listOf(a.days, a.shouldRepeat, a.repeatFrequency, a.repeatFrequencyUnits, a.date,
			a.excludeStartDateTime, a.excludeEndDateTime, a.shouldSkipNextAlarm, a.shouldUseNfc,
			a.nfcTagId, a.shouldUseNfcTagDismissOrder, a.currentNfcTagsNeededToDismiss,
			a.shouldUseFlashlight, a.shouldSayCurrentTime, a.shouldSayName,
			a.shouldUseTtsForReminder, a.shouldAutoSnooze, a.maxSnooze, a.shouldEasySnooze,
			a.shouldVolumeSnooze, a.shouldVolumeDismiss, a.canDismissEarly,
			a.shouldShowDismissEarlyNotification, a.shouldShowReminder,
			a.shouldDeleteAfterDismissed, a.shouldAutoDismiss, a.autoDismissTime, a.volume,
			a.timeOfDismissEarlyAlarm, a.shouldGraduallyIncreaseVolume, a.shouldRestrictVolume,
			a.shouldPlayAudioThroughSpeakersAndBluetooth, a.shouldVibratePattern)
			.joinToString("|")
	}

	/**
	 * The days of the week, starting with the first day of the week here.
	 */
	fun weekOrder(): List<Day>
	{
		val first = Calendar.getInstance().firstDayOfWeek
		val all = listOf(Day.SUNDAY, Day.MONDAY, Day.TUESDAY, Day.WEDNESDAY, Day.THURSDAY,
			Day.FRIDAY, Day.SATURDAY)

		return (0 until 7).map { all[(first - 1 + it) % 7] }
	}

	/**
	 * The week from Monday, for days said in words ("Sat and Sun", "Mon to
	 * Fri"): there a weekend stays together whatever day the phone's week
	 * starts on. The day keys of an alarm's page keep [weekOrder].
	 */
	fun weekFromMonday(): List<Day>
	{
		return listOf(Day.MONDAY, Day.TUESDAY, Day.WEDNESDAY, Day.THURSDAY, Day.FRIDAY,
			Day.SATURDAY, Day.SUNDAY)
	}

	/**
	 * The short name of a day ("Mon").
	 */
	fun shortName(day: Day): String
	{
		val names = DateFormatSymbols.getInstance().shortWeekdays
		val index = listOf(Day.SUNDAY, Day.MONDAY, Day.TUESDAY, Day.WEDNESDAY, Day.THURSDAY,
			Day.FRIDAY, Day.SATURDAY).indexOf(day) + 1

		return names[index].trimEnd('.')
	}

	/**
	 * The phone's own alarm tone, or failing that any ringtone it has.
	 */
	fun defaultSound(context: Context): Uri?
	{
		try
		{
			RingtoneManager.getActualDefaultRingtoneUri(context, RingtoneManager.TYPE_ALARM)?.let { return it }
		}
		catch (e: Exception)
		{
			NacLog.w("Up for Good: no default alarm tone: $e")
		}

		return try
		{
			NacMedia.getRingtones(context).values.firstOrNull { it.isNotEmpty() }?.toUri()
		}
		catch (_: Exception)
		{
			null
		}
	}

	/**
	 * Give an alarm a sound, the way the ringtone picker of NFC Alarm Clock
	 * did: remember what it is called, and copy it to where it can be read
	 * before the phone is first unlocked after a restart.
	 *
	 * Call this off the main thread.
	 *
	 * @return Whether the copy is in place.
	 */
	fun setSound(context: Context, alarm: NacAlarm, uri: Uri): Boolean
	{
		val deviceContext = getDeviceProtectedStorageContext(context)
		var title = ""

		try
		{
			title = uri.getMediaTitle(deviceContext, "")
		}
		catch (_: Exception)
		{
		}

		if (title.isBlank())
		{
			title = try
			{
				RingtoneManager.getRingtone(context, uri)?.getTitle(context) ?: ""
			}
			catch (_: Exception)
			{
				""
			}
		}

		// The title becomes a file name
		title = title.replace(Regex("[/\\\\\\u0000]"), " ").trim().ifEmpty { "alarm tone" }.take(80)

		val artist = try
		{
			uri.getMediaArtist(deviceContext).replace(Regex("[/\\\\\\u0000]"), " ").trim().take(60)
		}
		catch (_: Exception)
		{
			""
		}

		val localPath = buildLocalMediaPath(deviceContext, artist, title, NacMedia.TYPE_RINGTONE)

		try
		{
			copyMediaToDeviceEncryptedStorage(context, uri.toString(), artist, title, NacMedia.TYPE_RINGTONE)
		}
		catch (e: Exception)
		{
			NacLog.w("Up for Good: could not copy the alarm tone: $e")
		}

		// A sound the app cannot read is not taken: the alarm keeps what it had
		if (!isReadable(localPath))
		{
			return false
		}

		alarm.mediaPath = uri.toString()
		alarm.mediaArtist = artist
		alarm.mediaTitle = title
		alarm.mediaType = NacMedia.TYPE_RINGTONE
		alarm.localMediaPath = localPath
		alarm.shouldShuffleMedia = false
		alarm.shouldRecursivelyPlayMedia = false

		return true
	}

	/**
	 * Give [into] the sound that [setSound] gave [from] (0.5.0, gate 3): the
	 * same fields, so that the sound found off the main thread can be put on
	 * the row as it is now.
	 *
	 * @return Whether anything changed.
	 */
	fun takeSound(from: NacAlarm, into: NacAlarm): Boolean
	{
		if ((into.mediaPath == from.mediaPath) && (into.mediaArtist == from.mediaArtist)
			&& (into.mediaTitle == from.mediaTitle) && (into.mediaType == from.mediaType)
			&& (into.localMediaPath == from.localMediaPath) && (into.shouldShuffleMedia == from.shouldShuffleMedia)
			&& (into.shouldRecursivelyPlayMedia == from.shouldRecursivelyPlayMedia))
		{
			return false
		}

		into.mediaPath = from.mediaPath
		into.mediaArtist = from.mediaArtist
		into.mediaTitle = from.mediaTitle
		into.mediaType = from.mediaType
		into.localMediaPath = from.localMediaPath
		into.shouldShuffleMedia = from.shouldShuffleMedia
		into.shouldRecursivelyPlayMedia = from.shouldRecursivelyPlayMedia

		return true
	}

	/**
	 * The main screen's upkeep of one alarm, as read (0.5.0, gate 3, finding
	 * 1): whether it needs the phone's tone is worked out off the main thread;
	 * then the row as it is now is tidied in one transaction
	 * ([UfgAlarmRows.upkeep]), and only a row written is scheduled, as written.
	 *
	 * @return The row as written and scheduled, or null if nothing was written.
	 */
	suspend fun upkeep(context: Context, read: NacAlarm, now: Long): NacAlarm?
	{
		if (read.isActive)
		{
			return null
		}

		val sound = if (withContext(Dispatchers.IO) { ensureSound(context, read) }) read else null

		// The write and its schedule finish together, also once the screen goes
		return withContext(NonCancellable) {
			val written = UfgAlarmRows.upkeep(context, read.id, sound, now)

			if (written != null)
			{
				NacLog.i("Up for Good: switched off hidden options of alarm ${written.id}")
				NacScheduler.update(context, written)
			}

			written
		}
	}

	private fun isReadable(path: String): Boolean
	{
		if (path.isEmpty())
		{
			return false
		}

		val copy = File(path)

		return copy.isFile && (copy.length() > 0)
	}

	/**
	 * Whether the alarm has a sound that will play: its own copy of one tone.
	 * A folder of music, or a tone that was never copied, can no longer be
	 * read since the app gave up its access to the phone's audio files.
	 */
	fun hasSound(alarm: NacAlarm): Boolean
	{
		return alarm.mediaPath.isNotEmpty() && !alarm.mediaType.isMediaDirectory()
			&& isReadable(alarm.localMediaPath)
	}

	/**
	 * Give an alarm without a playable sound the phone's alarm tone.
	 *
	 * Call this off the main thread.
	 *
	 * @return Whether the alarm was changed.
	 */
	fun ensureSound(context: Context, alarm: NacAlarm): Boolean
	{
		if (hasSound(alarm))
		{
			return false
		}

		val uri = defaultSound(context) ?: return false

		return setSound(context, alarm, uri)
	}

}
