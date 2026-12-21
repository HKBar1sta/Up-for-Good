/*
 * Up for Good 0.5.0, run 2a: the look chosen on Settings ("Follow the
 * phone", "Light", "Dark"), how it is stored and how it is put in force
 * (reviews/v050-plan.md, 4A as amended by 9.1, 10.1, 10.2, 11.1 to 11.3,
 * 12.1 and 12.3).
 * Added in 2026 to a fork of NFC Alarm Clock. GPL-3.0-or-later.
 */
package com.nfcalarmclock.stayup

import android.app.UiModeManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.res.Configuration
import android.content.res.Resources
import android.graphics.Bitmap
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.UserManager
import androidx.annotation.RequiresApi
import androidx.annotation.VisibleForTesting
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.content.ContextCompat
import com.nfcalarmclock.log.NacLog

/**
 * What one putting in force of the look asks of the system: the mode for
 * each of the two setters, or null where that setter is not called.
 *
 * @param platform For UiModeManager.setApplicationNightMode (Android 12 and later).
 * @param appCompat For AppCompatDelegate.setDefaultNightMode.
 */
data class UfgLookRequest(val platform: Int?, val appCompat: Int?)

/**
 * The look of the app's own screens and their dialogs.
 *
 * The stored choice is the one truth. It is read at every start of the
 * process ([atStart]) and written only by a pill on Settings ([write]), each
 * time followed by [apply]. On Android 12 and later the platform keeps the
 * app's own night mode, so the splash screen follows it too; below, AppCompat
 * is set at every start. Before the first unlock the platform's value cannot
 * be written, so AppCompat stands in for that process until the unlock.
 */
object UfgLook
{

	/** The key, in the store's own file. */
	const val KEY = "look"

	/**
	 * StayUpStore's file (StayUpStore.FILE, private there). Read here directly:
	 * building StayUpStore may run 0.1.0's clean-up of codes (plan 11.3).
	 */
	private const val FILE = "up_for_good"

	/** Android 12: the platform keeps an app's own night mode. */
	private const val API_APP_NIGHT_MODE = Build.VERSION_CODES.S

	/** The three choices, as stored. */
	enum class Choice(val stored: String)
	{
		FOLLOW("follow"),
		LIGHT("light"),
		DARK("dark")
	}

	/** Where the process stands with the person's first unlock. */
	enum class Lock
	{
		/** Unlocked, and the process did not start locked (or the hand-on is done). */
		UNLOCKED,

		/** The person has not unlocked the phone since it started. */
		LOCKED,

		/** Unlocked now, in a process that started locked, whose hand-on has not finished. */
		UNLOCKED_SINCE_LOCKED_START
	}

	/**
	 * The two setters. Apart only so that a test can watch them or make one
	 * fail; the app always uses [System].
	 */
	interface Setters
	{
		@RequiresApi(Build.VERSION_CODES.S)
		fun platform(context: Context, mode: Int)

		fun appCompat(mode: Int)
	}

	/** The setters the app uses. */
	object System : Setters
	{
		@RequiresApi(Build.VERSION_CODES.S)
		override fun platform(context: Context, mode: Int)
		{
			val manager = checkNotNull(context.getSystemService(UiModeManager::class.java)) { "no UiModeManager" }

			manager.setApplicationNightMode(mode)
		}

		override fun appCompat(mode: Int)
		{
			AppCompatDelegate.setDefaultNightMode(mode)
		}
	}

	@VisibleForTesting
	internal var setters: Setters = System

	/** The last request that went through whole in this process; null before the first, and during one. */
	@Volatile
	private var lastRequest: UfgLookRequest? = null

	/** The process started with the person locked out (Android 12 and later), and its hand-on has not finished. */
	@Volatile
	private var lockedStart = false

	/** The one-shot watch for the first unlock, while it waits. Main thread only. */
	private var unlockWatch: BroadcastReceiver? = null

	// ------------------------------------------------------------ the rule

	/** A stored value as a choice: missing or unknown is "Follow the phone". */
	fun choiceOf(stored: String?): Choice = Choice.entries.firstOrNull { it.stored == stored } ?: Choice.FOLLOW

	/** The platform's mode for a choice (Android 12 and later). AUTO gives the choice back to the phone (plan 10.1). */
	fun platformMode(choice: Choice): Int = when (choice)
	{
		Choice.FOLLOW -> UiModeManager.MODE_NIGHT_AUTO
		Choice.LIGHT -> UiModeManager.MODE_NIGHT_NO
		Choice.DARK -> UiModeManager.MODE_NIGHT_YES
	}

	/** AppCompat's mode for a choice. */
	fun appCompatMode(choice: Choice): Int = when (choice)
	{
		Choice.FOLLOW -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
		Choice.LIGHT -> AppCompatDelegate.MODE_NIGHT_NO
		Choice.DARK -> AppCompatDelegate.MODE_NIGHT_YES
	}

