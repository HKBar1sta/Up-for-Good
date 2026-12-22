/*
 * Up for Good 0.4.0: the main screen's rules, kept apart from the screen so
 * that they can be tested.
 * Added in 2026 to a fork of NFC Alarm Clock. GPL-3.0-or-later.
 */
package com.nfcalarmclock.stayup

import java.util.SimpleTimeZone
import java.util.TimeZone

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
 * What an alarm needs the phone to allow, in the order it is asked for
 * (0.4.0). The names are stored (StayUpStore.noticesPutAway): never rename one.
 */
enum class UfgNoticeKind
{

	/** Notifications, for the whole app or for one of the three kinds it sends. */
	NOTIFICATIONS,

	/** Alarms at an exact time (Android 12 and later). */
	EXACT_ALARMS,

	/** Alarms over the whole screen (Android 14 and later). */
	FULL_SCREEN,

	/** Showing over other apps. */
	OVERLAY

}

/** The row under (or in place of) the notice in full, and which words it uses. */
enum class UfgNoticeRow
{

	/** No row. */
	NONE,

	/** "3 more to allow", under a notice in full. */
	MORE,

	/** "4 to allow", alone: the quiet row after "Not now". */
	QUIET

}

/**
 * The notices' panel on the main screen (UfgMainLogic.notices).
 *
 * @param full The kind that stands in full, with "Allow" and "Not now", or null.
 * @param sheet The kinds the row counts, and the sheet it opens lists.
 */
data class UfgNotices(val full: UfgNoticeKind?, val sheet: List<UfgNoticeKind>)
{

	val row: UfgNoticeRow
		get() = when
		{
			sheet.isEmpty() -> UfgNoticeRow.NONE
			full != null -> UfgNoticeRow.MORE
			else -> UfgNoticeRow.QUIET
		}

	/** Nothing to say: no panel. */
	val isEmpty: Boolean
		get() = (full == null) && sheet.isEmpty()

}

/** What "Allow" opens for notifications (UfgMainLogic.allowNotifications). */
enum class UfgAllowNotifications
{

	/** Android's own question. */
	ASK,

	/** The app's notification settings. */
	APP_SETTINGS,

	/** The app's details page: Android 7 has no notification settings to open. */
	APP_DETAILS,

	/** The settings of the one kind of notification that is off. */
	CHANNEL_SETTINGS,

	/** Nothing: it has been allowed since the notice was drawn. */
	NOTHING

}

/** What the first-run guide does on coming back from the scanner or the maker (0.4.0). */
enum class UfgGuideReturn
{

	/** The slot is still not paired: the step stays. */
	STAYS,

	/** The slot is paired now: on to the next step. */
	GOES_ON,

	/** An alarm rings or a window is open: the guide ends and the main screen takes over. */
	ENDS

}

/** How the first-run guide came to the step it shows (0.5.0, plan 4F). */
enum class UfgGuideReach
{

	/** By a key: "Next", "Skip this step", or back. */
	KEY,

	/** By itself, back from pairing the code of the step before. */
	PAIRING

}

/** The typing wait on Settings (0.5.0, plan 4A and 10.9). */
enum class UfgTypingWait
{

	/** It can be changed. */
	OPEN,

	/** An alarm rings or a window is open: it is the one in use, so it cannot be changed. */
	LOCKED,

	/** No inside code is paired: a typed sentence stops the alarm at once, so it means nothing yet. */
	NO_INSIDE,

	/** An inside code is paired but no outside code: the same, until the outside code is paired. */
	NO_OUTSIDE

}

/** What an alarm row on the main screen says under its days (0.5.0, part B). */
enum class UfgAlarmLine
{

	/** The alarm is off. */
	OFF,

	/** Its name, and how long to stay up. */
	NAME_AND_STAY_UP,

	/** How long to stay up; it has no name. */
	STAY_UP,

	/** Its name alone: with no outside code paired, no window opens. */
	NAME,

	/** Nothing: no name, and no window opens. */
	NONE

}

/** What stops the first alarm made in the guide, as its fourth step says. */
enum class UfgGuideStop
{

	/** The inside code. */
	INSIDE_CODE,

	/** A typed sentence, until an inside code is paired; the window still opens. */
	SENTENCE,

