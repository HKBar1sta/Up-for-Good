/*
 * Up for Good: the morning habits.
 * Added in 2026 to a fork of NFC Alarm Clock. GPL-3.0-or-later.
 *
 * This file is plain Kotlin with no Android imports, so it can be unit tested.
 */
package com.nfcalarmclock.stayup

/**
 * One of the person's morning habits.
 *
 * @param hash Not empty: the habit is ticked only by scanning this code
 *             (SHA-256 of its text). Empty: it is ticked by hand.
 * @param text The text of a code made in the app, kept so it can be printed
 *             again; "" for any other code.
 */
data class Habit(
	val id: Long,
	val name: String,
	val hash: String = "",
	val text: String = ""
)
{
	val hasCode: Boolean
		get() = hash.isNotEmpty()
}

/**
 * One habit on a morning's list: a copy taken when the list opened.
 *
 * @param doneAt 0 while not ticked. Otherwise it only orders the ticks: each
 *               tick is later than the one before, even if the clock was set
 *               back.
 */
data class MorningItem(
	val habitId: Long,
	val name: String,
	val hash: String = "",
	val doneAt: Long = 0
)
{
	val isDone: Boolean
		get() = doneAt > 0
}

/**
 * The morning's list, opened when the outside code closed the window.
 *
 * Its openedAt is its identity: every change names the list it is for.
 */
data class MorningList(
	val openedAt: Long,
	val closesAt: Long,
	val finished: Boolean = false,
	val items: List<MorningItem> = emptyList()
)

/**
 * The habits ticked on one list that has ended, as written in the habits
 * diary: only the names that were ticked, in the order they were ticked.
 */
data class HabitLine(
	val openedAt: Long,
	val names: List<String>
)

/**
 * Why a change to the habits was refused.
 */
enum class HabitRefusal
{
	EMPTY,
	TOO_LONG,
	SAME_NAME,
	TOO_MANY,
	NOT_FOUND
}

/**
 * The habits after a change, or the reason the change was refused (then the
 * habits are as they were).
 */
data class HabitResult(
	val habits: List<Habit>,
	val refusal: HabitRefusal? = null
)
{
	val isOk: Boolean
		get() = (refusal == null)
}

/**
 * A habit as "Remove this habit" took it out, with its place in the list and
 * the code made for it and not yet paired: kept by the screen while "Undo" is
 * offered (0.4.0).
 */
data class RemovedHabit(
	val habit: Habit,
	val index: Int,
	val draft: String
)

/**
 * A habit's code as "Tick by hand" let it go, with the habit's draft at that
 * moment: kept by the screen while "Undo" is offered (0.4.0).
 */
data class RemovedHabitCode(
	val habitId: Long,
	val hash: String,
	val text: String,
	val draft: String
)

/**
 * The habits after "Undo", or why it was refused (then the habits are as
 * they were).
 */
data class HabitUndo(
	val habits: List<Habit>,
	val refusal: StayUpUndoRefusal? = null
)

/**
 * The rules of the morning habits, as pure functions.
 */
object StayUpHabitLogic
{

	const val MAX_HABITS = 8
	const val MAX_NAME = 40

	const val MIN_MORNING_MINUTES = 30
	const val MAX_MORNING_MINUTES = 360
	const val DEFAULT_MORNING_MINUTES = 120
	const val MORNING_STEP_MINUTES = 30

	/** What a habit's made code says it is, for example "Up for Good habit code 4F7K". */
	fun habitKindLine(tag: String): String = StayUpLogic.kindLine(StayUpMadeKind.HABIT, tag)

	/**
	 * Only a window closed by the outside code (or the backup) opens a list:
	 * not "Not today", not a window that was left open or rang unanswered.
	 */
	fun opensList(outcome: StayUpOutcome): Boolean = (outcome == StayUpOutcome.SCANNED_OUTSIDE)

	fun clampMorningMinutes(minutes: Int): Int = minutes.coerceIn(MIN_MORNING_MINUTES, MAX_MORNING_MINUTES)

