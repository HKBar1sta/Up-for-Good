/*
 * Up for Good 0.5.0, run 1b: the Settings page, opened by the main screen's
 * fourth key. Bare for now (the frame of design/mockups/settings.html,
 * "settings-top"): its contents, the look and the moved editors, come in
 * run 2.
 * Added in 2026 to a fork of NFC Alarm Clock. GPL-3.0-or-later.
 */
package com.nfcalarmclock.stayup

import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import com.nfcalarmclock.R

/**
 * Settings: a room with no door, "‹ Up for Good" above its title. Back, by
 * the key or the phone's own, returns to the main screen.
 */
class UfgSettingsActivity
	: AppCompatActivity()
{

	override fun onCreate(savedInstanceState: Bundle?)
	{
		ufgEdgeToEdge(this)
		super.onCreate(savedInstanceState)
		setContentView(R.layout.ufg_settings)

		ufgSidePage(findViewById(R.id.ufg_settings_root), findViewById(R.id.ufg_settings_column))
		ufgBackKey(this, R.id.ufg_settings_back)
	}

}
