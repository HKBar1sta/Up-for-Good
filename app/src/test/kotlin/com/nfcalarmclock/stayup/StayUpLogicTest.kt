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
	private val full = StayUpConfig(enabled = true, insideHash = inside, outsideHash = outside, backupHash = backup)
	private val open = StayUpWindow(openedAt = 1_000_000, deadline = 1_000_000 + 20 * 60_000, alarmId = 3)

	@Test
	fun hashIsSha256Hex()
	{
		assertEquals("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855", StayUpLogic.hash(""))
		assertEquals(64, inside.length)
		assertFalse(inside == outside)
	}

	@Test
	fun featureIsOffUntilEnabledWithAnOutsideCode()
	{
		assertEquals(StayUpGate.NONE, StayUpLogic.gate(StayUpConfig(), StayUpWindow(), false))
		assertEquals(StayUpGate.NONE, StayUpLogic.gate(full.copy(enabled = false), StayUpWindow(), false))
		assertEquals(StayUpGate.NONE, StayUpLogic.gate(full.copy(outsideHash = ""), StayUpWindow(), false))
		assertEquals(StayUpGate.NONE, StayUpLogic.gate(full.copy(enabled = false), open, true))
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
	fun dismissIsRefusedUnlessTheRightKindOfProofCameWithIt()
	{
		fun refuses(gate: StayUpGate, alarmNfc: Boolean = false, nfc: Boolean = false,
			inside: Boolean = false, outside: Boolean = false) =
			StayUpLogic.refusesDismiss(gate, alarmNfc, nfc, inside, outside)

		// Feature off, or no inside code paired: anything goes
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
		val bare = StayUpConfig(enabled = true, outsideHash = outside)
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

}
