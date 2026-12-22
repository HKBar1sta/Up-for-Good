/*
 * Up for Good 0.4.0: tests of the main screen's rules and of the second ring's
 * time.
 * Added in 2026 to a fork of NFC Alarm Clock. GPL-3.0-or-later.
 */
package com.nfcalarmclock.stayup

import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UfgMainLogicTest
{

	private val names = listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")
	private val words = UfgDayWords("Every day", "Once", { a, b -> "$a to $b" }, { a, b -> "$a and $b" })

	private fun days(vararg on: Int): List<Boolean> = (0 until 7).map { it in on }

	@Test
	fun theWindowComesFirstThenTheMorning()
	{
		assertEquals(UfgMainDoor.AJAR, UfgMainLogic.door(windowOpen = true, ringing = false, morningOpen = true))
		assertEquals(UfgMainDoor.OPEN, UfgMainLogic.door(windowOpen = false, ringing = false, morningOpen = true))
		assertEquals(UfgMainDoor.SHUT, UfgMainLogic.door(windowOpen = false, ringing = false, morningOpen = false))
		assertEquals(UfgMainDoor.SHUT, UfgMainLogic.door(windowOpen = true, ringing = true, morningOpen = true))
	}

	@Test
	fun daysAreWrittenInWords()
	{
		assertEquals("Mon to Fri", UfgMainLogic.daysInWords(days(0, 1, 2, 3, 4), names, words))
		assertEquals("Sat and Sun", UfgMainLogic.daysInWords(days(5, 6), names, words))
		assertEquals("Wed", UfgMainLogic.daysInWords(days(2), names, words))
		assertEquals("Mon and Wed", UfgMainLogic.daysInWords(days(0, 2), names, words))
		assertEquals("Mon, Wed, Fri", UfgMainLogic.daysInWords(days(0, 2, 4), names, words))
		assertEquals("Mon to Wed, Sat, Sun", UfgMainLogic.daysInWords(days(0, 1, 2, 5, 6), names, words))
		assertEquals("Every day", UfgMainLogic.daysInWords(days(0, 1, 2, 3, 4, 5, 6), names, words))
		assertEquals("Once", UfgMainLogic.daysInWords(days(), names, words))
	}

	@Test
	fun habitsAreCutAtAWholeName()
	{
		val habits = listOf("A glass of water", "A walk outside", "Daylight", "Breakfast")
		val more = { shown: String, rest: Int -> "$shown and $rest more" }

		assertEquals("A glass of water, A walk outside, Daylight, Breakfast",
			UfgMainLogic.namesThatFit(habits, { true }, more))
		assertEquals("A glass of water, A walk outside and 2 more",
			UfgMainLogic.namesThatFit(habits, { it.length <= 44 }, more))

		// As many names as fit, not one fewer (here every line fits but the whole list)
		assertEquals("A glass of water, A walk outside, Daylight and 1 more",
			UfgMainLogic.namesThatFit(habits, { it.endsWith("more") }, more))
		assertEquals("A glass of water and 3 more", UfgMainLogic.namesThatFit(habits, { false }, more))
		assertEquals("", UfgMainLogic.namesThatFit(emptyList(), { true }, more))
	}

	@Test
	fun theSecondRingIsShownOnlyForItsOwnWindow()
	{
		val window = StayUpWindow(openedAt = 1_000L, deadline = 1_000L + 20 * 60_000L, alarmId = 1)

		assertEquals(5_000_000L, StayUpLogic.secondRingFor(window, StayUpSecondRing(1_000L, 5_000_000L)))
		assertNull(StayUpLogic.secondRingFor(window, StayUpSecondRing(999L, 5_000_000L)))
		assertNull(StayUpLogic.secondRingFor(window, null))
		assertNull(StayUpLogic.secondRingFor(StayUpWindow(), StayUpSecondRing(0L, 5_000_000L)))
	}

	@Test
	fun theLateLineSaysTheTimeShortlyOrNothing()
	{
		val window = StayUpWindow(openedAt = 1_000L, deadline = 1_000L + 20 * 60_000L, alarmId = 1)

		assertEquals(StayUpLateLine.AT, StayUpLogic.lateLine(window, StayUpSecondRing(1_000L, 5_000_000L)))
		assertEquals(StayUpLateLine.SHORTLY, StayUpLogic.lateLine(window, null))
		assertEquals(StayUpLateLine.SHORTLY, StayUpLogic.lateLine(window, StayUpSecondRing(999L, 5_000_000L)))
		assertEquals(StayUpLateLine.NONE, StayUpLogic.lateLine(window, StayUpSecondRing(1_000L, 0L, refused = true)))

		// A refusal for an earlier window says nothing of this one
		assertEquals(StayUpLateLine.SHORTLY, StayUpLogic.lateLine(window, StayUpSecondRing(999L, 0L, refused = true)))

		// A refused one has no time to show
		assertNull(StayUpLogic.secondRingFor(window, StayUpSecondRing(1_000L, 0L, refused = true)))
	}

	@Test
	fun theDiaryOffersAnAlarmOnlyWhenNoneIsSaved()
	{
		assertTrue(UfgDiaryLogic.offersAlarm(weeksBack = 0, mornings = 0, alarms = 0))
		assertFalse(UfgDiaryLogic.offersAlarm(weeksBack = 0, mornings = 0, alarms = 1))
		assertFalse(UfgDiaryLogic.offersAlarm(weeksBack = 1, mornings = 0, alarms = 0))
		assertFalse(UfgDiaryLogic.offersAlarm(weeksBack = 0, mornings = 2, alarms = 0))

		// Not yet read
		assertFalse(UfgDiaryLogic.offersAlarm(weeksBack = 0, mornings = 0, alarms = -1))
	}

	@Test
	fun theMakerSwapsItsKeysOnlyOnceThisCodeIsPrinted()
	{
		val code = "UFG:inside:K7M2"

		// Sent to the print screen from this page
		assertTrue(UfgMakeLogic.printed(code, code, printedHere = code, draftAtOpen = ""))

		// Kept from before: the page opened on it
		assertTrue(UfgMakeLogic.printed(code, code, printedHere = "", draftAtOpen = code))

		// Kept, but neither from before nor sent from this page: not known to be on paper
		assertFalse(UfgMakeLogic.printed(code, code, printedHere = "", draftAtOpen = ""))
		assertFalse(UfgMakeLogic.printed(code, code, printedHere = "", draftAtOpen = "UFG:inside:Q9X1"))

		// Printed, then the words changed
		assertFalse(UfgMakeLogic.printed(code, "UFG:inside:Q9X1", printedHere = code, draftAtOpen = code))
		assertFalse(UfgMakeLogic.printed("", "", printedHere = "", draftAtOpen = ""))
	}

	@Test
	fun theWindowSaysRangOnlyOnceTheSecondRingsTimeHasCome()
	{
		val window = StayUpWindow(openedAt = 1_000L, deadline = 1_000L + 20 * 60_000L, alarmId = 1)
		val ring = window.deadline + 2 * 60_000L
		val kept = StayUpSecondRing(1_000L, ring)

		assertFalse(StayUpLogic.hasRungAgain(window, kept, ring - 1))
		assertTrue(StayUpLogic.hasRungAgain(window, kept, ring))
		assertTrue(StayUpLogic.hasRungAgain(window, kept, ring + 60_000L))

		// Not for a ring kept for another window, a refused one, or none known
		assertFalse(StayUpLogic.hasRungAgain(window, StayUpSecondRing(999L, ring), ring + 1))
		assertFalse(StayUpLogic.hasRungAgain(window, StayUpSecondRing(1_000L, 0L, refused = true), ring + 1))
		assertFalse(StayUpLogic.hasRungAgain(window, null, ring + 1))
	}

	@Test
	fun aTitleIsFittedToTheWidthItHas()
	{
		// A word as wide as 4 pixels a pixel of size
		val widest = { size: Float -> size * 4f }

		assertEquals(112f, UfgMainLogic.fitSize(112f, 600) { widest(it) }, 0f)
		assertEquals(75f, UfgMainLogic.fitSize(112f, 300) { widest(it) }, 0f)

		// Never past the room, where width does not scale exactly
		val uneven = { size: Float -> size * 4f + 3f }

		assertTrue(uneven(UfgMainLogic.fitSize(112f, 300) { uneven(it) }) <= 300f)

		// No width known yet: its own size
		assertEquals(112f, UfgMainLogic.fitSize(112f, 0) { widest(it) }, 0f)
	}

	/**
	 * An alarm row's line under its days (0.5.0, plan 4E): its label and how
	 * long to stay up on one line where they fit; otherwise the label whole on
	 * a line of its own, with its comma, and "stay up …" on the next; a label
	 * wider than its line cut at its last whole word that fits, and a single
	 * word too wide cut at the line's end. Never set smaller: the rule only
	 * chooses the lines. Text here is 7 units a character, the words' column
	 * 137 units wide, as 137 dp at 14 sp.
	 */
	@Test
	fun anAlarmsLabelTakesALineOfItsOwnWhereItMust()
	{
		val measure = { text: String -> text.length * 7f }

		fun lines(label: String, minutes: Int, width: Float = 137f) = UfgMainLogic.alarmLabelLines(
			"$label, stay up $minutes min", label, "$label,", "stay up $minutes min", width, "…", measure)

		// Short enough for one line
		assertEquals(listOf("Gym, stay up 20 min"), lines("Gym", 20))

		// "Weekend" always wraps so, as drawn on main
		assertEquals(listOf("Weekend,", "stay up 45 min"), lines("Weekend", 45))

		// "Run before work" stands whole on its line, the comma after it
		assertEquals(listOf("Run before work,", "stay up 20 min"), lines("Run before work", 20))

		// Wider than its line: cut at its last whole word that fits, no comma
		assertEquals(listOf("Run…", "stay up 20 min"), lines("Run before work", 20, width = 60f))
		assertEquals(listOf("Run before…", "stay up 20 min"), lines("Run before work", 20, width = 100f))

		// A single word too wide for its line: cut at the line's end
		assertEquals(listOf("Superca…", "stay up 20 min"), lines("Supercalifragilistic", 20, width = 60f))

		// Every line the rule gives fits its width
		for (width in listOf(30f, 60f, 100f, 137f))
		{
			for (line in lines("Run before work", 120, width) + lines("Supercalifragilistic", 5, width))
			{
				assertTrue("\"$line\" is wider than $width", (measure(line) <= width) || !line.endsWith("…"))
			}
		}
	}

	// ---------------------------------------- an alarm waiting to be deleted (0.4.0)

	/** An alarm as the rule sees it: its id and, for the next alarm, its time of day in minutes. */
	private data class Row(val id: Long, val at: Int)

	private val rows = listOf(Row(1, 6 * 60 + 30), Row(2, 7 * 60 + 15), Row(3, 8 * 60 + 30))

	private fun shown(waiting: Set<Long>) = UfgMainLogic.alarmsShown(rows, waiting, { it.id }) { list ->
		list.minOfOrNull { it.at }
	}

	@Test
	fun anAlarmWaitingToBeDeletedIsLeftOutOfTheListAndTheNextAlarm()
	{
		assertEquals(listOf(1L, 3L), shown(setOf(2L)).rows.map { it.id })
		assertEquals(7 * 60 + 15, shown(setOf(1L)).next)
		assertFalse(shown(setOf(1L)).empty)

		// Nothing waiting: all of them
		assertEquals(rows, shown(emptySet()).rows)
		assertEquals(6 * 60 + 30, shown(emptySet()).next)
	}

	@Test
	fun theOnlyAlarmWaitingToBeDeletedLeavesNoAlarms()
	{
		val one = UfgMainLogic.alarmsShown(listOf(Row(5, 400)), setOf(5L), { it.id }) { list -> list.firstOrNull() }

		assertTrue(one.rows.isEmpty())
		assertNull(one.next)
		assertTrue(one.empty)
	}

	@Test
	fun undoKeepsTheAlarmWhateverItIsNow()
	{
		assertEquals(UfgOfferResult.KEPT, UfgMainLogic.offerResult(UfgOfferEnd.UNDO, exists = true, locked = false))
		assertEquals(UfgOfferResult.KEPT, UfgMainLogic.offerResult(UfgOfferEnd.UNDO, exists = true, locked = true))
		assertEquals(UfgOfferResult.KEPT, UfgMainLogic.offerResult(UfgOfferEnd.UNDO, exists = false, locked = false))
	}

	@Test
	fun anyOtherEndDeletesTheAlarmUnlessItRingsOrItsWindowIsOpen()
	{
		val timedOut = UfgOfferEnd.TIMED_OUT
		val stopped = UfgOfferEnd.STOPPED
		val displaced = UfgOfferEnd.DISPLACED

		assertEquals(UfgOfferResult.DELETED, UfgMainLogic.offerResult(timedOut, exists = true, locked = false))
		assertEquals(UfgOfferResult.DELETED, UfgMainLogic.offerResult(stopped, exists = true, locked = false))
		assertEquals(UfgOfferResult.DELETED, UfgMainLogic.offerResult(displaced, exists = true, locked = false))

		// Ringing, active, or its window open (UfgAlarmActivity.isLocked)
		assertEquals(UfgOfferResult.REFUSED, UfgMainLogic.offerResult(timedOut, exists = true, locked = true))
		assertEquals(UfgOfferResult.REFUSED, UfgMainLogic.offerResult(stopped, exists = true, locked = true))
		assertEquals(UfgOfferResult.REFUSED, UfgMainLogic.offerResult(displaced, exists = true, locked = true))

		// Gone already
		assertEquals(UfgOfferResult.GONE, UfgMainLogic.offerResult(timedOut, exists = false, locked = false))
		assertEquals(UfgOfferResult.GONE, UfgMainLogic.offerResult(stopped, exists = false, locked = false))
		assertEquals(UfgOfferResult.GONE, UfgMainLogic.offerResult(displaced, exists = false, locked = false))
	}

	@Test
	fun anOfferOutlivesATurnOfThePhoneOnlyInTheSameProcessBeforeItEnds()
	{
		assertTrue(UfgMainLogic.offerSurvives(sameProcess = true, endsAt = 5_000L, now = 4_000L))
		assertTrue(UfgMainLogic.offerSurvives(sameProcess = true, endsAt = Long.MAX_VALUE, now = 4_000L))
		assertFalse(UfgMainLogic.offerSurvives(sameProcess = true, endsAt = 5_000L, now = 5_000L))
		assertFalse(UfgMainLogic.offerSurvives(sameProcess = false, endsAt = 5_000L, now = 4_000L))
	}

	// ---------------------------------------- the notices (0.4.0)

	private val notifications = UfgNoticeKind.NOTIFICATIONS
	private val exact = UfgNoticeKind.EXACT_ALARMS
	private val fullScreen = UfgNoticeKind.FULL_SCREEN
	private val overlay = UfgNoticeKind.OVERLAY
	private val allKinds = listOf(notifications, exact, fullScreen, overlay)

	@Test
	fun theFirstKindNotAllowedStandsInFullAndTheRowCountsTheOthers()
	{
		val shown = UfgMainLogic.notices(allKinds, emptySet(), inUse = false)

		assertEquals(notifications, shown.full)
		assertEquals(listOf(exact, fullScreen, overlay), shown.sheet)
		assertEquals(UfgNoticeRow.MORE, shown.row)
		assertEquals(shown, UfgMainLogic.notices(allKinds, emptySet(), inUse = true))
	}

	@Test
	fun theOnlyKindNotAllowedHasNoRowUnderIt()
	{
		val shown = UfgMainLogic.notices(listOf(overlay), emptySet(), inUse = true)

		assertEquals(overlay, shown.full)
		assertEquals(UfgNoticeRow.NONE, shown.row)
		assertFalse(shown.isEmpty)
	}

	@Test
	fun underANoticeInFullTheRowCountsWhatWasPutAwayOnlyWhileInUse()
	{
		val putAway = setOf(notifications, overlay)
		val inUse = UfgMainLogic.notices(allKinds, putAway, inUse = true)
		val idle = UfgMainLogic.notices(allKinds, putAway, inUse = false)

		assertEquals(exact, inUse.full)
		assertEquals(listOf(notifications, fullScreen, overlay), inUse.sheet)
		assertEquals(exact, idle.full)
		assertEquals(listOf(fullScreen), idle.sheet)
	}

	@Test
	fun withEverythingPutAwayOnlyTheQuietRowIsLeftWhileInUse()
	{
		val shown = UfgMainLogic.notices(listOf(exact, overlay), allKinds.toSet(), inUse = true)

		assertNull(shown.full)
		assertEquals(UfgNoticeRow.QUIET, shown.row)
		assertEquals(listOf(exact, overlay), shown.sheet)
		assertFalse(shown.isEmpty)
	}

	@Test
	fun withEverythingPutAwayAndNothingInUseThereIsNoPanel()
	{
		assertTrue(UfgMainLogic.notices(allKinds, allKinds.toSet(), inUse = false).isEmpty)
	}

	@Test
	fun withEverythingAllowedThereIsNoPanel()
	{
		assertTrue(UfgMainLogic.notices(emptyList(), setOf(exact), inUse = true).isEmpty)
	}

	@Test
	fun aStoredKindThisVersionDoesNotKnowIsIgnored()
	{
		// The names as stored: a change of any of them loses what was put away
		assertEquals(allKinds.toSet(), UfgMainLogic.noticeKinds(
			setOf("NOTIFICATIONS", "EXACT_ALARMS", "FULL_SCREEN", "OVERLAY", "BATTERY")))
		assertTrue(UfgMainLogic.noticeKinds(emptySet()).isEmpty())
	}

	/** "Allow" for notifications, with the app's notifications off unless said. */
	private fun allow(
		sdk: Int = 36,
		granted: Boolean = false,
		askedBefore: Boolean = false,
		rationale: Boolean = false,
		appOn: Boolean = false,
		channelBlocked: Boolean = false) =
		UfgMainLogic.allowNotifications(sdk, granted, askedBefore, rationale, appOn, channelBlocked)

	@Test
	fun allowAsksWhileAndroidWillStillAsk()
	{
		assertEquals(UfgAllowNotifications.ASK, allow(sdk = 33))
		assertEquals(UfgAllowNotifications.ASK, allow(askedBefore = true, rationale = true))
	}

	@Test
	fun allowOpensTheAppsSettingsWhereAndroidDoesNotAsk()
	{
		assertEquals(UfgAllowNotifications.APP_SETTINGS, allow(askedBefore = true))

		// The permission is held, and the app's notifications were switched off
		assertEquals(UfgAllowNotifications.APP_SETTINGS, allow(granted = true))

		// Both at once: the app first
		assertEquals(UfgAllowNotifications.APP_SETTINGS, allow(granted = true, channelBlocked = true))

		// Before Android 13 there is nothing to ask for
		assertEquals(UfgAllowNotifications.APP_SETTINGS, allow(sdk = 32, granted = true))
		assertEquals(UfgAllowNotifications.APP_SETTINGS, allow(sdk = 26, granted = true))
		assertEquals(UfgAllowNotifications.APP_DETAILS, allow(sdk = 25, granted = true))
	}

	@Test
	fun allowOpensTheOneChannelThatIsOff()
	{
		assertEquals(UfgAllowNotifications.CHANNEL_SETTINGS, allow(granted = true, appOn = true, channelBlocked = true))
	}

	@Test
	fun allowDoesNothingOnceItHasBeenAllowed()
	{
		assertEquals(UfgAllowNotifications.NOTHING, allow(granted = true, appOn = true))
	}

	/** Whether the main screen opens the guide, on a phone with nothing set up unless said. */
	private fun guide(
		done: Boolean = false,
		openedHere: Boolean = false,
		alarms: Int = 0,
		codePaired: Boolean = false,
		habits: Int = 0,
		hasDiary: Boolean = false,
		ringing: Boolean = false,
		windowOpen: Boolean = false) =
		UfgMainLogic.showsGuide(done, openedHere, alarms, codePaired, habits, hasDiary, ringing, windowOpen)

	@Test
	fun theGuideShowsOnlyOnAPhoneWithNothingSetUp()
	{
		assertTrue(guide())
		assertFalse(guide(alarms = 1))
		assertFalse(guide(codePaired = true))
		assertFalse(guide(habits = 1))
		assertFalse(guide(hasDiary = true))
	}

	@Test
	fun theGuideNeverShowsWhileAnAlarmRingsOrAWindowIsOpen()
	{
		assertFalse(guide(ringing = true))
		assertFalse(guide(windowOpen = true))
	}

	@Test
	fun theGuideShowsOnceAndOnceAMainScreen()
	{
		assertFalse(guide(done = true))
		assertFalse(guide(openedHere = true))
	}

	@Test
	fun aCodeStepGoesOnOnlyOnceItsSlotIsPaired()
	{
		assertEquals(UfgGuideReturn.STAYS, UfgMainLogic.guideAfterReturn(paired = false, ringing = false, windowOpen = false))
		assertEquals(UfgGuideReturn.GOES_ON, UfgMainLogic.guideAfterReturn(paired = true, ringing = false, windowOpen = false))
	}

	@Test
	fun aCodeStepEndsTheGuideWhileAnAlarmRingsOrAWindowIsOpen()
	{
		assertEquals(UfgGuideReturn.ENDS, UfgMainLogic.guideAfterReturn(paired = true, ringing = true, windowOpen = false))
		assertEquals(UfgGuideReturn.ENDS, UfgMainLogic.guideAfterReturn(paired = false, ringing = false, windowOpen = true))
	}

	@Test
	fun theNextStepSaysAPairingOnlyWhenItWasMadeOnThatVisit()
	{
		assertTrue(UfgMainLogic.guidePairedLine(UfgGuideReach.PAIRING, pairedWhenLeft = false, pairedOnReturn = true))

		// A code that was paired already when the step was left
		assertFalse(UfgMainLogic.guidePairedLine(UfgGuideReach.PAIRING, pairedWhenLeft = true, pairedOnReturn = true))

		// Nothing paired on return
		assertFalse(UfgMainLogic.guidePairedLine(UfgGuideReach.PAIRING, pairedWhenLeft = false, pairedOnReturn = false))
	}

	@Test
	fun aStepReachedByAKeySaysNoPairing()
	{
		assertFalse(UfgMainLogic.guidePairedLine(UfgGuideReach.KEY, pairedWhenLeft = false, pairedOnReturn = true))
		assertFalse(UfgMainLogic.guidePairedLine(UfgGuideReach.KEY, pairedWhenLeft = true, pairedOnReturn = true))
	}

	@Test
	fun theTypingWaitIsLockedWhileAnAlarmRingsOrAWindowIsOpen()
	{
		assertEquals(UfgTypingWait.LOCKED, UfgMainLogic.typingWait(insidePaired = true, outsidePaired = true, ringing = true, windowOpen = false))
		assertEquals(UfgTypingWait.LOCKED, UfgMainLogic.typingWait(insidePaired = true, outsidePaired = true, ringing = false, windowOpen = true))

		// With no inside code as well: one line, the lock's
		assertEquals(UfgTypingWait.LOCKED, UfgMainLogic.typingWait(insidePaired = false, outsidePaired = true, ringing = true, windowOpen = false))
		assertEquals(UfgTypingWait.LOCKED, UfgMainLogic.typingWait(insidePaired = false, outsidePaired = true, ringing = false, windowOpen = true))
	}

	@Test
	fun theTypingWaitIsUnavailableWithNoInsideCodeAndOpenOtherwise()
	{
		assertEquals(UfgTypingWait.NO_INSIDE, UfgMainLogic.typingWait(insidePaired = false, outsidePaired = true, ringing = false, windowOpen = false))
		assertEquals(UfgTypingWait.OPEN, UfgMainLogic.typingWait(insidePaired = true, outsidePaired = true, ringing = false, windowOpen = false))
	}

	/** 0.5.0, part B: with no outside code paired a sentence stops the alarm at once, so there is nothing to wait for. */
	@Test
	fun theTypingWaitIsUnavailableWithNoOutsideCodeToo()
	{
		assertEquals(UfgTypingWait.NO_OUTSIDE,
			UfgMainLogic.typingWait(insidePaired = true, outsidePaired = false, ringing = false, windowOpen = false))

		// Neither code: the inside code's line, as before
		assertEquals(UfgTypingWait.NO_INSIDE,
			UfgMainLogic.typingWait(insidePaired = false, outsidePaired = false, ringing = false, windowOpen = false))

		// Locked: one line, the lock's
		assertEquals(UfgTypingWait.LOCKED,
			UfgMainLogic.typingWait(insidePaired = true, outsidePaired = false, ringing = true, windowOpen = false))
		assertEquals(UfgTypingWait.LOCKED,
			UfgMainLogic.typingWait(insidePaired = true, outsidePaired = false, ringing = false, windowOpen = true))
	}

	/** 0.5.0, part B: how long to stay up is said only where a window would open. */
	@Test
	fun anAlarmRowSaysHowLongToStayUpOnlyWithAnOutsideCodePaired()
	{
		fun line(on: Boolean, named: Boolean, paired: Boolean) =
			UfgMainLogic.alarmLine(isOn = on, isNamed = named, outsidePaired = paired)

		assertEquals(UfgAlarmLine.NAME_AND_STAY_UP, line(on = true, named = true, paired = true))
		assertEquals(UfgAlarmLine.STAY_UP, line(on = true, named = false, paired = true))
		assertEquals(UfgAlarmLine.NAME, line(on = true, named = true, paired = false))
		assertEquals(UfgAlarmLine.NONE, line(on = true, named = false, paired = false))

		// Off says so, whatever is paired
		for (named in listOf(true, false))
		{
			for (paired in listOf(true, false))
			{
				assertEquals(UfgAlarmLine.OFF, line(on = false, named = named, paired = paired))
			}
		}
	}

	@Test
	fun theFirstAlarmSaysWhatReallyStopsIt()
	{
		val inside = StayUpLogic.hash("inside")
		val outside = StayUpLogic.hash("outside")

		assertEquals(UfgGuideStop.INSIDE_CODE, UfgMainLogic.guideStop(StayUpConfig(insideHash = inside, outsideHash = outside)))
		assertEquals(UfgGuideStop.SENTENCE, UfgMainLogic.guideStop(StayUpConfig(outsideHash = outside)))

		// gate 3: with the inside code alone the ring asks for a sentence and no window opens
		assertEquals(UfgGuideStop.NO_OUTSIDE, UfgMainLogic.guideStop(StayUpConfig(insideHash = inside)))

		// 0.5.0, part B: with neither, both are named, not the outside code alone
		assertEquals(UfgGuideStop.NO_CODES, UfgMainLogic.guideStop(StayUpConfig()))
	}

	@Test
	fun aPhoneWithAnythingSetUpIsFoundSetUp()
	{
		assertFalse(UfgMainLogic.setUpAlready(alarms = 0, codePaired = false, habits = 0, hasDiary = false))
		assertTrue(UfgMainLogic.setUpAlready(alarms = 1, codePaired = false, habits = 0, hasDiary = false))
		assertTrue(UfgMainLogic.setUpAlready(alarms = 0, codePaired = true, habits = 0, hasDiary = false))
		assertTrue(UfgMainLogic.setUpAlready(alarms = 0, codePaired = false, habits = 1, hasDiary = false))
		assertTrue(UfgMainLogic.setUpAlready(alarms = 0, codePaired = false, habits = 0, hasDiary = true))
	}

	@Test
	fun fromAndroid8TheDoorMovesOnlyWithAnimatorsOn()
	{
		assertTrue(UfgMainLogic.doorMoves(26, animatorsEnabled = { true }, durationScale = { 0f }))
		assertFalse(UfgMainLogic.doorMoves(36, animatorsEnabled = { false }, durationScale = { 1f }))
	}

	@Test
	fun beforeAndroid8ADurationScaleOfNoneMeansNoMovement()
	{
		assertFalse(UfgMainLogic.doorMoves(25, animatorsEnabled = { true }, durationScale = { 0f }))
		assertTrue(UfgMainLogic.doorMoves(24, animatorsEnabled = { false }, durationScale = { 0.5f }))
	}

	/* A ringing or window door on a short screen (part B's third mending
	   round), at 2x: drawn 392 dp, given way to no less than 336 dp, 4 dp of slack */
	private val drawn = 784
	private val least = 672
	private val slack = 8
	private val step = 8

	@Test
	fun aDoorGivesUpWhatTheRowsUnderItNeed()
	{
		assertEquals(688, ufgDoorHeightToFit(current = drawn, drawn = drawn, least = least, over = 96, slack = slack, step = step))
	}

	@Test
	fun aDoorGivesUpWholeStepsOfTheGrid()
	{
		assertEquals(680, ufgDoorHeightToFit(current = drawn, drawn = drawn, least = least, over = 97, slack = slack, step = step))
		assertEquals(680, ufgDoorHeightToFit(current = 680, drawn = drawn, least = least, over = -7, slack = slack, step = step))
	}

	@Test
	fun aDoorGivesUpNoMoreThanItsLeast()
	{
		assertEquals(least, ufgDoorHeightToFit(current = drawn, drawn = drawn, least = least, over = 200, slack = slack, step = step))
		assertEquals(least, ufgDoorHeightToFit(current = 700, drawn = drawn, least = least, over = 200, slack = slack, step = step))
	}

	@Test
	fun aDoorThatFitsOrIsWithinTheSlackKeepsItsHeight()
	{
		assertEquals(drawn, ufgDoorHeightToFit(current = drawn, drawn = drawn, least = least, over = 0, slack = slack, step = step))
		assertEquals(drawn, ufgDoorHeightToFit(current = drawn, drawn = drawn, least = least, over = slack, slack = slack, step = step))
		assertEquals(688, ufgDoorHeightToFit(current = 688, drawn = drawn, least = least, over = 0, slack = slack, step = step))
		assertEquals(drawn, ufgDoorHeightToFit(current = drawn, drawn = drawn, least = least, over = -40, slack = slack, step = step))
	}

	@Test
	fun aDoorGrowsBackWithRoomButNeverPastItsDrawnHeight()
	{
		assertEquals(728, ufgDoorHeightToFit(current = 688, drawn = drawn, least = least, over = -40, slack = slack, step = step))
		assertEquals(drawn, ufgDoorHeightToFit(current = 688, drawn = drawn, least = least, over = -400, slack = slack, step = step))
	}

	@Test
	fun aLeafThatNeedsMoreThanTheDrawnHeightKeepsTheDrawnHeight()
	{
		assertEquals(drawn, ufgDoorHeightToFit(current = drawn, drawn = drawn, least = 900, over = 96, slack = slack, step = step))
	}


	/* -------------------------------------------------------------------- */
	/* 0.5.0, 4D: the time now on the main door                              */
	/* -------------------------------------------------------------------- */

	private val utc: TimeZone = TimeZone.getTimeZone("UTC")

	/** A moment in [zone]: the date, the hour, the minute, the second and the millisecond. */
	private fun at(zone: TimeZone, y: Int, mo: Int, d: Int, h: Int, mi: Int, sec: Int = 0, ms: Int = 0): Long =
		Calendar.getInstance(zone).apply {
			clear()
			set(y, mo - 1, d, h, mi, sec)
			set(Calendar.MILLISECOND, ms)
		}.timeInMillis

	/** The door's words, in English, with the day form in [zone] as "Sat, 6:30". */
	private fun inWords(next: Long, now: Long, zone: TimeZone = utc): String =
		UfgMainLogic.nextIn(next, now, zone, UfgNextWords(
			minutes = { "in $it min" },
			hours = { h, m -> "in $h h $m min" },
			day = { SimpleDateFormat("EEE, H:mm", Locale.ENGLISH).apply { timeZone = zone }.format(Date(it)) }))

	@Test
	fun theDoorSaysTheTimeNowUnlessAjarOrOpen()
	{
		assertEquals(UfgDoorWords.DEADLINE, UfgMainLogic.doorWords(UfgMainDoor.AJAR, hasNext = true))
		assertEquals(UfgDoorWords.DEADLINE, UfgMainLogic.doorWords(UfgMainDoor.AJAR, hasNext = false))
		assertEquals(UfgDoorWords.NOW_AND_NEXT, UfgMainLogic.doorWords(UfgMainDoor.SHUT, hasNext = true))
		assertEquals(UfgDoorWords.NOW_AND_NONE, UfgMainLogic.doorWords(UfgMainDoor.SHUT, hasNext = false))
		assertEquals(UfgDoorWords.NOW_UNDER_FLOOR, UfgMainLogic.doorWords(UfgMainDoor.OPEN, hasNext = true))
		assertEquals(UfgDoorWords.NOW_UNDER_FLOOR, UfgMainLogic.doorWords(UfgMainDoor.OPEN, hasNext = false))
	}

	/** 0.5.0, part B: the deadline passed, the door says so, as the window's own does. */
	@Test
	fun theAjarDoorSaysTheTimeIsUpOnceItIs()
	{
		for (next in listOf(true, false))
		{
			assertEquals(UfgDoorWords.TIME_UP, UfgMainLogic.doorWords(UfgMainDoor.AJAR, next, isLate = true))
			assertEquals(UfgDoorWords.DEADLINE, UfgMainLogic.doorWords(UfgMainDoor.AJAR, next, isLate = false))
		}

		// No window is open: a deadline kept from before says nothing
		assertEquals(UfgDoorWords.NOW_AND_NEXT, UfgMainLogic.doorWords(UfgMainDoor.SHUT, true, isLate = true))
		assertEquals(UfgDoorWords.NOW_UNDER_FLOOR, UfgMainLogic.doorWords(UfgMainDoor.OPEN, true, isLate = true))
	}

	/** 0.5.0, part B: names 20 high every 64, from 100. */
	@Test
	fun theYardGivesUpHeightSoThatAHabitIsCutByTheBar()
	{
		val names = (0 until 5).map { (100 + 64 * it) to (120 + 64 * it) }

		fun give(bar: Int, most: Int = 48) = UfgMainLogic.yardGivesUp(names, bar, least = 8, step = 4, most = most)

		// Cut already, or the whole list above the bar
		assertEquals(0, give(174))
		assertEquals(0, give(400))

		// Between two names: the least that cuts the next one, 8 of it showing
		assertEquals(32, give(140))
		assertEquals(0, give(140, most = 28))

		// A name that shows by less than reads as cut, or hides less
		assertEquals(4, give(168))
		assertEquals(56, give(180, most = 64))
		assertEquals(0, give(180))

		// The last habit just under the bar: the whole list comes above it
		assertEquals(4, give(372))
	}

	/** 0.5.0, part B: a one-letter word stays with the word after it. */
	@Test
	fun aOneLetterWordDoesNotEndALine()
	{
		assertEquals("A\u00A0glass of water", UfgMainLogic.keepLetterWithNext("A glass of water"))
		assertEquals("Read a\u00A0book", UfgMainLogic.keepLetterWithNext("Read a book"))
		assertEquals("Vitamin D", UfgMainLogic.keepLetterWithNext("Vitamin D"))
		assertEquals("Daylight", UfgMainLogic.keepLetterWithNext("Daylight"))
	}

	@Test
	fun theInLineCountsFromTheMinuteShown()
	{
		val alarm = at(utc, 2026, 12, 9, 18, 30)

		// "10:48" with an alarm at 18:30, whatever the seconds (plan 9.8, L1)
		assertEquals("in 7 h 42 min", inWords(alarm, at(utc, 2026, 12, 9, 10, 48)))
		assertEquals("in 7 h 42 min", inWords(alarm, at(utc, 2026, 12, 9, 10, 48, 59, 999)))
		assertEquals("in 7 h 41 min", inWords(alarm, at(utc, 2026, 12, 9, 10, 49)))
	}

	@Test
	fun theInLineEdgesFallOnWholeMinutes()
	{
		val alarm = at(utc, 2026, 12, 9, 11, 48)

		// 59 s and 60 s before: the minute before the alarm's
		assertEquals("in 1 min", inWords(alarm, at(utc, 2026, 12, 9, 11, 47, 1)))
		assertEquals("in 1 min", inWords(alarm, at(utc, 2026, 12, 9, 11, 47, 0)))
		assertEquals("in 1 min", inWords(alarm, at(utc, 2026, 12, 9, 11, 47, 59, 999)))
		assertEquals("in 2 min", inWords(alarm, at(utc, 2026, 12, 9, 11, 46, 59, 999)))

		// 59 min and 60 min
		assertEquals("in 59 min", inWords(alarm, at(utc, 2026, 12, 9, 10, 49, 0)))
		assertEquals("in 1 h 0 min", inWords(alarm, at(utc, 2026, 12, 9, 10, 48, 59, 999)))
		assertEquals("in 1 h 0 min", inWords(alarm, at(utc, 2026, 12, 9, 10, 48, 0)))

		// 23 h 59 min and 24 h: a day or more away, its day and time
		val tomorrow = at(utc, 2026, 12, 10, 11, 48)

		assertEquals("in 23 h 59 min", inWords(tomorrow, at(utc, 2026, 12, 9, 11, 49, 0)))
		assertEquals("Thu, 11:48", inWords(tomorrow, at(utc, 2026, 12, 9, 11, 48, 59, 999)))
		assertEquals("Thu, 11:48", inWords(tomorrow, at(utc, 2026, 12, 9, 11, 48, 0)))
		assertEquals("Sat, 6:30", inWords(at(utc, 2026, 12, 12, 6, 30), at(utc, 2026, 12, 9, 22, 48)))
	}

	@Test
	fun theInLineCrossesMidnightAndNoon()
	{
		assertEquals("in 1 min", inWords(at(utc, 2026, 12, 10, 0, 0), at(utc, 2026, 12, 9, 23, 59, 30)))
		assertEquals("in 45 min", inWords(at(utc, 2026, 12, 10, 0, 15), at(utc, 2026, 12, 9, 23, 30)))
		assertEquals("in 6 h 30 min", inWords(at(utc, 2026, 12, 10, 6, 30), at(utc, 2026, 12, 10, 0, 0)))
		assertEquals("in 1 min", inWords(at(utc, 2026, 12, 9, 12, 0), at(utc, 2026, 12, 9, 11, 59, 59, 999)))
		assertEquals("in 1 h 30 min", inWords(at(utc, 2026, 12, 9, 12, 30), at(utc, 2026, 12, 9, 11, 0)))
		assertEquals("in 59 min", inWords(at(utc, 2026, 12, 9, 13, 0), at(utc, 2026, 12, 9, 12, 1)))
	}

	@Test
	fun theInLineFollowsTheZoneShown()
	{
		val kolkata = TimeZone.getTimeZone("Asia/Kolkata")
		val tokyo = TimeZone.getTimeZone("Asia/Tokyo")
		val next = at(utc, 2026, 12, 11, 21, 30)
		val now = at(utc, 2026, 12, 9, 22, 0)

		// The same two moments, told in another zone: the minutes are the
		// same, the day and the time are the zone's own
		assertEquals("Fri, 21:30", inWords(next, now, utc))
		assertEquals("Sat, 6:30", inWords(next, now, tokyo))
		assertEquals("Sat, 3:00", inWords(next, now, kolkata))
		assertEquals(UfgMainLogic.minutesTo(next, now, utc), UfgMainLogic.minutesTo(next, now, kolkata))
	}

	@Test
	fun theInLineCountsRealMinutesAcrossSummerTime()
	{
		val london = TimeZone.getTimeZone("Europe/London")

		// The last Sunday of March 2027: at 01:00 GMT the clocks go to 02:00
		// BST. 22:00 on the Saturday to 06:30 on the Sunday is 7 h 30 min, not
		// the 8 h 30 min the clock faces differ by
		val now = at(london, 2027, 3, 27, 22, 0)
		val alarm = at(london, 2027, 3, 28, 6, 30)

		assertEquals("in 7 h 30 min", inWords(alarm, now, london))
		// 02:00 BST, the first minute after the change, is 01:00 UTC: from
		// 00:59 GMT it is a minute away, though the faces differ by 61
		val change = at(utc, 2027, 3, 28, 1, 0)

		assertEquals("in 1 min", inWords(change, at(utc, 2027, 3, 28, 0, 59, 30), london))
		assertEquals("in 1 h 1 min", inWords(change, at(utc, 2027, 3, 27, 23, 59), london))
	}

	@Test
	fun eachOfTheTwoHalfPastOnesWhenSummerTimeEndsCountsFromItself()
	{
		val london = TimeZone.getTimeZone("Europe/London")
		val start = { millis: Long -> UfgMainLogic.minutesOfHour(millis, london) { at, _ -> at.toString() }.first().toLong() }

		// The last Sunday of October 2027: at 01:00 UTC the clocks go back from
		// 02:00 BST to 01:00 GMT, so 01:30 comes twice: at 00:30 UTC, then at
		// 01:30 UTC. An alarm at 02:30 GMT (02:30 UTC) is two hours from the
		// first and one from the second (gate 3, finding 10)
		val alarm = at(utc, 2027, 10, 31, 2, 30)
		val first = at(utc, 2027, 10, 31, 0, 30, 30)
		val second = at(utc, 2027, 10, 31, 1, 30, 30)

		assertEquals(at(utc, 2027, 10, 31, 0, 30), UfgMainLogic.minuteOf(first, london))
		assertEquals(at(utc, 2027, 10, 31, 1, 30), UfgMainLogic.minuteOf(second, london))
		assertEquals("in 2 h 0 min", inWords(alarm, first, london))
		assertEquals("in 1 h 0 min", inWords(alarm, second, london))

		// Each hour's slot starts at its own one o'clock
		assertEquals(at(utc, 2027, 10, 31, 0, 0), start(first))
		assertEquals(at(utc, 2027, 10, 31, 1, 0), start(second))
	}

	@Test
	fun theMinuteAndTheHourFollowAZoneThreeQuartersOfAnHourOff()
	{
		val kathmandu = TimeZone.getTimeZone("Asia/Kathmandu")
		val format = { millis: Long, zone: TimeZone -> SimpleDateFormat("H:mm", Locale.ENGLISH).apply { timeZone = zone }.format(Date(millis)) }

		// 04:20:30.5 UTC is 10:05:30.5 there (UTC+05:45)
		val now = at(utc, 2026, 12, 9, 4, 20, 30, 500)
		val hour = UfgMainLogic.minutesOfHour(now, kathmandu, format)

		assertEquals(at(utc, 2026, 12, 9, 4, 20), UfgMainLogic.minuteOf(now, kathmandu))
		assertEquals(60, hour.size)
		assertEquals("10:00", hour.first())
		assertEquals("10:59", hour.last())
		assertEquals(at(utc, 2026, 12, 9, 4, 15),
			UfgMainLogic.minutesOfHour(now, kathmandu) { at, _ -> at.toString() }.first().toLong())

		// 11:00 there is 05:15 UTC
		assertEquals("in 55 min", inWords(at(utc, 2026, 12, 9, 5, 15), now, kathmandu))
	}

	@Test
	fun theHourShowsEveryMinuteWhereTheClockGoesBackHalfAnHour()
	{
		// Lord Howe Island, 4 April 2027: at 15:00 UTC the clocks go back from
		// 02:00 (UTC+11) to 01:30 (UTC+10:30), so 01:30 to 01:59 come twice.
		// At each 01:45 the hour's slot holds all 60 minutes, 1:00 to 1:59
		// (gate 3's check, point 5)
		val lordHowe = TimeZone.getTimeZone("Australia/Lord_Howe")
		val format = { millis: Long, zone: TimeZone -> SimpleDateFormat("H:mm", Locale.ENGLISH).apply { timeZone = zone }.format(Date(millis)) }
		val everyMinute = (0 until 60).map { "1:%02d".format(it) }

		assertEquals(everyMinute, UfgMainLogic.minutesOfHour(at(utc, 2027, 4, 3, 14, 45), lordHowe, format))
		assertEquals(everyMinute, UfgMainLogic.minutesOfHour(at(utc, 2027, 4, 3, 15, 15), lordHowe, format))
	}

	@Test
	fun theHourSlotHoldsTheWidestMinuteOfTheHourShown()
	{
		// Widths as if each figure had its own: "1" narrow, "0" wide
		val widths = mapOf('0' to 46f, '1' to 25f, '2' to 40f, '3' to 37f, '4' to 39f, '5' to 38f, '6' to 40f,
			'7' to 36f, '8' to 43f, '9' to 40f, ':' to 21f)
		val width = { text: String -> text.sumOf { (widths[it] ?: 0f).toDouble() }.toFloat() }
		val format = { millis: Long, zone: TimeZone -> SimpleDateFormat("h:mm", Locale.ENGLISH).apply { timeZone = zone }.format(Date(millis)) }
		val ten = UfgMainLogic.minutesOfHour(at(utc, 2026, 12, 9, 22, 48), utc, format)
		val tenLater = UfgMainLogic.minutesOfHour(at(utc, 2026, 12, 9, 22, 0), utc, format)
		val eleven = UfgMainLogic.minutesOfHour(at(utc, 2026, 12, 9, 23, 5), utc, format)

		assertEquals(60, ten.size)
		assertEquals("10:00", ten.first())
		assertEquals("10:59", ten.last())
		assertEquals(ten, tenLater)

		val slot = UfgMainLogic.hourSlot(ten, width)

		// The same through the hour, and no minute wider: AM or PM stands still
		assertEquals(width("10:00"), slot)
		assertTrue(ten.all { width(it) <= slot })
		assertEquals(width("11:00"), UfgMainLogic.hourSlot(eleven, width))
		assertTrue(UfgMainLogic.hourSlot(eleven, width) < slot)
		assertEquals(0f, UfgMainLogic.hourSlot(emptyList(), width))
	}

}
