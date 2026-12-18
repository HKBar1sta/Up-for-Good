package com.nfcalarmclock.stayup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StayUpLogicTest
{

	private val inside = StayUpLogic.hash("inside")
	private val outside = StayUpLogic.hash("https://example.org/outside")
	private val backup = StayUpLogic.hash("backup")
	private val full = StayUpConfig(insideHash = inside, outsideHash = outside, backupHash = backup)
	private val open = StayUpWindow(openedAt = 1_000_000, deadline = 1_000_000 + 20 * 60_000, alarmId = 3)

	@Test
	fun hashIsSha256Hex()
	{
		assertEquals("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855", StayUpLogic.hash(""))
		assertEquals(64, inside.length)
		assertFalse(inside == outside)
	}

	@Test
	fun featureIsOffUntilAnOutsideCodeIsPaired()
	{
		assertEquals(StayUpGate.NONE, StayUpLogic.gate(StayUpConfig(), StayUpWindow(), false))
		assertEquals(StayUpGate.NONE, StayUpLogic.gate(full.copy(outsideHash = ""), StayUpWindow(), false))
		assertEquals(StayUpGate.NONE, StayUpLogic.gate(full.copy(outsideHash = ""), open, true))
	}

	@Test
	fun gateAsksForInsideOnAFirstRingAndOutsideOnlyOnTheWindowsOwnReRing()
	{
		assertEquals(StayUpGate.INSIDE, StayUpLogic.gate(full, StayUpWindow(), false))
		assertEquals(StayUpGate.INSIDE_OPEN, StayUpLogic.gate(full.copy(insideHash = ""), StayUpWindow(), false))
		assertEquals(StayUpGate.OUTSIDE, StayUpLogic.gate(full, open, true))
		assertEquals(StayUpGate.OUTSIDE, StayUpLogic.gate(full.copy(insideHash = ""), open, true))

		// Another alarm ringing while a window is open is an ordinary first ring
		assertEquals(StayUpGate.INSIDE, StayUpLogic.gate(full, open, false))

		// A re-ring whose window has gone is an ordinary first ring too
		assertEquals(StayUpGate.INSIDE, StayUpLogic.gate(full, StayUpWindow(), true))
	}

	@Test
	fun theServiceRefusesADismissWithoutTheRightKindOfProof()
	{
		fun refuses(gate: StayUpGate, alarmNfc: Boolean = false, nfc: Boolean = false,
			inside: Boolean = false, outside: Boolean = false) =
			StayUpLogic.refusesDismiss(gate, alarmNfc, nfc, inside, outside)

		// Feature off, or no inside code paired: the service lets a dismiss
		// through. (That the screen asks for a typed sentence first is not
		// covered by any test.)
		assertFalse(refuses(StayUpGate.NONE))
		assertFalse(refuses(StayUpGate.INSIDE_OPEN))

		// Inside: the inside code, or the alarm's own NFC tag. Not the outside code
		assertTrue(refuses(StayUpGate.INSIDE))
		assertFalse(refuses(StayUpGate.INSIDE, inside = true))
		assertTrue(refuses(StayUpGate.INSIDE, outside = true))
		assertFalse(refuses(StayUpGate.INSIDE, alarmNfc = true, nfc = true))
		assertTrue(refuses(StayUpGate.INSIDE, alarmNfc = true))
		assertTrue(refuses(StayUpGate.INSIDE, nfc = true))

		// Outside: only the outside code. Not the inside code, not NFC
		assertTrue(refuses(StayUpGate.OUTSIDE))
		assertTrue(refuses(StayUpGate.OUTSIDE, inside = true))
		assertTrue(refuses(StayUpGate.OUTSIDE, alarmNfc = true, nfc = true))
		assertFalse(refuses(StayUpGate.OUTSIDE, outside = true))
	}

	@Test
	fun codesMatchOnlyTheirOwnKind()
	{
		assertTrue(StayUpLogic.isInsideCode(full, inside))
		assertFalse(StayUpLogic.isInsideCode(full, outside))
		assertTrue(StayUpLogic.isOutsideCode(full, outside))
		assertTrue(StayUpLogic.isOutsideCode(full, backup))
		assertFalse(StayUpLogic.isOutsideCode(full, inside))

		// An unpaired (empty) code never matches an empty scan
		val bare = StayUpConfig(outsideHash = outside)
		assertFalse(StayUpLogic.isInsideCode(bare, ""))
		assertFalse(StayUpLogic.isOutsideCode(bare, ""))
		assertFalse(StayUpLogic.isOutsideCode(StayUpConfig(), ""))
	}

	@Test
	fun minutesLeftRoundsUpAndStopsAtZero()
	{
		assertEquals(20, StayUpLogic.minutesLeft(open, open.openedAt))
		assertEquals(20, StayUpLogic.minutesLeft(open, open.openedAt + 1))
		assertEquals(14, StayUpLogic.minutesLeft(open, open.openedAt + 6 * 60_000))
		assertEquals(1, StayUpLogic.minutesLeft(open, open.deadline - 1))
		assertEquals(0, StayUpLogic.minutesLeft(open, open.deadline))
		assertEquals(0, StayUpLogic.minutesLeft(open, open.deadline + 60_000))
	}

	@Test
	fun fractionUsedStaysBetweenZeroAndOne()
	{
		assertEquals(0f, StayUpLogic.fractionUsed(open, open.openedAt - 5), 0.0001f)
		assertEquals(0.5f, StayUpLogic.fractionUsed(open, open.openedAt + 10 * 60_000), 0.0001f)
		assertEquals(1f, StayUpLogic.fractionUsed(open, open.deadline + 5), 0.0001f)
		assertEquals(1f, StayUpLogic.fractionUsed(StayUpWindow(5, 5, 1), 5), 0.0001f)
	}

	@Test
	fun aWindowIsStaleOnlyWellPastItsDeadline()
	{
		assertFalse(StayUpLogic.isStale(StayUpWindow(), Long.MAX_VALUE / 2, 0))
		assertFalse(StayUpLogic.isStale(open, open.deadline + StayUpLogic.STALE_AT_OPEN_MS, StayUpLogic.STALE_AT_OPEN_MS))
		assertTrue(StayUpLogic.isStale(open, open.deadline + StayUpLogic.STALE_AT_OPEN_MS + 1, StayUpLogic.STALE_AT_OPEN_MS))
		assertFalse(StayUpLogic.isStale(open, open.deadline + StayUpLogic.STALE_AT_OPEN_MS + 1, StayUpLogic.STALE_AT_RING_MS))
	}

	@Test
	fun sentenceMatchingForgivesCaseAndSpacesButNotMissingWords()
	{
		val s = "I am choosing not to go out this morning"

		assertTrue(StayUpLogic.sentenceMatches(s, s))
		assertTrue(StayUpLogic.sentenceMatches("  i am choosing  not to go out this morning. ", s))
		assertFalse(StayUpLogic.sentenceMatches("", s))
		assertFalse(StayUpLogic.sentenceMatches("I am choosing not to go out", s))
		assertFalse(StayUpLogic.sentenceMatches("not today", s))
		assertFalse(StayUpLogic.sentenceMatches("", ""))
	}

	@Test
	fun minutesAreKeptInsideTheLimits()
	{
		assertEquals(5, StayUpLogic.clampMinutes(0))
		assertEquals(20, StayUpLogic.clampMinutes(20))
		assertEquals(120, StayUpLogic.clampMinutes(999))
	}

	@Test
	fun diaryLinesParseBackAndBadLinesAreRejected()
	{
		for (outcome in StayUpOutcome.entries)
		{
			val entry = StayUpEntry(123, 456, outcome)
			assertEquals(entry, StayUpEntry.fromLine(entry.toLine()))
		}

		assertNull(StayUpEntry.fromLine(""))
		assertNull(StayUpEntry.fromLine("1\t2"))
		assertNull(StayUpEntry.fromLine("a\t2\tNOT_TODAY"))
		assertNull(StayUpEntry.fromLine("1\t2\tSOMETHING_ELSE"))
	}

	@Test
	fun stampsFollowFromTheOutcome()
	{
		assertEquals(2, StayUpEntry(1, 2, StayUpOutcome.SCANNED_OUTSIDE).stamps)
		assertEquals(1, StayUpEntry(1, 2, StayUpOutcome.NOT_TODAY).stamps)
		assertEquals(1, StayUpEntry(1, 2, StayUpOutcome.LEFT_OPEN).stamps)
		assertEquals(1, StayUpEntry(1, 2, StayUpOutcome.RANG_UNANSWERED).stamps)
		assertEquals(0, StayUpEntry(0, 2, StayUpOutcome.ALARM_UNANSWERED).stamps)
	}

	@Test
	fun aMadeCodeCarriesItsSubtitleAndIsRecognisedAgain()
	{
		val text = StayUpLogic.payload("  Front gate,   on the letterbox ",
			StayUpLogic.kindLine(StayUpSlot.OUTSIDE, "4F7K"))

		assertEquals("Front gate, on the letterbox\nUp for Good outside code 4F7K", text)
		assertEquals("Front gate, on the letterbox", StayUpLogic.subtitleOf(text))
		assertEquals(StayUpSlot.OUTSIDE, StayUpLogic.madeFor(text))
		assertEquals("4F7K", StayUpLogic.tagOf(text))
		assertEquals(StayUpSlot.INSIDE, StayUpLogic.madeFor("Bed\nUp for Good inside code 4F7K"))
		assertEquals(StayUpSlot.BACKUP, StayUpLogic.madeFor("Bus stop\nUp for Good backup code 4F7K"))

		// Not one of ours
		assertNull(StayUpLogic.subtitleOf("https://example.org"))
		assertNull(StayUpLogic.subtitleOf("Front gate\nsomething else"))
		assertNull(StayUpLogic.subtitleOf("\nUp for Good outside code 4F7K"))

		// Something that only begins like one of ours is not one either
		for (other in listOf(
			"Front gate\nUp for Good",
			"Front gate\nUp for Good is a nice app",
			"Front gate\nUp for Good outside code 4F7",
			"Front gate\nUp for Good outside code 4F7K9",
			"Front gate\nUp for Good outside code 4f7k",
			"Front gate\nUp for Good outside code 4F0K",
			"Front gate\nUp for Good garden code 4F7K",
			"Front  gate\nUp for Good outside code 4F7K",
			"Front\ngate\nUp for Good outside code 4F7K"))
		{
			assertNull(other, StayUpLogic.subtitleOf(other))
		}

		assertEquals("", StayUpLogic.tagOf("Front gate\nsomething else"))
	}

	@Test
	fun tagsAreFourCharactersFromTheUnambiguousAlphabetAndMostlyDiffer()
	{
		val tags = (1..50).map { StayUpLogic.newTag(java.util.Random(it.toLong())) }

		assertTrue(tags.all { it.length == 4 })
		assertTrue(tags.none { it.contains('0') || it.contains('O') || it.contains('1') || it.contains('I') })
		assertTrue(tags.toSet().size > 40)
	}

	@Test
	fun slotsReadAndWriteTheirOwnCode()
	{
		val config = StayUpConfig().with(StayUpSlot.BACKUP, "h", "Bus stop", "t")

		assertEquals("h", config.hash(StayUpSlot.BACKUP))
		assertEquals("Bus stop", config.label(StayUpSlot.BACKUP))
		assertEquals("t", config.text(StayUpSlot.BACKUP))
		assertEquals("", config.hash(StayUpSlot.OUTSIDE))
		assertFalse(config.isActive)
		assertTrue(config.with(StayUpSlot.OUTSIDE, "o", "", "").isActive)
	}

	@Test
	fun theDiaryShowsOneEntryADayTheOneThatGotFurthest()
	{
		val day = 24 * 60 * 60 * 1000L
		val starts = listOf(0L, day, 2 * day)
		val entries = listOf(
			StayUpEntry(0, 100, StayUpOutcome.ALARM_UNANSWERED),
			StayUpEntry(200, 300, StayUpOutcome.SCANNED_OUTSIDE),
			StayUpEntry(400, 500, StayUpOutcome.NOT_TODAY),
			StayUpEntry(2 * day + 5, 2 * day + 9, StayUpOutcome.LEFT_OPEN))
		val rows = StayUpLogic.entryPerDay(entries, starts)

		assertEquals(StayUpOutcome.SCANNED_OUTSIDE, rows[0]?.outcome)
		assertNull(rows[1])
		assertEquals(StayUpOutcome.LEFT_OPEN, rows[2]?.outcome)

		// Of two entries that got equally far, the earlier one
		val tied = StayUpLogic.entryPerDay(listOf(
			StayUpEntry(600, 700, StayUpOutcome.NOT_TODAY),
			StayUpEntry(400, 500, StayUpOutcome.LEFT_OPEN)), starts)

		assertEquals(500L, tied[0]?.closedAt)

		// A day runs from its start up to, not including, the next start
		val edge = StayUpLogic.entryPerDay(listOf(
			StayUpEntry(day - 10, day - 1, StayUpOutcome.NOT_TODAY),
			StayUpEntry(day - 5, day, StayUpOutcome.SCANNED_OUTSIDE)), starts)

		assertEquals(StayUpOutcome.NOT_TODAY, edge[0]?.outcome)
		assertEquals(StayUpOutcome.SCANNED_OUTSIDE, edge[1]?.outcome)
	}

	@Test
	fun typingInPlaceOfTheInsideCodeOpensOnlyAfterTheWait()
	{
		val start = 1_000_000L
		val minute = 60_000L

		assertFalse(StayUpLogic.typingAllowed(start, start, 3))
		assertFalse(StayUpLogic.typingAllowed(start, start + 3 * minute - 1, 3))
		assertTrue(StayUpLogic.typingAllowed(start, start + 3 * minute, 3))

		// Not when the start of the ring is unknown, or the clock went backwards
		assertFalse(StayUpLogic.typingAllowed(0, start + 60 * minute, 3))
		assertFalse(StayUpLogic.typingAllowed(start, start - minute, 3))

		// The wait stays between one and ten minutes whatever is stored
		assertFalse(StayUpLogic.typingAllowed(start, start + minute - 1, 0))
		assertTrue(StayUpLogic.typingAllowed(start, start + minute, 0))
		assertFalse(StayUpLogic.typingAllowed(start, start + 10 * minute - 1, 99))
		assertTrue(StayUpLogic.typingAllowed(start, start + 10 * minute, 99))
	}

	@Test
	fun theWordsToTypeAreFiveDifferentOnesAndChange()
	{
		val a = StayUpLogic.freshWords(java.util.Random(1))
		val b = StayUpLogic.freshWords(java.util.Random(2))

		assertEquals(5, a.split(" ").size)
		assertEquals(5, a.split(" ").toSet().size)
		assertTrue(a != b)
		assertTrue(StayUpLogic.sentenceMatches("  " + a.uppercase() + " ", a))
		assertFalse(StayUpLogic.sentenceMatches(b, a))
	}

	@Test
	fun aTypedStopIsKeptInTheDiaryAndOldLinesStillRead()
	{
		val typed = StayUpEntry(10, 20, StayUpOutcome.SCANNED_OUTSIDE, typed = true)
		val plain = StayUpEntry(10, 20, StayUpOutcome.SCANNED_OUTSIDE)

		assertEquals(typed, StayUpEntry.fromLine(typed.toLine()))
		assertEquals(plain, StayUpEntry.fromLine(plain.toLine()))
		assertEquals(plain, StayUpEntry.fromLine("10\t20\tSCANNED_OUTSIDE"))
		assertNull(StayUpEntry.fromLine("10\t20\tSCANNED_OUTSIDE\tsomething"))

		val day = 24 * 60 * 60 * 1000L

		// Newest first. Two typed stops on one day count once
		val diary = listOf(
			StayUpEntry(3 * day + 50, 3 * day + 60, StayUpOutcome.NOT_TODAY, typed = true),
			StayUpEntry(3 * day + 10, 3 * day + 20, StayUpOutcome.SCANNED_OUTSIDE, typed = true),
			StayUpEntry(2 * day + 30, 2 * day + 40, StayUpOutcome.SCANNED_OUTSIDE, typed = true),
			StayUpEntry(day + 10, day + 20, StayUpOutcome.SCANNED_OUTSIDE),
			StayUpEntry(1, 2, StayUpOutcome.SCANNED_OUTSIDE, typed = true))

		assertEquals(2, StayUpLogic.typedRun(diary))
		assertEquals(0, StayUpLogic.typedRun(diary.drop(3)))

		// An alarm that was not answered ends the run
		assertEquals(1, StayUpLogic.typedRun(listOf(diary[0],
			StayUpEntry(0, 2 * day + 45, StayUpOutcome.ALARM_UNANSWERED), diary[2])))

		// What the diary counts as scanned
		assertEquals(1, diary[1].scans)
		assertFalse(diary[1].insideScanned)
		assertEquals(0, diary[0].scans)
		assertEquals(2, diary[3].scans)
	}

	@Test
	fun aDeliveryForTheOpenWindowIsAccepted()
	{
		assertTrue(StayUpLogic.deliveryIsFor(open, open.openedAt))
	}

	@Test
	fun aDeliveryForAnotherWindowIsRefused()
	{
		assertFalse(StayUpLogic.deliveryIsFor(open, open.openedAt - 60_000))
	}

	@Test
	fun aDeliveryWithNoWindowOpenIsRefused()
	{
		assertFalse(StayUpLogic.deliveryIsFor(StayUpWindow(), open.openedAt))
	}

	@Test
	fun aDeliveryWithoutAnIdentityIsRefusedWhileAWindowIsOpen()
	{
		assertFalse(StayUpLogic.deliveryIsFor(open, 0L))
	}

	@Test
	fun aDeliveryWithoutAnIdentityIsRefusedWithNoWindowOpen()
	{
		assertFalse(StayUpLogic.deliveryIsFor(StayUpWindow(), 0L))
	}

	// ------------------------------------------------ undo, a slot's code (0.4.0)

	private val removedInside = StayUpSlotCode(inside, "Bathroom mirror", "")
	private val emptyInside = full.copy(insideHash = "")

	@Test
	fun aRemovedCodeGoesBackIntoItsEmptySlot()
	{
		assertNull(StayUpLogic.slotRestoreRefusal(emptyInside, emptyList(), null, StayUpSlot.INSIDE, inside,
			locked = false))
	}

	@Test
	fun aRemovedCodeDoesNotGoBackWhileLocked()
	{
		assertEquals(StayUpUndoRefusal.LOCKED, StayUpLogic.slotRestoreRefusal(emptyInside, emptyList(), null,
			StayUpSlot.INSIDE, removedInside.hash, locked = true))
	}

	@Test
	fun aRemovedCodeDoesNotGoBackOnceItsSlotHoldsACodeAgain()
	{
		val again = emptyInside.copy(insideHash = StayUpLogic.hash("another"))

		assertEquals(StayUpUndoRefusal.SLOT_TAKEN, StayUpLogic.slotRestoreRefusal(again, emptyList(), null,
			StayUpSlot.INSIDE, removedInside.hash, locked = false))

		// Also when it is the same code, paired again by scanning it
		assertEquals(StayUpUndoRefusal.SLOT_TAKEN, StayUpLogic.slotRestoreRefusal(full, emptyList(), null,
			StayUpSlot.INSIDE, removedInside.hash, locked = false))
	}

	@Test
	fun aRemovedCodeDoesNotGoBackOnceItIsInUseElsewhere()
	{
		val habit = Habit(1, "A walk outside", hash = inside)
		val stored = MorningList(openedAt = 1_000L, closesAt = 2_000L, items = listOf(MorningItem(1, "A walk outside",
			hash = inside)))

		// In another slot
		assertEquals(StayUpUndoRefusal.CODE_IN_USE, StayUpLogic.slotRestoreRefusal(emptyInside.copy(backupHash = inside),
			emptyList(), null, StayUpSlot.INSIDE, inside, locked = false))

		// On a habit
		assertEquals(StayUpUndoRefusal.CODE_IN_USE, StayUpLogic.slotRestoreRefusal(emptyInside, listOf(habit), null,
			StayUpSlot.INSIDE, inside, locked = false))

		// On the stored morning list, though the habit has let it go (and
		// whether or not that list's time is up)
		assertEquals(StayUpUndoRefusal.CODE_IN_USE, StayUpLogic.slotRestoreRefusal(emptyInside,
			listOf(habit.copy(hash = "")), stored, StayUpSlot.INSIDE, inside, locked = false))
	}

	// ---------------------------------------- what a ring asks for (0.4.0)

	private fun asks(config: StayUpConfig, window: StayUpWindow, isReRing: Boolean): StayUpAsk =
		StayUpLogic.asksFor(StayUpLogic.gate(config, window, isReRing))

	@Test
	fun aFirstRingAsksForTheInsideCodeOnlyWithBothCodesPaired()
	{
		assertEquals(StayUpAsk.INSIDE_CODE, asks(full, StayUpWindow(), isReRing = false))

		// Also an ordinary alarm while a window is open
		assertEquals(StayUpAsk.INSIDE_CODE, asks(full, open, isReRing = false))
	}

	@Test
	fun withACodeMissingARingAsksForASentence()
	{
		// No inside code; an inside code alone; neither
		assertEquals(StayUpAsk.SENTENCE, asks(full.copy(insideHash = ""), StayUpWindow(), isReRing = false))
		assertEquals(StayUpAsk.SENTENCE, asks(full.copy(outsideHash = ""), StayUpWindow(), isReRing = false))
		assertEquals(StayUpAsk.SENTENCE, asks(StayUpConfig(), StayUpWindow(), isReRing = false))
	}

	@Test
	fun aSecondRingAsksForTheOutsideCode()
	{
		assertEquals(StayUpAsk.OUTSIDE_CODE, asks(full, open, isReRing = true))
		assertEquals(StayUpAsk.OUTSIDE_CODE, asks(full.copy(insideHash = ""), open, isReRing = true))
	}

	@Test
	fun theNudgeNamesTheSecondRingUnlessItWasRefusedForThisWindow()
	{
		val ringAt = open.deadline + 2 * 60_000L

		assertEquals(ringAt, StayUpLogic.nudgeNames(open, StayUpSecondRing(open.openedAt, ringAt)))

		// Not known in memory, as after a restart: the two are set together
		assertEquals(ringAt, StayUpLogic.nudgeNames(open, null))
		assertNull(StayUpLogic.nudgeNames(open, StayUpSecondRing(open.openedAt, 0L, refused = true)))

		// Refused for an earlier window: that says nothing of this one
		assertEquals(ringAt, StayUpLogic.nudgeNames(open, StayUpSecondRing(999L, 0L, refused = true)))
	}

}