	/**
	 * One step of half an hour up or down, kept on the half hour and inside
	 * the limits.
	 */
	fun stepMorningMinutes(minutes: Int, by: Int): Int
	{
		val onStep = (clampMorningMinutes(minutes) / MORNING_STEP_MINUTES) * MORNING_STEP_MINUTES

		return clampMorningMinutes(onStep + by * MORNING_STEP_MINUTES)
	}

	// ---------------------------------------------------------------- habits

	/**
	 * A name as it is kept: one line, white space tidied.
	 */
	fun tidyName(name: String): String = StayUpLogic.tidy(name)

	private fun nameRefusal(habits: List<Habit>, name: String, exceptId: Long): HabitRefusal?
	{
		return when
		{
			name.isEmpty() -> HabitRefusal.EMPTY
			name.codePointCount(0, name.length) > MAX_NAME -> HabitRefusal.TOO_LONG
			habits.any { (it.id != exceptId) && it.name.equals(name, ignoreCase = true) } -> HabitRefusal.SAME_NAME
			else -> null
		}
	}

	fun add(habits: List<Habit>, name: String, newId: Long): HabitResult
	{
		val tidy = tidyName(name)

		if (habits.size >= MAX_HABITS)
		{
			return HabitResult(habits, HabitRefusal.TOO_MANY)
		}

		nameRefusal(habits, tidy, exceptId = newId)?.let { return HabitResult(habits, it) }

		if (habits.any { it.id == newId })
		{
			return HabitResult(habits, HabitRefusal.NOT_FOUND)
		}

		return HabitResult(habits + Habit(newId, tidy))
	}

	fun rename(habits: List<Habit>, id: Long, name: String): HabitResult
	{
		val tidy = tidyName(name)

		if (habits.none { it.id == id })
		{
			return HabitResult(habits, HabitRefusal.NOT_FOUND)
		}

		nameRefusal(habits, tidy, exceptId = id)?.let { return HabitResult(habits, it) }

		return HabitResult(habits.map { if (it.id == id) it.copy(name = tidy) else it })
	}

	/**
	 * Move a habit up (by < 0) or down (by > 0). At either end it stays.
	 */
	fun move(habits: List<Habit>, id: Long, by: Int): HabitResult
	{
		val from = habits.indexOfFirst { it.id == id }

		if (from < 0)
		{
			return HabitResult(habits, HabitRefusal.NOT_FOUND)
		}

		val to = (from + by).coerceIn(0, habits.size - 1)
		val list = habits.toMutableList()

		list.add(to, list.removeAt(from))
		return HabitResult(list)
	}

	fun remove(habits: List<Habit>, id: Long): HabitResult
	{
		if (habits.none { it.id == id })
		{
			return HabitResult(habits, HabitRefusal.NOT_FOUND)
		}

		return HabitResult(habits.filter { it.id != id })
	}

	/**
	 * Give a habit a code, or take it away (hash "").
	 */
	fun setCode(habits: List<Habit>, id: Long, hash: String, text: String): HabitResult
	{
		if (habits.none { it.id == id })
		{
			return HabitResult(habits, HabitRefusal.NOT_FOUND)
		}

		return HabitResult(habits.map {
			if (it.id == id) it.copy(hash = hash, text = if (hash.isEmpty()) "" else text) else it
		})
	}

	/**
	 * Whether a code is already in use anywhere but where it is being paired:
	 * in a slot, on a habit, or on an item of the list that is open now. (A
	 * code taken off a habit this morning still ticks this morning's list, so
	 * it cannot be paired elsewhere until that list has ended.)
	 *
	 * @param openList The list that is open now, or null; one that has ended
	 *                 must not be passed.
	 * @param exceptHabitId The habit the code is being paired for, or 0.
	 * @param exceptSlot The slot the code is being paired for, or null.
	 */
	fun codeClash(
		config: StayUpConfig,
		habits: List<Habit>,
		openList: MorningList?,
		hash: String,
		exceptHabitId: Long = 0,
		exceptSlot: StayUpSlot? = null): Boolean
	{
		if (hash.isEmpty())
		{
			return false
		}

		return StayUpSlot.entries.any { (it != exceptSlot) && (config.hash(it) == hash) }
			|| habits.any { (it.id != exceptHabitId) && (it.hash == hash) }
			|| (openList?.items ?: emptyList()).any { (it.habitId != exceptHabitId) && (it.hash == hash) }
	}

