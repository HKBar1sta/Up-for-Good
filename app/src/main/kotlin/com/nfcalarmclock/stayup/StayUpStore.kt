/*
 * Up for Good: the two-code "stay-up window".
 * Added in 2026 to a fork of NFC Alarm Clock. GPL-3.0-or-later.
 */
package com.nfcalarmclock.stayup

import android.content.Context
import android.content.SharedPreferences
import java.io.File

/**
 * Where the settings, the open window and the diary are kept.
 *
 * Everything is in device-protected storage so that it can be read after a
 * restart, before the phone is first unlocked. Nothing leaves the phone.
 */
class StayUpStore(context: Context)
{

	private val deviceContext: Context = context.applicationContext.createDeviceProtectedStorageContext()

	private val prefs: SharedPreferences = deviceContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

	private val diaryFile: File = File(deviceContext.filesDir, DIARY_FILE)

	/**
	 * The person's settings.
	 */
	var config: StayUpConfig
		get() = StayUpConfig(
			enabled = prefs.getBoolean(KEY_ENABLED, false),
			insideHash = prefs.getString(KEY_INSIDE, "") ?: "",
			outsideHash = prefs.getString(KEY_OUTSIDE, "") ?: "",
			backupHash = prefs.getString(KEY_BACKUP, "") ?: "",
			windowMinutes = StayUpLogic.clampMinutes(
				prefs.getInt(KEY_MINUTES, StayUpConfig.DEFAULT_WINDOW_MINUTES)),
			wantedThing = prefs.getString(KEY_WANTED, "") ?: "",
			firstStep = prefs.getString(KEY_FIRST_STEP, "") ?: "")
		set(value)
		{
			// commit() and not apply(): an alarm may read these from another
			// component straight away
			prefs.edit()
				.putBoolean(KEY_ENABLED, value.enabled)
				.putString(KEY_INSIDE, value.insideHash)
				.putString(KEY_OUTSIDE, value.outsideHash)
				.putString(KEY_BACKUP, value.backupHash)
				.putInt(KEY_MINUTES, StayUpLogic.clampMinutes(value.windowMinutes))
				.putString(KEY_WANTED, value.wantedThing)
				.putString(KEY_FIRST_STEP, value.firstStep)
				.commit()
		}

	/**
	 * The open window. A window with openedAt = 0 means there is none.
	 */
	var window: StayUpWindow
		get() = StayUpWindow(
			openedAt = prefs.getLong(KEY_OPENED_AT, 0),
			deadline = prefs.getLong(KEY_DEADLINE, 0),
			alarmId = prefs.getLong(KEY_ALARM_ID, 0))
		set(value)
		{
			prefs.edit()
				.putLong(KEY_OPENED_AT, value.openedAt)
				.putLong(KEY_DEADLINE, value.deadline)
				.putLong(KEY_ALARM_ID, value.alarmId)
				.commit()
		}

	/**
	 * Add a line to the diary.
	 */
	@Synchronized
	fun addEntry(entry: StayUpEntry)
	{
		try
		{
			diaryFile.appendText(entry.toLine() + "\n")
		}
		catch (_: Exception)
		{
			// The diary must never be able to break the alarm
		}
	}

	/**
	 * The diary, newest first.
	 */
	@Synchronized
	fun entries(): List<StayUpEntry>
	{
		return try
		{
			if (!diaryFile.exists())
			{
				emptyList()
			}
			else
			{
				diaryFile.readLines().mapNotNull { StayUpEntry.fromLine(it) }.reversed()
			}
		}
		catch (_: Exception)
		{
			emptyList()
		}
	}

	companion object
	{
		private const val FILE = "up_for_good"
		private const val DIARY_FILE = "up_for_good_diary.tsv"
		private const val KEY_ENABLED = "enabled"
		private const val KEY_INSIDE = "inside_hash"
		private const val KEY_OUTSIDE = "outside_hash"
		private const val KEY_BACKUP = "backup_hash"
		private const val KEY_MINUTES = "window_minutes"
		private const val KEY_WANTED = "wanted_thing"
		private const val KEY_FIRST_STEP = "first_step"
		private const val KEY_OPENED_AT = "window_opened_at"
		private const val KEY_DEADLINE = "window_deadline"
		private const val KEY_ALARM_ID = "window_alarm_id"
	}

}
