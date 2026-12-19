/*
 * Up for Good 0.4.0, part B (A2): tests of the rules of the ringing screen
 * and the window turned on their side, in dp (density 1).
 * Added in 2026 to a fork of NFC Alarm Clock. GPL-3.0-or-later.
 */
package com.nfcalarmclock.stayup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UfgRingWideTest
{

	/** The ringing door, with its crack; the key's column at normal text ("Scan the outside code", 156 and 48). */
	private val door = 234
	private val key = 204

	private fun columns(content: Int, narrow: Boolean, keyNeeds: Int = key): UfgRingColumns =
		UfgRingWide.columns(content, door, keyNeeds, UfgRingWide.COLUMN_GAP, UfgRingWide.WALL_GAP,
			UfgRingWide.ROWS_LEAST, narrow)

	@Test
	fun atItsWidestTheFloorHasThreeUnequalColumns()
	{
		val c = columns(UfgRingWide.CONTENT_MOST, narrow = false)

		assertEquals(219, c.doorStart)
		assertEquals(195, c.stepWidth)
		assertEquals(219, c.rowsStart)
		assertEquals(225, c.rowsWidth)
		assertEquals(468, c.keyStart)
		assertEquals(204, c.keyWidth)
	}

	@Test
	fun theDoorIsCentredAndTheRowsStandUnderIt()
	{
		for (content in listOf(544, 600, UfgRingWide.CONTENT_MOST))
		{
			val c = columns(content, narrow = content < UfgRingWide.CONTENT_MOST)

			assertTrue(kotlin.math.abs((content - door - c.doorStart) - c.doorStart) <= 1)
			assertEquals(c.doorStart, c.rowsStart)
			assertTrue(c.rowsStart + c.rowsWidth <= c.keyStart - UfgRingWide.COLUMN_GAP)
		}
	}

	@Test
	fun theWallRightOfTheDoorStartsWithTheKeysColumnOrClearOfTheCrack()
	{
		val wide = columns(UfgRingWide.CONTENT_MOST, narrow = false)
		val narrow = columns(544, narrow = true)

		assertEquals(wide.keyStart, wide.rightWallStart)
		assertEquals(UfgRingWide.CONTENT_MOST - wide.keyStart, wide.rightWallWidth)
		assertEquals(155 + door + UfgRingWide.WALL_GAP, narrow.rightWallStart)
		assertEquals(143, narrow.rightWallWidth)
		assertEquals(143, narrow.leftWallWidth)
	}

	@Test
	fun narrowTheStepLeavesTheFloor()
	{
		val c = columns(544, narrow = true)

		assertTrue(c.narrow)
		assertEquals(0, c.stepWidth)
		assertEquals(155, c.rowsStart)
		assertEquals(161, c.rowsWidth)
		assertEquals(204, c.keyWidth)
	}

	@Test
	fun theKeysColumnNarrowsBeforeTheRowsGoUnderTheirLeast()
	{
		// A larger text: the key's words would need 300
		val c = columns(544, narrow = true, keyNeeds = 300)

		assertEquals(UfgRingWide.ROWS_LEAST, c.rowsWidth)
		assertEquals(544 - 155 - UfgRingWide.COLUMN_GAP - UfgRingWide.ROWS_LEAST, c.keyWidth)
	}

	@Test
	fun theGroupIsNarrowUnderItsWidest()
	{
		assertFalse(columns(UfgRingWide.CONTENT_MOST, narrow = false).narrow)
		assertEquals(672, UfgRingWide.CONTENT_MOST)
		assertEquals(720, UfgRingWide.GROUP_MOST)
	}

	@Test
	fun theDoorIsWhatTheRoomLeavesAboveTheFloor()
	{
		// The floor at normal text: 20, two rows of 56, 16
		val floor = UfgRingWide.FLOOR_TOP + 2 * 56 + UfgRingWide.FLOOR_FOOT

		assertEquals(148, floor)
		assertEquals(172, UfgRingWide.doorHeight(room = 320, floor = floor, least = 132, step = 4))
		assertEquals(224, UfgRingWide.doorHeight(room = 372, floor = floor, least = 132, step = 4))
		assertEquals(308, UfgRingWide.doorHeight(room = 456, floor = floor, least = 132, step = 4))
	}

	@Test
	fun theGroupIsNarrowOnlyUnderItsWidestContent()
	{
		assertTrue(UfgRingWide.isNarrow(544, UfgRingWide.CONTENT_MOST))
		assertTrue(UfgRingWide.isNarrow(UfgRingWide.CONTENT_MOST - 1, UfgRingWide.CONTENT_MOST))
		assertFalse(UfgRingWide.isNarrow(UfgRingWide.CONTENT_MOST, UfgRingWide.CONTENT_MOST))
	}

	/** The window's floor at normal text: the ruler (64), the two rows (112), the key and "Not today" (104). */
	private val windowColumns = listOf(64, 2 * 56, 52 + 4 + 48)

	@Test
	fun theWindowsFloorIsAsTallAsTheRowsWithTheRulerBesideThem()
	{
		assertEquals(148, UfgRingWide.floorHeight(UfgRingWide.FLOOR_TOP, windowColumns, UfgRingWide.FLOOR_FOOT))
	}

	@Test
	fun theWindowsDoorIsWhatTheRoomLeavesAboveItsFloor()
	{
		val floor = UfgRingWide.floorHeight(UfgRingWide.FLOOR_TOP, windowColumns, UfgRingWide.FLOOR_FOOT)

		// Its leaf: 148 with AM beside the time, 180 with AM under it
		assertEquals(308, UfgRingWide.doorHeight(room = 456, floor = floor, least = 148, step = 4))
		assertEquals(188, UfgRingWide.doorHeight(room = 336, floor = floor, least = 148, step = 4))
		assertEquals(188, UfgRingWide.doorHeight(room = 336, floor = floor, least = 180, step = 4))
	}

	@Test
	fun theFloorGrowsWithItsTallestColumnAndTheDoorGivesUpTheSame()
	{
		// Time is up on a narrow phone: the lines in the rows' place take 160
		val floor = UfgRingWide.floorHeight(UfgRingWide.FLOOR_TOP, listOf(160, 104), UfgRingWide.FLOOR_FOOT)

		assertEquals(196, floor)
		assertEquals(140, UfgRingWide.doorHeight(room = 336, floor = floor, least = 84, step = 4))
	}

	@Test
	fun aFloorWithNoColumnsIsItsTopAndFoot()
	{
		assertEquals(36, UfgRingWide.floorHeight(UfgRingWide.FLOOR_TOP, emptyList(), UfgRingWide.FLOOR_FOOT))
	}

	@Test
	fun theDoorStandsOnTheGrid()
	{
		// 353 less 148 is 205: the door takes 204, the floor's foot the 1 over
		assertEquals(204, UfgRingWide.doorHeight(room = 353, floor = 148, least = 132, step = 4))
		assertEquals(180, UfgRingWide.doorHeight(room = 336, floor = 153, least = 132, step = 4))
	}

	@Test
	fun theDoorNeverGoesUnderWhatItsLeafNeeds()
	{
		assertEquals(200, UfgRingWide.doorHeight(room = 300, floor = 148, least = 200, step = 4))
	}

	@Test
	fun aWallHoldsWholeLinesAndAtLeastOne()
	{
		assertEquals(3, UfgRingWide.linesIn(height = 100, line = 32))
		assertEquals(1, UfgRingWide.linesIn(height = 10, line = 32))
		assertEquals(4, UfgRingWide.linesIn(height = 112, line = 28))
	}

	/** A line of ten characters at most, broken at spaces, as a stand-in for the screen's own text layout. */
	private fun tenAWide(text: String): Int
	{
		var lines = 1
		var used = 0

		for (word in text.split(' '))
		{
			val need = if (used == 0) word.length else used + 1 + word.length

			if ((used > 0) && (need > 10))
			{
				lines++
				used = word.length
			}
			else
			{
				used = need
			}
		}

		return lines
	}

	@Test
	fun aLineThatFitsStandsWhole()
	{
		assertEquals("Coffee on the balcony", UfgRingWide.cutAtWord("Coffee on the balcony", 3, "…", ::tenAWide))
	}

	@Test
	fun aLongerLineIsCutAtAWholeWord()
	{
		// "Coffee on" / "the" / "balcony," / "then a" / "walk": five lines
		val cut = UfgRingWide.cutAtWord("Coffee on the balcony, then a walk", 3, "…", ::tenAWide)

		assertEquals("Coffee on the balcony…", cut)
		assertTrue(tenAWide(cut) <= 3)
	}

	@Test
	fun aFirstWordTooLongAloneIsKept()
	{
		assertEquals("Extraordinarily…", UfgRingWide.cutAtWord("Extraordinarily long morning", 1, "…", ::tenAWide))
	}

}