	/**
	 * "Undo" after removing a habit: that one habit goes back into the list as
	 * it is now, at its old place or at the end if the list is shorter; never
	 * the earlier list as a whole.
	 *
	 * @param storedList The morning list as stored, open or not yet settled.
	 *                   The habit's own item on it is no clash: it is the
	 *                   same habit.
	 */
	fun restore(habits: List<Habit>, removed: RemovedHabit, config: StayUpConfig, storedList: MorningList?): HabitUndo
	{
		val habit = removed.habit
		val refusal = when
		{
			habits.size >= MAX_HABITS -> StayUpUndoRefusal.LIST_FULL
			habits.any { it.name.equals(habit.name, ignoreCase = true) } -> StayUpUndoRefusal.SAME_NAME
			habits.any { it.id == habit.id } -> StayUpUndoRefusal.SAME_ID
			codeClash(config, habits, storedList, habit.hash, exceptHabitId = habit.id) -> StayUpUndoRefusal.CODE_IN_USE
			else -> null
		}

		if (refusal != null)
		{
			return HabitUndo(habits, refusal)
		}

		val list = habits.toMutableList()

		list.add(removed.index.coerceIn(0, habits.size), habit)
		return HabitUndo(list)
	}

	/**
	 * "Undo" after "Tick by hand" let a habit's code go: the code goes back
	 * only if the habit is still there with no code, no new code has been
	 * made for it since, and the code is not in use anywhere else.
	 *
	 * @param draftNow The habit's draft as stored now.
	 * @param storedList The morning list as stored, open or not yet settled.
	 */
	fun restoreCode(
		habits: List<Habit>,
		removed: RemovedHabitCode,
		draftNow: String,
		config: StayUpConfig,
		storedList: MorningList?): HabitUndo
	{
		val habit = habits.firstOrNull { it.id == removed.habitId }
		val refusal = when
		{
			habit == null -> StayUpUndoRefusal.HABIT_GONE
			habit.hasCode -> StayUpUndoRefusal.HAS_CODE
			draftNow != removed.draft -> StayUpUndoRefusal.NEW_DRAFT
			codeClash(config, habits, storedList, removed.hash, exceptHabitId = removed.habitId) ->
				StayUpUndoRefusal.CODE_IN_USE
			else -> null
		}

		if (refusal != null)
		{
			return HabitUndo(habits, refusal)
		}

		return HabitUndo(setCode(habits, removed.habitId, removed.hash, removed.text).habits)
	}

	// ---------------------------------------------------------- morning list

	/**
	 * The list for this morning, a copy of the habits as they are now. Null
	 * when no habit is chosen.
	 */
	fun openMorning(habits: List<Habit>, now: Long, minutes: Int): MorningList?
	{
		if (habits.isEmpty())
		{
			return null
		}

		return MorningList(
			openedAt = now,
			closesAt = now + clampMorningMinutes(minutes) * 60_000L,
			items = habits.map { MorningItem(it.id, it.name, it.hash) })
	}

	/**
	 * Whether a list can still be ticked: it has not been finished and its
	 * time has not run out. A clock set back before it opened closes it too.
	 */
	fun isOpen(list: MorningList?, now: Long): Boolean
	{
		return (list != null) && (list.openedAt > 0) && !list.finished
			&& (now >= list.openedAt) && (now < list.closesAt)
	}

	/**
	 * Whether a change named for the list opened at openedAt may be made to
	 * the stored list.
	 */
	fun accepts(stored: MorningList?, openedAt: Long, now: Long): Boolean
	{
		return (stored != null) && (stored.openedAt == openedAt) && isOpen(stored, now)
	}

	/**
	 * Tick a habit. A habit with a code is ticked only by scanning that code.
	 *
	 * @param scannedHash The hash of the code that was scanned, or "" for a
	 *                    tick by hand.
	 * @return The changed list, or null if the tick is refused: another list,
	 *         a list that has ended, a habit not on it or already ticked, or
	 *         the wrong way of ticking.
	 */
	fun tick(stored: MorningList?, openedAt: Long, habitId: Long, now: Long, scannedHash: String = ""): MorningList?
	{
		if (!accepts(stored, openedAt, now))
		{
			return null
		}

		val list = stored!!
		val item = list.items.firstOrNull { it.habitId == habitId } ?: return null

		if (item.isDone || (item.hash.isNotEmpty() && (scannedHash != item.hash)))
		{
			return null
		}

		// Later than every tick before it, whatever the clock says
		val last = list.items.maxOf { it.doneAt }
		val at = maxOf(now, last + 1, 1)

		return list.copy(items = list.items.map { if (it.habitId == habitId) it.copy(doneAt = at) else it })
	}

