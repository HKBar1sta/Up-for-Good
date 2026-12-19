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
	 * The notices on the main screen put away with "Not now" (0.4.0).
	 */
	var noticesPutAway: Set<UfgNoticeKind>
		// Read into a set of its own: the one SharedPreferences returns is live
		// and must never be handed on or changed
		get() = UfgMainLogic.noticeKinds(prefs.getStringSet(KEY_NOTICES_PUT_AWAY, null).orEmpty())
		set(value)
		{
			prefs.edit().putStringSet(KEY_NOTICES_PUT_AWAY, value.map { it.name }.toSet()).commit()
		}

	/**
	 * A kind seen allowed is put away no longer: if it is lost again later, its
	 * notice stands in full.
	 *
	 * @return The kinds still put away.
	 */
	fun keepNoticesPutAway(notAllowed: List<UfgNoticeKind>): Set<UfgNoticeKind>
	{
		synchronized(LOCK)
		{
			val before = noticesPutAway
			val kept = before.intersect(notAllowed.toSet())

			if (kept != before)
			{
				noticesPutAway = kept
			}

			return kept
		}
	}

	/**
	 * An alarm has been saved or switched on: what it needs is asked for again.
	 */
	fun clearNoticesPutAway()
	{
		prefs.edit().remove(KEY_NOTICES_PUT_AWAY).commit()
	}

	/**
	 * Android's question about notifications has been put once from the main
	 * screen (0.4.0), whatever the answer was.
	 */
	var notificationsAsked: Boolean
		get() = prefs.getBoolean(KEY_NOTIFICATIONS_ASKED, false)
		set(value)
		{
			prefs.edit().putBoolean(KEY_NOTIFICATIONS_ASKED, value).commit()
		}

	/**
	 * The phone refused an exact alarm, so something that should be set is not
	 * (0.4.0). Cleared only by UfgExactAlarms, once everything is set again.
	 */
	var exactAlarmsRefused: Boolean
		get() = prefs.getBoolean(KEY_EXACT_REFUSED, false)
		set(value)
		{
			prefs.edit().putBoolean(KEY_EXACT_REFUSED, value).commit()
		}

	/**
	 * The first-run guide has been shown, from the main screen or from About
	 * (0.4.0): the main screen does not open it again by itself.
	 */
	var guideDone: Boolean
		get() = prefs.getBoolean(KEY_GUIDE_DONE, false)
		set(value)
		{
			prefs.edit().putBoolean(KEY_GUIDE_DONE, value).commit()
		}

	/**
	 * Whether the diary holds anything (0.4.0, for the first-run guide). Read
	 * from the file's length, so that a line that cannot be read counts too.
	 */
	val hasDiary: Boolean
		get() = synchronized(LOCK) { diaryFile.length() > 0 }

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
	 * Call [changed] on the main thread each time a window opens or closes,
	 * until [stopWatching] (0.4.0, part B: the main screen draws again what
	 * can be changed). The listener returned must be kept by the caller:
	 * SharedPreferences holds it only weakly.
	 */
	fun watchWindow(changed: () -> Unit): SharedPreferences.OnSharedPreferenceChangeListener
	{
		val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
			if (key == KEY_OPENED_AT)
			{
				changed()
			}
		}

		prefs.registerOnSharedPreferenceChangeListener(listener)
		return listener
	}

	fun stopWatching(listener: SharedPreferences.OnSharedPreferenceChangeListener)
	{
		prefs.unregisterOnSharedPreferenceChangeListener(listener)
	}

	/**
	 * Run a read-check-write as one step. StayUpStore objects are made afresh
	 * by every caller, so the lock is one for the whole process.
	 */
	fun <T> withLock(block: () -> T): T = synchronized(LOCK) { block() }

	/**
	 * Add a line to the diary.
	 */
	fun addEntry(entry: StayUpEntry)
	{
		synchronized(LOCK)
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
	}

	/**
	 * The diary, newest first.
	 */
	fun entries(): List<StayUpEntry>
	{
		synchronized(LOCK)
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
	}

	// ------------------------------------------------------------ habits
	//
	// Nothing here may throw: habit work runs on the path that stops an
	// alarm and closes a window. A failure reads as "no habits", "no list".

	/**
	 * The morning habits, in order.
	 */
	val habits: List<Habit>
		get() = try
		{
			StayUpHabitLogic.decodeHabits(prefs.getString(KEY_HABITS, ""))
		}
		catch (_: Exception)
		{
			emptyList()
		}

	/**
	 * Change the habits as one step.
	 *
	 * @return null if the change was made, or why it was not.
	 */
	fun changeHabits(change: (List<Habit>) -> HabitResult): HabitRefusal?
	{
		synchronized(LOCK)
		{
			return try
			{
				val result = change(habits)

				if (result.isOk)
				{
					prefs.edit().putString(KEY_HABITS, StayUpHabitLogic.encodeHabits(result.habits)).commit()
				}

				result.refusal
			}
			catch (_: Exception)
			{
				HabitRefusal.NOT_FOUND
			}
		}
	}

	/**
	 * Add a habit with a new number of its own.
	 *
	 * @return null if it was added, or why not.
	 */
	fun addHabit(name: String): HabitRefusal?
	{
		synchronized(LOCK)
		{
			return try
			{
				val id = maxOf(prefs.getLong(KEY_HABIT_NEXT_ID, 1), (habits.maxOfOrNull { it.id } ?: 0) + 1)
				val refusal = changeHabits { StayUpHabitLogic.add(it, name, id) }

				if (refusal == null)
				{
					prefs.edit().putLong(KEY_HABIT_NEXT_ID, id + 1).commit()
				}

				refusal
			}
			catch (_: Exception)
			{
				HabitRefusal.NOT_FOUND
			}
		}
	}

	/**
	 * Remove a habit, and the code made for it that was not paired yet.
	 *
	 * @return The habit as it was removed, its place and its draft, copied in
	 *         the same step as the removal, for "Undo"; null if there was no
	 *         such habit.
	 */
	fun removeHabit(id: Long): RemovedHabit?
	{
		synchronized(LOCK)
		{
			val before = habits
			val index = before.indexOfFirst { it.id == id }
			val draft = habitDraft(id)

			// The list and the draft in one write, so that neither is left
			// without the other
			val stored = try
			{
				val result = StayUpHabitLogic.remove(before, id)

				result.isOk && prefs.edit()
					.putString(KEY_HABITS, StayUpHabitLogic.encodeHabits(result.habits))
					.remove(KEY_DRAFT_HABIT + id)
					.commit()
			}
			catch (_: Exception)
			{
				false
			}

			return if (stored && (index >= 0)) RemovedHabit(before[index], index, draft) else null
		}
	}

	/**
	 * "Undo" after removing a habit: the habit back into the list as it is
	 * now, and its draft with it. The stored morning list is not changed.
	 *
	 * @return null if it went back, or why not.
	 */
	fun restoreHabit(removed: RemovedHabit): StayUpUndoRefusal?
	{
		synchronized(LOCK)
		{
			val result = StayUpHabitLogic.restore(habits, removed, config, morning)

			if (result.refusal != null)
			{
				return result.refusal
			}

			// The list and the draft in one write
			val edit = prefs.edit().putString(KEY_HABITS, StayUpHabitLogic.encodeHabits(result.habits))
			val key = KEY_DRAFT_HABIT + removed.habit.id

			if (removed.draft.isEmpty()) edit.remove(key) else edit.putString(key, removed.draft)

			return if (edit.commit()) null else StayUpUndoRefusal.NOT_STORED
		}
	}

	/**
	 * "Undo" after "Tick by hand" let a habit's code go: the code back, if
	 * nothing has taken its place. The stored morning list is not changed.
	 *
	 * @return null if it went back, or why not.
	 */
	fun restoreHabitCode(removed: RemovedHabitCode): StayUpUndoRefusal?
	{
		synchronized(LOCK)
		{
			val result = StayUpHabitLogic.restoreCode(habits, removed, habitDraft(removed.habitId), config, morning)

			if (result.refusal == null)
			{
				prefs.edit().putString(KEY_HABITS, StayUpHabitLogic.encodeHabits(result.habits)).commit()
			}

			return result.refusal
		}
	}

	/**
	 * A code made for a habit that may have been printed but is not paired
	 * yet, or "".
	 */
	fun habitDraft(id: Long): String = try
	{
		text(KEY_DRAFT_HABIT + id)
	}
	catch (_: Exception)
	{
		""
	}

	fun setHabitDraft(id: Long, text: String)
	{
		try
		{
			if (text.isEmpty())
			{
				prefs.edit().remove(KEY_DRAFT_HABIT + id).commit()
			}
			else
			{
				prefs.edit().putString(KEY_DRAFT_HABIT + id, text).commit()
			}
		}
		catch (_: Exception)
		{
		}
	}

	/**
	 * How long the morning list stays after the window closed.
	 */
	var morningMinutes: Int
		get() = try
		{
			StayUpHabitLogic.clampMorningMinutes(
				prefs.getInt(KEY_MORNING_MINUTES, StayUpHabitLogic.DEFAULT_MORNING_MINUTES))
		}
		catch (_: Exception)
		{
			StayUpHabitLogic.DEFAULT_MORNING_MINUTES
		}
		set(value)
		{
			try
			{
				prefs.edit().putInt(KEY_MORNING_MINUTES, StayUpHabitLogic.clampMorningMinutes(value)).commit()
			}
			catch (_: Exception)
			{
			}
		}

	/**
	 * The stored morning list, open or not yet settled, or null. While a list
	 * is open its ticks are kept here and nowhere else.
	 */
	val morning: MorningList?
		get() = try
		{
			StayUpHabitLogic.decodeMorning(prefs.getString(KEY_MORNING, ""))
		}
		catch (_: Exception)
		{
			null
		}

	/**
	 * The stored list if it is open now, or null.
	 */
	fun openMorning(now: Long = System.currentTimeMillis()): MorningList?
	{
		return morning?.takeIf { StayUpHabitLogic.isOpen(it, now) }
	}

	/**
	 * Change the stored list as one step. The change sees what is stored now
	 * and returns the new list, or null to leave it as it is.
	 *
	 * @return The list as stored afterwards if it changed, or null.
	 */
	fun changeMorning(change: (MorningList?) -> MorningList?): MorningList?
	{
		synchronized(LOCK)
		{
			return try
			{
				val changed = change(morning) ?: return null

				if (prefs.edit().putString(KEY_MORNING, StayUpHabitLogic.encodeMorning(changed)).commit())
					changed else null
			}
			catch (_: Exception)
			{
				null
			}
		}
	}

	/**
	 * A list that has ended (finished, or its time is up) is written to the
	 * habits diary, if anything was ticked, and then let go.
	 *
	 * @param force Settle the stored list even if it is still open: a new
	 *              list is about to take its place.
	 */
	fun settleMorning(now: Long = System.currentTimeMillis(), force: Boolean = false)
	{
		synchronized(LOCK)
		{
			try
			{
				val stored = prefs.getString(KEY_MORNING, "") ?: ""

				if (stored.isEmpty())
				{
					return
				}

				val list = StayUpHabitLogic.decodeMorning(stored)

				if ((list != null) && !force && !StayUpHabitLogic.hasEnded(list, now))
				{
					return
				}

				// Written first and let go second: if the app stops between the
				// two, the next settle writes the same list again, and the
				// reader keeps one line a list
				StayUpHabitLogic.lineOf(list)?.let {
					habitsFile.appendText(StayUpHabitLogic.encodeLine(it) + "\n")
				}

				prefs.edit().remove(KEY_MORNING).commit()
			}
			catch (_: Exception)
			{
			}
		}
	}

	/**
	 * The outside code closed the window: settle any earlier list, and store
	 * this morning's, if any habit is chosen.
	 *
	 * @return Whether a list was stored.
	 */
	fun startMorning(now: Long): Boolean
	{
		synchronized(LOCK)
		{
			return try
			{
				settleMorning(now, force = true)

				val list = StayUpHabitLogic.openMorning(habits, now, morningMinutes) ?: return false

				prefs.edit().putString(KEY_MORNING, StayUpHabitLogic.encodeMorning(list)).commit()
			}
			catch (_: Exception)
			{
				false
			}
		}
	}

	/**
	 * The habits diary: one line for each list that has ended with something
	 * ticked, one line a list: the last one written, which holds every tick.
	 */
	fun habitLines(): List<HabitLine>
	{
		synchronized(LOCK)
		{
			return try
			{
				if (!habitsFile.exists())
				{
					emptyList()
				}
				else
				{
					habitsFile.readLines().mapNotNull { StayUpHabitLogic.decodeLine(it) }
						.asReversed().distinctBy { it.openedAt }.asReversed()
				}
			}
			catch (_: Exception)
			{
				emptyList()
			}
		}
	}

	private val habitsFile: File
		get() = File(deviceContext.filesDir, HABITS_FILE)

	companion object
	{
		private const val FILE = "up_for_good"
		private const val DIARY_FILE = "up_for_good_diary.tsv"
		private const val HABITS_FILE = "up_for_good_habits.tsv"
		private const val KEY_HABITS = "habits"
		private const val KEY_HABIT_NEXT_ID = "habit_next_id"
		private const val KEY_MORNING_MINUTES = "morning_minutes"
		private const val KEY_MORNING = "morning"
		private const val KEY_DRAFT_HABIT = "draft_habit_"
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
		private const val KEY_NOTICES_PUT_AWAY = "notices_put_away"
		private const val KEY_NOTIFICATIONS_ASKED = "notifications_asked"
		private const val KEY_EXACT_REFUSED = "exact_alarms_refused"
		private const val KEY_GUIDE_DONE = "guide_done"
	}

}
