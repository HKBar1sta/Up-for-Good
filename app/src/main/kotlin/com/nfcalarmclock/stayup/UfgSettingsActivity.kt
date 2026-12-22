/*
 * Up for Good 0.5.0: the Settings page, opened by the main screen's fourth
 * key (run 1b) and by the rows left where its settings stood, with the pane
 * "Look" (run 2a), the pane "The morning" and the row "Show the guide again"
 * (run 2b; design/mockups/settings.html).
 * Added in 2026 to a fork of NFC Alarm Clock. GPL-3.0-or-later.
 */
package com.nfcalarmclock.stayup

import android.animation.ValueAnimator
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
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
import android.util.TypedValue
import android.view.Gravity
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.ImageView
import android.widget.LinearLayout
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
 *
 * "The morning" holds two settings moved here in 0.5.0 (plan 4A, 10.7):
 * only their editors moved; the keys, the store's clamps and every reader
 * stay. The typing wait is locked while an alarm rings or its window is open
 * (the reason on a raised bar at the foot), and unavailable with no inside
 * code paired; both are checked again at the moment of writing. How long the
 * list stays has no lock. "Show the guide again" keeps About's lock of 0.4.0.
 */
class UfgSettingsActivity
	: AppCompatActivity()
{

	private lateinit var pills: Map<UfgLook.Choice, TextView>
	private lateinit var store: StayUpStore
	private lateinit var room: UfgRoomLayout

	/** Told when a window opens or closes, while the page is in front (SharedPreferences holds it weakly). */
	private var windowWatch: SharedPreferences.OnSharedPreferenceChangeListener? = null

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
		store = StayUpStore(this)
		room = findViewById(R.id.ufg_settings_root)

		ufgSidePage(room, findViewById(R.id.ufg_settings_column), findViewById(R.id.ufg_settings_bar))
		ufgBackKey(this, R.id.ufg_settings_back)
		setUpLook(savedInstanceState)
		setUpMorning()
		setUpGuideRow()
		showMorning()
	}

	override fun onResume()
	{
		super.onResume()

		// An alarm may have rung, or a window opened or closed, while away
		if (windowWatch == null)
		{
			windowWatch = store.watchWindow { showMorning() }
		}

		showMorning()
	}

	override fun onPause()
	{
		super.onPause()
		windowWatch?.let { store.stopWatching(it) }
		windowWatch = null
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
		val nightNow = ufgIsNight(this)

		// 0.5.0, gate 3, finding 4: a tap whose write fails takes no token, so
		// that an earlier choice, stored and still to be put in force by its
		// copy, still is
		if (!UfgLook.write(this, choice))
		{
			NacLog.w("Up for Good: the look could not be stored. Nothing changed")
			showChosen(UfgLook.stored(this))
			return
		}

		val token = UfgLookFade.newToken()

		// A second tap drops a picture still kept from the first
		UfgLookFade.drop()
		lookToken = token
		lookTappedAt = SystemClock.uptimeMillis()
		showChosen(choice)

		val toneChanges = UfgLook.nightWith(choice, UfgLook.phoneIsNight()) != nightNow

		if (toneChanges && fades() && (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O))
		{
			capture(token, choice)
		}
		else
		{
			applyLook()
		}
	}

	/** Whether a change of look fades: not with movement reduced, read as the window's door reads it. */
	private fun fades(): Boolean = UfgMainLogic.doorMoves(Build.VERSION.SDK_INT,
		// Asked only on Android 8 and later; the check is for Lint, which cannot see the rule's
		animatorsEnabled = { (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) || ValueAnimator.areAnimatorsEnabled() },
		durationScale = { Settings.Global.getFloat(contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) })

	/**
	 * Take the page as it stands, then put the choice in force ([onCaptured]).
	 * 0.5.0, gate 3, finding 5: one copy at a time; the picture is made inside
	 * the guard; and a copy that does not answer in time is given up, the
	 * choice put in force without it. In each case without the copy, the
	 * change is at once, with no fade.
	 */
	@RequiresApi(Build.VERSION_CODES.O)
	private fun capture(token: Long, choice: UfgLook.Choice)
	{
		val decor = window.decorView

		if ((decor.width <= 0) || (decor.height <= 0)
			|| !UfgLookFade.beginCopy(token, onDeadline = { applyLookFor(token) }))
		{
			applyLook()
			return
		}

		var picture: Bitmap? = null

		try
		{
			val taken = Bitmap.createBitmap(decor.width, decor.height, Bitmap.Config.ARGB_8888)

			picture = taken
			PixelCopy.request(window, taken, { result -> onCaptured(token, choice, taken, result) },
				Handler(Looper.getMainLooper()))
		}
		// No room for the picture: the change is at once
		catch (e: OutOfMemoryError)
		{
			NacLog.w("Up for Good: no room for a picture of the page before a change of look", e)
			gaveUpCopy(token, picture)
		}
		// The window has no surface to copy: the change is at once
		catch (e: IllegalArgumentException)
		{
			NacLog.w("Up for Good: the page could not be taken before a change of look", e)
			gaveUpCopy(token, picture)
		}
	}

	/** The copy for [token] could not be asked for: let the picture go, and put the stored choice in force. */
	private fun gaveUpCopy(token: Long, picture: Bitmap?)
	{
		picture?.recycle()
		UfgLookFade.endCopy(token)
		applyLook()
	}

	/**
	 * The page taken for the tap [token]: kept for the page made again, and
	 * the stored choice put in force. A copy given up at its deadline, or one
	 * for a tap that is no longer the last in the process (on any Settings
	 * page), is let go, and puts nothing in force: its deadline, or the later
	 * tap, did that (0.5.0, gate 3, findings 4 and 5).
	 */
	@VisibleForTesting
	internal fun onCaptured(token: Long, choice: UfgLook.Choice, picture: Bitmap, result: Int)
	{
		val awaited = UfgLookFade.endCopy(token)

		if (!awaited || (token != UfgLookFade.lastToken))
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

		applyLook()
	}

	/** At a copy's deadline: the stored choice put in force, if [token] is still the last tap in the process. */
	private fun applyLookFor(token: Long)
	{
		if (token == UfgLookFade.lastToken)
		{
			applyLook()
		}
	}

	/**
	 * Put the stored choice in force: what is stored when it is put in force,
	 * not what a tap asked for (0.5.0, gate 3, finding 4). A failure is
	 * logged; the store keeps the choice, and a tap tries again.
	 */
	private fun applyLook()
	{
		try
		{
			UfgLook.apply(applicationContext, UfgLook.stored(applicationContext))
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

	/** The two steppers' keys, and at the largest text each stepper under its label (DESIGN.md, section 5). */
	private fun setUpMorning()
	{
		findViewById<View>(R.id.ufg_settings_wait_less).setOnClickListener { changeWait(-1) }
		findViewById<View>(R.id.ufg_settings_wait_more).setOnClickListener { changeWait(1) }
		findViewById<View>(R.id.ufg_settings_list_less).setOnClickListener { changeListTime(-1) }
		findViewById<View>(R.id.ufg_settings_list_more).setOnClickListener { changeListTime(1) }

		if (ufgLargeText(this))
		{
			stackStepper(R.id.ufg_settings_wait_row, R.id.ufg_settings_wait_label, R.id.ufg_settings_wait_stepper,
				R.id.ufg_settings_wait, R.id.ufg_settings_wait_less, R.id.ufg_settings_wait_more)
			stackStepper(R.id.ufg_settings_list_row, R.id.ufg_settings_list_label, R.id.ufg_settings_list_stepper,
				R.id.ufg_settings_list, R.id.ufg_settings_list_less, R.id.ufg_settings_list_more)
		}
	}

	/**
	 * At 200% a stepper stands under its label, at the row's end, its round
	 * keys drawn 68 in 76 and its value in the 132 dp box, as on an alarm's
	 * page (settings-200).
	 */
	private fun stackStepper(rowId: Int, labelId: Int, stepperId: Int, valueId: Int, lessId: Int, moreId: Int)
	{
		val area = resources.getDimensionPixelSize(R.dimen.ufg_round_area_large)
		val eight = resources.getDimensionPixelSize(R.dimen.ufg_s8)

		findViewById<LinearLayout>(rowId).apply {
			orientation = LinearLayout.VERTICAL
			gravity = Gravity.NO_GRAVITY
			setPadding(paddingLeft, eight, paddingRight, eight)
		}
		findViewById<TextView>(labelId).layoutParams =
			LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
		(findViewById<View>(stepperId).layoutParams as LinearLayout.LayoutParams).topMargin =
			resources.getDimensionPixelSize(R.dimen.ufg_s4)
		findViewById<TextView>(valueId).minWidth = resources.getDimensionPixelSize(R.dimen.ufg_value_box_large)

		for (id in listOf(lessId, moreId))
		{
			findViewById<TextView>(id).apply {
				layoutParams = LinearLayout.LayoutParams(area, area)
				setTextSize(TypedValue.COMPLEX_UNIT_SP, ROUND_GLYPH_LARGE_SP)
			}
		}
	}

	/** The typing wait as it stands now: open, locked, or unavailable while a code is not paired. */
	private fun typingWait(): UfgTypingWait = UfgMainLogic.typingWait(
		insidePaired = store.config.insideHash.isNotEmpty(),
		outsidePaired = store.config.isActive,
		ringing = StayUp.isRinging,
		windowOpen = store.window.isOpen)

	/**
	 * A minute more or less before typing may stand in for the inside code.
	 * Checked again here, not only when the page was drawn: an alarm may have
	 * started ringing, a window opened or a code gone since, and a
	 * ringing alarm's wait must not be shortened (0.4.0's check, extended).
	 */
	private fun changeWait(by: Int)
	{
		if (typingWait() == UfgTypingWait.OPEN)
		{
			store.typingWaitMinutes = store.typingWaitMinutes + by
		}

		showMorning()
	}

	/** Half an hour more or less for this morning's list. It has no lock: an open list keeps its stored end. */
	private fun changeListTime(by: Int)
	{
		store.morningMinutes = StayUpHabitLogic.stepMorningMinutes(store.morningMinutes, by)
		showMorning()
	}

	/**
	 * Draw "The morning", the guide's row and the bar at the foot as things
	 * stand. At each end of its range the key that would pass it is shown
	 * unavailable; a locked or unavailable typing wait shows its whole
	 * stepper so, its name and value quiet.
	 */
	private fun showMorning()
	{
		val state = typingWait()
		val waitOpen = state == UfgTypingWait.OPEN
		val wait = store.typingWaitMinutes
		val list = store.morningMinutes
		val ink = ufgColor(this, R.color.ufg_ink)
		val quiet = ufgColor(this, R.color.ufg_quiet)

		findViewById<TextView>(R.id.ufg_settings_wait_label).setTextColor(if (waitOpen) ink else quiet)
		findViewById<TextView>(R.id.ufg_settings_wait).apply {
			text = getString(R.string.ufg_alarm_minutes, wait)
			setTextColor(if (waitOpen) ink else quiet)
		}
		findViewById<View>(R.id.ufg_settings_wait_less).isEnabled =
			waitOpen && (StayUpLogic.clampTypingWait(wait - 1) != wait)
		findViewById<View>(R.id.ufg_settings_wait_more).isEnabled =
			waitOpen && (StayUpLogic.clampTypingWait(wait + 1) != wait)

		// Why it means nothing yet. Locked and with a code not paired at once:
		// one line, the lock's
		findViewById<TextView>(R.id.ufg_settings_wait_not_yet).apply {
			val why = when (state)
			{
				UfgTypingWait.NO_INSIDE -> R.string.ufg_settings_wait_no_inside
				UfgTypingWait.NO_OUTSIDE -> R.string.ufg_settings_wait_no_outside
				UfgTypingWait.OPEN, UfgTypingWait.LOCKED -> null
			}

			why?.let { setText(it) }
			visibility = if (why != null) View.VISIBLE else View.GONE
		}

		findViewById<TextView>(R.id.ufg_settings_list).text = ufgHoursMinutes(this, list)
		findViewById<View>(R.id.ufg_settings_list_less).isEnabled =
			StayUpHabitLogic.stepMorningMinutes(list, -1) != list
		findViewById<View>(R.id.ufg_settings_list_more).isEnabled =
			StayUpHabitLogic.stepMorningMinutes(list, 1) != list

		showGuideRow()

		// The reason, raised in front at the foot; the page's foot as tall as the bar
		val locked = state == UfgTypingWait.LOCKED

		findViewById<View>(R.id.ufg_settings_bar_column).visibility = if (locked) View.VISIBLE else View.GONE
		ufgBarFront(room, findViewById(R.id.ufg_settings_bar), locked)
	}

	/**
	 * "Show the guide again" opens the first-run guide, whatever was done
	 * since, and this page goes as it opens: the guide returns to the screen
	 * under it. Not while an alarm rings or a window is open (the guide pairs
	 * codes and sets an alarm): shown unavailable beforehand ([showGuideRow]),
	 * and still checked at the press (0.4.0's lock, from About).
	 */
	private fun setUpGuideRow()
	{
		findViewById<View>(R.id.ufg_settings_guide).apply {
			ufgPressRow(this)
			setOnClickListener {
				if (guideLocked())
				{
					showMorning()
				}
				else
				{
					startActivity(UfgGuideActivity.intent(context, fromSettings = true))
					finish()
				}
			}
		}
	}

	private fun guideLocked(): Boolean = StayUp.isRinging || store.window.isOpen

	/** While locked: quiet, with no row mark, and 0.4.0's line under it saying why (settings-locked). */
	private fun showGuideRow()
	{
		val locked = guideLocked()

		findViewById<View>(R.id.ufg_settings_guide).isEnabled = !locked
		findViewById<TextView>(R.id.ufg_settings_guide_text).setTextColor(
			ufgColor(this, if (locked) R.color.ufg_quiet else R.color.ufg_ink))
		findViewById<ImageView>(R.id.ufg_settings_guide_mark).apply {
			setImageDrawable(if (locked) null else UfgMarkDrawable(context, ufgColor(context, R.color.ufg_ctl)))
			visibility = if (locked) View.GONE else View.VISIBLE
		}
		findViewById<View>(R.id.ufg_settings_guide_locked).visibility = if (locked) View.VISIBLE else View.GONE
	}

	/** The picture fading over the page, if any (for the tests). */
	@VisibleForTesting
	internal val fading: View?
		get() = fadeOver

	companion object
	{
		private const val STATE_LOOK_TOKEN = "look_token"
		private const val STATE_LOOK_TAPPED_AT = "look_tapped_at"

		/** The round keys' glyphs at 200%, as on an alarm's page. */
		private const val ROUND_GLYPH_LARGE_SP = 40f

		/** Settings, from the main screen's key or from a row left where one of its settings stood. */
		fun intent(context: Context): Intent = Intent(context, UfgSettingsActivity::class.java)
	}

}
