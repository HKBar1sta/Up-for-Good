/*
 * Up for Good 0.5.0, run 2a: the look put in force through the real paths:
 * the app's own start (NacNfcAlarmClockApplication.onCreate), a pill on
 * Settings, and the first unlock, on Android 11 (AppCompat) and Android 16
 * (the platform), with the app's own Hilt (plan 10.1, 10.2, 11.1 to 11.3,
 * 12.1, 12.3, 12.6; 9.8's look on screen).
 * Added in 2026 to a fork of NFC Alarm Clock. GPL-3.0-or-later.
 */
package com.nfcalarmclock.stayup

import android.app.UiModeManager
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.UserManager
import android.view.PixelCopy
import android.view.View
import android.view.Window
import android.view.accessibility.AccessibilityManager
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatDelegate
import com.nfcalarmclock.NacNfcAlarmClockApplication
import com.nfcalarmclock.R
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowUserManager

/**
 * The setters, watched: each call is written down, then made, unless it is
 * made to fail.
 */
class UfgLookRecorder : UfgLook.Setters
{

	val calls = mutableListOf<String>()
	var failPlatform = false
	var failAppCompat = false

	override fun platform(context: Context, mode: Int)
	{
		calls.add("platform $mode")
		check(!failPlatform) { "made to fail" }
		UfgLook.System.platform(context, mode)
	}

	override fun appCompat(mode: Int)
	{
		calls.add("appCompat $mode")
		check(!failAppCompat) { "made to fail" }
		UfgLook.System.appCompat(mode)
	}

}

/**
 * The person unlocks the phone just after the app starts to watch for it:
 * the watch is registered, and its broadcast has not come (plan 12.1).
 */
@Implements(UserManager::class)
class UfgUnlockAsWatchedShadow : ShadowUserManager()
{

	@Implementation
	public override fun isUserUnlocked(): Boolean = UfgLookTesting.watchRegistered()

}

/**
 * A copy of the page that waits to be answered by the test, as a phone may
 * keep it waiting, or that is refused (0.5.0, gate 3, findings 4 and 5).
 */
@Implements(PixelCopy::class)
class UfgHeldCopyShadow
{

	companion object
	{
		/** The copies asked for and not yet answered: the picture each fills, and whom to tell. */
		val waiting = mutableListOf<Pair<Bitmap, PixelCopy.OnPixelCopyFinishedListener>>()

		/** Refuse each copy, as for a window with no surface. */
		var refuse = false

		@JvmStatic
		@Implementation
		fun request(source: Window, dest: Bitmap, listener: PixelCopy.OnPixelCopyFinishedListener, listenerThread: Handler)
		{
			require(!refuse) { "no surface to copy" }
			waiting.add(dest to listener)
		}

		fun forget()
		{
			waiting.clear()
			refuse = false
		}
	}

}

/** What the look's tests share. */
object UfgLookTesting
{

	/** Whether UfgLook's watch for the first unlock is registered. */
	fun watchRegistered(): Boolean =
		shadowOf(RuntimeEnvironment.getApplication()).registeredReceivers.any {
			it.intentFilter.hasAction(Intent.ACTION_USER_UNLOCKED)
				&& it.broadcastReceiver.javaClass.name.startsWith(UfgLook::class.java.name)
		}

	/**
	 * Let AppCompat forget the screens earlier tests in this process left
	 * standing: a change of its mode would otherwise make them again, in a
	 * simulated phone that is gone.
	 */
	fun forgetOtherScreens()
	{
		val field = AppCompatDelegate::class.java.getDeclaredField("sActivityDelegates")

		field.isAccessible = true
		(field.get(null) as MutableCollection<*>).clear()
	}

	/** Below Android 13 a receiver not exported asks for the app's own permission. */
	fun allowOwnReceivers(app: android.app.Application)
	{
		shadowOf(app).grantPermissions(app.packageName + ".DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION")
	}

}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = NacNfcAlarmClockApplication::class, sdk = [30, 36])
class UfgLookStartTest
{

	private lateinit var app: NacNfcAlarmClockApplication

	private val recorder = UfgLookRecorder()

	private val platformBranch get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

	/** The screens a test opened, closed at its end. */
	private val opened = mutableListOf<org.robolectric.android.controller.ActivityController<*>>()

	@Before
	fun begin()
	{
		app = RuntimeEnvironment.getApplication() as NacNfcAlarmClockApplication
		UfgLookTesting.forgetOtherScreens()
		UfgLookTesting.allowOwnReceivers(app)
	}

