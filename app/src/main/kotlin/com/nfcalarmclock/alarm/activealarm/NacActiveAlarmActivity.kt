package com.nfcalarmclock.alarm.activealarm

import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.ServiceConnection
import android.nfc.NfcAdapter
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.view.Window
import android.view.WindowManager
import android.widget.EditText
import androidx.activity.OnBackPressedCallback
import androidx.activity.viewModels
import androidx.annotation.OptIn
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.util.UnstableApi
import com.nfcalarmclock.BuildConfig
import com.nfcalarmclock.R
import com.nfcalarmclock.alarm.NacAlarmViewModel
import com.nfcalarmclock.alarm.db.NacAlarm
import com.nfcalarmclock.log.NacLog
import com.nfcalarmclock.nfc.NacDisableNfcJustScannedFlagService
import com.nfcalarmclock.nfc.NacNfc
import com.nfcalarmclock.nfc.NacNfcTagViewModel
import com.nfcalarmclock.nfc.db.NacNfcTag
import com.nfcalarmclock.nfc.getNfcTagNamesForDismissing
import com.nfcalarmclock.nfc.getNfcTagsForDismissing
import com.nfcalarmclock.nfc.shouldUseNfc
import com.nfcalarmclock.nfc.toNfcIdList
import com.nfcalarmclock.nfc.toNfcIdString
import com.nfcalarmclock.shared.NacSharedPreferences
import com.nfcalarmclock.stayup.StayUp
import com.nfcalarmclock.stayup.StayUpGate
import com.nfcalarmclock.stayup.StayUpRingLayoutHandler
import com.nfcalarmclock.stayup.StayUpScanActivity
import com.nfcalarmclock.stayup.StayUpRingPrompt
import com.nfcalarmclock.stayup.ufgEdgeToEdge
import com.nfcalarmclock.stayup.ufgRingLayout
import androidx.activity.result.contract.ActivityResultContracts
import com.nfcalarmclock.system.NacBundle
import com.nfcalarmclock.system.addAlarm
import com.nfcalarmclock.system.bindToService
import com.nfcalarmclock.system.broadcasts.shutdown.NacShutdownBroadcastReceiver
import com.nfcalarmclock.system.enableActivityAlias
import com.nfcalarmclock.system.getAlarm
import com.nfcalarmclock.system.registerMyReceiver
import com.nfcalarmclock.system.registerMyShutdownBroadcastReceiver
import com.nfcalarmclock.system.unregisterMyReceiver
import com.nfcalarmclock.view.quickToast
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Activity to dismiss/snooze the alarm.
 */