	/**
	 * Undo a tick, by hand, for any habit. A habit with a code is ticked again
	 * only by scanning it again.
	 */
	fun untick(stored: MorningList?, openedAt: Long, habitId: Long, now: Long): MorningList?
	{
		if (!accepts(stored, openedAt, now))
		{
			return null
		}

		val list = stored!!
		val item = list.items.firstOrNull { it.habitId == habitId } ?: return null

		if (!item.isDone)
		{
			return null
		}

		return list.copy(items = list.items.map { if (it.habitId == habitId) it.copy(doneAt = 0) else it })
	}

	/**
	 * "Done", once every habit is ticked: the list is finished.
	 */
	fun finish(stored: MorningList?, openedAt: Long, now: Long): MorningList?
	{
		if (!accepts(stored, openedAt, now) || !allDone(stored))
		{
			return null
		}

		return stored!!.copy(finished = true)
	}

	fun allDone(list: MorningList?): Boolean = (list != null) && list.items.isNotEmpty() && list.items.all { it.isDone }

	/** The names ticked, in the order they were ticked. */
	fun doneNames(list: MorningList?): List<String>
	{
		return (list?.items ?: emptyList()).filter { it.isDone }.sortedBy { it.doneAt }.map { it.name }
	}

	/**
	 * Whether a stored list has ended and should be written to the diary and
	 * let go.
	 */
	fun hasEnded(list: MorningList?, now: Long): Boolean = (list != null) && !isOpen(list, now)

	/**
	 * The line a list leaves in the habits diary, or null if nothing was
	 * ticked (then nothing is written).
	 */
	fun lineOf(list: MorningList?): HabitLine?
	{
		val names = doneNames(list)

		return if ((list == null) || names.isEmpty()) null else HabitLine(list.openedAt, names)
	}

	/**
	 * The names done on each day (the day a list opened on). Lists in order,
	 * within a list in the order ticked, each name once a day. If a list was
	 * written twice (the app stopped between writing and letting it go), its
	 * last line counts: it is the one that holds every tick.
	 *
	 * @param dayStarts The start of each day, in order; a day runs to the next
	 *                  start (the last one for 24 hours).
	 */
	fun habitsPerDay(lines: List<HabitLine>, dayStarts: List<Long>): List<List<String>>
	{
		val once = lines.asReversed().distinctBy { it.openedAt }

		return dayStarts.mapIndexed { i, start ->
			val end = dayStarts.getOrNull(i + 1) ?: (start + 24 * 60 * 60 * 1000L)

			once.filter { (it.openedAt >= start) && (it.openedAt < end) }
				.sortedBy { it.openedAt }
				.flatMap { it.names }
				.distinct()
		}
	}

	// -------------------------------------------------------------- encoding

	/**
	 * Fields are separated by tabs and records by new lines, so tabs, new
	 * lines and backslashes inside a field are written as \t, \n and \\.
	 */
	fun escape(field: String): String
	{
		val out = StringBuilder(field.length + 8)

		for (c in field)
		{
			when (c)
			{
				'\\' -> out.append("\\\\")
				'\t' -> out.append("\\t")
				'\n' -> out.append("\\n")
				'\r' -> out.append("\\r")
				else -> out.append(c)
			}
		}

		return out.toString()
	}

	/**
	 * The reverse of escape(), or null if the text is not something escape()
	 * writes.
	 */
	fun unescape(field: String): String?
	{
		val out = StringBuilder(field.length)
		var i = 0

		while (i < field.length)
		{
			val c = field[i]

			if ((c == '\t') || (c == '\n') || (c == '\r'))
			{
				return null
			}

			if (c != '\\')
			{
				out.append(c)
				i++
				continue
			}

			if (i + 1 >= field.length)
			{
				return null
			}

			out.append(when (field[i + 1])
			{
				'\\' -> '\\'
				't' -> '\t'
				'n' -> '\n'
				'r' -> '\r'
				else -> return null
			})
			i += 2
		}

		return out.toString()
	}

