/*
 * Up for Good 0.5.0, run 2a: the rule from the stored look to the modes
 * asked of the system, on each branch of Android (plan 4A, 10.1, 11.2, 12.1).
 * Added in 2026 to a fork of NFC Alarm Clock. GPL-3.0-or-later.
 */
package com.nfcalarmclock.stayup

import android.app.UiModeManager
import androidx.appcompat.app.AppCompatDelegate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UfgLookRuleTest
{

	private val follow = UfgLook.Choice.FOLLOW
	private val light = UfgLook.Choice.LIGHT
	private val dark = UfgLook.Choice.DARK

	@Test
	fun aMissingOrUnknownValueIsFollowThePhone()
	{
		assertEquals(follow, UfgLook.choiceOf(null))
		assertEquals(follow, UfgLook.choiceOf(""))
		assertEquals(follow, UfgLook.choiceOf("Dark"))
		assertEquals(follow, UfgLook.choiceOf("sepia"))
		assertEquals(follow, UfgLook.choiceOf("follow"))
		assertEquals(light, UfgLook.choiceOf("light"))
		assertEquals(dark, UfgLook.choiceOf("dark"))
	}

	@Test
	fun belowAndroid12AppCompatAloneIsAsked()
	{
		for (lock in UfgLook.Lock.entries)
		{
			assertEquals(UfgLookRequest(null, AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM),
				UfgLook.request(UfgLook.choiceOf(null), 30, lock))
			assertEquals(UfgLookRequest(null, AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM),
				UfgLook.request(UfgLook.choiceOf("sepia"), 24, lock))
			assertEquals(UfgLookRequest(null, AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM), UfgLook.request(follow, 29, lock))
			assertEquals(UfgLookRequest(null, AppCompatDelegate.MODE_NIGHT_NO), UfgLook.request(light, 30, lock))
			assertEquals(UfgLookRequest(null, AppCompatDelegate.MODE_NIGHT_YES), UfgLook.request(dark, 24, lock))
		}
	}

	@Test
	fun fromAndroid12ThePlatformAloneIsAskedAndAppCompatLeftFollowing()
	{
		val unlocked = UfgLook.Lock.UNLOCKED

		assertEquals(UfgLookRequest(UiModeManager.MODE_NIGHT_AUTO, null), UfgLook.request(UfgLook.choiceOf(null), 31, unlocked))
		assertEquals(UfgLookRequest(UiModeManager.MODE_NIGHT_AUTO, null), UfgLook.request(UfgLook.choiceOf("x"), 36, unlocked))
		assertEquals(UfgLookRequest(UiModeManager.MODE_NIGHT_AUTO, null), UfgLook.request(follow, 31, unlocked))
		assertEquals(UfgLookRequest(UiModeManager.MODE_NIGHT_NO, null), UfgLook.request(light, 33, unlocked))
		assertEquals(UfgLookRequest(UiModeManager.MODE_NIGHT_YES, null), UfgLook.request(dark, 36, unlocked))
	}

	@Test
	fun beforeTheFirstUnlockAppCompatStandsInAndThePlatformIsNotAsked()
	{
		val locked = UfgLook.Lock.LOCKED

		assertEquals(UfgLookRequest(null, AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM), UfgLook.request(follow, 31, locked))
		assertEquals(UfgLookRequest(null, AppCompatDelegate.MODE_NIGHT_NO), UfgLook.request(light, 36, locked))
		assertEquals(UfgLookRequest(null, AppCompatDelegate.MODE_NIGHT_YES), UfgLook.request(dark, 36, locked))
	}

	@Test
	fun afterAnUnlockWhoseHandOnDidNotFinishBothAreAskedFromOneChoice()
	{
		val since = UfgLook.Lock.UNLOCKED_SINCE_LOCKED_START

		assertEquals(UfgLookRequest(UiModeManager.MODE_NIGHT_AUTO, AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM),
			UfgLook.request(follow, 31, since))
		assertEquals(UfgLookRequest(UiModeManager.MODE_NIGHT_NO, AppCompatDelegate.MODE_NIGHT_NO),
			UfgLook.request(light, 36, since))
		assertEquals(UfgLookRequest(UiModeManager.MODE_NIGHT_YES, AppCompatDelegate.MODE_NIGHT_YES),
			UfgLook.request(dark, 36, since))
	}

	@Test
	fun theHandOnSetsThePlatformAndPutsAppCompatBackToFollowing()
	{
		for (choice in UfgLook.Choice.entries)
		{
			assertEquals(UfgLookRequest(UfgLook.platformMode(choice), AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM),
				UfgLook.handOnRequest(choice))
		}
	}

	@Test
	fun theToneFollowsThePhoneOnlyUnderFollow()
	{
		assertTrue(UfgLook.nightWith(follow, phoneNight = true))
		assertFalse(UfgLook.nightWith(follow, phoneNight = false))
		assertFalse(UfgLook.nightWith(light, phoneNight = true))
		assertTrue(UfgLook.nightWith(dark, phoneNight = false))
	}

}