	/**
	 * What putting [choice] in force asks for, on an Android of [sdk], with
	 * the process at [lock]:
	 * - below Android 12, AppCompat alone;
	 * - Android 12 and later, the platform alone, AppCompat left following;
	 * - before the first unlock, AppCompat alone: the platform keeps its value
	 *   where it cannot be written yet (plan 11.2);
	 * - after an unlock whose hand-on has not finished, both, from the same
	 *   choice, so that they cannot disagree (plan 10.1).
	 */
	fun request(choice: Choice, sdk: Int, lock: Lock): UfgLookRequest
	{
		if (sdk < API_APP_NIGHT_MODE)
		{
			return UfgLookRequest(platform = null, appCompat = appCompatMode(choice))
		}

		return when (lock)
		{
			Lock.UNLOCKED -> UfgLookRequest(platform = platformMode(choice), appCompat = null)
			Lock.LOCKED -> UfgLookRequest(platform = null, appCompat = appCompatMode(choice))
			Lock.UNLOCKED_SINCE_LOCKED_START -> UfgLookRequest(platform = platformMode(choice),
				appCompat = appCompatMode(choice))
		}
	}

	/** The hand-on at the first unlock (plan 12.1): the platform from the choice, AppCompat back to following. */
	fun handOnRequest(choice: Choice): UfgLookRequest =
		UfgLookRequest(platform = platformMode(choice), appCompat = AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM)

	/** Whether the app is dark once [choice] is in force, on a phone that is dark or not. */
	fun nightWith(choice: Choice, phoneNight: Boolean): Boolean = when (choice)
	{
		Choice.FOLLOW -> phoneNight
		Choice.LIGHT -> false
		Choice.DARK -> true
	}