	/** A typed sentence, and no window opens: the outside code is not paired. */
	NO_OUTSIDE,

	/** The same, with neither code paired (0.5.0, part B). */
	NO_CODES

}

/**
 * The words the days of an alarm are written in (the phone's language).
 */
class UfgDayWords(
	val everyDay: String,
	val once: String,
	val range: (first: String, last: String) -> String,
	val pair: (first: String, second: String) -> String)

/**
 * The words the next alarm is told in on the main door (0.5.0, 4D), in the
 * phone's language: "in 42 min", "in 7 h 42 min", or its day and time,
 * "Sat, 6:30 AM", a day or more away.
 */
class UfgNextWords(
	val minutes: (minutes: Long) -> String,
	val hours: (hours: Long, minutes: Long) -> String,
	val day: (millis: Long) -> String)

/**
 * What the main door says (0.5.0, 4D), by its state ([UfgMainDoor]) and
 * whether an alarm is next.
 */
enum class UfgDoorWords
{

	/** Ajar: the window's deadline, as in 0.4.0. */
	DEADLINE,

	/** Ajar, the deadline passed: "Time is up", as on the window's own door (0.5.0, part B). */
	TIME_UP,

	/** Shut: the time now, with "Next alarm" over when, at the leaf's foot. */
	NOW_AND_NEXT,

	/** Shut, with no alarm on: the time now, and "No alarm set" at the foot. */
	NOW_AND_NONE,

	/** Open: the doorway; the time now and the next alarm in one line under the floor. */
	NOW_UNDER_FLOOR

}

object UfgMainLogic
{

	/**
	 * What the main door says, in its state, with an alarm next or none (0.5.0).
	 *
	 * @param isLate The open window's deadline has passed.
	 */
	fun doorWords(state: UfgMainDoor, hasNext: Boolean, isLate: Boolean = false): UfgDoorWords = when
	{
		(state == UfgMainDoor.AJAR) && isLate -> UfgDoorWords.TIME_UP
		state == UfgMainDoor.AJAR -> UfgDoorWords.DEADLINE
		state == UfgMainDoor.OPEN -> UfgDoorWords.NOW_UNDER_FLOOR
		hasNext -> UfgDoorWords.NOW_AND_NEXT
		else -> UfgDoorWords.NOW_AND_NONE
	}

	/**
	 * The start of the minute a moment falls in, in [zone] (0.5.0): the
	 * minute a clock in that zone shows.
	 */
	fun minuteOf(millis: Long, zone: TimeZone): Long = startOf(millis, zone, MINUTE_MS)

	/**
	 * The start of the stretch of [length] (a minute or an hour) that the
	 * moment falls in, as a clock in [zone] shows it (0.5.0, gate 3, finding
	 * 10): the moment itself rounded down, by the zone's offset at that moment.
	 * Never rebuilt from the clock's fields, which in the hour repeated when
	 * summer time ends could name the other of the two.
	 */
	private fun startOf(millis: Long, zone: TimeZone, length: Long): Long
	{
		val offset = zone.getOffset(millis).toLong()

		return (millis + offset).floorDiv(length) * length - offset
	}

	/**
	 * The last moment of the minute shown (0.5.0): the next alarm is chosen
	 * against it, so that an alarm due in the minute shown, or before it, has
	 * moved on to its next time.
	 */
	fun endOfMinute(millis: Long, zone: TimeZone): Long = minuteOf(millis, zone) + 59_999L

	/**
	 * How much height the morning list's yard gives up, so that a list that
	 * runs on under the bar shows it (0.5.0, part B): nothing where a name is
	 * cut by the bar already or the list ends above it; otherwise the least
	 * number of whole steps that brings a name to be cut, or the whole list
	 * above the bar; nothing where that takes more than [most].
	 *
	 * @param names The top and bottom of each habit's name, in order, with nothing given up.
	 * @param barTop The bar's top, on the same scale.
	 * @param least How much of a name has to show, and to be hidden, for it to read as cut.
	 */
	fun yardGivesUp(names: List<Pair<Int, Int>>, barTop: Int, least: Int, step: Int, most: Int): Int
	{
		fun reads(give: Int): Boolean
		{
			val bar = barTop + give

			return names.all { (_, bottom) -> bottom <= bar } ||
				names.any { (top, bottom) -> (bar >= top + least) && (bar <= bottom - least) }
		}

		return (0..most step step).firstOrNull(::reads) ?: 0
	}

