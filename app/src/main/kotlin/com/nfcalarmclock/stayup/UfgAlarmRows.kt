/*
 * Up for Good 0.4.0: an alarm's row read and written in one step (gate 3).
 * Added in 2026 to a fork of NFC Alarm Clock. GPL-3.0-or-later.
 */
package com.nfcalarmclock.stayup

import android.content.Context
import android.database.sqlite.SQLiteException
import androidx.room.withTransaction
import com.nfcalarmclock.alarm.db.NacAlarm
import com.nfcalarmclock.db.NacAlarmDatabase
import com.nfcalarmclock.log.NacLog
import kotlin.coroutines.cancellation.CancellationException

/**
 * What was found of an alarm's row.
 */
sealed interface UfgAlarmRow
{

	/** The row as it stands now, with any change made to it written. */
	class Found(val alarm: NacAlarm) : UfgAlarmRow

	/** Deleted. Nothing was written. */
	object Gone : UfgAlarmRow

	/**
	 * The database could not be read, as before the phone is first unlocked.
	 * Nothing was written: the caller does what was done before 0.4.0.
	 */
	object Unread : UfgAlarmRow

}

/**
 * An alarm's row read and changed in one Room transaction. A ring, or a
 * notice, carries a copy of the alarm from when it set out; written back
 * whole, that copy would undo an edit, a switch-off or a delete made on a
 * screen while it rang. Here only the row as read is changed, and nothing can
 * come between the read and the write.
 *
 * The database is the one instance the app's Hilt also provides
 * (NacAlarmDatabaseModule.provideDatabase is NacAlarmDatabase.getInstance).
 */
object UfgAlarmRows
{

	/**
	 * A ring has started: mark its row as ringing. A row switched off since
	 * the ring was set stays off.
	 *
	 * The row is normalised first, as the ring's own copy is: an inherited
	 * option must not act on it here either.
	 */
	suspend fun markRinging(context: Context, id: Long): UfgAlarmRow
	{
		return change(context, id, "mark as ringing") { row ->
			UfgAlarms.normalise(row)
			row.isActive = true
			row.shouldSkipNextAlarm = false
			true
		}
	}

	/**
	 * The ring is over without a dismissal of its own (the service was
	 * stopped): the row is no longer ringing. A row already dismissed is left
	 * as it is.
	 */
	suspend fun markNotRinging(context: Context, id: Long): UfgAlarmRow
	{
		return change(context, id, "mark as not ringing") { row ->
			if (row.isActive)
			{
				row.isActive = false
				true
			}
			else
			{
				false
			}
		}
	}

	/**
	 * Dismiss the alarm in its row: its next time, its ringing mark and the
	 * time it rang are put right, as NacAlarm.dismiss does.
	 *
	 * A row switched off stays off: dismiss() switches a once-only alarm off,
	 * and never switches one on.
	 *
	 * The row is normalised first, and written if that changed it. A row from
	 * an earlier version may still repeat every so many hours or minutes, and
	 * dismiss() would move its time on by that much; before 0.4.0 only the
	 * ring's normalised copy was dismissed (gate 3).
	 *
	 * @param onlyIfActive Dismiss only a row still marked as ringing. Another
	 *                     row is returned normalised, and not dismissed.
	 */
	suspend fun dismissRow(context: Context, id: Long, onlyIfActive: Boolean): UfgAlarmRow
	{
		return change(context, id, "dismiss") { row ->
			val normalised = UfgAlarms.normalise(row)

			if (onlyIfActive && !row.isActive)
			{
				normalised
			}
			else
			{
				row.dismiss()
				true
			}
		}
	}

	/**
	 * Charge a ring's time to its alarm, which another alarm has displaced
	 * while it rang: it rings again once that one is dismissed. Only the time
	 * is added to the row as it stands, so that an edit or a switch-off made
	 * while it rang is kept (gate 3).
	 */
	suspend fun addTimeActive(context: Context, id: Long, elapsed: Long): UfgAlarmRow
	{
		return change(context, id, "charge the time of") { row ->
			row.timeActive += elapsed
			true
		}
	}

	/**
	 * The main screen's upkeep of an alarm that is not ringing (0.5.0, gate 3,
	 * finding 1): its hidden options switched off, what an earlier ring left
	 * cleared ([UfgAlarms.normalise], [UfgAlarms.reset]), and, if [sound]
	 * is given and the row still has no sound that plays, that sound. All on
	 * the row as it is now, so that an edit or a switch-off made since the
	 * list was read is kept. Nothing is done to a row marked as ringing, nor
	 * while any alarm rings.
	 *
	 * @param sound The alarm as read, given the phone's tone off the main
	 *              thread ([UfgAlarms.ensureSound]); null if it needed none.
	 *
	 * @return The row as written, or null if nothing was written.
	 */
	suspend fun upkeep(context: Context, id: Long, sound: NacAlarm?, now: Long): NacAlarm?
	{
		var written = false

		val found = change(context, id, "tidy") { row ->
			if (row.isActive || StayUp.isRinging)
			{
				false
			}
			else
			{
				// Each is applied: a change by one must not hide another's
				val normalised = UfgAlarms.normalise(row)
				val reset = UfgAlarms.reset(row, now)
				val sounded = (sound != null) && !UfgAlarms.hasSound(row) && UfgAlarms.takeSound(sound, row)

				written = normalised || reset || sounded
				written
			}
		}

		return if (written) (found as? UfgAlarmRow.Found)?.alarm else null
	}

	/**
	 * Write a ring's own copy of an alarm where its row could not be read
	 * ([UfgAlarmRow.Unread]), as was done before 0.4.0. That write can fail
	 * too, and must not end the coroutine of a ring in hand (gate 3).
	 *
	 * @param write Writes the copy and gives the number of rows written.
	 *
	 * @return The number of rows written (0: the row is gone), or null if the
	 *         database still could not be written.
	 */
	suspend fun fallbackWrite(id: Long, write: suspend () -> Int): Int?
	{
		return try
		{
			write()
		}
		catch (e: CancellationException)
		{
			throw e
		}
		catch (e: SQLiteException)
		{
			NacLog.e("Up for Good: could not write the copy of alarm $id either: $e")
			null
		}
		catch (e: IllegalStateException)
		{
			NacLog.e("Up for Good: could not write the copy of alarm $id either: $e")
			null
		}
	}

	/**
	 * Read the row and, if [edit] changed it, write it, in one transaction.
	 *
	 * @param edit Changes the row as read, and says whether it did.
	 */
	private suspend fun change(
		context: Context,
		id: Long,
		what: String,
		edit: (NacAlarm) -> Boolean): UfgAlarmRow
	{
		return try
		{
			val db = NacAlarmDatabase.getInstance(context)

			db.withTransaction {
				val dao = db.alarmDao()
				val row = dao.findAlarm(id)

				if (row == null)
				{
					UfgAlarmRow.Gone
				}
				else
				{
					if (edit(row))
					{
						dao.update(row)
					}

					UfgAlarmRow.Found(row)
				}
			}
		}
		// A cancelled coroutine is not a failed read. It must go on up, and it
		// is an IllegalStateException too, so it is let through first
		catch (e: CancellationException)
		{
			throw e
		}
		catch (e: SQLiteException)
		{
			NacLog.e("Up for Good: could not $what alarm $id: $e")
			UfgAlarmRow.Unread
		}
		catch (e: IllegalStateException)
		{
			NacLog.e("Up for Good: could not $what alarm $id: $e")
			UfgAlarmRow.Unread
		}
	}

}
