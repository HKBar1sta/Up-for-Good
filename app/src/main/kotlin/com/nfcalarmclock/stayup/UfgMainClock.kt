/*
 * Up for Good 0.5.0: the main door's clock (plan 4D, 10.8, 11.6), the time
 * now and the next alarm read against one moment.
 * Added in 2026 to a fork of NFC Alarm Clock. GPL-3.0-or-later.
 */
package com.nfcalarmclock.stayup

import com.nfcalarmclock.alarm.db.NacAlarm
import com.nfcalarmclock.system.NacCalendar
import java.util.Calendar
import java.util.TimeZone

/**
 * The time the main screen reads (0.5.0), and the ringing screen's door (part
 * B): the phone's clock, or a fixed one set by the screens test (the clock
 * seam: `main-noon`, `main-24h`, the ticks' wiring and the ink check).
 */
object UfgMainClock
{

	/** The moment now, in milliseconds. Only the screens test sets another. */
	@Volatile
	internal var now: () -> Long = System::currentTimeMillis

	/**
	 * The next alarm among [rows] after the minute [now] falls in, in [zone],
	 * by NacCalendar's own rule ([NacCalendar.getNextAlarm]) run against that
	 * one moment, or null where none is on. An alarm due in the minute shown,
	 * or before it, has moved on to its next time; one that has no next time
	 * (an alarm for a set date now past) is left out.
	 *
	 * The rows are those the main screen shows: an alarm waiting to be
	 * deleted, or awaiting "Undo", is not among them.
	 */
	fun next(rows: List<NacAlarm>, now: Long, zone: TimeZone): Calendar?
	{
		val at = Calendar.getInstance(zone).apply { timeInMillis = UfgMainLogic.endOfMinute(now, zone) }
		val left = rows.toMutableList()

		while (left.isNotEmpty())
		{
			val next = NacCalendar.getNextAlarm(left, at) ?: return null

			if (next.calendar.after(at))
			{
				return next.calendar
			}

			left.removeAll { it === next.alarm }
		}

		return null
	}

}
