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

	init
	{
		// Version 0.1.0 had a switch for the two codes; now they are in use
		// whenever an outside code is paired. Someone who had paired codes and
		// then switched them off must not find them back in force, asking for a
		// code that may be gone: their codes are let go, once
		// (Not while a window is open: it is done the next time instead.)
		// One at a time: a second reader must not take a key that was just
		// removed for a switch that was off
		synchronized(LOCK)
		{
			if (prefs.contains(KEY_OLD_ENABLED) && (prefs.getLong(KEY_OPENED_AT, 0) == 0L))
			{
				val edit = prefs.edit()

				if (!prefs.getBoolean(KEY_OLD_ENABLED, false))
				{
					for (key in listOf(KEY_INSIDE, KEY_OUTSIDE, KEY_BACKUP))
					{
						edit.remove(key).remove(key + LABEL).remove(key + TEXT)
					}
				}

				edit.remove(KEY_OLD_ENABLED).commit()
			}
		}
	}

	/**
	 * The person's settings.
	 */
	var config: StayUpConfig
		get() = StayUpConfig(
			insideHash = text(KEY_INSIDE),
			outsideHash = text(KEY_OUTSIDE),
			backupHash = text(KEY_BACKUP),
			windowMinutes = StayUpLogic.clampMinutes(
				prefs.getInt(KEY_MINUTES, StayUpConfig.DEFAULT_WINDOW_MINUTES)),
			wantedThing = text(KEY_WANTED),
			firstStep = text(KEY_FIRST_STEP),
			insideLabel = text(KEY_INSIDE + LABEL),
			outsideLabel = text(KEY_OUTSIDE + LABEL),
			backupLabel = text(KEY_BACKUP + LABEL),
			insideText = text(KEY_INSIDE + TEXT),
			outsideText = text(KEY_OUTSIDE + TEXT),
			backupText = text(KEY_BACKUP + TEXT))
		set(value)
		{
			// commit() and not apply(): an alarm may read these from another
			// component straight away
			prefs.edit()
				.putString(KEY_INSIDE, value.insideHash)
				.putString(KEY_OUTSIDE, value.outsideHash)
				.putString(KEY_BACKUP, value.backupHash)
				.putInt(KEY_MINUTES, StayUpLogic.clampMinutes(value.windowMinutes))
				.putString(KEY_WANTED, value.wantedThing)
				.putString(KEY_FIRST_STEP, value.firstStep)
				.putString(KEY_INSIDE + LABEL, value.insideLabel)
				.putString(KEY_OUTSIDE + LABEL, value.outsideLabel)
				.putString(KEY_BACKUP + LABEL, value.backupLabel)
				.putString(KEY_INSIDE + TEXT, value.insideText)
				.putString(KEY_OUTSIDE + TEXT, value.outsideText)
				.putString(KEY_BACKUP + TEXT, value.backupText)
				.commit()
		}

	private fun text(key: String): String = prefs.getString(key, "") ?: ""

	/**
	 * How long the window stays open for one alarm; the app-wide length if the
	 * alarm has none of its own.
	 */
	fun minutesFor(alarmId: Long): Int
	{
		return StayUpLogic.clampMinutes(prefs.getInt(KEY_ALARM_MINUTES + alarmId, config.windowMinutes))
	}

	fun setMinutesFor(alarmId: Long, minutes: Int)
	{
		prefs.edit().putInt(KEY_ALARM_MINUTES + alarmId, StayUpLogic.clampMinutes(minutes)).commit()
	}

	fun clearMinutesFor(alarmId: Long)
	{
		prefs.edit().remove(KEY_ALARM_MINUTES + alarmId).commit()
	}

	/**
	 * A code that was made here and may have been printed, but is not paired
	 * yet: its text, and the size it was last printed at. "" if there is none.
	 */
	fun draft(slot: StayUpSlot): String = text(KEY_DRAFT + slot.name)

	fun setDraft(slot: StayUpSlot, text: String)
	{
		prefs.edit().putString(KEY_DRAFT + slot.name, text).commit()
	}

	/**
	 * How many minutes the alarm rings before typing may stand in for the
	 * inside code.
	 */
	var typingWaitMinutes: Int
		get() = StayUpLogic.clampTypingWait(
			prefs.getInt(KEY_TYPING_WAIT, StayUpLogic.DEFAULT_TYPING_WAIT_MINUTES))
		set(value)
		{
			prefs.edit().putInt(KEY_TYPING_WAIT, StayUpLogic.clampTypingWait(value)).commit()
		}

	/**
	 * When the inside code was last paired. Typed stops from before that say
	 * nothing about the code that is there now.
	 */
	var insidePairedAt: Long
		get() = prefs.getLong(KEY_INSIDE_PAIRED_AT, 0)
		set(value)
		{
			prefs.edit().putLong(KEY_INSIDE_PAIRED_AT, value).commit()
		}

	/**
	 * The open window. A window with openedAt = 0 means there is none.
	 */
	var window: StayUpWindow
		get() = StayUpWindow(
			openedAt = prefs.getLong(KEY_OPENED_AT, 0),
			deadline = prefs.getLong(KEY_DEADLINE, 0),
			alarmId = prefs.getLong(KEY_ALARM_ID, 0),
			typed = prefs.getBoolean(KEY_TYPED, false))
		set(value)
		{
			prefs.edit()
				.putBoolean(KEY_TYPED, value.typed)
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
		private const val LABEL = "_label"
		private const val TEXT = "_text"
		private const val KEY_ALARM_MINUTES = "alarm_minutes_"
		private const val KEY_DRAFT = "draft_"
		private val LOCK = Any()
		private const val KEY_OLD_ENABLED = "enabled"
		private const val KEY_INSIDE = "inside_hash"
		private const val KEY_OUTSIDE = "outside_hash"
		private const val KEY_BACKUP = "backup_hash"
		private const val KEY_MINUTES = "window_minutes"
		private const val KEY_WANTED = "wanted_thing"
		private const val KEY_FIRST_STEP = "first_step"
		private const val KEY_OPENED_AT = "window_opened_at"
		private const val KEY_DEADLINE = "window_deadline"
		private const val KEY_ALARM_ID = "window_alarm_id"
		private const val KEY_TYPED = "window_typed"
		private const val KEY_INSIDE_PAIRED_AT = "inside_paired_at"
		private const val KEY_TYPING_WAIT = "typing_wait_minutes"
	}

}