	@After
	fun end()
	{
		for (controller in opened)
		{
			controller.pause().stop().destroy()
		}

		// These outlive a test: the process is the same
		UfgLook.forgetProcess(app)
		UfgLookFade.forget()
		UfgHeldCopyShadow.forget()
		AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM)
		setDurationScale(1f)
	}

	private fun prefs(): SharedPreferences =
		app.createDeviceProtectedStorageContext().getSharedPreferences("up_for_good", Context.MODE_PRIVATE)

	/** The app's own start, as in a new process, with the setters watched. */
	private fun start()
	{
		UfgLook.forgetProcess(app)
		UfgLook.setters = recorder
		recorder.calls.clear()
		app.onCreate()
		idle()
	}

	private fun idle() = shadowOf(Looper.getMainLooper()).idle()

	private fun <T : android.app.Activity> open(kind: Class<T>): org.robolectric.android.controller.ActivityController<T> =
		Robolectric.buildActivity(kind).setup().also { opened.add(it) }

	private fun platformNow(): Int = shadowOf(app.getSystemService(UiModeManager::class.java)).applicationNightMode

	/** What putting [choice] in force asks for on this branch, unlocked. */
	private fun asked(choice: UfgLook.Choice): List<String> =
		if (platformBranch) listOf("platform ${UfgLook.platformMode(choice)}")
		else listOf("appCompat ${UfgLook.appCompatMode(choice)}")

	private fun setDurationScale(scale: Float)
	{
		android.animation.ValueAnimator::class.java.getMethod("setDurationScale", Float::class.javaPrimitiveType)
			.invoke(null, scale)
	}

	// ------------------------------------------------------------ start-up

	@Test
	fun theStoredChoiceSeededBeforeTheStartIsAskedFor()
	{
		for (choice in UfgLook.Choice.entries)
		{
			prefs().edit().putString(UfgLook.KEY, choice.stored).commit()
			start()

			assertEquals("$choice", asked(choice), recorder.calls)

			if (platformBranch)
			{
				assertEquals(UfgLook.platformMode(choice), platformNow())
			}
			else
			{
				assertEquals(UfgLook.appCompatMode(choice), AppCompatDelegate.getDefaultNightMode())
			}
		}
	}

	@Test
	fun theStartLeaves040sKeysAsTheyAreAndNeverWritesTheLook()
	{
		val store = StayUpStore(app)
		val now = System.currentTimeMillis()

		store.config = StayUpConfig(insideHash = StayUpLogic.hash("inside"), outsideHash = StayUpLogic.hash("outside"))
		store.window = StayUpWindow(openedAt = now - 60_000L, deadline = now + 19 * 60_000L, alarmId = 3)
		store.setMinutesFor(3, 35)
		store.typingWaitMinutes = 5
		store.morningMinutes = 150
		store.noticesPutAway = setOf(UfgNoticeKind.OVERLAY)

		val before = prefs().all.toMap()

		start()
		assertEquals(before, prefs().all.toMap())
		assertFalse(prefs().contains(UfgLook.KEY))
		assertEquals(asked(UfgLook.Choice.FOLLOW), recorder.calls)

		prefs().edit().putString(UfgLook.KEY, "sepia").commit()

		val unknown = prefs().all.toMap()

		start()
		assertEquals(unknown, prefs().all.toMap())
		assertEquals("sepia", prefs().getString(UfgLook.KEY, null))
		assertEquals(asked(UfgLook.Choice.FOLLOW), recorder.calls)
	}

	@Test
	fun theStartBuildsNoStoreSo010sCodesStay()
	{
		// 0.1.0: the old switch off, codes paired, no window open. Building
		// StayUpStore would let the codes go
		prefs().edit()
			.putBoolean("enabled", false)
			.putString("inside_hash", StayUpLogic.hash("inside"))
			.putString("outside_hash", StayUpLogic.hash("outside"))
			.putString(UfgLook.KEY, UfgLook.Choice.DARK.stored)
			.commit()

		val before = prefs().all.toMap()

		start()
		assertEquals(before, prefs().all.toMap())
		assertEquals(asked(UfgLook.Choice.DARK), recorder.calls)
	}

	@Test
	fun aValueNotTextOrAFailureAtASetterLetsTheStartGoOn()
	{
		// The key holds something other than text: read as "Follow the phone"
		// (0.5.0, gate 3, finding 8), and left in place
		prefs().edit().putInt(UfgLook.KEY, 2).commit()
		start()
		assertEquals(asked(UfgLook.Choice.FOLLOW), recorder.calls)
		assertEquals(2, prefs().all[UfgLook.KEY])

		// Each setter of this branch
		prefs().edit().putString(UfgLook.KEY, UfgLook.Choice.DARK.stored).commit()
		recorder.failPlatform = platformBranch
		recorder.failAppCompat = !platformBranch
		recorder.calls.clear()
		UfgLook.forgetProcess(app)
		UfgLook.setters = recorder
		app.onCreate()
		assertEquals(asked(UfgLook.Choice.DARK), recorder.calls)

		// The same choice is open to a retry
		recorder.failPlatform = false
		recorder.failAppCompat = false
		recorder.calls.clear()
		UfgLook.apply(app, UfgLook.Choice.DARK)
		assertEquals(asked(UfgLook.Choice.DARK), recorder.calls)
	}

	// ------------------------------------------------------------ deduplication

	@Test
	fun theSameToneChosenTwiceIsAskedForOnce()
	{
		start()
		recorder.calls.clear()
		UfgLook.apply(app, UfgLook.Choice.DARK)
		UfgLook.apply(app, UfgLook.Choice.DARK)
		assertEquals(asked(UfgLook.Choice.DARK), recorder.calls)
	}

	@Test
	fun darkThenFollowOnADarkPhoneStillAsksForFollow()
	{
		RuntimeEnvironment.setQualifiers("+night")
		start()
		UfgLook.apply(app, UfgLook.Choice.DARK)
		recorder.calls.clear()
		UfgLook.apply(app, UfgLook.Choice.FOLLOW)
		assertEquals(asked(UfgLook.Choice.FOLLOW), recorder.calls)
	}

	@Test
	fun aRetryOfLightAfterAFailureIsAskedForAgain()
	{
		start()
		recorder.failPlatform = platformBranch
		recorder.failAppCompat = !platformBranch
		assertTrue(runCatching { UfgLook.apply(app, UfgLook.Choice.LIGHT) }.isFailure)

		recorder.failPlatform = false
		recorder.failAppCompat = false
		recorder.calls.clear()
		UfgLook.apply(app, UfgLook.Choice.LIGHT)
		assertEquals(asked(UfgLook.Choice.LIGHT), recorder.calls)
	}

	@Test
	fun darkAgainAfterAFailedLightIsAskedFor()
	{
		start()
		UfgLook.apply(app, UfgLook.Choice.DARK)
		recorder.failPlatform = platformBranch
		recorder.failAppCompat = !platformBranch
		assertTrue(runCatching { UfgLook.apply(app, UfgLook.Choice.LIGHT) }.isFailure)

		recorder.failPlatform = false
		recorder.failAppCompat = false
		recorder.calls.clear()
		UfgLook.apply(app, UfgLook.Choice.DARK)
		assertEquals(asked(UfgLook.Choice.DARK), recorder.calls)
	}

	@Test
	fun aScreenResumedAfterAnApplyAsksForNothing()
	{
		start()
		UfgLook.apply(app, UfgLook.Choice.LIGHT)
		recorder.calls.clear()

		val settings = open(UfgSettingsActivity::class.java)

		settings.pause().stop().restart().start().resume()
		idle()
		assertTrue(recorder.calls.isEmpty())
	}

	// ------------------------------------------------------------ the pane

	@Test
	fun aPillWritesTheKeyAndAsksForTheModeOnceHoweverOftenItIsTapped()
	{
		start()
		recorder.calls.clear()

		val settings = open(UfgSettingsActivity::class.java).get()
		val light = settings.findViewById<TextView>(R.id.ufg_settings_light)

		// On a light phone "Light" leaves the tone as it is
		light.performClick()
		idle()
		light.performClick()
		idle()
		light.performClick()
		idle()

		assertEquals("light", prefs().getString(UfgLook.KEY, null))
		assertEquals(asked(UfgLook.Choice.LIGHT), recorder.calls)
		assertTrue(light.isSelected)
		assertFalse(settings.findViewById<View>(R.id.ufg_settings_follow).isSelected)
		assertTrue(light.createAccessibilityNodeInfo().isSelected)
		assertEquals("Light", light.createAccessibilityNodeInfo().text.toString())
	}

	@Test
	fun whenTheWriteFailsNothingIsPutInForce()
	{
		start()
		recorder.calls.clear()

		val settings = open(UfgSettingsActivity::class.java).get()
		val folder = File(app.createDeviceProtectedStorageContext().dataDir, "shared_prefs")

		prefs().edit().putString("other", "kept").commit()
		assertTrue(folder.setWritable(false))

		try
		{
			settings.findViewById<View>(R.id.ufg_settings_dark).performClick()
			idle()
		}
		finally
		{
			folder.setWritable(true)
		}

		assertTrue(recorder.calls.isEmpty())
		assertNull(prefs().getString(UfgLook.KEY, null))
		assertTrue(settings.findViewById<View>(R.id.ufg_settings_follow).isSelected)
		assertFalse(settings.findViewById<View>(R.id.ufg_settings_dark).isSelected)
	}

	@Test
	@Config(sdk = [36])
	fun aLateCaptureForAnEarlierTapIsLetGo()
	{
		start()
		recorder.calls.clear()

		val settings = open(UfgSettingsActivity::class.java).get()

		// "Dark" on a light phone: the page is taken (the simulated phone
		// answers at once), then "Light", which leaves the tone as it is, at once
		settings.findViewById<View>(R.id.ufg_settings_dark).performClick()

		val first = settings.lookToken

		settings.findViewById<View>(R.id.ufg_settings_light).performClick()
		assertTrue(settings.lookToken != first)
		assertNull(UfgLookFade.heldToken)
		recorder.calls.clear()

		// A late answer for "Dark", as a phone may give it, is let go
		val late = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888)

		settings.onCaptured(first, UfgLook.Choice.DARK, late, android.view.PixelCopy.SUCCESS)
		idle()

		assertTrue(late.isRecycled)
		assertNull(UfgLookFade.heldToken)
		assertTrue(recorder.calls.isEmpty())
		assertEquals("light", prefs().getString(UfgLook.KEY, null))
	}

	@Test
	@Config(sdk = [36])
	fun aCaptureForTheLastTapIsKeptAndPutsTheChoiceInForce()
	{
		start()
		recorder.calls.clear()

		val settings = open(UfgSettingsActivity::class.java).get()

		settings.findViewById<View>(R.id.ufg_settings_dark).performClick()
		idle()

		assertEquals(settings.lookToken, UfgLookFade.heldToken)
		assertEquals(asked(UfgLook.Choice.DARK), recorder.calls)

		// Unclaimed, it goes after 2 s
		shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(UfgLookFade.KEEP_MS + 1))
		assertNull(UfgLookFade.heldToken)
	}

	@Test
	@Config(sdk = [36])
	fun thePageMadeAgainFadesFromThePictureTakingNoTouchesAndHiddenFromTheReader()
	{
		start()

		val controller = open(UfgSettingsActivity::class.java)
		val before = controller.get()

		before.findViewById<View>(R.id.ufg_settings_dark).performClick()
		idle()
		assertEquals(before.lookToken, UfgLookFade.heldToken)

		// Watch the page made again for the picture laid over it, and taken off
		val added = mutableListOf<View>()
		val removed = mutableListOf<View>()
		val watch = object : android.app.Application.ActivityLifecycleCallbacks
		{
			override fun onActivityCreated(activity: android.app.Activity, saved: android.os.Bundle?)
			{
				(activity.window.decorView as android.view.ViewGroup).setOnHierarchyChangeListener(
					object : android.view.ViewGroup.OnHierarchyChangeListener
					{
						override fun onChildViewAdded(parent: View, child: View) { added.add(child) }
						override fun onChildViewRemoved(parent: View, child: View) { removed.add(child) }
					})
			}

			override fun onActivityStarted(activity: android.app.Activity) {}
			override fun onActivityResumed(activity: android.app.Activity) {}
			override fun onActivityPaused(activity: android.app.Activity) {}
			override fun onActivityStopped(activity: android.app.Activity) {}
			override fun onActivitySaveInstanceState(activity: android.app.Activity, out: android.os.Bundle) {}
			override fun onActivityDestroyed(activity: android.app.Activity) {}
		}

		// The platform makes the page again; the simulated phone does not, so
		// the test does. (It also runs the 200 ms fade to its end within the
		// recreation, so the picture is seen through the watch)
		app.registerActivityLifecycleCallbacks(watch)

		try
		{
			controller.recreate()
			idle()
		}
		finally
		{
			app.unregisterActivityLifecycleCallbacks(watch)
		}

		val after = controller.get()
		val over = added.filterIsInstance<android.widget.ImageView>().singleOrNull()

		assertTrue("not made again", after !== before)
		assertNotNull("no picture over the page", over)
		assertNull(UfgLookFade.heldToken)
		assertFalse(over!!.isClickable)
		assertFalse(over.isFocusable)
		assertEquals(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS, over.importantForAccessibility)
		assertTrue(after.findViewById<View>(R.id.ufg_settings_dark).isSelected)

		// The fade ends, and the picture goes with it
		shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(UfgLookFade.FADE_MS + 50))
		assertTrue(over in removed)
		assertNull(after.fading)
		assertNull(over.parent)
	}

	@Test
	@Config(sdk = [30], qualifiers = "w360dp-h360dp-port-notnight-xhdpi", fontScale = 2f)
	fun withMovementReducedTheChangeIsAtOnceAndKeepsTheScrollPlaceAndFocus()
	{
		start()
		setDurationScale(0f)

		val access = app.getSystemService(AccessibilityManager::class.java)

		shadowOf(access).setEnabled(true)
		shadowOf(access).setTouchExplorationEnabled(true)

		val controller = open(UfgSettingsActivity::class.java)
		val before = controller.get()
		val scroll = before.findViewById<ScrollView>(R.id.ufg_settings_scroll)

		assertTrue("the page does not scroll", scroll.getChildAt(0).height > scroll.height)
		scroll.scrollTo(0, 40)
		before.findViewById<View>(R.id.ufg_settings_dark).performClick()
		idle()

		// AppCompat made the page again, in dark, with no picture over it
		val after = controller.get()
		val dark = after.findViewById<TextView>(R.id.ufg_settings_dark)

		assertTrue("not made again", after !== before)
		assertTrue(ufgIsNight(after))
		assertNull(after.fading)
		assertEquals(40, after.findViewById<ScrollView>(R.id.ufg_settings_scroll).scrollY)
		assertTrue(dark.isSelected)
		assertTrue("the focus is not on \"Dark\"", dark.createAccessibilityNodeInfo().isAccessibilityFocused)
	}

	// ------------------------------------------------------------ before the first unlock

	@Test
	@Config(sdk = [36])
	fun aProcessStartedLockedSetsAppCompatAloneUntilTheUnlock()
	{
		val manager = app.getSystemService(UiModeManager::class.java)

		manager.setApplicationNightMode(UiModeManager.MODE_NIGHT_NO)
		shadowOf(app.getSystemService(UserManager::class.java)).setUserUnlocked(false)
		prefs().edit().putString(UfgLook.KEY, UfgLook.Choice.DARK.stored).commit()
		start()

		assertEquals(listOf("appCompat ${AppCompatDelegate.MODE_NIGHT_YES}"), recorder.calls)
		assertEquals(AppCompatDelegate.MODE_NIGHT_YES, AppCompatDelegate.getDefaultNightMode())
		assertEquals(UiModeManager.MODE_NIGHT_NO, platformNow())
		assertTrue(UfgLook.watchingUnlock)
	}

	/**
	 * Gate 3's check of finding 14: from a start where Dark is nowhere in
	 * force (the platform light, the phone light), a stored "Dark" is handed
	 * on to the platform at the first unlock, and AppCompat goes back to
	 * following it. A hand-on that does not happen leaves the platform light
	 * and fails here.
	 */
	@Test
	@Config(sdk = [36])
	fun theFirstUnlockHandsAStoredDarkOnFromALightStart()
	{
		app.getSystemService(UiModeManager::class.java).setApplicationNightMode(UiModeManager.MODE_NIGHT_NO)
		prefs().edit().putString(UfgLook.KEY, UfgLook.Choice.DARK.stored).commit()

		val users = shadowOf(app.getSystemService(UserManager::class.java))

		users.setUserUnlocked(false)
		start()
		assertEquals(UiModeManager.MODE_NIGHT_NO, platformNow())

		users.setUserUnlocked(true)
		app.sendBroadcast(Intent(Intent.ACTION_USER_UNLOCKED))
		idle()

		assertEquals(listOf("appCompat ${AppCompatDelegate.MODE_NIGHT_YES}",
			"platform ${UiModeManager.MODE_NIGHT_YES}", "appCompat ${AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM}"),
			recorder.calls)
		assertEquals(UiModeManager.MODE_NIGHT_YES, platformNow())
		assertEquals(AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM, AppCompatDelegate.getDefaultNightMode())
		assertFalse(UfgLook.watchingUnlock)
	}

	@Test
	@Config(sdk = [36])
	fun theFirstUnlockHandsOnOnceAndThenThePhoneIsFollowed()
	{
		// A platform "Dark" left from before; "Follow the phone" stored
		app.getSystemService(UiModeManager::class.java).setApplicationNightMode(UiModeManager.MODE_NIGHT_YES)
		prefs().edit().putString(UfgLook.KEY, UfgLook.Choice.FOLLOW.stored).commit()

		val users = shadowOf(app.getSystemService(UserManager::class.java))

		users.setUserUnlocked(false)
		start()
		assertEquals(listOf("appCompat ${AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM}"), recorder.calls)

		// The unlock, in the same process
		users.setUserUnlocked(true)
		app.sendBroadcast(Intent(Intent.ACTION_USER_UNLOCKED))
		idle()

		val handOn = listOf("appCompat ${AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM}",
			"platform ${UiModeManager.MODE_NIGHT_AUTO}", "appCompat ${AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM}")

		assertEquals(handOn, recorder.calls)
		assertEquals(UiModeManager.MODE_NIGHT_AUTO, platformNow())
		assertFalse(UfgLook.watchingUnlock)
		assertTrue(shadowOf(app).registeredReceivers.none {
			it.intentFilter.hasAction(Intent.ACTION_USER_UNLOCKED) && (it.context === app)
		})

		// On the light phone the app is light: nothing dark is in force
		// (0.5.0, gate 3, finding 14: a look stuck on "Dark" fails here). The
		// simulated phone at 36 does not draw the platform's mode, so this
		// sees AppCompat's; the platform's is asserted above
		assertFalse(ufgIsNight(open(UfgSettingsActivity::class.java).get()))

		// The phone turns dark: the app follows, and nothing is handed on again
		RuntimeEnvironment.setQualifiers("+night")
		app.sendBroadcast(Intent(Intent.ACTION_USER_UNLOCKED))
		idle()
		assertEquals(handOn, recorder.calls)

		val settings = open(UfgSettingsActivity::class.java).get()

		assertTrue(ufgIsNight(settings))
	}

	@Test
	@Config(sdk = [36], shadows = [UfgUnlockAsWatchedShadow::class])
	fun anUnlockBetweenTheWatchAndTheSecondLookIsHandedOnAtOnce()
	{
		prefs().edit().putString(UfgLook.KEY, UfgLook.Choice.LIGHT.stored).commit()
		start()

		assertEquals(listOf("appCompat ${AppCompatDelegate.MODE_NIGHT_NO}",
			"platform ${UiModeManager.MODE_NIGHT_NO}", "appCompat ${AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM}"),
			recorder.calls)
		assertFalse(UfgLook.watchingUnlock)
		assertEquals(UiModeManager.MODE_NIGHT_NO, platformNow())
		assertEquals(AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM, AppCompatDelegate.getDefaultNightMode())
	}

	// ------------------------------------------------------------ the look on screen (9.8)

	/** The main screen drawn, and the average of a wall pixel's three channels at its left edge, half way down. */
	private fun mainWall(): Pair<Boolean, Int>
	{
		val main = open(UfgMainActivity::class.java).get()
		val decor = main.window.decorView

		idle()
		decor.measure(View.MeasureSpec.makeMeasureSpec(720, View.MeasureSpec.EXACTLY),
			View.MeasureSpec.makeMeasureSpec(1600, View.MeasureSpec.EXACTLY))
		decor.layout(0, 0, 720, 1600)

		val picture = Bitmap.createBitmap(720, 1600, Bitmap.Config.ARGB_8888)

		decor.draw(Canvas(picture))

		val pixel = picture.getPixel(4, 800)

		return ufgIsNight(main) to (Color.red(pixel) + Color.green(pixel) + Color.blue(pixel)) / 3
	}

	@Test
	@Config(sdk = [30], qualifiers = "w360dp-h800dp-port-notnight-xhdpi")
	fun mainIsDrawnDarkWithDarkStoredOnALightPhone()
	{
		try
		{
			prefs().edit().putString(UfgLook.KEY, UfgLook.Choice.DARK.stored).commit()
			start()

			val (night, wall) = mainWall()

			assertTrue(night)
			assertTrue("the wall is $wall", wall < 60)
		}
		finally
		{
			AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM)
		}
	}

	@Test
	@Config(sdk = [30], qualifiers = "w360dp-h800dp-port-night-xhdpi")
	fun mainIsDrawnLightWithLightStoredOnADarkPhone()
	{
		try
		{
			prefs().edit().putString(UfgLook.KEY, UfgLook.Choice.LIGHT.stored).commit()
			start()

			val (night, wall) = mainWall()

			assertFalse(night)
			assertTrue("the wall is $wall", wall > 100)
		}
		finally
		{
			AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM)
		}
	}

	@Test
	@Config(sdk = [36])
	fun aPillAfterALockedStartWhoseHandOnFailedSetsBoth()
	{
		val users = shadowOf(app.getSystemService(UserManager::class.java))

		users.setUserUnlocked(false)
		start()

		// The hand-on fails at the platform
		recorder.failPlatform = true
		users.setUserUnlocked(true)
		app.sendBroadcast(Intent(Intent.ACTION_USER_UNLOCKED))
		idle()
		assertFalse(UfgLook.watchingUnlock)

		recorder.failPlatform = false
		recorder.calls.clear()
		UfgLook.apply(app, UfgLook.Choice.DARK)
		assertEquals(listOf("platform ${UiModeManager.MODE_NIGHT_YES}", "appCompat ${AppCompatDelegate.MODE_NIGHT_YES}"),
			recorder.calls)
	}

	// ------------------------------------------------------------ 0.5.0, gate 3

	private fun pill(settings: UfgSettingsActivity, choice: UfgLook.Choice): View = settings.findViewById(when (choice)
	{
		UfgLook.Choice.FOLLOW -> R.id.ufg_settings_follow
		UfgLook.Choice.LIGHT -> R.id.ufg_settings_light
		UfgLook.Choice.DARK -> R.id.ufg_settings_dark
	})

	/** Answer the copy asked for first and not yet answered. */
	private fun answerCopy(result: Int = PixelCopy.SUCCESS): Bitmap
	{
		val (picture, listener) = UfgHeldCopyShadow.waiting.removeAt(0)

		listener.onPixelCopyFinished(result)
		idle()
		return picture
	}

	/** Finding 4: a page gone, its copy late; another page stored another choice meanwhile. */
	@Test
	@Config(sdk = [36], shadows = [UfgHeldCopyShadow::class])
	fun aLateCopyFromAPageGoneDoesNotOverrideALaterChoice()
	{
		start()
		recorder.calls.clear()

		val first = Robolectric.buildActivity(UfgSettingsActivity::class.java).setup()

		pill(first.get(), UfgLook.Choice.DARK).performClick()
		assertEquals(1, UfgHeldCopyShadow.waiting.size)
		assertTrue(recorder.calls.isEmpty())
		first.pause().stop().destroy()

		// Another Settings stores "Light", which on a light phone is at once
		val second = open(UfgSettingsActivity::class.java).get()

		pill(second, UfgLook.Choice.LIGHT).performClick()
		idle()
		assertEquals(asked(UfgLook.Choice.LIGHT), recorder.calls)

		val late = answerCopy()

		assertTrue(late.isRecycled)
		assertNull(UfgLookFade.heldToken)
		assertEquals(asked(UfgLook.Choice.LIGHT), recorder.calls)
		assertEquals("light", prefs().getString(UfgLook.KEY, null))
		assertEquals(UiModeManager.MODE_NIGHT_NO, platformNow())
	}

	/** Finding 4: a tap whose write fails leaves an earlier stored choice to its copy. */
	@Test
	@Config(sdk = [36], shadows = [UfgHeldCopyShadow::class])
	fun aTapWhoseWriteFailsLeavesTheEarlierChoiceToBePutInForce()
	{
		start()
		recorder.calls.clear()

		val settings = open(UfgSettingsActivity::class.java).get()
		val folder = File(app.createDeviceProtectedStorageContext().dataDir, "shared_prefs")

		pill(settings, UfgLook.Choice.DARK).performClick()
		assertTrue(folder.setWritable(false))

		try
		{
			pill(settings, UfgLook.Choice.LIGHT).performClick()
			idle()
		}
		finally
		{
			folder.setWritable(true)
		}

		assertEquals("dark", prefs().getString(UfgLook.KEY, null))
		assertTrue(pill(settings, UfgLook.Choice.DARK).isSelected)
		assertTrue(recorder.calls.isEmpty())

		val picture = answerCopy()

		assertEquals(asked(UfgLook.Choice.DARK), recorder.calls)
		assertEquals(settings.lookToken, UfgLookFade.heldToken)
		assertFalse(picture.isRecycled)
	}

	/** Finding 5: a copy that does not answer is given up at its deadline, and its late answer let go. */
	@Test
	@Config(sdk = [36], shadows = [UfgHeldCopyShadow::class])
	fun aCopyThatDoesNotAnswerIsGivenUpAtItsDeadline()
	{
		start()
		recorder.calls.clear()

		val settings = open(UfgSettingsActivity::class.java).get()

		pill(settings, UfgLook.Choice.DARK).performClick()
		shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(UfgLookFade.COPY_DEADLINE_MS - 1))
		assertTrue(recorder.calls.isEmpty())
		assertTrue(UfgLookFade.awaitingCopy)

		shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(1))
		assertEquals(asked(UfgLook.Choice.DARK), recorder.calls)
		assertFalse(UfgLookFade.awaitingCopy)
		assertNull(UfgLookFade.heldToken)

		// Gate 3's check, point 1: the copy given up still holds its picture,
		// so a tap after the deadline asks for no second copy (the page is
		// still light, so "Dark" would change its tone and fade)
		assertTrue(UfgLookFade.copyOut)
		pill(settings, UfgLook.Choice.DARK).performClick()
		idle()
		assertEquals(1, UfgHeldCopyShadow.waiting.size)
		assertEquals("dark", prefs().getString(UfgLook.KEY, null))

		val late = answerCopy()

		assertTrue(late.isRecycled)
		assertNull(UfgLookFade.heldToken)
		assertFalse(UfgLookFade.copyOut)
		assertEquals(asked(UfgLook.Choice.DARK), recorder.calls)
	}

	/** Finding 5: one copy at a time; a tap while one is awaited is put in force at once. */
	@Test
	@Config(sdk = [36], shadows = [UfgHeldCopyShadow::class])
	fun aSecondTapWhileACopyIsAwaitedAsksForNoOther()
	{
		start()
		recorder.calls.clear()

		val settings = open(UfgSettingsActivity::class.java).get()

		// The page is still light: each "Dark" would change its tone
		pill(settings, UfgLook.Choice.DARK).performClick()
		pill(settings, UfgLook.Choice.DARK).performClick()
		idle()

		assertEquals(1, UfgHeldCopyShadow.waiting.size)
		assertEquals(asked(UfgLook.Choice.DARK), recorder.calls)

		val first = answerCopy()

		assertTrue(first.isRecycled)
		assertNull(UfgLookFade.heldToken)
		assertFalse(UfgLookFade.awaitingCopy)
		assertEquals(asked(UfgLook.Choice.DARK), recorder.calls)
	}

	/** Finding 5: a copy refused puts the choice in force at once, with no fade, and leaves none awaited. */
	@Test
	@Config(sdk = [36], shadows = [UfgHeldCopyShadow::class])
	fun aRefusedCopyPutsTheChoiceInForceAtOnce()
	{
		start()
		recorder.calls.clear()
		UfgHeldCopyShadow.refuse = true

		val settings = open(UfgSettingsActivity::class.java).get()

		pill(settings, UfgLook.Choice.DARK).performClick()
		idle()

		assertEquals(asked(UfgLook.Choice.DARK), recorder.calls)
		assertFalse(UfgLookFade.awaitingCopy)
		assertNull(UfgLookFade.heldToken)
		assertNull(settings.fading)
	}

	/** Finding 6: an unlock that cannot be looked at throws nothing, and the watch stays. */
	@Test
	@Config(sdk = [36])
	fun anUnlockThatCannotBeLookedAtThrowsNothing()
	{
		shadowOf(app.getSystemService(UserManager::class.java)).setUserUnlocked(false)
		start()

		val watch = shadowOf(app).registeredReceivers.single {
			it.intentFilter.hasAction(Intent.ACTION_USER_UNLOCKED) && it.broadcastReceiver.javaClass.name.startsWith(UfgLook::class.java.name)
		}.broadcastReceiver
		val noUsers = object : ContextWrapper(app)
		{
			override fun getSystemService(name: String): Any? =
				if (name == Context.USER_SERVICE) null else super.getSystemService(name)
		}

		watch.onReceive(noUsers, Intent(Intent.ACTION_USER_UNLOCKED))

		assertTrue(UfgLook.watchingUnlock)
		assertEquals(listOf("appCompat ${AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM}"), recorder.calls)
	}

	/** Finding 6: a watch let go already is not let go again with a throw; the hand-on still happens. */
	@Test
	@Config(sdk = [36])
	fun aWatchNoLongerRegisteredIsHandedOnWithoutAThrow()
	{
		val users = shadowOf(app.getSystemService(UserManager::class.java))

		users.setUserUnlocked(false)
		start()

		val watch = shadowOf(app).registeredReceivers.single {
			it.intentFilter.hasAction(Intent.ACTION_USER_UNLOCKED) && it.broadcastReceiver.javaClass.name.startsWith(UfgLook::class.java.name)
		}.broadcastReceiver

		app.unregisterReceiver(watch)
		users.setUserUnlocked(true)
		watch.onReceive(app, Intent(Intent.ACTION_USER_UNLOCKED))

		assertFalse(UfgLook.watchingUnlock)
		assertEquals(listOf("appCompat ${AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM}",
			"platform ${UiModeManager.MODE_NIGHT_AUTO}", "appCompat ${AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM}"),
			recorder.calls)
	}

	/** Finding 8: a value under the key that is not text does not keep Settings from opening, and a pill writes over it. */
	@Test
	fun settingsOpensOverAStoredLookThatIsNotTextAndAPillWritesOverIt()
	{
		prefs().edit().putInt(UfgLook.KEY, 2).commit()
		start()

		val settings = open(UfgSettingsActivity::class.java).get()

		assertTrue(pill(settings, UfgLook.Choice.FOLLOW).isSelected)
		assertEquals(UfgLook.Choice.FOLLOW, UfgLook.stored(app))

		// "Light" leaves a light phone's tone as it is
		pill(settings, UfgLook.Choice.LIGHT).performClick()
		idle()

		assertEquals("light", prefs().getString(UfgLook.KEY, null))
		assertTrue(pill(settings, UfgLook.Choice.LIGHT).isSelected)
	}

	/** Finding 20: after the hand-on, a tap on the choice in force asks for nothing; another asks the platform alone. */
	@Test
	@Config(sdk = [36])
	fun afterTheHandOnTheSameChoiceAsksForNothing()
	{
		val users = shadowOf(app.getSystemService(UserManager::class.java))

		prefs().edit().putString(UfgLook.KEY, UfgLook.Choice.FOLLOW.stored).commit()
		users.setUserUnlocked(false)
		start()
		users.setUserUnlocked(true)
		app.sendBroadcast(Intent(Intent.ACTION_USER_UNLOCKED))
		idle()
		assertFalse(UfgLook.watchingUnlock)
		recorder.calls.clear()

		val settings = open(UfgSettingsActivity::class.java).get()

		pill(settings, UfgLook.Choice.FOLLOW).performClick()
		idle()
		assertTrue(recorder.calls.isEmpty())

		UfgLook.apply(app, UfgLook.Choice.LIGHT)
		assertEquals(listOf("platform ${UiModeManager.MODE_NIGHT_NO}"), recorder.calls)
	}

}
