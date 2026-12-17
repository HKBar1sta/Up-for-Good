/*
 * Up for Good: tests of the morning habits' rules.
 * Added in 2026 to a fork of NFC Alarm Clock. GPL-3.0-or-later.
 */
package com.nfcalarmclock.stayup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StayUpHabitLogicTest
{

	private val minute = 60_000L
	private val water = Habit(1, "A glass of water")
	private val walk = Habit(2, "A walk outside", hash = StayUpLogic.hash("walk code"))
	private val light = Habit(3, "Daylight")
	private val habits = listOf(water, walk, light)
	private val opened = 1_000_000L
	private val list = StayUpHabitLogic.openMorning(habits, opened, 120)!!

	@Test
	fun onlyTheOutsideCodeOpensAList()
	{
		assertTrue(StayUpHabitLogic.opensList(StayUpOutcome.SCANNED_OUTSIDE))
		assertFalse(StayUpHabitLogic.opensList(StayUpOutcome.NOT_TODAY))
		assertFalse(StayUpHabitLogic.opensList(StayUpOutcome.LEFT_OPEN))
		assertFalse(StayUpHabitLogic.opensList(StayUpOutcome.RANG_UNANSWERED))
		assertFalse(StayUpHabitLogic.opensList(StayUpOutcome.ALARM_UNANSWERED))
	}

	@Test
	fun noHabitsNoList()
	{
		assertNull(StayUpHabitLogic.openMorning(emptyList(), opened, 120))

		assertEquals(opened, list.openedAt)
		assertEquals(opened + 120 * minute, list.closesAt)
		assertEquals(listOf(1L, 2L, 3L), list.items.map { it.habitId })
		assertEquals(walk.hash, list.items[1].hash)
		assertTrue(list.items.none { it.isDone })
		assertFalse(list.finished)

		// The time it stays is kept inside its limits
		assertEquals(opened + 30 * minute, StayUpHabitLogic.openMorning(habits, opened, 1)!!.closesAt)
		assertEquals(opened + 360 * minute, StayUpHabitLogic.openMorning(habits, opened, 9999)!!.closesAt)
	}

	@Test
	fun theTimeTheListStaysMovesInHalfHours()
	{
		assertEquals(120, StayUpHabitLogic.clampMorningMinutes(120))
		assertEquals(30, StayUpHabitLogic.clampMorningMinutes(0))
		assertEquals(360, StayUpHabitLogic.clampMorningMinutes(1000))
		assertEquals(150, StayUpHabitLogic.stepMorningMinutes(120, 1))
		assertEquals(90, StayUpHabitLogic.stepMorningMinutes(120, -1))
		assertEquals(30, StayUpHabitLogic.stepMorningMinutes(30, -1))
		assertEquals(360, StayUpHabitLogic.stepMorningMinutes(360, 1))
		assertEquals(90, StayUpHabitLogic.stepMorningMinutes(75, 1))
	}

	@Test
	fun aListIsOpenFromItsStartUpToItsEnd()
	{
		assertFalse(StayUpHabitLogic.isOpen(null, opened))
		assertFalse("clock set back", StayUpHabitLogic.isOpen(list, opened - 1))
		assertTrue(StayUpHabitLogic.isOpen(list, opened))
		assertTrue(StayUpHabitLogic.isOpen(list, list.closesAt - 1))
		assertFalse(StayUpHabitLogic.isOpen(list, list.closesAt))
		assertFalse(StayUpHabitLogic.isOpen(list, list.closesAt + 1))
		assertFalse(StayUpHabitLogic.isOpen(list.copy(finished = true), opened + 1))
		assertFalse(StayUpHabitLogic.isOpen(list.copy(openedAt = 0), 1))

		assertFalse(StayUpHabitLogic.hasEnded(null, opened))
		assertFalse(StayUpHabitLogic.hasEnded(list, opened + 1))
		assertTrue(StayUpHabitLogic.hasEnded(list, list.closesAt))
		assertTrue(StayUpHabitLogic.hasEnded(list.copy(finished = true), opened + 1))
	}

	@Test
	fun tickUndoAndAllDone()
	{
		val now = opened + 5 * minute
		val one = StayUpHabitLogic.tick(list, opened, 1, now)!!

		assertTrue(one.items[0].isDone)
		assertFalse(StayUpHabitLogic.allDone(one))

		// Twice is refused; undo, and tick again
		assertNull(StayUpHabitLogic.tick(one, opened, 1, now + 1))
		val undone = StayUpHabitLogic.untick(one, opened, 1, now + 2)!!
		assertFalse(undone.items[0].isDone)
		assertNull(StayUpHabitLogic.untick(undone, opened, 1, now + 3))
		assertTrue(StayUpHabitLogic.tick(undone, opened, 1, now + 4)!!.items[0].isDone)

		// A habit with a code is ticked only by its own code
		assertNull(StayUpHabitLogic.tick(one, opened, 2, now))
		assertNull(StayUpHabitLogic.tick(one, opened, 2, now, StayUpLogic.hash("another code")))
		val two = StayUpHabitLogic.tick(one, opened, 2, now, walk.hash)!!
		assertTrue(two.items[1].isDone)

		// and its tick is undone by a tap
		assertFalse(StayUpHabitLogic.untick(two, opened, 2, now)!!.items[1].isDone)

		// A habit that is not on the list
		assertNull(StayUpHabitLogic.tick(two, opened, 99, now))

		val all = StayUpHabitLogic.tick(two, opened, 3, now)!!
		assertTrue(StayUpHabitLogic.allDone(all))
		assertFalse(StayUpHabitLogic.allDone(null))
		assertFalse(StayUpHabitLogic.allDone(list.copy(items = emptyList())))

		// "Done" only once everything is ticked
		assertNull(StayUpHabitLogic.finish(two, opened, now))
		assertTrue(StayUpHabitLogic.finish(all, opened, now)!!.finished)
	}

	@Test
	fun aChangeForAnotherListOrOneThatHasEndedIsRefused()
	{
		val now = opened + minute

		// Another list is stored
		assertNull(StayUpHabitLogic.tick(list, opened + 1, 1, now))
		assertNull(StayUpHabitLogic.untick(StayUpHabitLogic.tick(list, opened, 1, now), opened - 1, 1, now))

		// No list at all
		assertNull(StayUpHabitLogic.tick(null, opened, 1, now))

		// Finished
		assertNull(StayUpHabitLogic.tick(list.copy(finished = true), opened, 1, now))

		// Run out, or the clock was set back
		assertNull(StayUpHabitLogic.tick(list, opened, 1, list.closesAt))
		assertNull(StayUpHabitLogic.tick(list, opened, 1, opened - 1))
		val ticked = StayUpHabitLogic.tick(list, opened, 1, now)!!
		assertNull(StayUpHabitLogic.untick(ticked, opened, 1, list.closesAt))

		val all = habits.fold(list) { l, h -> StayUpHabitLogic.tick(l, opened, h.id, now, h.hash)!! }
		assertNull(StayUpHabitLogic.finish(all, opened, list.closesAt))
		assertNull(StayUpHabitLogic.finish(all, opened + 1, now))
	}

	@Test
	fun namesAreGivenInTheOrderTheyWereTickedEvenIfTheClockGoesBack()
	{
		val a = StayUpHabitLogic.tick(list, opened, 3, opened + 10 * minute)!!
		val b = StayUpHabitLogic.tick(a, opened, 1, opened + 5 * minute)!!

		assertEquals(listOf("Daylight", "A glass of water"), StayUpHabitLogic.doneNames(b))
		assertEquals(HabitLine(opened, listOf("Daylight", "A glass of water")), StayUpHabitLogic.lineOf(b))

		// Nothing ticked: no line
		assertNull(StayUpHabitLogic.lineOf(list))
		assertNull(StayUpHabitLogic.lineOf(null))
		assertEquals(emptyList<String>(), StayUpHabitLogic.doneNames(null))
	}

	@Test
	fun addingRenamingMovingAndRemovingRefuseWhatTheyShould()
	{
		val added = StayUpHabitLogic.add(habits, "  Some   movement ", 4)

		assertTrue(added.isOk)
		assertEquals("Some movement", added.habits.last().name)
		assertEquals(4L, added.habits.last().id)

		assertEquals(HabitRefusal.EMPTY, StayUpHabitLogic.add(habits, "   ", 4).refusal)
		assertEquals(HabitRefusal.TOO_LONG, StayUpHabitLogic.add(habits, "x".repeat(41), 4).refusal)
		assertTrue(StayUpHabitLogic.add(habits, "x".repeat(40), 4).isOk)
		assertEquals(HabitRefusal.SAME_NAME, StayUpHabitLogic.add(habits, "daylight", 4).refusal)
		assertEquals(habits, StayUpHabitLogic.add(habits, "daylight", 4).habits)

		val eight = (1L..8L).map { Habit(it, "Habit $it") }
		assertEquals(HabitRefusal.TOO_MANY, StayUpHabitLogic.add(eight, "One more", 9).refusal)
		assertTrue(StayUpHabitLogic.add(eight.dropLast(1), "One more", 9).isOk)

		// Rename: tidied, and the habit may change the case of its own name
		assertEquals("Sunlight", StayUpHabitLogic.rename(habits, 3, " Sunlight ").habits[2].name)
		assertEquals("DAYLIGHT", StayUpHabitLogic.rename(habits, 3, "DAYLIGHT").habits[2].name)
		assertEquals(HabitRefusal.SAME_NAME, StayUpHabitLogic.rename(habits, 3, "a glass of water").refusal)
		assertEquals(HabitRefusal.EMPTY, StayUpHabitLogic.rename(habits, 3, "").refusal)
		assertEquals(HabitRefusal.TOO_LONG, StayUpHabitLogic.rename(habits, 3, "y".repeat(41)).refusal)
		assertEquals(HabitRefusal.NOT_FOUND, StayUpHabitLogic.rename(habits, 9, "Tea").refusal)

		// Move: up, down, and at either end it stays
		assertEquals(listOf(1L, 3L, 2L), StayUpHabitLogic.move(habits, 3, -1).habits.map { it.id })
		assertEquals(listOf(2L, 1L, 3L), StayUpHabitLogic.move(habits, 1, 1).habits.map { it.id })
		assertEquals(listOf(1L, 2L, 3L), StayUpHabitLogic.move(habits, 1, -1).habits.map { it.id })
		assertEquals(listOf(1L, 2L, 3L), StayUpHabitLogic.move(habits, 3, 1).habits.map { it.id })
		assertEquals(HabitRefusal.NOT_FOUND, StayUpHabitLogic.move(habits, 9, 1).refusal)

		// Remove
		assertEquals(listOf(1L, 3L), StayUpHabitLogic.remove(habits, 2).habits.map { it.id })
		assertEquals(HabitRefusal.NOT_FOUND, StayUpHabitLogic.remove(habits, 9).refusal)

		// A code on and off; off takes its text with it
		val coded = StayUpHabitLogic.setCode(habits, 1, "h", "t").habits[0]
		assertEquals(Habit(1, "A glass of water", "h", "t"), coded)
		assertEquals(water, StayUpHabitLogic.setCode(listOf(coded), 1, "", "t").habits[0])
	}

	@Test
	fun aCodeInUseAnywhereElseClashes()
	{
		val inside = StayUpLogic.hash("inside")
		val outside = StayUpLogic.hash("outside")
		val config = StayUpConfig(insideHash = inside, outsideHash = outside)

		// A slot's code, for a habit; a habit's code, for a slot
		assertTrue(StayUpHabitLogic.codeClash(config, habits, null, inside, exceptHabitId = 1))
		assertTrue(StayUpHabitLogic.codeClash(config, habits, null, walk.hash, exceptSlot = StayUpSlot.BACKUP))
		assertTrue(StayUpHabitLogic.codeClash(config, habits, null, walk.hash, exceptHabitId = 1))

		// Its own place is no clash
		assertFalse(StayUpHabitLogic.codeClash(config, habits, null, walk.hash, exceptHabitId = 2))
		assertFalse(StayUpHabitLogic.codeClash(config, habits, null, inside, exceptSlot = StayUpSlot.INSIDE))
		assertFalse(StayUpHabitLogic.codeClash(config, habits, null, StayUpLogic.hash("new"), exceptHabitId = 1))
		assertFalse(StayUpHabitLogic.codeClash(config, habits, null, ""))

		// A code taken off a habit this morning is still on the open list
		val off = StayUpHabitLogic.setCode(habits, 2, "", "").habits

		assertFalse(StayUpHabitLogic.codeClash(config, off, null, walk.hash, exceptSlot = StayUpSlot.BACKUP))
		assertTrue(StayUpHabitLogic.codeClash(config, off, list, walk.hash, exceptSlot = StayUpSlot.BACKUP))
		assertTrue(StayUpHabitLogic.codeClash(config, off, list, walk.hash, exceptHabitId = 3))
		assertFalse(StayUpHabitLogic.codeClash(config, off, list, walk.hash, exceptHabitId = 2))
	}

	@Test
	fun aHabitSheetIsNeverTakenForASlotsSheet()
	{
		val text = StayUpLogic.payload("A walk outside", StayUpHabitLogic.habitKindLine("K7M2"))

		assertEquals("A walk outside\nUp for Good habit code K7M2", text)
		assertEquals(StayUpMadeKind.HABIT, StayUpLogic.madeKind(text))
		assertNull(StayUpLogic.madeFor(text))
		assertEquals("A walk outside", StayUpLogic.subtitleOf(text))
		assertEquals("K7M2", StayUpLogic.tagOf(text))

		for (slot in StayUpSlot.entries)
		{
			val made = StayUpLogic.payload("Door", StayUpLogic.kindLine(slot, "K7M2"))

			assertEquals(slot, StayUpLogic.madeFor(made))
			assertEquals(StayUpLogic.kindOf(slot), StayUpLogic.madeKind(made))
		}

		assertNull(StayUpLogic.madeKind("Door\nUp for Good habit code K7M"))
		assertNull(StayUpLogic.madeKind("Door\nUp for Good habits code K7M2"))
		assertNull(StayUpLogic.madeKind("https://example.org"))
	}

	@Test
	fun textsRoundTripWithTabsNewLinesAndBackslashes()
	{
		val odd = "Tab\there, new\nline and a \\ backslash \\t"

		assertEquals(odd, StayUpHabitLogic.unescape(StayUpHabitLogic.escape(odd)))
		assertFalse(StayUpHabitLogic.escape(odd).contains('\t'))
		assertFalse(StayUpHabitLogic.escape(odd).contains('\n'))

		val made = StayUpLogic.payload("A walk outside", StayUpHabitLogic.habitKindLine("K7M2"))
		val stored = listOf(
			Habit(1, "Water \\ tea"),
			Habit(2, "A walk outside", StayUpLogic.hash(made), made),
			Habit(7, "Other", StayUpLogic.hash("4006381333931")))

		assertEquals(stored, StayUpHabitLogic.decodeHabits(StayUpHabitLogic.encodeHabits(stored)))

		// A list, ticked, with an odd name, and finished
		val morning = MorningList(5, 10, true, listOf(
			MorningItem(1, "Water \\ tea", "", 7),
			MorningItem(2, "A walk outside", StayUpLogic.hash(made), 0)))

		assertEquals(morning, StayUpHabitLogic.decodeMorning(StayUpHabitLogic.encodeMorning(morning)))

		// A diary line
		val line = HabitLine(42, listOf("Tab\tname", "Plain"))

		assertEquals(line, StayUpHabitLogic.decodeLine(StayUpHabitLogic.encodeLine(line)))
	}

	@Test
	fun textsThatCannotBeReadGiveNothingAndNeverThrow()
	{
		for (bad in listOf("", "\t\t\t", "x\ty\tz\tw", "1\tname", "1\tname\t\t\t", "1\tbad \\q\t\t", "\\", "0\tZero\t\t"))
		{
			assertEquals(bad, emptyList<Habit>(), StayUpHabitLogic.decodeHabits(bad))
		}

		assertEquals(emptyList<Habit>(), StayUpHabitLogic.decodeHabits(null))

		// A line that can be read is kept beside one that cannot; ids once
		assertEquals(listOf(water), StayUpHabitLogic.decodeHabits("1\tA glass of water\t\t\nnonsense\n1\tAgain\t\t"))

		for (bad in listOf(null, "", "x", "1\t2", "1\t2\t1", "1\t2\t2\n1\ta\t\t0", "1\t2\t0\n1\ta\t\tx",
			"1\t2\t0\n1\ta\t\t0\n1\tb\t\t0", "0\t2\t0\n1\ta\t\t0", "1\t2\t0\n1\ta\t\t-4"))
		{
			assertNull(bad, StayUpHabitLogic.decodeMorning(bad))
		}

		assertNull(StayUpHabitLogic.decodeLine(""))
		assertNull(StayUpHabitLogic.decodeLine("x\tName"))
		assertNull(StayUpHabitLogic.decodeLine("42"))
		assertNull(StayUpHabitLogic.decodeLine("42\tbad \\q"))
		assertNotNull(StayUpHabitLogic.decodeLine("42\tName\r"))
	}

	@Test
	fun theDiaryListsTheNamesDoneEachDayOnceAndAListWrittenTwiceOnce()
	{
		val day = 24 * 60 * 60 * 1000L
		val starts = listOf(0L, day, 2 * day)
		val lines = listOf(
			HabitLine(day + 500, listOf("Daylight")),
			HabitLine(100, listOf("Written first", "and let go")),
			HabitLine(100, listOf("Water", "A walk outside")),
			HabitLine(300, listOf("A walk outside", "Breakfast")),
			HabitLine(2 * day - 1, listOf("Late")))
		val days = StayUpHabitLogic.habitsPerDay(lines, starts)

		assertEquals(listOf("Water", "A walk outside", "Breakfast"), days[0])
		assertEquals(listOf("Daylight", "Late"), days[1])
		assertEquals(emptyList<String>(), days[2])

		// A list belongs to the day it opened on
		assertEquals(listOf(listOf("Edge"), emptyList()),
			StayUpHabitLogic.habitsPerDay(listOf(HabitLine(day, listOf("Edge"))), listOf(day, 2 * day)))
	}

	// ------------------------------------------------- undo, a habit (0.4.0)

	private val config = StayUpConfig(insideHash = StayUpLogic.hash("inside"), outsideHash = StayUpLogic.hash("outside"))

	@Test
	fun aRemovedHabitGoesBackAtItsPlaceInTheListAsItIsNow()
	{
		val removed = StayUpHabitLogic.remove(habits, 2).habits
		val now = StayUpHabitLogic.add(removed, "Breakfast", 4).habits

		// The list as it is now, with the habit at its old place: not the earlier list
		assertEquals(listOf(water, walk, light, Habit(4, "Breakfast")),
			StayUpHabitLogic.restore(now, RemovedHabit(walk, 1, ""), config, null).habits)
		assertNull(StayUpHabitLogic.restore(now, RemovedHabit(walk, 1, ""), config, null).refusal)
	}

	@Test
	fun aRemovedHabitGoesToTheEndOfAListThatIsNowShorter()
	{
		assertEquals(listOf(water, light),
			StayUpHabitLogic.restore(listOf(water), RemovedHabit(light, 2, ""), config, null).habits)
	}

	@Test
	fun aRemovedHabitDoesNotGoBackIfSomethingTookItsPlace()
	{
		val eight = (10L..17L).map { Habit(it, "Habit $it") }

		assertEquals(StayUpUndoRefusal.LIST_FULL,
			StayUpHabitLogic.restore(eight, RemovedHabit(walk, 1, ""), config, null).refusal)
		assertEquals(StayUpUndoRefusal.SAME_NAME,
			StayUpHabitLogic.restore(listOf(water, Habit(9, "a walk OUTSIDE")), RemovedHabit(walk, 1, ""), config,
				null).refusal)
		assertEquals(StayUpUndoRefusal.SAME_ID,
			StayUpHabitLogic.restore(listOf(water, Habit(2, "Stretch")), RemovedHabit(walk, 1, ""), config, null).refusal)

		// Its code paired as a slot, or on another habit, since
		assertEquals(StayUpUndoRefusal.CODE_IN_USE,
			StayUpHabitLogic.restore(listOf(water), RemovedHabit(walk, 1, ""), config.copy(backupHash = walk.hash),
				null).refusal)
		assertEquals(StayUpUndoRefusal.CODE_IN_USE,
			StayUpHabitLogic.restore(listOf(water.copy(hash = walk.hash)), RemovedHabit(walk, 1, ""), config,
				null).refusal)

		// A refusal leaves the list as it is
		assertEquals(eight, StayUpHabitLogic.restore(eight, RemovedHabit(walk, 1, ""), config, null).habits)
	}

	@Test
	fun aRemovedHabitsOwnItemOnTheStoredListIsNoClash()
	{
		val others = listOf(water, light)

		// This morning's list still holds the removed habit, with its code
		assertNull(StayUpHabitLogic.restore(others, RemovedHabit(walk, 1, ""), config, list).refusal)

		// Another habit's item with that code is a clash
		val stored = list.copy(items = list.items + MorningItem(9, "Stretch", walk.hash))

		assertEquals(StayUpUndoRefusal.CODE_IN_USE,
			StayUpHabitLogic.restore(others, RemovedHabit(walk, 1, ""), config, stored).refusal)
	}

	// -------------------------------------------- undo, a habit's code (0.4.0)

	private val unpaired = StayUpHabitLogic.setCode(habits, 2, "", "").habits
	private val walkCode = RemovedHabitCode(2, walk.hash, "A walk outside\nUp for Good habit code W3RK", "")

	@Test
	fun aHabitsCodeGoesBackWhileNothingHasTakenItsPlace()
	{
		val result = StayUpHabitLogic.restoreCode(unpaired, walkCode, "", config, list)

		assertNull(result.refusal)
		assertEquals(walk.copy(text = walkCode.text), result.habits[1])
		assertEquals(listOf(water, light), listOf(result.habits[0], result.habits[2]))
	}

	@Test
	fun aHabitsCodeDoesNotGoBackIfTheHabitOrItsCodeHasChanged()
	{
		// The habit is gone
		assertEquals(StayUpUndoRefusal.HABIT_GONE,
			StayUpHabitLogic.restoreCode(listOf(water, light), walkCode, "", config, null).refusal)

		// It has a code again
		assertEquals(StayUpUndoRefusal.HAS_CODE,
			StayUpHabitLogic.restoreCode(StayUpHabitLogic.setCode(habits, 2, StayUpLogic.hash("new"), "").habits,
				walkCode, "", config, null).refusal)

		// A new code was made for it since
		assertEquals(StayUpUndoRefusal.NEW_DRAFT,
			StayUpHabitLogic.restoreCode(unpaired, walkCode, "A walk outside\nUp for Good habit code Q9X1", config,
				null).refusal)

		// Its code is now a slot's, or another habit's
		assertEquals(StayUpUndoRefusal.CODE_IN_USE,
			StayUpHabitLogic.restoreCode(unpaired, walkCode, "", config.copy(backupHash = walk.hash), null).refusal)
		assertEquals(StayUpUndoRefusal.CODE_IN_USE,
			StayUpHabitLogic.restoreCode(unpaired.map { if (it.id == 3L) it.copy(hash = walk.hash) else it }, walkCode,
				"", config, null).refusal)

		// A refusal leaves the habits as they are
		assertEquals(unpaired, StayUpHabitLogic.restoreCode(unpaired, walkCode, "x", config, null).habits)
	}

}