	/**
	 * Whole minutes from the minute shown to the alarm's (0.5.0): the
	 * difference between the two, each rounded down to its minute. "10:48"
	 * with an alarm at 18:30 is 462, whatever the seconds.
	 */
	fun minutesTo(next: Long, now: Long, zone: TimeZone): Long =
		(minuteOf(next, zone) - minuteOf(now, zone)) / 60_000L

	/**
	 * When the next alarm is, as the main door says it (0.5.0): "in N min"
	 * under an hour (never under 1, as the alarm is after the minute shown),
	 * "in H h M min" under a day, and its day and time a day or more away.
	 */
	fun nextIn(next: Long, now: Long, zone: TimeZone, words: UfgNextWords): String
	{
		val minutes = minutesTo(next, now, zone).coerceAtLeast(1L)

		return when
		{
			minutes < 60L -> words.minutes(minutes)
			minutes < 24L * 60L -> words.hours(minutes / 60L, minutes % 60L)
			else -> words.day(next)
		}
	}

	/**
	 * Every minute of the hour [millis] falls in, in [zone], for the hour's
	 * slot (0.5.0): what the time shows at each, by [format], given the
	 * moment and the zone to show it in. That zone is [zone] held at its
	 * offset at [millis] (gate 3's check, point 5), so that all 60 minutes of
	 * the clock's face are shown even where the clock goes back by half an
	 * hour within the hour (Lord Howe Island).
	 */
	fun minutesOfHour(millis: Long, zone: TimeZone, format: (Long, TimeZone) -> String): List<String>
	{
		val hour = startOf(millis, zone, HOUR_MS)
		val fixed = SimpleTimeZone(zone.getOffset(millis), zone.id)

		return (0 until 60).map { format(hour + it * MINUTE_MS, fixed) }
	}

	/**
	 * The width the main door's figures keep through an hour (0.5.0): its
	 * widest minute, by [width], so that AM or PM after it stands still.
	 */
	fun hourSlot(minutes: List<String>, width: (String) -> Float): Float = minutes.maxOfOrNull(width) ?: 0f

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
	 * The notices' panel. The first kind that is not allowed and not put away
	 * stands in full. With "Not now" on everything there is only the quiet row,
	 * and that only while an alarm could fail for it.
	 *
	 * @param notAllowed The kinds not allowed now, in their order.
	 * @param putAway The kinds put away with "Not now".
	 * @param inUse An alarm is on, or a window is open.
	 */
	fun notices(notAllowed: List<UfgNoticeKind>, putAway: Set<UfgNoticeKind>, inUse: Boolean): UfgNotices
	{
		val full = notAllowed.firstOrNull { it !in putAway }

		return UfgNotices(full, notAllowed.filter { (it != full) && (inUse || (it !in putAway)) })
	}

	/**
	 * The stored names of the kinds put away, read back. A name this version
	 * does not know is ignored.
	 */
	fun noticeKinds(names: Set<String>): Set<UfgNoticeKind> =
		UfgNoticeKind.entries.filter { it.name in names }.toSet()

	/**
	 * What "Allow" does for notifications. Android's question comes first,
	 * while Android will still put it: it does so once, and again only while it
	 * gives a rationale.
	 *
	 * @param sdk The phone's API level.
	 * @param granted Whether the permission is held (always, before API 33).
	 * @param askedBefore Whether this app has asked for it from here before.
	 * @param rationale Whether Android says the reason should be shown.
	 * @param appOn Whether the app's notifications are on.
	 * @param channelBlocked Whether one of the app's own channels is off.
	 */
	fun allowNotifications(
		sdk: Int,
		granted: Boolean,
		askedBefore: Boolean,
		rationale: Boolean,
		appOn: Boolean,
		channelBlocked: Boolean): UfgAllowNotifications
	{
		return when
		{
			(sdk >= API_ASKS_NOTIFICATIONS) && !granted && (!askedBefore || rationale) -> UfgAllowNotifications.ASK
			!appOn && (sdk >= API_CHANNELS) -> UfgAllowNotifications.APP_SETTINGS
			!appOn -> UfgAllowNotifications.APP_DETAILS
			channelBlocked -> UfgAllowNotifications.CHANNEL_SETTINGS
			else -> UfgAllowNotifications.NOTHING
		}
	}

