/*
 * Up for Good: the two-code "stay-up window".
 * Added in 2026 to a fork of NFC Alarm Clock. GPL-3.0-or-later.
 *
 * This file is plain Kotlin with no Android imports, so it can be unit tested.
 */
package com.nfcalarmclock.stayup

import java.security.MessageDigest

/**
 * What the person has set up.
 *
 * Codes are kept as SHA-256 hashes of the scanned text, never as the text.
 */
data class StayUpConfig(
	val enabled: Boolean = false,
	val insideHash: String = "",
	val outsideHash: String = "",
	val backupHash: String = "",
	val windowMinutes: Int = DEFAULT_WINDOW_MINUTES,
	val wantedThing: String = "",
	val firstStep: String = ""
)
{

	/**
	 * The feature only works once an outside code is paired.
	 */
	val isActive: Boolean
		get() = enabled && outsideHash.isNotEmpty()

	companion object
	{
		const val DEFAULT_WINDOW_MINUTES = 20
		const val MIN_WINDOW_MINUTES = 5
		const val MAX_WINDOW_MINUTES = 120
	}

}

/**
 * The open stay-up window, if there is one.
 *
 * @param openedAt When the inside code was scanned (ms). 0 means no window.
 * @param deadline When the outside code is due (ms).
 * @param alarmId The alarm that started the window.
 */
data class StayUpWindow(
	val openedAt: Long = 0,
	val deadline: Long = 0,
	val alarmId: Long = 0
)
{
	val isOpen: Boolean
		get() = openedAt > 0
}

/**
 * How a morning ended.
 */
enum class StayUpOutcome
{
	/** Outside code scanned. */
	SCANNED_OUTSIDE,

	/** The person typed the sentence. */
	NOT_TODAY,

	/** The window was never closed: the app was stopped or the phone was off. */
	LEFT_OPEN,

	/** The alarm rang again and nobody answered it. */
	RANG_UNANSWERED,

	/** The first alarm was never answered, so no window opened. */
	ALARM_UNANSWERED
}

/**
 * What the ringing alarm asks for.
 */
enum class StayUpGate
{
	/** Feature off: the alarm behaves as it always did. */
	NONE,

	/** First ring: the inside code (QR, or the alarm's own NFC tag). */
	INSIDE,

	/** First ring, but no inside code is paired: any ordinary dismiss will do. */
	INSIDE_OPEN,

	/** The alarm is ringing again because the window ran out: only the outside code, or "not today". */
	OUTSIDE
}

/**
 * One line of the diary.
 */
data class StayUpEntry(
	val openedAt: Long,
	val closedAt: Long,
	val outcome: StayUpOutcome
)
{

	/**
	 * Stamps earned: one for the inside scan, one for the outside scan.
	 */
	val stamps: Int
		get() = when (outcome)
		{
			StayUpOutcome.SCANNED_OUTSIDE -> 2
			StayUpOutcome.ALARM_UNANSWERED -> 0
			else -> 1
		}

	fun toLine(): String = "$openedAt\t$closedAt\t${outcome.name}"

	companion object
	{
		fun fromLine(line: String): StayUpEntry?
		{
			val parts = line.trim().split("\t")
			if (parts.size != 3)
			{
				return null
			}

			val opened = parts[0].toLongOrNull() ?: return null
			val closed = parts[1].toLongOrNull() ?: return null
			val outcome = StayUpOutcome.entries.firstOrNull { it.name == parts[2] } ?: return null

			return StayUpEntry(opened, closed, outcome)
		}
	}

}

/**
 * The rules, as pure functions.
 */
object StayUpLogic
{

	/** Minutes between the soft nudge at the deadline and the alarm ringing again. */
	const val NUDGE_LEAD_MS = 2 * 60 * 1000L

	/** An open window this long past its deadline is treated as abandoned when an alarm starts. */
	const val STALE_AT_RING_MS = 3 * 60 * 60 * 1000L

