/*
 * Up for Good 0.4.0: the main screen's rules, kept apart from the screen so
 * that they can be tested.
 * Added in 2026 to a fork of NFC Alarm Clock. GPL-3.0-or-later.
 */
package com.nfcalarmclock.stayup

/**
 * The door on the main screen (DESIGN.md, section 2).
 */
enum class UfgMainDoor
{

	/** Nothing in progress: the next alarm on the door; "+ Alarm" the main key. */
	SHUT,

	/** A stay-up window is open: its deadline on the door; "Scan the outside code" the main key. */
	AJAR,

	/** This morning's list is open: the list stands in the doorway; "+ Alarm" an outlined key. */
	OPEN

}

/**
 * How the offer to undo an alarm's deletion ended (0.4.0). Whichever comes
 * first ends it, and only that one acts.
 */
enum class UfgOfferEnd
{

	/** "Undo" was tapped. */
	UNDO,

	/** The undo line's time ran out. */
	TIMED_OUT,

	/** The main screen stopped (not for a turn of the phone). */
	STOPPED,

	/** Another alarm was deleted: it waits now. */
	DISPLACED

}

/** What the end of an offer did to its alarm. */
enum class UfgOfferResult
{

	/** Shown again; nothing was switched, cancelled or written. */
	KEPT,

	/** Deleted. */
	DELETED,

	/** Not deleted, because an alarm rings or this one's window is open: shown again, and said so. */
	REFUSED,

	/** It was no longer there to delete. */
	GONE

}

/**
 * An alarm deleted on its page and not yet deleted: its offer of "Undo" ends
 * at endsAt (SystemClock.elapsedRealtime), or only when the screen is left.
 */
data class UfgDeleteOffer(val alarmId: Long, val endsAt: Long)

/**
 * The alarms as the main screen shows them: its rows, the next alarm worked
 * out from those rows (on the door), and whether it shows "no alarms".
 */
data class UfgAlarmsShown<T, N>(val rows: List<T>, val next: N?, val empty: Boolean)

/**
 * The words the days of an alarm are written in (the phone's language).
 */
class UfgDayWords(
	val everyDay: String,
	val once: String,
	val range: (first: String, last: String) -> String,
	val pair: (first: String, second: String) -> String)

object UfgMainLogic
{

	/**
	 * Which door the main screen shows. A window that is open comes first,
	 * even while an earlier morning's list is still stored: it is what is to
	 * be done now. While the alarm rings, its own screen is in front.
	 */
	fun door(windowOpen: Boolean, ringing: Boolean, morningOpen: Boolean): UfgMainDoor
	{
		return when
		{
			windowOpen && !ringing -> UfgMainDoor.AJAR
			morningOpen && !ringing -> UfgMainDoor.OPEN
			else -> UfgMainDoor.SHUT
		}
	}

	/**
	 * The alarms as shown while some wait to be deleted (or are being
	 * deleted): those are left out of the rows, of the next alarm and of
	 * whether there are any.
	 *
	 * @param waiting The ids left out.
	 * @param next The next alarm among these rows.
	 */
	fun <T, N> alarmsShown(alarms: List<T>, waiting: Set<Long>, id: (T) -> Long, next: (List<T>) -> N?): UfgAlarmsShown<T, N>
	{
		val rows = alarms.filter { id(it) !in waiting }

		return UfgAlarmsShown(rows, next(rows), rows.isEmpty())
	}

	/**
	 * What the end of an offer does. "Undo" keeps the alarm as it is now, and
	 * nothing is written. Any other end deletes it, unless (read again just
	 * before) it is gone already, or any alarm rings, or it is active, or its
	 * window is open: then it is kept and the screen says why.
	 *
	 * @param exists Whether the alarm is still in the database.
	 * @param locked UfgAlarmActivity.isLocked for the alarm as read again.
	 */
	fun offerResult(end: UfgOfferEnd, exists: Boolean, locked: Boolean): UfgOfferResult = when (end)
	{
		UfgOfferEnd.UNDO -> UfgOfferResult.KEPT
		UfgOfferEnd.TIMED_OUT, UfgOfferEnd.STOPPED, UfgOfferEnd.DISPLACED -> when
		{
			!exists -> UfgOfferResult.GONE
			locked -> UfgOfferResult.REFUSED
			else -> UfgOfferResult.DELETED
		}
	}

	/**
	 * Whether an offer kept for a turn of the phone stands when the screen is
	 * made again: only in the same process, and only before it ends. In a new
	 * process, or once its end has passed, it is dropped and the alarm is not
	 * deleted.
	 */
	fun offerSurvives(sameProcess: Boolean, endsAt: Long, now: Long): Boolean = sameProcess && (endsAt > now)

	/**
	 * An alarm's days in words, in the week's order here: three or more days
	 * in a row as a range ("Mon to Fri"), two days alone as a pair ("Sat and
	 * Sun"), others one by one ("Mon, Wed, Fri"); all seven, "Every day";
	 * none, "Once".
	 *
	 * @param chosen Seven flags, in the week's order.
	 * @param names The days' short names, in the same order.
	 */
	fun daysInWords(chosen: List<Boolean>, names: List<String>, words: UfgDayWords): String
	{
		require((chosen.size == 7) && (names.size == 7)) { "a week has seven days" }

		val count = chosen.count { it }

		if (count == 0)
		{
			return words.once
		}

		if (count == 7)
		{
			return words.everyDay
		}

		// Runs of days in a row
		val pieces = mutableListOf<String>()
		var i = 0

		while (i < 7)
		{
			if (!chosen[i])
			{
				i++
				continue
			}

			var end = i

			while ((end + 1 < 7) && chosen[end + 1])
			{
				end++
			}

			if (end - i >= 2)
			{
				pieces.add(words.range(names[i], names[end]))
			}
			else
			{
				(i..end).forEach { pieces.add(names[it]) }
			}

			i = end + 1
		}

		return if ((pieces.size == 2) && (count == 2))
			words.pair(pieces[0], pieces[1])
		else
			pieces.joinToString(", ")
	}

	/**
	 * The habits' names on one line, cut at a whole name: as many names as
	 * fit, then how many more there are ("A glass of water, A walk outside
	 * and 2 more"). If not even one name and the rest fit, the first name and
	 * the rest, to be cut by the line itself.
	 *
	 * @param fits Whether a line of text fits the room.
	 * @param more The line for some names and how many more.
	 */
	fun namesThatFit(names: List<String>, fits: (String) -> Boolean, more: (String, Int) -> String): String
	{
		if (names.isEmpty())
		{
			return ""
		}

		val all = names.joinToString(", ")

		if (fits(all))
		{
			return all
		}

		for (shown in names.size - 1 downTo 1)
		{
			val line = more(names.take(shown).joinToString(", "), names.size - shown)

			if (fits(line))
			{
				return line
			}
		}

		return more(names[0], names.size - 1)
	}

}