	/**
	 * Whether the main screen opens the first-run guide by itself (0.4.0):
	 * once the database has answered, and only on a phone with nothing set up
	 * at all (no alarm, on or off; no code in any slot; no habit; nothing in
	 * the diary), never while an alarm rings or a window is open, never once
	 * the guide has been shown, and at most once a main screen.
	 *
	 * @param done The guide has been shown before (StayUpStore.guideDone).
	 * @param openedHere This main screen has opened it already.
	 */
	fun showsGuide(
		done: Boolean,
		openedHere: Boolean,
		alarms: Int,
		codePaired: Boolean,
		habits: Int,
		hasDiary: Boolean,
		ringing: Boolean,
		windowOpen: Boolean): Boolean
	{
		return !done && !openedHere && (alarms == 0) && !codePaired && (habits == 0) && !hasDiary
			&& !ringing && !windowOpen
	}

	/**
	 * The guide's step for a code, back from the scanner or the maker: it goes
	 * on only once the slot is paired, read from the store; an alarm ringing or
	 * a window open ends the guide whatever else.
	 */
	fun guideAfterReturn(paired: Boolean, ringing: Boolean, windowOpen: Boolean): UfgGuideReturn
	{
		return when
		{
			ringing || windowOpen -> UfgGuideReturn.ENDS
			paired -> UfgGuideReturn.GOES_ON
			else -> UfgGuideReturn.STAYS
		}
	}

	/**
	 * Whether the step the guide shows opens with "The … code is paired."
	 * (0.5.0, plan 4F and 10.7): only after the guide went on by itself from
	 * a pairing made on that visit, the code's hash absent when the step was
	 * left for the scanner or the maker and present on return. A code found
	 * paired already, or a step reached by a key, says nothing.
	 */
	fun guidePairedLine(reach: UfgGuideReach, pairedWhenLeft: Boolean, pairedOnReturn: Boolean): Boolean
	{
		return (reach == UfgGuideReach.PAIRING) && !pairedWhenLeft && pairedOnReturn
	}

	/**
	 * The typing wait on Settings, as drawn and at the moment of writing
	 * (0.5.0, plan 10.7): locked while an alarm rings or a window is open,
	 * whether or not an inside code is paired (one line then, the lock's,
	 * plan 10.9); otherwise unavailable with no inside code paired.
	 */
	fun typingWait(insidePaired: Boolean, outsidePaired: Boolean, ringing: Boolean, windowOpen: Boolean): UfgTypingWait
	{
		return when
		{
			ringing || windowOpen -> UfgTypingWait.LOCKED
			!insidePaired -> UfgTypingWait.NO_INSIDE
			!outsidePaired -> UfgTypingWait.NO_OUTSIDE
			else -> UfgTypingWait.OPEN
		}
	}

	/**
	 * What an alarm row says under its days. How long to stay up is said only
	 * where a window would open: once an outside code is paired.
	 */
	fun alarmLine(isOn: Boolean, isNamed: Boolean, outsidePaired: Boolean): UfgAlarmLine
	{
		return when
		{
			!isOn -> UfgAlarmLine.OFF
			isNamed && outsidePaired -> UfgAlarmLine.NAME_AND_STAY_UP
			outsidePaired -> UfgAlarmLine.STAY_UP
			isNamed -> UfgAlarmLine.NAME
			else -> UfgAlarmLine.NONE
		}
	}

