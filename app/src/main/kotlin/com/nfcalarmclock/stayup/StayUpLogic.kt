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
	val insideHash: String = "",
	val outsideHash: String = "",
	val backupHash: String = "",
	val windowMinutes: Int = DEFAULT_WINDOW_MINUTES,
	val wantedThing: String = "",
	val firstStep: String = "",
	val insideLabel: String = "",
	val outsideLabel: String = "",
	val backupLabel: String = "",
	val insideText: String = "",
	val outsideText: String = "",
	val backupText: String = ""
)
{

	/**
	 * The feature only works once an outside code is paired.
	 */
	val isActive: Boolean
		get() = outsideHash.isNotEmpty()

	/** The hash paired in a slot, or "" */
	fun hash(slot: StayUpSlot): String = when (slot)
	{
		StayUpSlot.INSIDE -> insideHash
		StayUpSlot.OUTSIDE -> outsideHash
		StayUpSlot.BACKUP -> backupHash
	}

	/** The person's words for where a code is. */
	fun label(slot: StayUpSlot): String = when (slot)
	{
		StayUpSlot.INSIDE -> insideLabel
		StayUpSlot.OUTSIDE -> outsideLabel
		StayUpSlot.BACKUP -> backupLabel
	}

	/** The text of a code made in the app, kept so it can be printed again; "" for any other code. */
	fun text(slot: StayUpSlot): String = when (slot)
	{
		StayUpSlot.INSIDE -> insideText
		StayUpSlot.OUTSIDE -> outsideText
		StayUpSlot.BACKUP -> backupText
	}

	/** A copy with one slot changed. */
	fun with(slot: StayUpSlot, hash: String, label: String, text: String): StayUpConfig = when (slot)
	{
		StayUpSlot.INSIDE -> copy(insideHash = hash, insideLabel = label, insideText = text)
		StayUpSlot.OUTSIDE -> copy(outsideHash = hash, outsideLabel = label, outsideText = text)
		StayUpSlot.BACKUP -> copy(backupHash = hash, backupLabel = label, backupText = text)
	}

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
/**
 * The three places a code can be paired.
 */
enum class StayUpSlot
{
	INSIDE,
	OUTSIDE,
	BACKUP
}

/**
 * What a code made in the app was made as: one of the three slots, or a
 * morning habit.
 */
enum class StayUpMadeKind
{
	INSIDE,
	OUTSIDE,
	BACKUP,
	HABIT
}

data class StayUpWindow(
	val openedAt: Long = 0,
	val deadline: Long = 0,
	val alarmId: Long = 0,

	/** The alarm was stopped by typing in place of the inside code. */
	val typed: Boolean = false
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
 * What has to be done to stop a ring, as its screen and its notification say
 * it (0.4.0; StayUpLogic.asksFor).
 */
enum class StayUpAsk
{
	/** Scan the inside code. */
	INSIDE_CODE,

	/** Type a sentence: a code is missing, so the two codes do not decide. */
	SENTENCE,

	/** Scan the outside code: the second ring. */
	OUTSIDE_CODE
}

/**
 * One line of the diary.
 */
data class StayUpEntry(
	val openedAt: Long,
	val closedAt: Long,
	val outcome: StayUpOutcome,

	/** The alarm was stopped by typing in place of the inside code. */
	val typed: Boolean = false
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

	/** The inside code was scanned (not typed round). */
	val insideScanned: Boolean
		get() = (stamps >= 1) && !typed

	/** An outside code was scanned. */
	val outsideScanned: Boolean
		get() = (outcome == StayUpOutcome.SCANNED_OUTSIDE)

	/** Codes scanned that morning: none, one or two. */
	val scans: Int
		get() = (if (insideScanned) 1 else 0) + (if (outsideScanned) 1 else 0)

	fun toLine(): String = "$openedAt\t$closedAt\t${outcome.name}" + if (typed) "\t$TYPED" else ""

	companion object
	{
		fun fromLine(line: String): StayUpEntry?
		{
			val parts = line.trim().split("\t")
			if ((parts.size != 3) && !((parts.size == 4) && (parts[3] == TYPED)))
			{
				return null
			}

			val opened = parts[0].toLongOrNull() ?: return null
			val closed = parts[1].toLongOrNull() ?: return null
			val outcome = StayUpOutcome.entries.firstOrNull { it.name == parts[2] } ?: return null

			return StayUpEntry(opened, closed, outcome, typed = (parts.size == 4))
		}

		private const val TYPED = "typed"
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
	 * What a gate asks the person for (0.4.0). The ringing screen and the
	 * ringing notification both read it here, so that they cannot disagree.
	 */
	fun asksFor(gate: StayUpGate): StayUpAsk = when (gate)
	{
		StayUpGate.INSIDE -> StayUpAsk.INSIDE_CODE
		StayUpGate.OUTSIDE -> StayUpAsk.OUTSIDE_CODE

		// With an inside code but no outside code the gate is NONE, and the
		// inside code is not asked for
		StayUpGate.NONE, StayUpGate.INSIDE_OPEN -> StayUpAsk.SENTENCE
	}

	/**
	 * Whether a delivery (the nudge, the second ring, a result from the ringing
	 * screen) carries the identity of the window that is open (0.4.0). One that
	 * carries none (0) is refused: it was set by an earlier version, or for no
	 * window at all.
	 *
	 * @param carried The openedAt of the window the delivery was set for.
	 */
	fun deliveryIsFor(window: StayUpWindow, carried: Long): Boolean =
		window.isOpen && (carried != 0L) && (carried == window.openedAt)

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
	 * Whether "Undo" may put a code back in the slot it was just taken out of
	 * (0.4.0): not while the page is locked, not once the slot holds a code
	 * again, and not once the code is in use anywhere else, the stored
	 * morning list included.
	 *
	 * @param storedList The morning list as stored, open or not yet settled.
	 * @return null if it may go back, or why not.
	 */
	fun slotRestoreRefusal(
		config: StayUpConfig,
		habits: List<Habit>,
		storedList: MorningList?,
		slot: StayUpSlot,
		hash: String,
		locked: Boolean): StayUpUndoRefusal?
	{
		return when
		{
			locked -> StayUpUndoRefusal.LOCKED
			config.hash(slot).isNotEmpty() -> StayUpUndoRefusal.SLOT_TAKEN
			StayUpHabitLogic.codeClash(config, habits, storedList, hash, exceptSlot = slot) ->
				StayUpUndoRefusal.CODE_IN_USE
			else -> null
		}
	}

	/**
	 * The time the alarm rings again for this window, if the one kept in
	 * memory was set for it; a time kept for an earlier window is not this
	 * window's (0.4.0).
	 */
	fun secondRingFor(window: StayUpWindow, kept: StayUpSecondRing?): Long?
	{
		return kept?.takeIf { window.isOpen && (it.openedAt == window.openedAt) && !it.refused }?.at
	}

	/**
	 * What the window's screen says once its time is up (0.4.0): the time the
	 * alarm rings again, when it was set for this window; nothing about it
	 * when setting it was refused for this window; else that it rings again
	 * shortly (after a restart the time is not known until it is set again).
	 */
	fun lateLine(window: StayUpWindow, kept: StayUpSecondRing?): StayUpLateLine = when
	{
		(kept == null) || !window.isOpen || (kept.openedAt != window.openedAt) -> StayUpLateLine.SHORTLY
		kept.refused -> StayUpLateLine.NONE
		else -> StayUpLateLine.AT
	}

	/**
	 * The window's screen says the alarm "rang" again, not "rings", once the
	 * time it was set for this window has come (0.4.0, part B). What is shown
	 * only: the engine's times are not touched.
	 */
	fun hasRungAgain(window: StayUpWindow, kept: StayUpSecondRing?, now: Long): Boolean =
		secondRingFor(window, kept)?.let { now >= it } ?: false

	/**
	 * The time the nudge says the alarm rings again (0.4.0): the nudge is only
	 * ever set together with that ring, so the time is known also after a
	 * restart. Null when setting the ring was refused for this window.
	 */
	fun nudgeNames(window: StayUpWindow, kept: StayUpSecondRing?): Long? = when (lateLine(window, kept))
	{
		StayUpLateLine.NONE -> null
		StayUpLateLine.AT, StayUpLateLine.SHORTLY -> window.deadline + NUDGE_LEAD_MS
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

	/** How long the alarm rings before typing may stand in for the inside code. */
	const val MIN_TYPING_WAIT_MINUTES = 1
	const val MAX_TYPING_WAIT_MINUTES = 10
	const val DEFAULT_TYPING_WAIT_MINUTES = 3

	/** Typed stops in a row after which the app suggests pairing a new inside code. */
	const val TYPED_RUN_TO_MENTION = 3

	fun clampTypingWait(minutes: Int): Int = minutes.coerceIn(MIN_TYPING_WAIT_MINUTES, MAX_TYPING_WAIT_MINUTES)

	/**
	 * Whether typing may stand in for the inside code yet. Scanning the code
	 * must always be the quicker way to end the noise, so typing opens only
	 * once the alarm has rung for a while.
	 *
	 * @param ringingSince When this ring started, or 0 if that is not known.
	 */
	fun typingAllowed(ringingSince: Long, now: Long, waitMinutes: Int): Boolean
	{
		return (ringingSince > 0) && (now >= ringingSince)
			&& (now - ringingSince >= clampTypingWait(waitMinutes) * 60_000L)
	}

	/**
	 * Words to copy, different each time, so that typing them never becomes a
	 * habit of the fingers.
	 */
	fun freshWords(random: java.util.Random = java.security.SecureRandom(), count: Int = 5): String
	{
		val picked = mutableListOf<String>()

		while (picked.size < count)
		{
			val word = WORDS[random.nextInt(WORDS.size)]

			if (word !in picked)
			{
				picked.add(word)
			}
		}

		return picked.joinToString(" ")
	}

	private val WORDS = listOf(
		"apple", "basket", "bridge", "button", "candle", "carpet", "cloud", "copper", "corner", "curtain",
		"daisy", "dinner", "door", "eleven", "engine", "feather", "field", "finger", "forest", "garden",
		"ginger", "green", "hammer", "harbour", "honey", "island", "jacket", "kettle", "ladder", "lantern",
		"lemon", "letter", "marble", "market", "meadow", "mirror", "morning", "needle", "orange", "paper",
		"pencil", "pepper", "pillow", "planet", "pocket", "rabbit", "ribbon", "river", "saddle", "salt",
		"seven", "silver", "spoon", "stone", "summer", "table", "thunder", "ticket", "tunnel", "twelve",
		"velvet", "violet", "window", "winter", "yellow")

	/**
	 * How many of the latest days in a row had the alarm stopped by typing.
	 * Any entry that was not typed ends the run, also an alarm that was not
	 * answered; several typed stops on one day count once.
	 *
	 * @param entries The diary, newest first.
	 * @param dayOf The day a time falls on, as a number.
	 */
	fun typedRun(entries: List<StayUpEntry>, dayOf: (Long) -> Long = { it / (24 * 60 * 60 * 1000L) }): Int
	{
		return entries.takeWhile { it.typed }.map { dayOf(it.closedAt) }.toSet().size
	}

	/**
	 * Keep the window length inside its limits.
	 */
	fun clampMinutes(minutes: Int): Int
	{
		return minutes.coerceIn(StayUpConfig.MIN_WINDOW_MINUTES, StayUpConfig.MAX_WINDOW_MINUTES)
	}

	/** Letters and figures that are hard to mistake for one another. */
	private const val TAG_ALPHABET = "ABCDEFGHJKMNPQRSTUVWXYZ23456789"

	/** What every made code's last line starts with, in any language of the app. */
	const val PAYLOAD_MARK = "Up for Good"

	/**
	 * A short tag, so that two codes with the same subtitle are still two codes.
	 * It is not a secret.
	 */
	fun newTag(random: java.util.Random = java.security.SecureRandom()): String
	{
		return (1..4).map { TAG_ALPHABET[random.nextInt(TAG_ALPHABET.length)] }.joinToString("")
	}

	/**
	 * One line, with the white space tidied.
	 */
	fun tidy(subtitle: String): String = subtitle.trim().replace(Regex("\\s+"), " ")

	/**
	 * The text a made code holds: the person's subtitle, then a line saying
	 * what the code is, for example "Up for Good outside code 4F7K".
	 */
	fun payload(subtitle: String, kindLine: String): String = tidy(subtitle) + "\n" + kindLine.trim()

	/**
	 * The subtitle of a code made in the app, or null if the text is not one.
	 */
	fun subtitleOf(text: String): String?
	{
		val at = text.lastIndexOf('\n')

		if ((at <= 0) || (madeKind(text) == null))
		{
			return null
		}

		val subtitle = text.substring(0, at)

		// Exactly what payload() writes, and nothing that merely looks like it
		return if (subtitle.isNotEmpty() && (subtitle == tidy(subtitle))) subtitle else null
	}

	/**
	 * The line that says what a made code is, with its tag. It is part of the
	 * code's format, so it is the same in every language.
	 */
	fun kindLine(slot: StayUpSlot, tag: String): String = kindLine(kindOf(slot), tag)

	fun kindLine(kind: StayUpMadeKind, tag: String): String = PAYLOAD_MARK + " " + kindWord(kind) + " code " + tag

	private fun kindWord(kind: StayUpMadeKind): String = when (kind)
	{
		StayUpMadeKind.INSIDE -> "inside"
		StayUpMadeKind.OUTSIDE -> "outside"
		StayUpMadeKind.BACKUP -> "backup"
		StayUpMadeKind.HABIT -> "habit"
	}

	/** The kind of made code that belongs in a slot. */
	fun kindOf(slot: StayUpSlot): StayUpMadeKind = when (slot)
	{
		StayUpSlot.INSIDE -> StayUpMadeKind.INSIDE
		StayUpSlot.OUTSIDE -> StayUpMadeKind.OUTSIDE
		StayUpSlot.BACKUP -> StayUpMadeKind.BACKUP
	}

	/**
	 * What a text was made as, or null if it is not a code made here. This is
	 * the one place that reads a made code's last line: pairing, the make
	 * screen, drafts and trying a code out all go through it.
	 */
	fun madeKind(text: String): StayUpMadeKind?
	{
		val line = text.substringAfterLast('\n', "")

		return StayUpMadeKind.entries.firstOrNull { kind ->
			val start = PAYLOAD_MARK + " " + kindWord(kind) + " code "

			line.startsWith(start) && (line.length == start.length + 4)
				&& line.substring(start.length).all { it in TAG_ALPHABET }
		}
	}

	/**
	 * Which slot a text was made for, or null if it is not a code made here
	 * or was made for a habit.
	 */
	fun madeFor(text: String): StayUpSlot? = when (madeKind(text))
	{
		StayUpMadeKind.INSIDE -> StayUpSlot.INSIDE
		StayUpMadeKind.OUTSIDE -> StayUpSlot.OUTSIDE
		StayUpMadeKind.BACKUP -> StayUpSlot.BACKUP
		StayUpMadeKind.HABIT, null -> null
	}

	/**
	 * The tag of a code made here, or an empty text.
	 */
	fun tagOf(text: String): String = if (madeKind(text) != null) text.takeLast(4) else ""

	/**
	 * The diary's entry for each day. A day with several entries shows the one
	 * that got furthest, and of those the earliest.
	 *
	 * @param dayStarts The start of each day, in order; a day runs to the next start
	 *                  (the last one for 24 hours).
	 */
	fun entryPerDay(entries: List<StayUpEntry>, dayStarts: List<Long>): List<StayUpEntry?>
	{
		return dayStarts.mapIndexed { i, start ->
			val end = dayStarts.getOrNull(i + 1) ?: (start + 24 * 60 * 60 * 1000L)

			entries.filter { it.closedAt >= start && it.closedAt < end }
				.sortedWith(compareByDescending<StayUpEntry> { it.stamps }.thenByDescending { it.scans }
					.thenBy { it.closedAt })
				.firstOrNull()
		}
	}

}

/**
 * When the alarm was set to ring again after a missed window, and for which
 * window (its openedAt); or that the system refused to set it for that
 * window. Kept in memory only (0.4.0).
 */
data class StayUpSecondRing(val openedAt: Long, val at: Long, val refused: Boolean = false)

/**
 * A slot's code as "Remove this code" took it out: kept in the page's memory
 * while "Undo" is offered, and nowhere else (0.4.0).
 */
data class StayUpSlotCode(val hash: String, val label: String, val text: String)

/** Why "Undo" could not put back what was just removed (0.4.0). */
enum class StayUpUndoRefusal
{

	/** A window is open or an alarm is ringing. */
	LOCKED,

	/** The slot holds a code again. */
	SLOT_TAKEN,

	/** The code is in use elsewhere now: a slot, a habit or the stored morning list. */
	CODE_IN_USE,

	/** There are as many habits as there can be. */
	LIST_FULL,

	/** Another habit has that name now. */
	SAME_NAME,

	/** Another habit has that number now. */
	SAME_ID,

	/** The habit is gone. */
	HABIT_GONE,

	/** The habit has a code again. */
	HAS_CODE,

	/** A new code has been made for the habit since. */
	NEW_DRAFT,

	/** The phone did not store it. */
	NOT_STORED

}

/** What the window's screen says once its time is up (StayUpLogic.lateLine). */
enum class StayUpLateLine
{
	/** "The alarm rings again at 6:54 AM." */
	AT,

	/** "The alarm rings again shortly." */
	SHORTLY,

	/** Nothing of the alarm: setting it was refused. */
	NONE
}
