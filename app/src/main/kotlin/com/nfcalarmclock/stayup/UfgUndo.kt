/*
 * Up for Good 0.4.0: the undo line.
 * Added in 2026 to a fork of NFC Alarm Clock. GPL-3.0-or-later.
 */
package com.nfcalarmclock.stayup

import android.content.Context
import android.os.Build
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityManager
import android.widget.TextView
import com.nfcalarmclock.R
import kotlin.math.roundToInt

/**
 * The line at the foot of a screen that says what was just done, with "Undo"
 * where it can be put back (DESIGN.md, "In front of the room"; the layout
 * ufg_undo_line, which a screen includes once, in its pinned bar above the
 * keys). It appears and goes without movement and shows no countdown. It is
 * a polite live region, so that a screen reader reads it out.
 *
 * One line a screen: showing a new one ends the one before, and only the end
 * of the one shown now is acted on.
 */
class UfgUndoLine(private val line: View)
{

	private val words: TextView = line.findViewById(R.id.ufg_undo_words)
	private val key: TextView = line.findViewById(R.id.ufg_undo_key)

	init
	{
		keepKeyInColumn(-((line.layoutParams as? ViewGroup.MarginLayoutParams)?.marginEnd ?: 0))
	}

	/** What to do if the line's time runs out, for the line shown now. */
	private var whenTimedOut: (() -> Unit)? = null

	private val timeOut = Runnable {
		val then = whenTimedOut

		hide()
		then?.invoke()
	}

	/**
	 * Show a sentence, with "Undo" if there is something to put back. What
	 * stood there before goes first, without its own end being acted on.
	 *
	 * @param forMs How long it stands, or UNTIL_LEFT.
	 * @param timedOut Run if it goes because its time ran out.
	 */
	fun show(
		message: Int,
		undo: (() -> Unit)? = null,
		forMs: Long = shownFor(line.context, withKey = (undo != null)),
		timedOut: (() -> Unit)? = null)
	{
		hide()
		words.setText(message)
		key.visibility = if (undo == null) View.GONE else View.VISIBLE
		key.setOnClickListener(undo?.let { act ->
			View.OnClickListener {
				hide()
				act()
			}
		})
		whenTimedOut = timedOut
		line.visibility = View.VISIBLE

		if (forMs != UNTIL_LEFT)
		{
			line.postDelayed(timeOut, forMs)
		}
	}

	/** Take the line away. Nothing else happens. */
	fun hide()
	{
		line.removeCallbacks(timeOut)
		whenTimedOut = null
		key.setOnClickListener(null)
		line.visibility = View.GONE
	}

	/**
	 * On a page with panes the line takes a pane's width; elsewhere, the
	 * main screen's (screens.css, .undo and .undo.as-pane).
	 */
	fun asPane(pane: Boolean)
	{
		val past = ((if (pane) PANE_PAST_DP else PAST_DP) * line.resources.displayMetrics.density).roundToInt()

		(line.layoutParams as? ViewGroup.MarginLayoutParams)?.let {
			it.marginStart = -past
			it.marginEnd = -past
			line.layoutParams = it
		}
		keepKeyInColumn(past)
	}

	/**
	 * The line reaches past the text column, but "Undo" does not (0.4.0,
	 * part B): its tap area ends at the column's edge, clear of a side
	 * gesture area, and its word stays where it was drawn.
	 */
	private fun keepKeyInColumn(past: Int)
	{
		val inset = (KEY_WORD_INSET_DP * line.resources.displayMetrics.density).roundToInt()

		line.setPaddingRelative(line.paddingStart, line.paddingTop, past.coerceAtLeast(0), line.paddingBottom)
		key.setPaddingRelative(key.paddingStart, key.paddingTop, (inset - past).coerceAtLeast(0), key.paddingBottom)

		// Held to its end, not centred, where its least width is more than
		// the word and its padding
		key.gravity = Gravity.END or Gravity.CENTER_VERTICAL
	}

	companion object
	{

		/** The line stands until the screen is left. */
		const val UNTIL_LEFT = Long.MAX_VALUE

		/** How long the line stands where the phone says nothing else. */
		private const val SHOWN_MS = 5000

		/** How far the line reaches past the text column on each side. */
		private const val PAST_DP = 8
		private const val PANE_PAST_DP = 16

		/** How far in from the line's end the word "Undo" ends, as drawn. */
		private const val KEY_WORD_INSET_DP = 16

		/**
		 * How long a line stands: as long as the phone's accessibility
		 * settings ask for one with words (and a key); where the phone cannot
		 * say (before Android 10) and a screen reader explores by touch, until
		 * the screen is left; otherwise five seconds.
		 */
		fun shownFor(context: Context, withKey: Boolean): Long
		{
			val manager = context.getSystemService(Context.ACCESSIBILITY_SERVICE) as? AccessibilityManager

			return when
			{
				manager == null -> SHOWN_MS.toLong()
				Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q -> manager.getRecommendedTimeoutMillis(SHOWN_MS,
					if (withKey) AccessibilityManager.FLAG_CONTENT_TEXT or AccessibilityManager.FLAG_CONTENT_CONTROLS
					else AccessibilityManager.FLAG_CONTENT_TEXT).toLong()
				manager.isTouchExplorationEnabled -> UNTIL_LEFT
				else -> SHOWN_MS.toLong()
			}
		}

	}

}

/**
 * Words for why "Undo" could not put something back.
 */
fun undoRefusalText(refusal: StayUpUndoRefusal): Int = when (refusal)
{
	StayUpUndoRefusal.LOCKED -> R.string.ufg_undo_locked
	StayUpUndoRefusal.SLOT_TAKEN -> R.string.ufg_undo_slot_taken
	StayUpUndoRefusal.CODE_IN_USE -> R.string.ufg_undo_code_in_use
	StayUpUndoRefusal.LIST_FULL -> R.string.ufg_undo_list_full
	StayUpUndoRefusal.SAME_NAME -> R.string.ufg_undo_same_name
	StayUpUndoRefusal.SAME_ID -> R.string.ufg_undo_same_id
	StayUpUndoRefusal.HABIT_GONE -> R.string.ufg_habit_gone
	StayUpUndoRefusal.HAS_CODE -> R.string.ufg_undo_has_code
	StayUpUndoRefusal.NEW_DRAFT -> R.string.ufg_undo_new_draft
	StayUpUndoRefusal.NOT_STORED -> R.string.ufg_undo_not_stored
}