	/** An open window this long past its deadline is treated as abandoned when the app is opened. */
	const val STALE_AT_OPEN_MS = 30 * 60 * 1000L

	/**
	 * Hash of a scanned code.
	 */
	fun hash(text: String): String
	{
		val bytes = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
		return bytes.joinToString("") { "%02x".format(it) }
	}

	/**
	 * What a ringing alarm asks for.
	 *
	 * @param isReRing This ring is the one scheduled for a window that ran out.
	 *                 Any other alarm that rings while a window is open is an
	 *                 ordinary first ring; stopping it leaves the window alone.
	 */
	fun gate(config: StayUpConfig, window: StayUpWindow, isReRing: Boolean): StayUpGate
	{
		return when
		{
			!config.isActive -> StayUpGate.NONE
			isReRing && window.isOpen -> StayUpGate.OUTSIDE
			config.insideHash.isNotEmpty() -> StayUpGate.INSIDE
			else -> StayUpGate.INSIDE_OPEN
		}
	}

	/**
	 * Whether a dismiss request should be refused.
	 *
	 * @param alarmUsesNfc The alarm has its own NFC tag requirement.
	 * @param usedNfc The request came from an NFC scan the alarm accepted.
	 * @param viaInside The inside code was scanned (or its sentence typed because the camera is not allowed).
	 * @param viaOutside The outside code was scanned, or "not today" was typed.
	 */
	fun refusesDismiss(
		gate: StayUpGate,
		alarmUsesNfc: Boolean,
		usedNfc: Boolean,
		viaInside: Boolean,
		viaOutside: Boolean
	): Boolean
	{
		return when (gate)
		{
			StayUpGate.NONE -> false
			StayUpGate.INSIDE_OPEN -> false
			StayUpGate.INSIDE -> !(viaInside || (alarmUsesNfc && usedNfc))
			StayUpGate.OUTSIDE -> !viaOutside
		}
	}

	/**
	 * Whether a scanned code closes the window.
	 */
	fun isOutsideCode(config: StayUpConfig, hash: String): Boolean
	{
		return hash.isNotEmpty()
			&& ((hash == config.outsideHash) || (hash == config.backupHash))
	}

	/**
	 * Whether a scanned code is the inside code.
	 */
	fun isInsideCode(config: StayUpConfig, hash: String): Boolean
	{
		return hash.isNotEmpty() && (hash == config.insideHash)
	}

	/**
	 * Whole minutes left, rounded up. 0 once the deadline has passed.
	 */
	fun minutesLeft(window: StayUpWindow, now: Long): Int
	{
		val left = window.deadline - now
		return if (left <= 0) 0 else ((left + 59_999) / 60_000).toInt()
	}

	/**
	 * Share of the window used, 0 to 1.
	 */
	fun fractionUsed(window: StayUpWindow, now: Long): Float
	{
		val total = window.deadline - window.openedAt
		if (total <= 0)
		{
			return 1f
		}

		return ((now - window.openedAt).toFloat() / total).coerceIn(0f, 1f)
	}

	/**
	 * Whether an open window should be written off as left open.
	 */
	fun isStale(window: StayUpWindow, now: Long, graceMs: Long): Boolean
	{
		return window.isOpen && (now > window.deadline + graceMs)
	}

	/**
	 * Whether what was typed matches the sentence. Case, extra spaces and a
	 * closing full stop are forgiven; the words are not.
	 */
	fun sentenceMatches(typed: String, sentence: String): Boolean
	{
		fun norm(s: String) = s.trim().trimEnd('.').replace(Regex("\\s+"), " ").lowercase()
		return norm(typed).isNotEmpty() && (norm(typed) == norm(sentence))
	}

	/**
	 * Keep the window length inside its limits.
	 */
	fun clampMinutes(minutes: Int): Int
	{
		return minutes.coerceIn(StayUpConfig.MIN_WINDOW_MINUTES, StayUpConfig.MAX_WINDOW_MINUTES)
	}

}
