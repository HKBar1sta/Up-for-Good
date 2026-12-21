# Up for Good

**Up for Good is a modified version of [NFC Alarm Clock](https://github.com/gabeg805/NFC-Alarm-Clock) by Gabriel Gonzalez** (forked from v12.7.5 in December 2026). It is free software under the same licence, the GNU General Public License version 3 or later; see [LICENSE](LICENSE). It is not made or endorsed by the author of NFC Alarm Clock, and it has its own name, icon and application ID (`local.upforgood`) so the two can be installed side by side.

## What was changed

**Version 0.1.0 (8 December 2026)** added a "stay-up window" on top of the alarm clock. **Version 0.2.0 (December 2026)** replaced every screen and took most inherited features out of reach. **Version 0.2.1 (December 2026)** added words that can be typed in place of a lost inside code. **Version 0.2.2 (December 2026)** centred the printed code on its sheet, changed the print sizes to 7, 10 and 13 cm, and made trying a code out stop the camera and show its answer. **Version 0.3.0 (December 2026)** added morning habits: a list of up to eight, chosen by the person, that opens when the outside code closes the window (if any habit is chosen) and is ticked by hand or by scanning a code of the habit's own. **Version 0.4.0 (December 2026)** gave every screen a new look, "dim room, bright morning" (the home a dim room, the morning the daylight round its door); put undo in place of the questions before removing; replaced the main screen's notices with shorter ones that ask for each permission an alarm needs, and left three kinds of notification (the alarm ringing, the window and the reminder before the second ring); added a first-run guide, which can be shown again from About; and gave the app a new icon, a door with daylight in its crack. **Version 0.5.0 (December 2026)** added a Settings page, reached from the main screen, which holds the look ("Follow the phone", "Light" or "Dark"), the typing wait and how long this morning's list stays (both moved there from the inside code's page and the habits page, which now point to it), and "Show the guide again" (moved from About); put the current time on the main screen's door, with the next alarm under it; moved "Delete" on an alarm's page to the top line; stopped the large times' first figure being cut at its left edge; and gave the alarm rows the mark of a row that opens a page and a flat press shade. New code is in `app/src/main/kotlin/com/nfcalarmclock/stayup/` and the `ufg_*` resource files; edits to existing files are marked with "Up for Good:" comments.

* The alarm stops when an **inside code** (a QR code or barcode in your home) is scanned. There is no snooze. With no inside code paired, it stops when a sentence is typed. If the inside code is lost or cannot be scanned, a few words (different each time) can be typed in its place, but only once the alarm has rung for a set time (3 minutes unless changed, 1 to 10); the window still opens, and the diary notes that the alarm was stopped by typing. Unanswered, it stops by itself after about 15 minutes.
* Once an outside code is paired, that opens a window, 20 minutes unless you change it for an alarm (5 to 120; an alarm from 0.1.0 keeps the length set there). An **outside code** (a QR code or barcode fixed to something outside your home), or a backup outside code, closes it.
* If the window runs out, the phone buzzes and plays the notification tone, and two minutes later the alarm rings again until the outside code is scanned, **Not today** is used, or about 15 minutes have gone by.
* **Not today** closes the window without the outside code after you type one sentence. There is no penalty.
* A code can be one you already have, or one **made in the app and printed**. A made code is not a secret: it holds the subtitle you type (printed under it) and a line such as "Up for Good outside code 4F7K", so anyone who scans it reads what it is for.
* The main screen is the alarms, the two codes and the morning habits (with this morning's list while it is open). An alarm has a time, days, a label, a sound, vibration and its own window length; no other option can be set.
* A diary shows each week as a table: when the window was closed, and a mark for the alarm having been stopped (by code or sentence) and one for an outside code (either of the two) having been scanned. It never leaves the phone.
* **Morning habits** (0.3.0): up to eight, from six suggested names or typed, renamed, moved and removed on their own page; nothing is chosen at first. When the outside code or the backup closes the window, this morning's list opens, if any habit is chosen; it stays on the main screen for at most a set time (2 hours unless changed, 30 minutes to 6 hours), then goes without a notification. It ends sooner when everything is ticked and "Done" is tapped, or when a later alarm's window is closed with the outside code and a new list takes its place. A habit is ticked by hand, or only by scanning a code of its own (made and printed in the app, or one you already had, kept as a hash). The diary lists the habits done each day and nothing about those that were not. The app makes no claim about what a habit does.
* **Taken out of the app's screens in 0.2.0:** timers, NFC tags, statistics, the home-screen widget, the original onboarding (0.4.0 has a guide of its own), the what's-new dialog, appearance settings, import and export, and the other per-alarm options (they are switched off on every alarm). Much of their source code is still in this repository, unused.
* **Notifications** (0.4.0): only while an alarm rings, while a window is open, and shortly before the alarm rings again; the inherited reminders of an upcoming alarm, the offer to dismiss early and the missed-alarm notice are switched off.
* The app follows the phone's light or dark setting, or is always light or always dark, as chosen in Settings (0.5.0). It bundles the typefaces [Instrument Serif](https://github.com/Instrument/instrument-serif) and [Jost](https://github.com/indestructible-type/Jost) (both SIL Open Font License 1.1; texts in `app/src/main/assets/licenses/`).
* QR and barcode scanning, and the drawing of QR codes, use [zxing-android-embedded](https://github.com/journeyapps/zxing-android-embedded) and [ZXing](https://github.com/zxing/zxing) (both Apache-2.0). The app has no internet permission. A code you already had is stored only as a SHA-256 hash; a code in the format of those made in the app is stored with its text, so it can be printed again.

Status: version 0.5.0, an early test build.

The original project's description follows.

---

# NFC Alarm Clock

Customizable and feature-rich alarm clock app that allows you to:

* Customize the colors of your alarms
* Customize what is shown in the alarm screen
* Swipe to copy/delete an alarm
* Play your own music to wake up
* Use an NFC tag/card to dismiss an alarm
* Gradually increase the volume when an alarm goes off
* Restrict the volume when an alarm goes off
* Use text-to-speech to say the time and/or the name of the alarm when it goes off
* Dismiss the alarm early so that you don't have to wait for it to go off
* Set reminders for an alarm
* See (simple) statistics on your alarm usage
* See how each permission in the app is used

[<img src="https://fdroid.gitlab.io/artwork/badge/get-it-on.png"
    alt="Get it on F-Droid"
    height="80">](https://f-droid.org/packages/com.nfcalarmclock/)
[<img src="https://play.google.com/intl/en_us/badges/images/generic/en-play-badge.png"
     alt="Get it on Google Play"
     height="80">](https://play.google.com/store/apps/details?id=com.nfcalarmclock)
[<img src="https://gitlab.com/IzzyOnDroid/repo/-/raw/master/assets/IzzyOnDroid.png"
    alt="Get it at IzzyOnDroid"
    height="80">](https://apt.izzysoft.de/packages/com.nfcalarmclock)

Or download the latest APK from the [Releases Section](https://github.com/gabeg805/NFC-Alarm-Clock/releases/latest).

# License

    Copyright (C) 2026  Gabriel Gonzalez

    This program is free software: you can redistribute it and/or modify
    it under the terms of the GNU General Public License as published by
    the Free Software Foundation, either version 3 of the License, or
    (at your option) any later version.

    This program is distributed in the hope that it will be useful,
    but WITHOUT ANY WARRANTY; without even the implied warranty of
    MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
    GNU General Public License for more details.

    You should have received a copy of the GNU General Public License
    along with this program.  If not, see <https://www.gnu.org/licenses/>.