	/**
	 * An alarm row's line under its days (0.5.0, plan 4E): [whole], the label
	 * and how long to stay up, where it fits [width]; otherwise [head], the
	 * label with its comma, on a line of its own, and [tail] ("stay up …") on
	 * the next. A label wider than its line is cut at its last whole word that
	 * fits, with [ellipsis] after it; a first word wider than the line alone
	 * is cut at the line's end. Nothing is set smaller.
	 *
	 * @param label The label alone, as [head] holds it.
	 * @param measure A text's width as the row draws it.
	 * @return The lines, one or two.
	 */
	fun alarmLabelLines(whole: String, label: String, head: String, tail: String, width: Float, ellipsis: String,
		measure: (String) -> Float): List<String>
	{
		if (measure(whole) <= width)
		{
			return listOf(whole)
		}

		if (measure(head) <= width)
		{
			return listOf(head, tail)
		}

		val words = label.trim().split(Regex("\\s+"))

		for (n in words.size - 1 downTo 1)
		{
			val cut = words.take(n).joinToString(" ").trimEnd(',', ';', ':', '.', '-', '\u2013', '\u2014') + ellipsis

			if (measure(cut) <= width)
			{
				return listOf(cut, tail)
			}
		}

		// One word too wide for its line: cut it at the line's end, by whole
		// characters, never fewer than one
		val word = words.first()
		var end = word.length

		while ((end > 0) && (measure(word.substring(0, end) + ellipsis) > width))
		{
			val shorter = word.offsetByCodePoints(end, -1)

			if (shorter == 0)
			{
				break
			}

			end = shorter
		}

		return listOf(word.substring(0, end) + ellipsis, tail)
	}

	/**
	 * The largest text size, up to [own] and never under one pixel, at which
	 * the widest word fits [room] (0.4.0, part B: "This morning" at the
	 * largest text). Worked out in proportion, then stepped down a pixel at a
	 * time, as a measured width does not scale exactly.
	 *
	 * @param widest The widest word's width at a size, in pixels.
	 */
	fun fitSize(own: Float, room: Int, widest: (Float) -> Float): Float
	{
		val atOwn = widest(own)

		if ((room <= 0) || (atOwn <= room))
		{
			return own
		}

		var size = kotlin.math.floor(own * room / atOwn).coerceAtLeast(1f)

		while ((size > 1f) && (widest(size) > room))
		{
			size -= 1f
		}

		return size
	}

	/** A name whose one-letter words ("A") do not end a line, away from the word after (0.5.0, part B). */
	fun keepLetterWithNext(name: String): String = name.replace(Regex("(?<!\\S)(\\p{L}) "), "$1\u00A0")

	/**
	 * What the guide's fourth step says stops its alarm: what its first ring
	 * will really ask for, by the engine's own rule.
	 */
	fun guideStop(config: StayUpConfig): UfgGuideStop =
		when (StayUpLogic.gate(config, StayUpWindow(), isReRing = false))
		{
			StayUpGate.INSIDE -> UfgGuideStop.INSIDE_CODE
			StayUpGate.INSIDE_OPEN -> UfgGuideStop.SENTENCE
			StayUpGate.NONE, StayUpGate.OUTSIDE ->
				if (config.insideHash.isEmpty() && config.outsideHash.isEmpty()) UfgGuideStop.NO_CODES
				else UfgGuideStop.NO_OUTSIDE
		}

	/**
	 * Whether the main screen finds the phone set up already (0.4.0): an
	 * alarm, a code, a habit or a diary. Once seen, the guide is not opened by
	 * itself again, even if everything is removed later.
	 */
	fun setUpAlready(alarms: Int, codePaired: Boolean, habits: Int, hasDiary: Boolean): Boolean =
		(alarms > 0) || codePaired || (habits > 0) || hasDiary

	/**
	 * Whether the door opening moves (0.4.0): not with the phone's animations
	 * off. Android 8 and later say so themselves; before that, a duration
	 * scale of 0 means off.
	 *
	 * @param animatorsEnabled ValueAnimator.areAnimatorsEnabled, asked only on Android 8 and later.
	 * @param durationScale Settings.Global.ANIMATOR_DURATION_SCALE, read only before Android 8.
	 */
	fun doorMoves(sdk: Int, animatorsEnabled: () -> Boolean, durationScale: () -> Float): Boolean
	{
		return if (sdk >= API_ANIMATORS_ENABLED) animatorsEnabled() else (durationScale() != 0f)
	}

	/** Android 8: ValueAnimator says whether animators are on. */
	private const val API_ANIMATORS_ENABLED = 26

	/** Android 13: notifications are a permission to ask for. */
	private const val API_ASKS_NOTIFICATIONS = 33

	/** Android 8: notifications have channels, and a settings page for an app's. */
	private const val API_CHANNELS = 26

	private const val MINUTE_MS = 60_000L
	private const val HOUR_MS = 60 * MINUTE_MS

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
