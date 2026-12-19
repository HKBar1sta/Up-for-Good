/*
 * Up for Good: the scanner turned with the phone keeps what it showed.
 * Added in 2026 to a fork of NFC Alarm Clock. GPL-3.0-or-later.
 */
package com.nfcalarmclock.stayup

import android.Manifest
import android.app.Application
import android.os.Looper
import android.os.SystemClock
import android.view.View
import android.widget.EditText
import android.widget.TextView
import com.nfcalarmclock.NacNfcAlarmClockApplication
import com.nfcalarmclock.R
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration

/**
 * 0.4.0: the scanner is no longer held upright, so a turn of the phone makes
 * it again. What it showed stays: the answer after trying a code, the camera
 * refused (without Android being asked again), and a typing prompt with its
 * words and what was typed. The simulated phone has no camera.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = NacNfcAlarmClockApplication::class)
class UfgScanTurnTest
{

	private val app: Application
		get() = RuntimeEnvironment.getApplication()

	@After
	fun ringNoMore()
	{
		StayUp.ringingSince = 0
	}

	private fun open(mode: String): ActivityController<StayUpScanActivity>
	{
		val controller = Robolectric.buildActivity(StayUpScanActivity::class.java,
			StayUpScanActivity.intent(app, mode)).setup()

		shadowOf(Looper.getMainLooper()).idle()
		return controller
	}

	private fun turn(controller: ActivityController<StayUpScanActivity>): StayUpScanActivity
	{
		controller.recreate()
		shadowOf(Looper.getMainLooper()).idle()
		return controller.get()
	}

	/** As the scanner itself does when Android says no to the camera. */
	private fun refuse(scan: StayUpScanActivity)
	{
		StayUpScanActivity::class.java.getDeclaredMethod("onNoCamera", Boolean::class.javaPrimitiveType)
			.apply { isAccessible = true }
			.invoke(scan, false)
		shadowOf(Looper.getMainLooper()).idle()
	}

	@Test
	fun theAnswerAfterTryingACodeStaysOverATurn()
	{
		shadowOf(app).grantPermissions(Manifest.permission.CAMERA)

		val controller = open(StayUpScanActivity.MODE_TEST)

		// The simulated phone has no camera, so the scanner reports that it
		// could not start one: as on a phone, the camera ran and read a code
		StayUpScanActivity::class.java.getDeclaredField("noCamera").apply { isAccessible = true }
			.setInt(controller.get(), 0)
		StayUpScanActivity::class.java.getDeclaredMethod("showTestAnswer", Int::class.javaPrimitiveType,
			String::class.java)
			.apply { isAccessible = true }
			.invoke(controller.get(), R.string.ufg_scan_test_inside, "Bathroom mirror")

		val turned = turn(controller)

		assertEquals(View.VISIBLE, turned.findViewById<View>(R.id.ufg_scan_answer).visibility)
		assertEquals(View.GONE, turned.findViewById<View>(R.id.ufg_scan_camera).visibility)
		assertEquals(app.getString(R.string.ufg_scan_test_inside),
			turned.findViewById<TextView>(R.id.ufg_scan_answer_says).text.toString())
		assertEquals("Bathroom mirror", turned.findViewById<TextView>(R.id.ufg_scan_answer_place).text.toString())
	}

	@Test
	fun theCameraRefusedIsNotAskedForAgainByATurn()
	{
		shadowOf(app).denyPermissions(Manifest.permission.CAMERA)

		val controller = open(StayUpScanActivity.MODE_INSIDE)

		refuse(controller.get())

		val turned = turn(controller)

		assertNull("Android was asked again for the camera", shadowOf(turned).lastRequestedPermission)
		assertEquals(View.VISIBLE, turned.findViewById<View>(R.id.ufg_scan_type).visibility)
		assertEquals(View.GONE, turned.findViewById<View>(R.id.ufg_scan_camera).visibility)
	}

	@Test
	fun theWordsBeingTypedStayOverATurn()
	{
		shadowOf(app).denyPermissions(Manifest.permission.CAMERA)

		// The alarm has rung for longer than the wait before typing
		ShadowSystemClock.advanceBy(Duration.ofMinutes(20))
		StayUp.ringingSince = SystemClock.elapsedRealtime() - 11 * 60_000L

		val controller = open(StayUpScanActivity.MODE_INSIDE)

		refuse(controller.get())
		controller.get().findViewById<View>(R.id.ufg_scan_type).performClick()
		shadowOf(Looper.getMainLooper()).idle()

		val before = ShadowDialog.getLatestDialog()
		val words = before.findViewById<TextView>(R.id.ufg_typing_sentence).text.toString()

		before.findViewById<EditText>(R.id.ufg_typing_field).setText("half of")

		turn(controller)

		val after = ShadowDialog.getLatestDialog()

		assertTrue("the prompt was not opened again", (after !== before) && after.isShowing)
		assertEquals(words, after.findViewById<TextView>(R.id.ufg_typing_sentence).text.toString())
		assertEquals("half of", after.findViewById<EditText>(R.id.ufg_typing_field).text.toString())
	}

}
