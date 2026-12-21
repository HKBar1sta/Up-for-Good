/*
 * Up for Good 0.5.0: the Settings page, opened by the main screen's fourth
 * key (run 1b), with the pane "Look" (run 2a; design/mockups/settings.html,
 * "settings-top"). "The morning" and "Show the guide again" come in run 2b.
 * Added in 2026 to a fork of NFC Alarm Clock. GPL-3.0-or-later.
 */
package com.nfcalarmclock.stayup

import android.animation.ValueAnimator
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.PixelCopy
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.ImageView
import android.widget.TextView
import androidx.annotation.RequiresApi
import androidx.annotation.VisibleForTesting
import androidx.appcompat.app.AppCompatActivity
import com.nfcalarmclock.R
import com.nfcalarmclock.log.NacLog

/**
 * Settings: a room with no door, "‹ Up for Good" above its title. Back, by
 * the key or the phone's own, returns to the main screen.
 *
 * "Look" is never locked. A tap stores the choice and puts it in force at
 * once ([UfgLook]); where the page's tone changes, the page is made again by
 * Android, and fades from a picture of itself taken just before (plan 9.1,
 * 10.4, 11.6), keeping its scroll place and putting the screen reader's focus
 * back on the chosen pill.
 */
class UfgSettingsActivity
	: AppCompatActivity()
{

	private lateinit var pills: Map<UfgLook.Choice, TextView>

	/**
	 * The last tap on a pill of this page and when it came (uptime), or 0:
	 * handed to the page made again by the change it asked for.
	 */
	@VisibleForTesting
	internal var lookToken = 0L
		private set
	private var lookTappedAt = 0L

	/** The picture fading out over the page, while it does. */
	private var fadeOver: ImageView? = null

	override fun onCreate(savedInstanceState: Bundle?)
	{
		ufgEdgeToEdge(this)
		super.onCreate(savedInstanceState)
		setContentView(R.layout.ufg_settings)

		ufgSidePage(findViewById(R.id.ufg_settings_root), findViewById(R.id.ufg_settings_column))
		ufgBackKey(this, R.id.ufg_settings_back)
		setUpLook(savedInstanceState)
	}

	override fun onSaveInstanceState(outState: Bundle)
	{
		super.onSaveInstanceState(outState)
		outState.putLong(STATE_LOOK_TOKEN, lookToken)
		outState.putLong(STATE_LOOK_TAPPED_AT, lookTappedAt)
	}

	override fun onDestroy()
	{
		fadeOver?.let { endFade(it) }
		super.onDestroy()
	}

	private fun setUpLook(savedInstanceState: Bundle?)
	{
		pills = mapOf(
			UfgLook.Choice.FOLLOW to findViewById(R.id.ufg_settings_follow),
			UfgLook.Choice.LIGHT to findViewById(R.id.ufg_settings_light),
			UfgLook.Choice.DARK to findViewById(R.id.ufg_settings_dark))

		showChosen(UfgLook.stored(this))

		for ((choice, pill) in pills)
		{
			pill.setOnClickListener { choose(choice) }
		}

		// Made again by a change of look asked for here: fade from the
		// picture, if one was taken, and put the focus back
		val token = savedInstanceState?.getLong(STATE_LOOK_TOKEN) ?: 0L
		val tappedAt = savedInstanceState?.getLong(STATE_LOOK_TAPPED_AT) ?: 0L

		if ((token != 0L) && (SystemClock.uptimeMillis() - tappedAt <= UfgLookFade.KEEP_MS))
		{
			lookToken = token
			lookTappedAt = tappedAt
			arrive(token)
		}
	}

	private fun showChosen(chosen: UfgLook.Choice)
	{
		for ((choice, pill) in pills)
		{
			ufgChoose(pill, choice == chosen)
		}
	}

	/**
	 * A pill tapped: stored at once and, only once stored, put in force. The
	 * picture to fade from is taken first where the tone will change and
	 * movement is on; the choice is put in force whether or not it is taken.
	 */
	private fun choose(choice: UfgLook.Choice)
	{
		val token = UfgLookFade.newToken()
		val nightNow = ufgIsNight(this)

		// A second tap drops a picture still kept from the first
		UfgLookFade.drop()
		lookToken = token
		lookTappedAt = SystemClock.uptimeMillis()

		if (!UfgLook.write(this, choice))
		{
			NacLog.w("Up for Good: the look could not be stored. Nothing changed")
			lookToken = 0L
			showChosen(UfgLook.stored(this))
			return
		}

		showChosen(choice)

		val toneChanges = UfgLook.nightWith(choice, UfgLook.phoneIsNight()) != nightNow

		if (toneChanges && fades() && (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O))
		{
			capture(token, choice)
		}
		else
		{
			applyLook(choice)
		}
	}

	/** Whether a change of look fades: not with movement reduced, read as the window's door reads it. */
	private fun fades(): Boolean = UfgMainLogic.doorMoves(Build.VERSION.SDK_INT,
		// Asked only on Android 8 and later; the check is for Lint, which cannot see the rule's
		animatorsEnabled = { (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) || ValueAnimator.areAnimatorsEnabled() },
		durationScale = { Settings.Global.getFloat(contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) })

	/** Take the page as it stands, then put the choice in force ([onCaptured]). */
	@RequiresApi(Build.VERSION_CODES.O)
	private fun capture(token: Long, choice: UfgLook.Choice)
	{
		val decor = window.decorView

		if ((decor.width <= 0) || (decor.height <= 0))
		{
			applyLook(choice)
			return
		}

		val picture = Bitmap.createBitmap(decor.width, decor.height, Bitmap.Config.ARGB_8888)

		try
		{
			PixelCopy.request(window, picture, { result -> onCaptured(token, choice, picture, result) },
				Handler(Looper.getMainLooper()))
		}
		// The window has no surface to copy: the change is at once
		catch (e: IllegalArgumentException)
		{
			NacLog.w("Up for Good: the page could not be taken before a change of look", e)
			picture.recycle()
			applyLook(choice)
		}
	}

	/**
	 * The page taken for the tap [token]: kept for the page made again, and
	 * the choice put in force. A result for a tap that is no longer the last
	 * one is let go, and puts nothing in force: the later tap does that.
	 */
	@VisibleForTesting
	internal fun onCaptured(token: Long, choice: UfgLook.Choice, picture: Bitmap, result: Int)
	{
		if (token != lookToken)
		{
			picture.recycle()
			return
		}

		if ((result == PixelCopy.SUCCESS) && !isDestroyed)
		{
			UfgLookFade.hold(token, choice, picture)
		}
		else
		{
			picture.recycle()
		}

		applyLook(choice)
	}

	/** Put the stored choice in force. A failure is logged; the store keeps the choice, and a tap tries again. */
	private fun applyLook(choice: UfgLook.Choice)
	{
		try
		{
			UfgLook.apply(this, choice)
		}
		catch (e: Exception)
		{
			NacLog.w("Up for Good: the look could not be put in force", e)
		}
	}

	/**
	 * The page made again by the change asked for by the tap [token]: lay the
	 * picture taken before over it and fade it out, and put the focus back on
	 * the chosen pill. The scroll place comes back by itself: the ScrollView
	 * has an id.
	 */
	private fun arrive(token: Long)
	{
		val chosen = UfgLook.stored(this)

		UfgLookFade.take(token, chosen)?.let { fadeFrom(it) }

		val pill = pills.getValue(chosen)

		pill.post {
			if (!pill.isInTouchMode)
			{
				pill.requestFocus()
			}

			pill.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null)
		}
	}

	/** The picture over the page, taking no touches and hidden from the screen reader, fading out. */
	private fun fadeFrom(picture: Bitmap)
	{
		val over = ImageView(this).apply {
			setImageBitmap(picture)
			scaleType = ImageView.ScaleType.FIT_XY
			importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
			isClickable = false
			isFocusable = false
		}

		fadeOver = over
		(window.decorView as ViewGroup).addView(over,
			ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
		over.animate().alpha(0f).setDuration(UfgLookFade.FADE_MS).withEndAction { endFade(over) }
	}

	private fun endFade(over: ImageView)
	{
		over.animate().cancel()
		(over.parent as? ViewGroup)?.removeView(over)

		val picture = (over.drawable as? BitmapDrawable)?.bitmap

		over.setImageDrawable(null)
		picture?.recycle()

		if (fadeOver === over)
		{
			fadeOver = null
		}
	}

	/** The picture fading over the page, if any (for the tests). */
	@VisibleForTesting
	internal val fading: View?
		get() = fadeOver

	companion object
	{
		private const val STATE_LOOK_TOKEN = "look_token"
		private const val STATE_LOOK_TAPPED_AT = "look_tapped_at"
	}

}
