/*
 * Up for Good 0.5.0, 4D: the main door's next alarm, chosen by NacCalendar's
 * own rule against one fixed clock and zone (plan 10.8, 11.6).
 * Added in 2026 to a fork of NFC Alarm Clock. GPL-3.0-or-later.
 */
package com.nfcalarmclock.stayup

import com.nfcalarmclock.alarm.db.NacAlarm
import com.nfcalarmclock.system.NacCalendar.Day
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Calendar
import java.util.EnumSet
import java.util.TimeZone

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class UfgMainClockTest
{

	private val utc: TimeZone = TimeZone.getTimeZone("UTC")

	/** A moment in [zone]. Wed 9 Dec 2026 is a Wednesday. */
	private fun at(zone: TimeZone, y: Int, mo: Int, d: Int, h: Int, mi: Int, sec: Int = 0): Long =
		Calendar.getInstance(zone).apply {
			clear()
			set(y, mo - 1, d, h, mi, sec)
		}.timeInMillis

	/** An alarm as the app keeps one: on the days given (none: once), or on a set date ("2026-12-8"). */
	private fun alarm(hour: Int, minute: Int, days: Set<Day> = emptySet(), on: Boolean = true, date: String = ""): NacAlarm
	{
		return NacAlarm.build().apply {
			this.hour = hour
			this.minute = minute
			this.days = if (days.isEmpty()) EnumSet.noneOf(Day::class.java) else EnumSet.copyOf(days)
			this.shouldRepeat = days.isNotEmpty()
			this.isEnabled = on
			UfgAlarms.normalise(this)
			this.date = date
		}
	}

	private val everyDay = EnumSet.allOf(Day::class.java)

	private fun next(rows: List<NacAlarm>, now: Long, zone: TimeZone = utc): Long? =
		UfgMainClock.next(rows, now, zone)?.timeInMillis

	@Test
	fun aRepeatingAlarmIsNextOnItsNextDay()
	{
		val now = at(utc, 2026, 12, 9, 10, 48)

		assertEquals(at(utc, 2026, 12, 10, 6, 30), next(listOf(alarm(6, 30, everyDay)), now))
		assertEquals(at(utc, 2026, 12, 12, 6, 30), next(listOf(alarm(6, 30, setOf(Day.SATURDAY))), now))
		assertEquals(at(utc, 2026, 12, 9, 18, 30), next(listOf(alarm(18, 30, everyDay)), now))
	}

	@Test
	fun aOneTimeAlarmSetAfterItsTimeOfDayIsForTomorrow()
	{
		val now = at(utc, 2026, 12, 9, 10, 48)

		// Set at 10:48 for 6:30: tomorrow, beside the repeating alarm at 8:30
		assertEquals(at(utc, 2026, 12, 10, 6, 30), next(listOf(alarm(6, 30)), now))
		assertEquals(at(utc, 2026, 12, 10, 6, 30), next(listOf(alarm(8, 30, everyDay), alarm(6, 30)), now))

		// One for later today is today
		assertEquals(at(utc, 2026, 12, 9, 18, 30), next(listOf(alarm(18, 30)), now))
	}

	@Test
	fun anAlarmWhoseLastTimeHasPassedOrThatIsOffIsNotNext()
	{
		val now = at(utc, 2026, 12, 9, 10, 48)
		val passed = alarm(6, 30, date = "2026-12-8")

		assertNull(next(listOf(passed), now))
		assertNull(next(listOf(alarm(6, 30, everyDay, on = false)), now))
		assertNull(next(emptyList(), now))

		// Beside a repeating alarm, the repeating one is next
		assertEquals(at(utc, 2026, 12, 10, 8, 30), next(listOf(passed, alarm(8, 30, everyDay)), now))

		// A set date still to come is kept
		assertEquals(at(utc, 2026, 12, 20, 6, 30), next(listOf(alarm(6, 30, date = "2026-12-20")), now))
	}

	@Test
	fun anAlarmDueInTheMinuteShownHasMovedOn()
	{
		val rows = listOf(alarm(10, 48, everyDay))

		assertEquals(at(utc, 2026, 12, 9, 10, 48), next(rows, at(utc, 2026, 12, 9, 10, 47, 59)))
		assertEquals(at(utc, 2026, 12, 10, 10, 48), next(rows, at(utc, 2026, 12, 9, 10, 48, 0)))
		assertEquals(at(utc, 2026, 12, 10, 10, 48), next(rows, at(utc, 2026, 12, 9, 10, 48, 59)))
		assertEquals(at(utc, 2026, 12, 10, 10, 48), next(listOf(alarm(10, 48)), at(utc, 2026, 12, 9, 10, 48, 30)))
	}

	@Test
	fun theAlarmIsChosenInTheZoneShown()
	{
		val tokyo = TimeZone.getTimeZone("Asia/Tokyo")
		val rows = listOf(alarm(6, 30, everyDay))

		// 22:00 UTC on Wednesday is 7:00 on Thursday in Tokyo: there, 6:30
		// has passed, and the next is Friday's
		val now = at(utc, 2026, 12, 9, 22, 0)

		assertEquals(at(utc, 2026, 12, 10, 6, 30), next(rows, now, utc))
		assertEquals(at(tokyo, 2026, 12, 11, 6, 30), next(rows, now, tokyo))
	}

	@Test
	fun theAlarmIsChosenAcrossSummerTime()
	{
		val london = TimeZone.getTimeZone("Europe/London")

		// The last Sunday of March 2027: 6:30 BST is 5:30 UTC
		val now = at(london, 2027, 3, 27, 22, 0)
		val next = next(listOf(alarm(6, 30, everyDay)), now, london)

		assertEquals(at(utc, 2027, 3, 28, 5, 30), next)
		assertEquals(450L, UfgMainLogic.minutesTo(next!!, now, london))
	}

}