	private fun fields(line: String): List<String>? = line.split('\t').map { unescape(it) ?: return null }

	/**
	 * The habits as one text: one line each, "id, name, hash, text".
	 */
	fun encodeHabits(habits: List<Habit>): String
	{
		return habits.joinToString("\n") {
			listOf(it.id.toString(), escape(it.name), escape(it.hash), escape(it.text)).joinToString("\t")
		}
	}

	/**
	 * The habits from their text. A line that cannot be read is left out, so
	 * a text that cannot be read at all gives no habits; never an exception.
	 */
	fun decodeHabits(text: String?): List<Habit>
	{
		if (text.isNullOrEmpty())
		{
			return emptyList()
		}

		return try
		{
			text.split('\n').mapNotNull { line ->
				val parts = fields(line) ?: return@mapNotNull null

				if (parts.size != 4)
				{
					return@mapNotNull null
				}

				val id = parts[0].toLongOrNull() ?: return@mapNotNull null
				val name = tidyName(parts[1])

				if ((id <= 0) || name.isEmpty())
				{
					return@mapNotNull null
				}

				Habit(id, name, parts[2], if (parts[2].isEmpty()) "" else parts[3])
			}.distinctBy { it.id }.take(MAX_HABITS)
		}
		catch (_: Exception)
		{
			emptyList()
		}
	}

	/**
	 * A list as one text: a first line "openedAt, closesAt, finished", then
	 * one line an item, "habit id, name, hash, doneAt".
	 */
	fun encodeMorning(list: MorningList): String
	{
		val head = listOf(list.openedAt.toString(), list.closesAt.toString(), if (list.finished) "1" else "0")
			.joinToString("\t")
		val items = list.items.map {
			listOf(it.habitId.toString(), escape(it.name), escape(it.hash), it.doneAt.toString()).joinToString("\t")
		}

		return (listOf(head) + items).joinToString("\n")
	}

	/**
	 * A list from its text, or null if any of it cannot be read: a list with
	 * an item missing could look all ticked when it is not.
	 */
	fun decodeMorning(text: String?): MorningList?
	{
		if (text.isNullOrEmpty())
		{
			return null
		}

		return try
		{
			val lines = text.split('\n')
			val head = fields(lines[0]) ?: return null

			if (head.size != 3)
			{
				return null
			}

			val openedAt = head[0].toLongOrNull() ?: return null
			val closesAt = head[1].toLongOrNull() ?: return null
			val finished = when (head[2])
			{
				"1" -> true
				"0" -> false
				else -> return null
			}
			val items = lines.drop(1).map { line ->
				val parts = fields(line) ?: return null

				if (parts.size != 4)
				{
					return null
				}

				MorningItem(
					habitId = parts[0].toLongOrNull() ?: return null,
					name = parts[1],
					hash = parts[2],
					doneAt = parts[3].toLongOrNull()?.takeIf { it >= 0 } ?: return null)
			}

			if ((openedAt <= 0) || items.isEmpty() || (items.distinctBy { it.habitId }.size != items.size))
			{
				return null
			}

			MorningList(openedAt, closesAt, finished, items)
		}
		catch (_: Exception)
		{
			null
		}
	}

	/**
	 * One line of the habits diary: "openedAt, name, name, …".
	 */
	fun encodeLine(line: HabitLine): String
	{
		return (listOf(line.openedAt.toString()) + line.names.map { escape(it) }).joinToString("\t")
	}

	/**
	 * A line of the habits diary, or null if it cannot be read.
	 */
	fun decodeLine(text: String): HabitLine?
	{
		val parts = fields(text.trimEnd('\r')) ?: return null
		val openedAt = parts[0].toLongOrNull() ?: return null
		val names = parts.drop(1).filter { it.isNotEmpty() }

		return if ((openedAt <= 0) || names.isEmpty()) null else HabitLine(openedAt, names)
	}

}