@UnstableApi
@AndroidEntryPoint
class NacActiveAlarmActivity
	: AppCompatActivity()
{

	/**
	 * Alarm view model.
	 */
	private val alarmViewModel: NacAlarmViewModel by viewModels()

	/**
	 * NFC tag view model.
	 */
	private val nfcTagViewModel: NacNfcTagViewModel by viewModels()

	/**
	 * Shared preferences.
	 */
	private lateinit var sharedPreferences: NacSharedPreferences

	/**
	 * The layout handler to use (either original or swipe).
	 */
	private lateinit var layoutHandler: NacActiveAlarmLayoutHandler

	/**
	 * Alarm.
	 */
	private var alarm: NacAlarm? = null

	/**
	 * Active alarm service.
	 */
	private var service: NacActiveAlarmService? = null

	/**
	 * List of NFC tags that are needed to dismiss the alarm.
	 */
	private var nfcTagsNeededToDismissList: MutableList<NacNfcTag>? = null

	/**
	 * Initial size of the list of NFC tags that are needed to dismiss the alarm, before a scan
	 * check occurs. The scan check may change the list, hence why this is needed.
	 */
	private var initialSizeOfNfcTagsNeededToDismiss: Int = 0

	/**
	 * Flag whether the service can be dismissed with NFC once it is connected or not.
	 */
	private var canDisimssServiceWithNfcUponConnection: Boolean = false

	/**
	 * Service bound watchdog, to ensure that the service is actually bound. If it is not
	 * after a timeout then the activity is stopped.
	 */
	private val serviceBoundWatchdogHandler: Handler by lazy { Handler(mainLooper) }

	/**
	 * Keyguard manager.
	 */
	private val keyguardManager: KeyguardManager by lazy {
		getSystemService(KEYGUARD_SERVICE) as KeyguardManager
	}

	/**
	 * Whether the keyguard has been attempted to be dismissed.
	 */
	private var wasKeyguardDismissRequested: Boolean = false

	/**
	 * Shutdown broadcast receiver.
	 */
	private val shutdownBroadcastReceiver: NacShutdownBroadcastReceiver = NacShutdownBroadcastReceiver()

	/**
	 * Device unlocked broadcast receiver.
	 */
	private val deviceUnlockedBroadcastReceiver: BroadcastReceiver = object: BroadcastReceiver() {
		override fun onReceive(context: Context, intent: Intent)
		{
			// Setup NFC for the layout handler
			setupLayoutHandlerNfc()
		}
	}

	/**
	 * NFC adapter state changed broadcast receiver.
	 */
	private val nfcAdapterStateChangedBroadcastReceiver: BroadcastReceiver = object: BroadcastReceiver() {
		override fun onReceive(context: Context, intent: Intent)
		{
			// Setup NFC
			startNfc()
			setupLayoutHandlerNfc()
		}
	}

	/**
	 * Listener for an alarm action, such as snooze or dismiss.
	 */
	private val onAlarmActionListener: NacActiveAlarmLayoutHandler.OnAlarmActionListener =
		object: NacActiveAlarmLayoutHandler.OnAlarmActionListener
		{

			/**
			 * Alarm should be snoozed.
			 */
			@OptIn(UnstableApi::class)
			override fun onSnooze(alarm: NacAlarm)
			{
				// Attempt to snooze the alarm service
				service?.attemptSnooze()
			}

			/**
			 * Alarm should be dismissed.
			 */
			@OptIn(UnstableApi::class)
			override fun onDismiss(alarm: NacAlarm)
			{
				// Dismiss the alarm service
				service?.dismiss()
			}

		}

	/**
	 * Up for Good 0.3.0: the scanner mode this screen last asked for, or null.
	 */
	private var stayUpScanMode: String? = null

	/**
	 * Up for Good 0.4.0: the second ring the scanner was started for
	 * (StayUp.reRingWindow at that moment), or 0. Sent with the result, so that
	 * an old result cannot stop a newer ring.
	 */
	private var stayUpScanFor: Long = 0

	/**
	 * Up for Good 0.4.0: the typing prompt last opened on this screen, and the
	 * prompt itself, kept so that one still open when the screen is made
	 * again (turned, or switched between light and dark) is opened again for
	 * the same ring, with what was typed (gate 3).
	 */
	private var stayUpPrompt: StayUpRingPrompt? = null
	private var stayUpPromptDialog: AlertDialog? = null

	/**
	 * Up for Good: the code scanner. When it comes back with the right code,
	 * the alarm is dismissed through the service, which opens or closes the
	 * stay-up window.
	 */
	private val stayUpScanLauncher =
		registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
			val mode = result.data?.getStringExtra(StayUpScanActivity.EXTRA_MODE)

			// Up for Good 0.3.0: only a result of the kind this screen asked for
			// counts. If the screen was made again since, what the alarm asks
			// for now stands in for what was asked
			val asked = stayUpScanMode ?: when (StayUp.gate(this))
			{
				StayUpGate.INSIDE -> StayUpScanActivity.MODE_INSIDE
				StayUpGate.OUTSIDE -> StayUpScanActivity.MODE_OUTSIDE
				else -> null
			}

			val scanFor = stayUpScanFor

			stayUpScanMode = null
			stayUpScanFor = 0

			if ((result.resultCode == RESULT_OK) && (mode != null) && (mode == asked))
			{
				val typed = (result.data?.getBooleanExtra(StayUpScanActivity.EXTRA_TYPED, false) == true)
				val outside = (mode == StayUpScanActivity.MODE_OUTSIDE)

				// Typing the sentence in place of the outside code is "not today"
				// in place of the inside code it stops the alarm and is noted
				NacActiveAlarmService.dismissAlarmServiceWithCode(this, alarm,
					outside = outside, notToday = outside && typed, window = scanFor,
					typed = typed && !outside)
			}
		}

	/**
	 * Callback when back is pressed.
	 */
	private val onBackPressedCallback: OnBackPressedCallback = object : OnBackPressedCallback(true) {
		override fun handleOnBackPressed()
		{
		}
	}

	/**
	 * Connection to the active alarm service.
	 */
	private val serviceConnection = object : ServiceConnection
	{
		/**
		 * Binding to the service connection is dead.
		 */
		override fun onBindingDied(name: ComponentName?)
		{
			// Super
			super.onBindingDied(name)

			NacLog.i("Binding to alarm service died")

			// Finish the activity
			service = null
			finish()
		}

		/**
		 * Service connected.
		 */
		override fun onServiceConnected(className: ComponentName, serviceBinder: IBinder)
		{
			// Set the active alarm service
			val binder = serviceBinder as NacActiveAlarmService.NacLocalBinder
			service = binder.getService()

			NacLog.i("Active alarm activity connected to service")

			// Remove the service watchdog
			serviceBoundWatchdogHandler.removeCallbacksAndMessages(null)

			// Dismiss the service
			if (canDisimssServiceWithNfcUponConnection)
			{
				NacLog.i("Dismissing service with NFC after connecting")
				service!!.dismiss(usedNfc = true)
			}
		}

		/**
		 * Service disconnected.
		 */
		override fun onServiceDisconnected(className: ComponentName)
		{
			NacLog.i("Active alarm service disconnected from activity")
			service = null
		}
	}

	/**
	 * Handle when an NFC tag is scanned.
	 *
	 */
	private fun handleNfcTagScanned()
	{
		// Dismiss the alarm service with NFC
		if (service != null)
		{
			NacLog.i("Dismissing the active alarm service with NFC from the activity")
			service!!.dismiss(usedNfc = true)
		}
		// Set flag that service can dismiss the alarm once it is connected, however,
		// if the service does not get connected after 2 sec, there may be a problem
		// with the alarm so use a handler to dismiss it
		else
		{
			NacLog.i("Active alarm service has not been bound yet, but will be dismiss with NFC upon connection")

			// Set the flag
			canDisimssServiceWithNfcUponConnection = true

			// Handler to dismiss the erroneous active alarm, in the event that the
			// service is not bound within 2 sec, and then finish the activity
			serviceBoundWatchdogHandler.postDelayed({
				lifecycleScope.launch {
					NacLog.w("Active alarm service was not bound after 2 sec. Starting the dismiss erroneous active alarm service")

					sharedPreferences.wasNfcJustScannedToDismiss = true
					NacDismissErroneousActiveAlarmService.startService(this@NacActiveAlarmActivity, alarm)
					NacDisableNfcJustScannedFlagService.startService(this@NacActiveAlarmActivity)
					delay(500)
					finish()
				}
			}, 2000)
		}
	}

	/**
	 * Activity is created.
	 */
	override fun onCreate(savedInstanceState: Bundle?)
	{
		// Super
		super.onCreate(savedInstanceState)

		// Finish the activity
		if (intent.action == ACTION_STOP_ACTIVITY)
		{
			NacLog.i("Destroying active alarm activity from onCreate")
			finish()
			return
		}

		NacLog.i("Creating active alarm activity")

		// Setup the shared preferences
		sharedPreferences = NacSharedPreferences(this)

		// Set the alarm from the bundle
		setAlarm(savedInstanceState)

		// Up for Good 0.4.0: the scan under way, if the screen was made again
		stayUpScanMode = savedInstanceState?.getString(STATE_STAY_UP_SCAN_MODE)
		stayUpScanFor = savedInstanceState?.getLong(STATE_STAY_UP_SCAN_FOR) ?: 0

		// Setup
		requestWindowFeature(Window.FEATURE_NO_TITLE)
		setupAlarmScreen()
		setupScreenOn()

		// Up for Good 0.4.0: a typing prompt that was open, if the screen was
		// made again (gate 3)
		reopenStayUpPrompt(savedInstanceState)
		onBackPressedDispatcher.addCallback(this, onBackPressedCallback)

		// Register device unlocked receiver
		registerMyReceiver(this, deviceUnlockedBroadcastReceiver, IntentFilter(Intent.ACTION_USER_UNLOCKED))
	}

	/**
	 * Activity is destroyed.
	 */
	override fun onDestroy()
	{
		// Up for Good 0.5.0 (gate 3, finding 18): a typing prompt is not left
		// open over a screen that is gone, as on the window's screen. Its state
		// was saved already, and a screen made again opens it again. Closing it
		// sends nothing to the service: only its key does
		stayUpPromptDialog?.dismiss()
		stayUpPromptDialog = null

		// Super
		super.onDestroy()

		NacLog.i("Destroying active alarm activity")

		// Unregister device unlocked receiver
		unregisterMyReceiver(this, deviceUnlockedBroadcastReceiver)

		// Stop the watchdog
		serviceBoundWatchdogHandler.removeCallbacksAndMessages(null)
	}

	/**
	 * NFC tag discovered.
	 *
	 * After this, onResume() will be called, which will check if an NFC tag was scanned
	 * and, if so, will disimss the alarm.
	 */
	override fun onNewIntent(intent: Intent)
	{
		// Super
		super.onNewIntent(intent)

		NacLog.i("New intent received in active alarm activity")

		// Set the intent
		setIntent(intent)
	}

	/**
	 * Activity is paused.
	 */
	public override fun onPause()
	{
		// Super
		super.onPause()

		// Up for Good: NFC was taken out, so there is no scanning to stop and
		// no alias to switch back on

		// Unregister the broadcast receivers
		unregisterMyReceiver(this, shutdownBroadcastReceiver)
	}

	/**
	 * After activity is resumed.
	 */
	override fun onPostResume()
	{
		// Super
		super.onPostResume()

		// Already requested keyguard be dismissed
		if (wasKeyguardDismissRequested)
		{
			return
		}

		// Start the keyguard dismiss request when the device is locked and alarm requires NFC
		if ((Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
			&& keyguardManager.isKeyguardLocked
			&& (alarm?.shouldUseNfc(this@NacActiveAlarmActivity) == true))
		{
			NacLog.i("Requesting the keyguard be dismissed so NFC scans will work on lock screen")

			keyguardManager.requestDismissKeyguard(this, object: KeyguardManager.KeyguardDismissCallback() {

				/**
				 * Dismiss succeeded.
				 */
				override fun onDismissSucceeded()
				{
					NacLog.i("Keyguard dismiss succeeded")

					// Re-setup the layout handler NFC so the NFC text no longer gives the note
					// saying that the user should unlock their phone. Instead it should say the
					// names of the NFC tags they need to use to dismiss the alarm
					setupLayoutHandlerNfc()
				}

				/**
				 * Dismiss cancelled.
				 */
				override fun onDismissCancelled()
				{
					NacLog.i("Keyguard dismiss cancelled")
				}

				/**
				 * Dismiss error.
				 */
				override fun onDismissError()
				{
					NacLog.i("Keyguard dismiss error")
				}

			})
		}

		// Set the flag to request the keyguard to be dismissed
		wasKeyguardDismissRequested = true
	}

	/**
	 * Activity is resumed.
	 */
	@OptIn(UnstableApi::class)
	public override fun onResume()
	{
		// Super
		super.onResume()

		// Finish the activity
		if (intent.action == ACTION_STOP_ACTIVITY)
		{
			NacLog.i("Destroying active alarm activity from onResume")
			finish()
			return
		}

		// Up for Good: NFC was taken out. Only the screen is set up
		layoutHandler.setup(this@NacActiveAlarmActivity)

		// Register the broadcast receivers
		registerMyShutdownBroadcastReceiver(this, shutdownBroadcastReceiver)
	}

	/**
	 * Save the alarm before the activity is killed.
	 */
	public override fun onSaveInstanceState(outState: Bundle)
	{
		// Super
		super.onSaveInstanceState(outState)

		// Save the alarm to the save instance state
		if (alarm != null)
		{
			outState.putParcelable(NacBundle.ALARM_PARCEL_NAME, alarm)
		}

		// Up for Good 0.4.0: a scan under way answers for the ring it was
		// started for, even if this screen is made again meanwhile
		outState.putString(STATE_STAY_UP_SCAN_MODE, stayUpScanMode)
		outState.putLong(STATE_STAY_UP_SCAN_FOR, stayUpScanFor)

		// Up for Good 0.4.0: likewise a typing prompt still open, with what
		// was typed (gate 3)
		val prompt = stayUpPrompt

		if ((prompt != null) && (stayUpPromptDialog?.isShowing == true))
		{
			val typed = stayUpPromptDialog?.findViewById<EditText>(R.id.ufg_typing_field)?.text?.toString() ?: ""

			outState.putString(STATE_STAY_UP_PROMPT_KIND, prompt.kind.name)
			outState.putLong(STATE_STAY_UP_PROMPT_ALARM, prompt.alarmId)
			outState.putLong(STATE_STAY_UP_PROMPT_FOR, prompt.ringFor)
			outState.putString(STATE_STAY_UP_PROMPT_WORDS, prompt.words)
			outState.putString(STATE_STAY_UP_PROMPT_TYPED, typed)
		}
	}

	/**
	 * Up for Good 0.4.0: open again the typing prompt that was open when the
	 * screen was made again, only if the ring it was opened for is still the
	 * one in hand (gate 3).
	 */
	private fun reopenStayUpPrompt(savedInstanceState: Bundle?)
	{
		val kindName = savedInstanceState?.getString(STATE_STAY_UP_PROMPT_KIND) ?: return
		val kind = StayUpRingPrompt.Kind.entries.firstOrNull { it.name == kindName } ?: return
		val prompt = StayUpRingPrompt(kind,
			alarmId = savedInstanceState.getLong(STATE_STAY_UP_PROMPT_ALARM),
			ringFor = savedInstanceState.getLong(STATE_STAY_UP_PROMPT_FOR),
			words = savedInstanceState.getString(STATE_STAY_UP_PROMPT_WORDS) ?: "")

		if (isFinishing || !prompt.isFor(StayUp.isRinging, StayUp.ringingAlarmId, StayUp.reRingWindow))
		{
			NacLog.i("Up for Good: a typing prompt was open for a ring no longer in hand. Not opened again")
			return
		}

		(layoutHandler as? StayUpRingLayoutHandler)?.showPrompt(prompt,
			typed = savedInstanceState.getString(STATE_STAY_UP_PROMPT_TYPED) ?: "")
	}


	/**
	 * Activity started.
	 */
	@OptIn(UnstableApi::class)
	override fun onStart()
	{
		// Super
		super.onStart()

		NacLog.i("Starting active alarm activity")

		// Bind to the active alarm service
		bindToService(NacActiveAlarmService::class.java, serviceConnection)
	}

	/**
	 * Activity stopped.
	 */
	override fun onStop()
	{
		// Super
		super.onStop()

		NacLog.i("Stopping active alarm activity")

		// Up for Good 0.5.0 (gate 3, finding 11): the Back callback is no longer
		// removed here. Registered with this screen's lifecycle in onCreate, it
		// is let go on a stop and taken up again on the next start; removing it
		// by hand ended that registration for good, so that after the scanner
		// was cancelled Back could close the screen while the alarm rang on

		// Unbind from the active alarm service
		unbindService(serviceConnection)
	}

	/**
	 * Window focus has changed. This is the best indicator of whether the activity is visible
	 * to the user, or not.
	 */
	override fun onWindowFocusChanged(hasFocus: Boolean)
	{
		// Super
		super.onWindowFocusChanged(hasFocus)

		NacLog.i("Window focus changed in active alarm activity. hasFocus=$hasFocus")

		// Start the layout handler
		if (hasFocus)
		{
			layoutHandler.start(this)
		}
		// Stop the layout handler
		else
		{
			layoutHandler.stop(this)
		}
	}

	/**
	 * Set the alarm.
	 */
	private fun setAlarm(savedInstanceState: Bundle?)
	{
		// Attempt to get the alarm from the intent
		var intentAlarm = intent.getAlarm()

		// Unable to get the alarm from the intent
		if (intentAlarm == null)
		{
			// Attempt to get the alarm from the saved instance state
			intentAlarm = savedInstanceState?.getAlarm()
		}

		// Alarm is still null, finish the activity
		if (intentAlarm == null)
		{
			finish()
		}

		// Check if the current alarm and the intent alarm are different
		// Set the alarm
		this.alarm = intentAlarm
	}

	/**
	 * Setup the alarm screen.
	 */
	private fun setupAlarmScreen()
	{
		// Up for Good: there is one ringing screen. Without an inside code it
		// asks for a typed sentence; it never offers snooze or a plain dismiss
		val stayUpGate = StayUp.gate(this)

		// An alarm carried over from an earlier version never waits for an NFC tag
		alarm?.shouldUseNfc = false

		// Up for Good 0.4.0: the room runs on behind transparent bars. After
		// requestWindowFeature, which must come before the content is set
		ufgEdgeToEdge(this)

		// Up for Good 0.4.0, part B (A2): turned on its side, at text under
		// 150%, the screen is laid out across the floor (ufgRingLayout)
		setContentView(ufgRingLayout(this))

		layoutHandler = StayUpRingLayoutHandler(this, alarm, onAlarmActionListener, stayUpGate,
			onScan = { mode ->
				stayUpScanMode = mode
				stayUpScanFor = StayUp.reRingWindow
				stayUpScanLauncher.launch(StayUpScanActivity.intent(this, mode))
			},
			onTyped = {
				NacActiveAlarmService.dismissAlarmServiceWithCode(this, alarm,
					outside = false, notToday = false, window = StayUp.reRingWindow, typed = true)
			},
			onNotToday = { notTodayFor ->
				// Up for Good 0.4.0: the ring "not today" was opened for (gate
				// 3: kept with the prompt if the screen is made again)
				NacActiveAlarmService.dismissAlarmServiceWithCode(this, alarm,
					outside = true, notToday = true, window = notTodayFor)
			},
			onPromptShown = { prompt, dialog ->
				stayUpPrompt = prompt
				stayUpPromptDialog = dialog
			})
	}

	/**
	 * Setup NFC for the layout handler.
	 */
	private fun setupLayoutHandlerNfc()
	{
		// NFC does not need to be used so do nothing with the layout handler
		// Alternatively, NFC tags needed for dismiss have not been setup yet
		if ((alarm?.shouldUseNfc(this) != true) || (nfcTagsNeededToDismissList == null))
		{
			return
		}

		// Get the names of the NFC tags that can dismiss the alarm
		val prefix = "(${resources.getString(R.string.message_show_nfc_tag_id)}) "
		val nfcTagNames = alarm!!.getNfcTagNamesForDismissing(nfcTagsNeededToDismissList!!, prefix)

		// Setup the NFC tag
		layoutHandler.setupNfcTag(this, nfcTagNames, keyguardManager.isDeviceLocked)
	}

	/**
	 * Setup the NFC tags member variable.
	 *
	 * It will contain the list of NFC tags that can be used to dismiss the alarm, and
	 * will be ordered based on how the user wants them ordered (Sequential/Random)
	 */
	private suspend fun setupNfcTags()
	{
		// Alarm does not require NFC
		if (!alarm!!.shouldUseNfc(this@NacActiveAlarmActivity))
		{
			NacLog.i("Alarm does not require NFC")
			nfcTagsNeededToDismissList = mutableListOf()
			return
		}
		// NFC tags already setup
		else if (nfcTagsNeededToDismissList != null)
		{
			NacLog.i("NFC tags needed to dismiss already setup. size=${nfcTagsNeededToDismissList!!.size}")

			// Set the initial size of the list
			initialSizeOfNfcTagsNeededToDismiss = nfcTagsNeededToDismissList!!.size
			return
		}
		// Any NFC tag can be used
		else if (alarm?.nfcTagId == "")
		{
			NacLog.i("Any NFC tag can be used to dismiss alarm")
			nfcTagsNeededToDismissList = mutableListOf()
			return
		}

		// Find the current list of NFC tags that need to be dismissed
		val currentNfcTagsNeededToDismiss = alarmViewModel.findCurrentNfcTagsNeededToDismiss(alarm!!.id)

		NacLog.i("Current NFC tags needed to dismiss. size=${currentNfcTagsNeededToDismiss.toNfcIdList().size}")

		// The current list has not been saved yet
		if (currentNfcTagsNeededToDismiss.isEmpty())
		{
			// Get the list
			nfcTagsNeededToDismissList = alarm!!.getNfcTagsForDismissing(nfcTagViewModel)

			// Get an up to date alarm to ensure that all the necessary flags and whatnot
			// (such as isActive) are set on the alarm
			val upToDateAlarm = alarmViewModel.findAlarm(alarm!!.id)
			alarm = upToDateAlarm ?: alarm

			NacLog.i("Writing the updated list of NFC tags needed to dismiss to the db. isActive=${alarm!!.isActive} | nfcSize=${nfcTagsNeededToDismissList?.size}")

			// Save the list to the alarm and update the database
			alarm!!.currentNfcTagsNeededToDismiss = nfcTagsNeededToDismissList!!.toNfcIdString()
			alarmViewModel.update(alarm!!)
		}
		// The list has already been saved to the database
		else
		{
			// Re-compute the list of NFC tags from the current list
			nfcTagsNeededToDismissList = currentNfcTagsNeededToDismiss.toNfcIdList()
				.map { nfcTagViewModel.findNfcTag(it) ?: NacNfcTag("", it) }
				.toMutableList()
		}

		NacLog.i("Final setup of NFC tags needed to dismiss. nfcSize=${nfcTagsNeededToDismissList!!.size}")

		// Set the size of the list
		initialSizeOfNfcTagsNeededToDismiss = nfcTagsNeededToDismissList!!.size
	}

	/**
	 * Setup the screen and handle the case when the device is locked.
	 */
	@Suppress("deprecation")
	private fun setupScreenOn()
	{
		// Use updated method calls to control screen for APK >= 27
		if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1)
		{
			// Check if should NOT save battery and turn screen on
			if (!sharedPreferences.shouldSaveBatteryInAlarmScreen)
			{
				setTurnScreenOn(true)
			}

			// Show when locked
			setShowWhenLocked(true)
		}

		// Add flag to show when locked
		window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED)

		// Battery saver enabled
		if (sharedPreferences.shouldSaveBatteryInAlarmScreen)
		{
			NacLog.i("setting up screen on, battery saver is enabled.")
		}
		// Battery saver disabled. Turn the screen on and keep it on
		else
		{
			NacLog.i("setting up screen on. Turn screen on, keep screen on, and show when locked")
			window.addFlags(WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON)
			window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
		}
	}

	/**
	 * Start NFC.
	 */
	private fun startNfc()
	{
		// NFC is not enabled
		if (!NacNfc.isEnabled(this))
		{
			return
		}

		// NFC exists on the device. The device is NFC capable
		if (NacNfc.exists(this))
		{
			// Create the intent
			val intent = Intent(this, NacActiveAlarmActivity::class.java)
				.addFlags(Intent.FLAG_RECEIVER_REPLACE_PENDING)

			// Start NFC
			NacNfc.start(this, intent)
		}
		// Unable to use NFC on this device
		else
		{
			// Show a toast
			quickToast(this, R.string.error_message_nfc_unsupported)
		}
	}

	/**
	 * Check whether an NFC tag was scanned and if it can dismiss the alarm.
	 *
	 * If multiple NFC tags need to be used to dismiss the alarm, canDismissWithScannedNfc()
	 * will handle removing the NFC tag that was just scanned.
	 */
	private fun wasNfcTagScanned(): Boolean
	{
		// Parse the NFC ID
		val nfcId = NacNfc.parseId(intent)

		// Run the check
		return NacNfc.wasScanned(intent)
			&& NacNfc.canDismissWithScannedNfc(this@NacActiveAlarmActivity, alarm, nfcId, nfcTagsNeededToDismissList)
	}

	companion object
	{

		/**
		 * Stop the activity action.
		 */
		private const val ACTION_STOP_ACTIVITY = "com.nfcalarmclock.ACTION_STOP_ALARM_ACTIVITY"

		/**
		 * Up for Good 0.4.0: keys of the scanner's mode and the ring it was
		 * started for, kept when the screen is made again.
		 */
		private const val STATE_STAY_UP_SCAN_MODE = "stay_up_scan_mode"
		private const val STATE_STAY_UP_SCAN_FOR = "stay_up_scan_for"

		/**
		 * Up for Good 0.4.0: keys of a typing prompt still open, kept when the
		 * screen is made again (gate 3).
		 */
		private const val STATE_STAY_UP_PROMPT_KIND = "stay_up_prompt_kind"
		private const val STATE_STAY_UP_PROMPT_ALARM = "stay_up_prompt_alarm"
		private const val STATE_STAY_UP_PROMPT_FOR = "stay_up_prompt_for"
		private const val STATE_STAY_UP_PROMPT_WORDS = "stay_up_prompt_words"
		private const val STATE_STAY_UP_PROMPT_TYPED = "stay_up_prompt_typed"

		/**
		 * Create an intent that will be used to start the Alarm activity.
		 *
		 * @param context A context.
		 * @param alarm   An alarm.
		 *
		 * @return The Alarm activity intent.
		 */
		fun getStartIntent(context: Context, alarm: NacAlarm?): Intent
		{
			// Intent flags
			val flags = (Intent.FLAG_ACTIVITY_NEW_TASK
				or Intent.FLAG_ACTIVITY_CLEAR_TASK)

			// Create the intent
			return Intent(context, NacActiveAlarmActivity::class.java)
				.addFlags(flags)
				.addAlarm(alarm)
		}

		/**
		 * Create an intent that will be used to start the Alarm activity.
		 *
		 * @param context A context.
		 * @param intent An intent.
		 * @param alarm An alarm.
		 *
		 * @return The Alarm activity intent.
		 */
		private fun getStartIntent(
			context: Context,
			intent: Intent,
			alarm: NacAlarm?
		): Intent
		{

			// Intent flags
			val flags = (Intent.FLAG_ACTIVITY_NEW_TASK
				or Intent.FLAG_ACTIVITY_CLEAR_TASK)

			// Set the class of the intent
			return intent.setClass(context, NacActiveAlarmActivity::class.java)
				.addFlags(flags)
				.addAlarm(alarm)
		}

		/**
		 * Start the alarm activity with the given alarm.
		 */
		fun startAlarmActivity(context: Context, alarm: NacAlarm?)
		{
			// Create the intent
			val intent = getStartIntent(context, alarm)

			// Start the activity
			context.startActivity(intent)
		}

		/**
		 * Start the alarm activity with the given alarm.
		 */
		fun startAlarmActivity(context: Context, intent: Intent, alarm: NacAlarm?)
		{
			// Create the intent
			val updatedIntent = getStartIntent(context, intent, alarm)

			// Start the activity
			context.startActivity(updatedIntent)
		}

		/**
		 * Stop the alarm activity
		 */
		fun stopAlarmActivity(context: Context)
		{
			// Create the intent and its flags
			val intent = Intent(context, NacActiveAlarmActivity::class.java)
			val flags = (Intent.FLAG_ACTIVITY_NEW_TASK
					or Intent.FLAG_ACTIVITY_CLEAR_TASK)

			// Add the flags to the intent
			intent.addFlags(flags)
			intent.action = ACTION_STOP_ACTIVITY

			// Start the activity
			context.startActivity(intent)
		}

	}

}