	/**
	 * Whether the phone itself is dark, whatever the app asks for: the
	 * system's own configuration (from memory, not checked: an app's night
	 * mode does not reach Resources.getSystem()).
	 */
	fun phoneIsNight(): Boolean =
		(Resources.getSystem().configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
			Configuration.UI_MODE_NIGHT_YES

	// ------------------------------------------------------------ the store

	private fun prefs(context: Context): SharedPreferences =
		context.applicationContext.createDeviceProtectedStorageContext().getSharedPreferences(FILE, Context.MODE_PRIVATE)

	/** The stored choice. Throws if the key holds something other than text. */
	fun stored(context: Context): Choice = choiceOf(prefs(context).getString(KEY, null))

	/**
	 * Store a choice (a pill only). Answers whether it was written. A write
	 * that fails leaves the value before it in place, as a read finds it.
	 */
	fun write(context: Context, choice: Choice): Boolean
	{
		val prefs = prefs(context)
		val before = prefs.getString(KEY, null)

		if (prefs.edit().putString(KEY, choice.stored).commit())
		{
			return true
		}

		// SharedPreferences holds the new value in memory even though the file
		// was not written: put the value before back, so that the page shows,
		// and a later tap writes, what is really stored. This write fails as
		// the first did; only its change in memory is wanted
		val undo = prefs.edit()

		if (before == null) undo.remove(KEY) else undo.putString(KEY, before)
		undo.commit()

		return false
	}

	// ------------------------------------------------------------ putting it in force

	/**
	 * At the start of the process (Application.onCreate): the stored choice,
	 * put in force before any screen is made. Never stops the start: any
	 * failure is logged and the phone's look stands, with whatever setter had
	 * already run left as it is (plan 10.2, 11.3).
	 */
	fun atStart(app: Context)
	{
		try
		{
			val choice = stored(app)

			if ((Build.VERSION.SDK_INT >= API_APP_NIGHT_MODE) && !isUnlocked(app))
			{
				lockedStart = true

				// The unlock is watched for even if AppCompat could not be set
				try
				{
					apply(app, choice)
				}
				finally
				{
					watchUnlock(app)
				}
			}
			else
			{
				apply(app, choice)
			}
		}
		// Any failure at all: an alarm may be what started the process, and it
		// must ring whatever the look
		catch (e: Exception)
		{
			NacLog.w("Up for Good: the look could not be set at start. The phone's look stands", e)
		}
	}

	/**
	 * Put [choice] in force (Application.onCreate and a pill only, on the main
	 * thread). A call asking for what the last one asked does nothing; the
	 * first call in a process always goes through. A failure is thrown, and
	 * the same request is open to a retry.
	 */
	fun apply(context: Context, choice: Choice)
	{
		val request = request(choice, Build.VERSION.SDK_INT, lock(context))

		if (request == lastRequest)
		{
			return
		}

		send(context, request)
	}

	/** Both setters of [request], in order; recorded only once both have returned. */
	private fun send(context: Context, request: UfgLookRequest)
	{
		lastRequest = null

		// The rule asks for the platform only on Android 12 and later; the
		// check is for Lint, which cannot see the rule's
		if ((request.platform != null) && (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S))
		{
			setters.platform(context, request.platform)
		}

		request.appCompat?.let { setters.appCompat(it) }
		lastRequest = request
	}

	private fun lock(context: Context): Lock = when
	{
		Build.VERSION.SDK_INT < API_APP_NIGHT_MODE -> Lock.UNLOCKED
		!isUnlocked(context) -> Lock.LOCKED
		lockedStart -> Lock.UNLOCKED_SINCE_LOCKED_START
		else -> Lock.UNLOCKED
	}

	private fun isUnlocked(context: Context): Boolean =
		checkNotNull(context.getSystemService(UserManager::class.java)) { "no UserManager" }.isUserUnlocked

	/**
	 * In a process started locked: watch, once, for the first unlock, then
	 * look again, in case it came between the start and the watch (plan 12.1).
	 */
	private fun watchUnlock(app: Context)
	{
		val watch = object : BroadcastReceiver()
		{
			override fun onReceive(context: Context, intent: Intent)
			{
				// Only the system sends it; and nothing is written while still locked
				if (isUnlocked(context))
				{
					handOn(app)
				}
			}
		}

		unlockWatch = watch

		// A protected broadcast, which only the system can send: exported, as
		// the ringing screen registers it too
		ContextCompat.registerReceiver(app, watch, IntentFilter(Intent.ACTION_USER_UNLOCKED),
			ContextCompat.RECEIVER_EXPORTED)

		if (isUnlocked(app))
		{
			handOn(app)
		}
	}

	/**
	 * The first unlock in a process that started locked: the platform's mode
	 * from the stored choice, then AppCompat back to following, whatever was
	 * asked last. The watch is let go whether or not it worked: the unlock
	 * comes once.
	 */
	private fun handOn(app: Context)
	{
		val watch = unlockWatch ?: return

		unlockWatch = null

		try
		{
			send(app, handOnRequest(stored(app)))
			lockedStart = false
		}
		// As at the start: logged, and a later pill sets both
		catch (e: Exception)
		{
			NacLog.w("Up for Good: the look could not be handed on at the first unlock", e)
		}
		finally
		{
			app.unregisterReceiver(watch)
		}
	}

	/** Whether the first-unlock watch is still registered (for the tests). */
	@VisibleForTesting
	internal val watchingUnlock: Boolean
		get() = unlockWatch != null

	/** Forget this process's state, as a new process would have it (for the tests). */
	@VisibleForTesting
	internal fun forgetProcess(app: Context)
	{
		unlockWatch?.let { app.unregisterReceiver(it) }
		unlockWatch = null
		lastRequest = null
		lockedStart = false
		setters = System
	}

}

/**
 * The picture of Settings taken just before a change of look, handed to the
 * Settings made again so that it can fade from it (plan 9.1, 10.4, 11.6):
 * one at a time, for one change, under the token of the tap that took it.
 * Main thread only.
 */
object UfgLookFade
{

	/** How long a picture is kept unclaimed (plan 10.4). */
	const val KEEP_MS = 2_000L

	/** How long the fade takes (DESIGN.md, section 6). */
	const val FADE_MS = 200L

	private class Held(val token: Long, val choice: UfgLook.Choice, val picture: Bitmap)

	private var held: Held? = null

	private var lastToken = 0L

	private val handler = Handler(Looper.getMainLooper())

	/** A token for a new tap. Never 0. */
	fun newToken(): Long
	{
		lastToken++
		return lastToken
	}

	/** Keep [picture], taken for the tap [token] choosing [choice], dropping any other; for [KEEP_MS] at most. */
	fun hold(token: Long, choice: UfgLook.Choice, picture: Bitmap)
	{
		drop()
		held = Held(token, choice, picture)
		handler.postDelayed({ if (held?.token == token) drop() }, KEEP_MS)
	}

	/**
	 * The picture kept for [token] and [choice], now the caller's own; null if
	 * there is none. Anything else kept is dropped: it can no longer be claimed.
	 */
	fun take(token: Long, choice: UfgLook.Choice): Bitmap?
	{
		val kept = held ?: return null

		held = null

		if ((kept.token != token) || (kept.choice != choice))
		{
			kept.picture.recycle()
			return null
		}

		return kept.picture
	}

	/** Drop whatever is kept. */
	fun drop()
	{
		held?.picture?.recycle()
		held = null
	}

	/** Whether a picture is kept, and for which tap (for the tests). */
	@VisibleForTesting
	internal val heldToken: Long?
		get() = held?.token

}
