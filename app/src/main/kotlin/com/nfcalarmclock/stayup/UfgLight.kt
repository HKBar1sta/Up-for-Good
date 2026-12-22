/*
 * Up for Good 0.4.0: the light of "Inside, outside", drawn as "dim room, bright
 * morning" (design/DESIGN.md, sections 2 to 5): the room, the door, and the
 * things touched (the knob, the switch, the row mark), with the helpers for
 * edge to edge and the column's width.
 * Added in 2026 to a fork of NFC Alarm Clock. GPL-3.0-or-later.
 */
package com.nfcalarmclock.stayup

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.os.Build
import android.text.SpannableString
import android.text.Spanned
import android.text.style.LeadingMarginSpan
import android.util.AttributeSet
import android.util.TypedValue
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Checkable
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.nfcalarmclock.R
import com.nfcalarmclock.log.NacLog
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/* ------------------------------------------------------------------------ */
/* Colours                                                                   */
/* ------------------------------------------------------------------------ */

/** A colour of the theme. */
fun ufgColor(context: Context, id: Int): Int = ContextCompat.getColor(context, id)

/** CSS color-mix(in srgb, a share, b): share of a, the rest of b, alpha included. */
fun ufgMix(a: Int, b: Int, share: Float): Int
{
	fun ch(shift: Int): Int
	{
		val x = (a shr shift) and 0xFF
		val y = (b shr shift) and 0xFF
		return (x * share + y * (1 - share)).roundToInt().coerceIn(0, 255)
	}

	return (ch(24) shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
}

/** A colour at a share of its own alpha. */
fun ufgFade(color: Int, share: Float): Int
{
	val alpha = (Color.alpha(color) * share).roundToInt().coerceIn(0, 255)
	return (color and 0x00FFFFFF) or (alpha shl 24)
}

/**
 * A gradient's value at [at], as a LinearGradient lays its stops out: the
 * first value before the first stop, the last after the last, and in a
 * straight line between two.
 */
fun ufgAlong(at: Float, values: FloatArray, stops: FloatArray): Float
{
	if (at <= stops.first())
	{
		return values.first()
	}

	for (i in 1 until stops.size)
	{
		if (at <= stops[i])
		{
			val span = stops[i] - stops[i - 1]
			val share = if (span > 0f) (at - stops[i - 1]) / span else 1f

			return values[i - 1] + (values[i] - values[i - 1]) * share
		}
	}

	return values.last()
}

/** An ellipse of light round a point, as CSS draws one: [rx] across and [ry] down. */
private fun radial(cx: Float, cy: Float, rx: Float, ry: Float, colors: IntArray, stops: FloatArray): Shader
{
	val shader = RadialGradient(cx, cy, rx, colors, stops, Shader.TileMode.CLAMP)
	val matrix = Matrix()

	matrix.setScale(1f, ry / rx, cx, cy)
	shader.setLocalMatrix(matrix)
	return shader
}

/** The phone is set to dark. */
fun ufgIsNight(context: Context): Boolean =
	(context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES

/**
 * Text at the phone's largest sizes: the layouts drawn at 200% (DESIGN.md,
 * section 5) take over from here. Android's own scale reports 2.0 at its
 * largest setting.
 */
fun ufgLargeText(context: Context): Boolean = context.resources.configuration.fontScale >= LARGE_TEXT_SCALE

private const val LARGE_TEXT_SCALE = 1.5f

/* ------------------------------------------------------------------------ */
/* Edge to edge, insets and the column                                       */
/* ------------------------------------------------------------------------ */

/**
 * The bars are transparent and the room runs on behind them; their icons are
 * dark on a pale ground and light on a dark one (ufg_room_light_bars). Called
 * before the screen's content is set; on the ringing screen after
 * requestWindowFeature.
 */
fun ufgEdgeToEdge(activity: ComponentActivity)
{
	val style = if (activity.resources.getBoolean(R.bool.ufg_room_light_bars))
		SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
	else
		SystemBarStyle.dark(Color.TRANSPARENT)

	activity.enableEdgeToEdge(style, style)
}

/**
 * The room a screen has to keep clear: the bars, the camera cut-out and, where
 * asked, the keyboard; and the side areas where the system takes swipes
 * (0.4.0, part B: nothing to tap lies there, APPS.md item 29).
 */
data class UfgInsets(
	val left: Int,
	val top: Int,
	val right: Int,
	val bottom: Int,
	val gestureLeft: Int = 0,
	val gestureRight: Int = 0)
{

	/**
	 * What a column with the side margin adds to its padding on each side:
	 * the bar or cut-out there, or as much of a side gesture area as reaches
	 * past the margin, whichever is more.
	 */
	fun sides(margin: Int): Pair<Int, Int> =
		max(left, gestureLeft - margin) to max(right, gestureRight - margin)

}

/**
 * Listen for the system's insets on a screen's root, and hand them to the
 * screen, which says where each goes (DESIGN.md, section 5; plan, section 10).
 */
fun ufgInsets(root: View, withKeyboard: Boolean = false, apply: (UfgInsets) -> Unit)
{
	ViewCompat.setOnApplyWindowInsetsListener(root) { _, insets ->
		var types = WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()

		if (withKeyboard)
		{
			types = types or WindowInsetsCompat.Type.ime()
		}

		val got = insets.getInsets(types)
		val gestures = insets.getInsets(WindowInsetsCompat.Type.systemGestures())

		apply(UfgInsets(got.left, got.top, got.right, got.bottom, gestures.left, gestures.right))
		WindowInsetsCompat.CONSUMED
	}
	ViewCompat.requestApplyInsets(root)
}

/**
 * Note on a column the side gesture areas its controls keep clear of
 * (0.4.0, part B), for a row that reaches past the column's margin (the days
 * of an alarm): [ufgGestureSides] reads them.
 *
 * @return Whether they differ from those noted before.
 */
private fun ufgKeepGestures(column: View, insets: UfgInsets): Boolean
{
	val now = Rect(insets.gestureLeft, 0, insets.gestureRight, 0)
	val changed = (column.getTag(R.id.ufg_tag_gestures) != now)

	column.setTag(R.id.ufg_tag_gestures, now)

	return changed
}

/** The side gesture areas noted on the nearest column above this view, or none. */
fun ufgGestureSides(view: View): Rect
{
	var at: Any? = view

	while (at is View)
	{
		(at.getTag(R.id.ufg_tag_gestures) as? Rect)?.let { return it }
		at = at.parent
	}

	return Rect()
}

/**
 * Padding added to what the layout gave the view, never put in its place.
 * Each source (the insets, a pinned bar) keeps its own share under its own
 * key, so that one does not undo the other.
 */
fun ufgPadBy(view: View, key: Int, left: Int = 0, top: Int = 0, right: Int = 0, bottom: Int = 0)
{
	@Suppress("UNCHECKED_CAST")
	val shares = (view.getTag(R.id.ufg_tag_padding) as? MutableMap<Int, Rect>)
		?: mutableMapOf(0 to Rect(view.paddingLeft, view.paddingTop, view.paddingRight, view.paddingBottom)).also {
			view.setTag(R.id.ufg_tag_padding, it)
		}

	shares[key] = Rect(left, top, right, bottom)

	val l = shares.values.sumOf { it.left }
	val t = shares.values.sumOf { it.top }
	val r = shares.values.sumOf { it.right }
	val b = shares.values.sumOf { it.bottom }

	if ((l != view.paddingLeft) || (t != view.paddingTop) || (r != view.paddingRight) || (b != view.paddingBottom))
	{
		view.setPadding(l, t, r, b)
	}
}

/** The share of padding that a screen sets for itself, by its size of text. */
const val PAD_LAYOUT = 3

/** The share of padding that the system's insets add (read by the ringing screen turned, UfgRingWide.kt). */
internal const val PAD_INSETS = 1

/** The share of padding that a pinned bar adds. */
private const val PAD_BAR = 2

/** How far over its height, in dp, a screen may be and still count as fitting. */
private const val FIT_SLACK = 4

/** The spacing unit, in dp (DESIGN.md, section 5): a door that gives way gives up a whole number of them. */
private const val GRID_STEP = 4

/**
 * A screen with a door, whose room scrolls under a bar pinned at its foot:
 * the insets and the bar, set once (plan, sections 10 and 11).
 *
 * The column takes the status bar and any side insets as extra padding; a
 * door that runs off the top takes the status bar into its own leaf instead.
 * The bar takes the bottom inset (the navigation bar, and the keyboard where
 * the screen has a field) as its own bottom padding, so its keys stay in
 * view. The scrolling column's bottom padding is the bar's height, so the
 * last row scrolls clear of it. While everything fits, the bar is see-through
 * and the room's floor runs on under it as drawn; once the screen scrolls, the
 * bar stands on the floor's own colour and the room's floor reaches that
 * colour at the bar's top, so the two meet without a seam.
 *
 * 0.4.0, part B: the column and the bar keep clear of the side gesture
 * areas too (UfgInsets.sides).
 *
 * 0.4.0, part B's third mending round: a door that [doorGivesWay] gives up
 * height on a screen too short for the whole column to stand above the bar
 * (a phone with three buttons), down to ufg_door_ring_h_least, before the
 * room scrolls. Not at the largest text, where the room scrolls as drawn, nor
 * on a phone turned on its side: the ringing screen and the window have their
 * own layouts there (UfgRingWide.kt, A2).
 *
 * @param doorGivesWay The door stands at full height on the floor (the ringing screen, the window).
 * @param onInsets Called when the side gesture areas are first known or change, for what is laid out by them.
 */
fun ufgDoorScreen(
	root: View,
	scroll: ScrollView,
	room: UfgRoomLayout,
	column: View,
	bar: View,
	door: UfgDoorView? = null,
	besideDoor: View? = null,
	withKeyboard: Boolean = false,
	doorGivesWay: Boolean = false,
	barInFront: (() -> Boolean)? = null,
	onInsets: (() -> Unit)? = null)
{
	val floor = ufgColor(root.context, R.color.ufg_floor)
	val raised = UfgRaisedDrawable(root.context)
	val margin = root.resources.getDimensionPixelSize(R.dimen.ufg_margin)
	val slack = (FIT_SLACK * root.resources.displayMetrics.density).roundToInt()
	val step = (GRID_STEP * root.resources.displayMetrics.density).roundToInt()
	val fitting = if (doorGivesWay && (door != null) && (column is ViewGroup) && !ufgLargeText(root.context)
		&& (root.resources.configuration.orientation != Configuration.ORIENTATION_LANDSCAPE))
		UfgDoorFit(door, column, door.layoutParams.height,
			root.resources.getDimensionPixelSize(R.dimen.ufg_door_ring_h_least))
	else
		null

	// A plan too long for the leaf is not cut at the door's foot, at any text size
	if (doorGivesWay)
	{
		door?.growsWithWords = true
	}

	// The room the system takes at the foot, kept by the column while the bar is away (0.5.0, part B)
	var below = 0

	ufgInsets(root, withKeyboard) { insets ->
		below = insets.bottom

		val (left, right) = insets.sides(margin)
		val gesturesChanged = ufgKeepGestures(column, insets)

		if ((door != null) && door.runsOffTop)
		{
			// What stands beside a door that runs off the top starts below the
			// status bar, as the door's own words do
			door.topInset = insets.top
			ufgPadBy(column, PAD_INSETS, left = left, right = right)
			besideDoor?.let { ufgPadBy(it, PAD_INSETS, top = insets.top) }
		}
		else
		{
			ufgPadBy(column, PAD_INSETS, left = left, top = insets.top, right = right)
		}

		ufgPadBy(bar, PAD_INSETS, left = left, right = right, bottom = insets.bottom)

		if (bar.visibility == View.GONE)
		{
			ufgPadBy(column, PAD_BAR, bottom = below)
		}

		if (gesturesChanged)
		{
			onInsets?.invoke()
		}
	}

	fun settle()
	{
		ufgPadBy(column, PAD_BAR, bottom = if (bar.visibility == View.GONE) below else bar.height)

		// A door that gave up height is laid out again first, and this runs again after
		if (fitting?.fit(scroll, bar, slack, step) == true)
		{
			return
		}

		val child = scroll.getChildAt(0) ?: return

		// A line's own height can round a pixel or two past the design's: a
		// screen that is that little over has nothing hidden under the bar
		val scrolls = child.height > scroll.height + FIT_SLACK * scroll.resources.displayMetrics.density

		// A bar that stands in front (a page while locked) is raised, whatever scrolls
		if (barInFront?.invoke() == true)
		{
			bar.background = raised
		}
		else
		{
			bar.setBackgroundColor(if (scrolls) floor else Color.TRANSPARENT)
		}

		room.floorEnd = if (scrolls) (scroll.height - bar.height).coerceAtLeast(0) else 0
	}

	bar.addOnLayoutChangeListener { _, _, top, _, bottom, _, oldTop, _, oldBottom ->
		if ((bottom - top) != (oldBottom - oldTop))
		{
			// Not from inside the layout pass that reported it
			bar.post { settle() }
		}
	}
	scroll.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> scroll.post { settle() } }

	if (withKeyboard)
	{
		UfgFieldKeeper(scroll, column, bar)
	}
}

/**
 * Keeps a field being typed in 12 dp clear above the bar pinned over its
 * page (0.5.0, part B). The scroll fills the screen behind the bar and the
 * keyboard, so Android takes a field there to be in view and leaves it. When
 * a field in the column takes the focus or grows, or the bar's top moves
 * (the keyboard, a new layout), the page scrolls as far as it needs and no
 * further. It never answers to a scroll, so a page scrolled away from its
 * field by hand stays where it was put, and it never moves a page under a
 * finger.
 *
 * @param bar The bar pinned at the page's foot, or null; with none, or while it is away, the column's own padding
 *            keeps the keyboard's room.
 */
private class UfgFieldKeeper(
	private val scroll: ScrollView,
	private val column: View,
	private val bar: View?)
{

	private val clear = scroll.resources.getDimensionPixelSize(R.dimen.ufg_s12)

	/** A field stands where it may lie under the bar: looked at after each layout until it is clear. */
	private var isWanted = false

	/** A finger is moving the page. */
	private var isDragged = false

	/** The field, its height and the bar's top, as last looked at. */
	private var field: View? = null
	private var fieldHeight = 0
	private var foot = 0

	init
	{
		val laidOut = View.OnLayoutChangeListener { view, _, _, _, _, _, _, _, _ ->
			// Not from inside the layout pass that reported it
			view.post(::look)
		}
		val focused = ViewTreeObserver.OnGlobalFocusChangeListener { _, _ -> look() }

		scroll.addOnLayoutChangeListener(laidOut)
		column.addOnLayoutChangeListener(laidOut)
		bar?.addOnLayoutChangeListener(laidOut)
		scroll.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener
		{
			override fun onViewAttachedToWindow(v: View) =
				scroll.viewTreeObserver.addOnGlobalFocusChangeListener(focused)

			override fun onViewDetachedFromWindow(v: View) =
				scroll.viewTreeObserver.removeOnGlobalFocusChangeListener(focused)
		})

		if (scroll.isAttachedToWindow)
		{
			scroll.viewTreeObserver.addOnGlobalFocusChangeListener(focused)
		}

		watchFinger()
	}

	/** Note a drag of the page. The scroll hears of one only once it has taken it for its own; nothing is taken from it. */
	@SuppressLint("ClickableViewAccessibility")
	private fun watchFinger()
	{
		scroll.setOnTouchListener { _, event ->
			isDragged = (event.actionMasked == MotionEvent.ACTION_MOVE) ||
				(isDragged && (event.actionMasked != MotionEvent.ACTION_UP) &&
					(event.actionMasked != MotionEvent.ACTION_CANCEL))

			if (isDragged)
			{
				isWanted = false
			}

			false
		}
	}

	/** Look whether what keeps the field clear has changed, and scroll to it if so. */
	private fun look()
	{
		val now = (column.findFocus() as? EditText)?.takeIf { it.isShown && (scroll.height > 0) }
		val foot = bar?.takeIf { it.visibility == View.VISIBLE }?.let { it.top - scroll.top }
			?: (scroll.height - insetAtFoot())

		if ((now !== field) || (foot != this.foot) || ((now != null) && (now.height != fieldHeight)))
		{
			isWanted = (now != null) && !isDragged
			field = now
			fieldHeight = now?.height ?: 0
			this.foot = foot
		}

		if (isWanted && (now != null))
		{
			val over = bottomToKeep(now, foot) - foot

			if (over > 0)
			{
				scroll.scrollBy(0, over)
			}

			// The column's own padding may not have grown for the keyboard yet:
			// then this looks again after the layout that gives it
			isWanted = bottomToKeep(now, foot) > foot
		}
	}

	/**
	 * What must stand above the bar, in the scroll's own view: the field's
	 * foot and 12 dp; of a field taller than the room there is, the line being
	 * written.
	 */
	private fun bottomToKeep(field: EditText, foot: Int): Int
	{
		// The offset takes the field's own scroll off, so it is put on first
		val place = Rect(0, field.scrollY, field.width, field.scrollY + field.height)

		scroll.offsetDescendantRectToMyCoords(field, place)

		val lines = field.layout
		val end = if ((field.height + clear > foot - column.paddingTop) && (lines != null) && (field.selectionEnd >= 0))
			place.top + field.totalPaddingTop + lines.getLineBottom(lines.getLineForOffset(field.selectionEnd)) - field.scrollY
		else
			place.bottom

		return end + clear - scroll.scrollY
	}

	/** The room the system takes at the foot, where the column keeps it itself: with no bar, or while it is away. */
	private fun insetAtFoot(): Int
	{
		@Suppress("UNCHECKED_CAST")
		val shares = column.getTag(R.id.ufg_tag_padding) as? Map<Int, Rect> ?: return 0

		return listOf(PAD_INSETS, PAD_BAR).sumOf { shares[it]?.bottom ?: 0 }
	}

}

/**
 * The ringing door, and the window's, at the largest text: off the screen's
 * left edge and ufg_door_ring_h_large tall, so that the time can stand at
 * full size and the plan has the width of the screen (DESIGN.md, section 5;
 * mockups, large.html). The window takes it too since 0.5.0, part B.
 */
fun ufgLargeDoor(door: UfgDoorView)
{
	val params = door.layoutParams as LinearLayout.LayoutParams
	val margin = door.resources.getDimensionPixelSize(R.dimen.ufg_margin)

	params.width = ViewGroup.LayoutParams.MATCH_PARENT
	params.height = door.resources.getDimensionPixelSize(R.dimen.ufg_door_ring_h_large)
	params.marginStart = -margin
	door.layoutParams = params
	door.leafStart = margin
}

/**
 * The height a door that gives way takes (part B's third mending round):
 * what it stands at less what of the column stands under the bar, given up
 * in whole steps of the grid, never taller than drawn nor shorter than
 * [least] (or the drawn height, if that is less). A column that is under by
 * no more than [slack] counts as fitting, as the screen does (FIT_SLACK); one
 * with room to spare lets the door grow back.
 *
 * @param current The door's height as laid out, in px.
 * @param drawn The door's height as drawn, in px.
 * @param least The least height the door may give way to, in px.
 * @param over How far the column's last line reaches under the bar's top, in px; less than 0 while there is room.
 * @param slack How far under the bar still counts as fitting, in px.
 * @param step The grid's step, in px: the door gives up a whole number of them.
 */
fun ufgDoorHeightToFit(current: Int, drawn: Int, least: Int, over: Int, slack: Int, step: Int): Int
{
	if (over in 1..slack)
	{
		return current
	}

	val steps = ceil((drawn - (current - over)).toFloat() / step).toInt().coerceAtLeast(0)

	return (drawn - steps * step).coerceIn(min(least, drawn), drawn)
}

/**
 * A full-height door on a screen that may be too short for its column (a
 * phone with three buttons): the door gives up height, down to [least] or to
 * what its leaf needs if that is more, so that the rows under it stand above
 * the bar; below that the room scrolls. The pull keeps its place on the leaf.
 */
private class UfgDoorFit(
	private val door: UfgDoorView,
	private val column: ViewGroup,
	private val drawn: Int,
	private val least: Int)
{

	/** Fit the door to the room left above [bar]; true when its height changed, and a layout follows. */
	fun fit(scroll: ScrollView, bar: View, slack: Int, step: Int): Boolean
	{
		val over = overBar(scroll, bar) ?: return false
		val height = ufgDoorHeightToFit(door.height, drawn, max(least, door.leafNeeds), over, slack, step)
		val params = door.layoutParams

		if ((door.height == 0) || (height == params.height))
		{
			return false
		}

		params.height = height
		door.heightGivenUp = drawn - height
		door.layoutParams = params
		return true
	}

	/**
	 * How far the column's last line, with its margin, reaches under the top
	 * of the bar, in px, or null before the column is laid out in the scroll.
	 */
	private fun overBar(scroll: ScrollView, bar: View): Int?
	{
		if (scroll.height == 0)
		{
			return null
		}

		val last = (column.childCount - 1 downTo 0).map(column::getChildAt)
			.firstOrNull { it.visibility != View.GONE } ?: return null
		var bottom = last.bottom + ((last.layoutParams as? ViewGroup.MarginLayoutParams)?.bottomMargin ?: 0)
		var at: View = column

		while (at !== scroll)
		{
			bottom += at.top
			at = at.parent as? View ?: return null
		}

		return bottom - (scroll.height - bar.height)
	}

}

/**
 * A column of text and controls: as wide as the screen on a phone held
 * upright, and never wider than ufg_column_max, so that on a phone turned on
 * its side or a tablet the same column stands centred and the room runs on to
 * the edges (APPS.md, item 50).
 */
class UfgColumnLayout @JvmOverloads constructor(
	context: Context,
	attrs: AttributeSet? = null
) : LinearLayout(context, attrs)
{

	private val most = resources.getDimensionPixelSize(R.dimen.ufg_column_max)

	/** The press shades of the rows in the column, drawn across its width (0.5.0). */
	private val press = UfgPressHost(this, samplesShaft = true)

	init
	{
		// A panel or a door may reach past the column's margin into its
		// padding, as drawn (the notices, the ringing door at 200%)
		clipToPadding = false
		setTag(R.id.ufg_tag_press_host, press)
	}

	override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int)
	{
		super.onLayout(changed, l, t, r, b)
		press.layOut()
	}

	override fun dispatchDraw(canvas: Canvas)
	{
		press.draw(canvas)
		super.dispatchDraw(canvas)
	}

	override fun onAttachedToWindow()
	{
		super.onAttachedToWindow()
		press.attached()
	}

	override fun onDetachedFromWindow()
	{
		press.detached()
		super.onDetachedFromWindow()
	}

	override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int)
	{
		val size = MeasureSpec.getSize(widthMeasureSpec)
		val mode = MeasureSpec.getMode(widthMeasureSpec)

		// The system's side insets, where they are this column's own padding,
		// come on top of the widest it may be: its words then stand where a
		// pinned bar's do, whose insets are the bar's padding and not its
		// column's (on a phone turned on its side, the navigation bar)
		val widest = most + insetsAcross()
		val spec = if ((mode != MeasureSpec.UNSPECIFIED) && (size > widest))
			MeasureSpec.makeMeasureSpec(widest, MeasureSpec.EXACTLY)
		else
			widthMeasureSpec

		super.onMeasure(spec, heightMeasureSpec)
	}

	/** The side insets in this column's padding (ufgPadBy), left and right together. */
	private fun insetsAcross(): Int
	{
		@Suppress("UNCHECKED_CAST")
		val insets = (getTag(R.id.ufg_tag_padding) as? Map<Int, Rect>)?.get(PAD_INSETS) ?: return 0

		return insets.left + insets.right
	}

}

/* ------------------------------------------------------------------------ */
/* The room                                                                  */
/* ------------------------------------------------------------------------ */

/**
 * The ground of a screen with a door (DESIGN.md, section 2): the wall, the
 * floor, the floor line, and the daylight that comes in round the door (the
 * crack's halo, the wash on the wall beside it, the strip's glow and the shaft
 * across the floor), with the door's own soft shadow on its hinge side.
 *
 * Two more kinds (run 2): a room with no door, lit from a doorway off screen
 * beyond the upper left corner as one soft pool ([prepareSide]); and the
 * morning outside, the sky, the horizon's daylight, the ground line and the
 * ground ([prepareOutside]). Neither needs a soft layer: the pool and the
 * horizon's glow are radial gradients with no edge.
 *
 * Every gradient is a shader made in [prepare], never in [draw]. What is soft
 * (the shaft's edges, the halos, the shadow) is drawn once into a bitmap at most a
 * quarter of each side, on the bitmap's own software canvas, and that bitmap
 * is drawn scaled up: no mask filter is ever set on a paint that draws on the
 * view (the hardware canvas does not support one).
 */
class UfgRoomDrawable(context: Context) : Drawable()
{

	private val res = context.resources
	private val density = res.displayMetrics.density
	private val night = ufgIsNight(context)

	private val far = ufgColor(context, R.color.ufg_far)
	private val wall = ufgColor(context, R.color.ufg_wall)
	private val near = ufgColor(context, R.color.ufg_near)
	private val floorHi = ufgColor(context, R.color.ufg_floor_hi)
	private val floor = ufgColor(context, R.color.ufg_floor)
	private val sun = ufgColor(context, R.color.ufg_sun)
	private val day = ufgColor(context, R.color.ufg_day)
	private val shade = ufgColor(context, R.color.ufg_shade)
	private val line = ufgColor(context, R.color.ufg_floor_line)

	private val wallPaint = Paint()
	private val floorPaint = Paint()
	private val linePaint = Paint().apply { color = line }
	private val crispPaint = Paint(Paint.ANTI_ALIAS_FLAG)
	private val softPaint = Paint(Paint.FILTER_BITMAP_FLAG)
	private val crisp = Path()
	private val softRect = RectF()

	private var soft: Bitmap? = null

	/** What kind of room is drawn. */
	private var kind = UfgRoomKind.DOOR

	/** A room with no door: the doorway's pool of daylight. */
	private val poolPaint = Paint()

	/** Outside: the ground line's height, the ground, the horizon's band and glow. */
	private var groundY = 0f
	private val groundPaint = Paint()
	private val bandPaint = Paint()
	private val glowPaint = Paint()

	/**
	 * A page lit only by a small door low on it (the morning plan): in light
	 * the wall is dim at the top and pales toward the door.
	 */
	var lowDoor = false

	/**
	 * The shaft's strength in dark while the door is ajar, as a share of full.
	 * The main screen sets it lower: "Alarms" is read across its shaft
	 * (DESIGN.md, section 2). Read when the room is next prepared.
	 */
	var ajarShaft = AJAR_SHAFT

	/** What the room was last prepared for. */
	private var key = ""

	private var width = 0
	private var height = 0
	private var floorY = 0f
	private var hasDoor = false
	private var opening = 0f

	/** The door's place as last prepared, for [shaftAt]; null in a room with no door in view. */
	private var geometry: Geometry? = null

	/**
	 * Counts the room's preparations: whatever samples its light ([shaftAt])
	 * asks again when this has moved on (0.5.0, the press shade).
	 */
	var lightVersion = 0
		private set

	/**
	 * Make the shaders and the soft layer for this size and this door. Called
	 * by the room's view when it is laid out, never while drawing; nothing is
	 * made again unless something changed.
	 *
	 * @param door The door's place in the room (its leaf and thickness, without
	 *             the crack), or null for a room with no door in view.
	 * @param opening 0 shut, 1 ajar, 2 open.
	 * @param floorEnd Where the floor must reach its own tone (the top of a bar
	 *                 pinned over it), or 0 for the foot of the room.
	 */
	fun prepare(width: Int, height: Int, door: RectF?, opening: Float, floorEnd: Int)
	{
		val newKey = "$width:$height:$door:$opening:$floorEnd:$night:$lowDoor:$ajarShaft"

		if ((newKey == key) || (width <= 0) || (height <= 0))
		{
			return
		}

		key = newKey
		lightVersion++
		kind = UfgRoomKind.DOOR
		this.width = width
		this.height = height
		this.opening = opening
		hasDoor = (door != null)
		geometry = null

		if (door == null)
		{
			floorY = height.toFloat()
			wallPaint.shader = LinearGradient(0f, 0f, 0f, height.toFloat(), far, wall, Shader.TileMode.CLAMP)
			floorPaint.shader = null
			crisp.reset()
			soft?.recycle()
			soft = null
			invalidateSelf()
			return
		}

		floorY = door.bottom

		val end = if (floorEnd > floorY) floorEnd.toFloat() else height.toFloat()
		val geometry = Geometry(door, end)

		this.geometry = geometry
		makeWall(geometry)
		makeFloor(geometry)
		makeCrisp(geometry)
		makeSoft(geometry)
		invalidateSelf()
	}

	/**
	 * A room with no door (DESIGN.md, section 2): the wall palest at the upper
	 * left and dimming toward the lower right, and the daylight falling in as
	 * one soft pool from beyond the upper left corner, gone before the middle
	 * of the width. In dark it is only a faint lift of the wall.
	 */
	fun prepareSide(width: Int, height: Int)
	{
		val newKey = "side:$width:$height:$night"

		if ((newKey == key) || (width <= 0) || (height <= 0))
		{
			return
		}

		key = newKey
		lightVersion++
		kind = UfgRoomKind.SIDE
		this.width = width
		this.height = height
		hasDoor = false
		geometry = null
		floorY = height.toFloat()
		soft?.recycle()
		soft = null
		crisp.reset()

		// The wall: a CSS linear-gradient at 168 degrees, over the screen
		val pageHi = ufgColor(res, R.color.ufg_page_hi)
		val (colors, stops) = if (night)
			intArrayOf(ufgMix(near, wall, 0.4f), wall, ufgMix(wall, far, 0.55f)) to floatArrayOf(0f, 0.4f, 1f)
		else
			intArrayOf(pageHi, pageHi, ufgMix(pageHi, wall, 0.5f), wall, ufgMix(wall, far, 0.82f)) to
				floatArrayOf(0f, 0.14f, 0.46f, 0.78f, 1f)

		wallPaint.shader = cssLinear(SIDE_WALL_ANGLE, width.toFloat(), height.toFloat(), colors, stops)

		// The pool: an ellipse centred beyond the corner, its long axis turned
		// down and to the right, eased out over many stops so it has no ring
		val cx = -px(POOL_BEYOND)
		val shader = RadialGradient(cx, cx, px(POOL_LONG),
			intArrayOf(day, ufgFade(day, 0.9f), ufgFade(day, 0.7f), ufgFade(day, 0.46f), ufgFade(day, 0.24f),
				ufgFade(day, 0.09f), ufgFade(day, 0.02f), ufgFade(day, 0f)),
			floatArrayOf(0f, 0.15f, 0.32f, 0.5f, 0.68f, 0.84f, 0.94f, 1f), Shader.TileMode.CLAMP)
		val matrix = Matrix()

		matrix.setScale(1f, POOL_SHORT / POOL_LONG, cx, cx)
		matrix.postRotate(POOL_TURN, cx, cx)
		shader.setLocalMatrix(matrix)
		poolPaint.shader = shader
		poolPaint.alpha = if (night) 77 else 255
		invalidateSelf()
	}

	/**
	 * The morning outside (DESIGN.md, section 2): the sky, deeper overhead; the
	 * daylight at its source lying on the ground line, strongest toward the
	 * right; the 2 dp ground line; the ground, palest at the line and a step
	 * deeper 296 dp below it, where a bar pinned over it meets it.
	 *
	 * @param ground Where the ground line stands.
	 * @param large Text at its largest: no doorway stands in front of the glow,
	 *              so in dark it keeps to the right edge.
	 * @param glowAt Where the glow is centred across, or null to keep to the
	 *               right as on a phone held upright (0.5.0, part B: turned on
	 *               its side it stands behind the doorway).
	 */
	fun prepareOutside(width: Int, height: Int, ground: Float, large: Boolean, glowAt: Float? = null)
	{
		val newKey = "out:$width:$height:$ground:$large:$glowAt:$night"

		if ((newKey == key) || (width <= 0) || (height <= 0))
		{
			return
		}

		key = newKey
		lightVersion++
		kind = UfgRoomKind.OUTSIDE
		this.width = width
		this.height = height
		hasDoor = false
		geometry = null
		groundY = ground
		soft?.recycle()
		soft = null
		crisp.reset()

		val skyHi = ufgColor(res, R.color.ufg_sky_hi)
		val skyLo = ufgColor(res, R.color.ufg_sky_lo)
		val outGround = ufgColor(res, R.color.ufg_out_ground)
		val outGroundLo = ufgColor(res, R.color.ufg_out_ground_lo)

		wallPaint.shader = LinearGradient(0f, 0f, 0f, ground, intArrayOf(skyHi, ufgMix(skyHi, skyLo, 0.45f), skyLo),
			floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
		groundPaint.shader = LinearGradient(0f, ground, 0f, ground + px(GROUND_FALL), outGround, outGroundLo,
			Shader.TileMode.CLAMP)

		// The thin band of daylight along the line, the whole width
		val band = px(if (night) 10f else 12f)

		bandPaint.shader = LinearGradient(0f, ground, 0f, ground - band,
			intArrayOf(ufgFade(sun, if (night) 0.7f else 0.9f), ufgFade(sun, if (night) 0.24f else 0.4f), ufgFade(sun, 0f)),
			floatArrayOf(0f, px(3f) / band, 1f), Shader.TileMode.CLAMP)

		// The glow rising from it, behind the doorway at the right
		val (cx, rx, ry) = when
		{
			night && large -> Triple(width + px(12f), px(96f), px(64f))
			night -> Triple(glowAt ?: (width - px(56f)), px(144f), px(132f))
			else -> Triple(glowAt ?: (width - px(68f)), px(190f), px(150f))
		}
		val (colors, stops) = if (night)
			intArrayOf(ufgFade(sun, 0.92f), ufgFade(sun, 0.42f), ufgFade(sun, 0.1f), ufgFade(sun, 0f)) to
				floatArrayOf(0f, 0.24f, 0.58f, 1f)
		else
			intArrayOf(sun, ufgFade(sun, 0.66f), ufgFade(sun, 0.26f), ufgFade(sun, 0f)) to floatArrayOf(0f, 0.22f, 0.56f, 1f)

		glowPaint.shader = radial(cx, ground, rx, ry, colors, stops)
		invalidateSelf()
	}

	/** A CSS linear-gradient at an angle (0 is up, 90 is right), across a box of this size. */
	private fun cssLinear(degrees: Float, w: Float, h: Float, colors: IntArray, stops: FloatArray): Shader
	{
		val rad = Math.toRadians(degrees.toDouble())
		val dx = kotlin.math.sin(rad).toFloat()
		val dy = -kotlin.math.cos(rad).toFloat()
		val half = (kotlin.math.abs(w * dx) + kotlin.math.abs(h * dy)) / 2

		return LinearGradient(w / 2 - dx * half, h / 2 - dy * half, w / 2 + dx * half, h / 2 + dy * half,
			colors, stops, Shader.TileMode.CLAMP)
	}

	/** Let go of the soft layer: the view has left the screen. */
	fun release()
	{
		soft?.recycle()
		soft = null
		key = ""
	}

	private inner class Geometry(val door: RectF, val floorEnd: Float)
	{
		val dx = door.left
		val dw = door.width()
		val dt = door.top
		val fy = door.bottom
		val cx = dx + dw / 2
		val isOpen = opening >= 2f
		val isAjar = !isOpen && (opening >= 1f)

		/** The shaft is as long as drawn, and ends where a pinned bar begins. */
		val shaftLength: Float
			get()
			{
				val drawn = dp(when
				{
					isOpen -> R.dimen.ufg_shaft_open
					isAjar -> R.dimen.ufg_shaft_ajar
					else -> R.dimen.ufg_shaft_shut
				})

				return min(drawn, floorEnd - fy).coerceAtLeast(dp(R.dimen.ufg_s24))
			}
	}

	private fun dp(id: Int): Float = res.getDimension(id)

	private fun ufgColor(res: android.content.res.Resources, id: Int): Int = res.getColor(id, null)

	private fun px(value: Float): Float = value * density

	private fun makeWall(g: Geometry)
	{
		wallPaint.shader = when
		{
			!night && g.isOpen -> LinearGradient(0f, 0f, 0f, g.fy,
				ufgMix(wall, near, 0.6f), ufgMix(near, wall, 0.72f), Shader.TileMode.CLAMP)
			!night && g.isAjar -> LinearGradient(0f, 0f, 0f, g.fy,
				ufgMix(far, wall, 0.6f), ufgMix(wall, near, 0.8f), Shader.TileMode.CLAMP)
			!night && lowDoor -> LinearGradient(0f, 0f, 0f, g.fy,
				intArrayOf(far, ufgColor(res, R.color.ufg_page_hi), ufgMix(ufgColor(res, R.color.ufg_page_hi), near, 0.72f)),
				floatArrayOf(0f, (px(LOW_DOOR_PALE) / g.fy).coerceIn(0f, 1f), 1f), Shader.TileMode.CLAMP)
			!night -> LinearGradient(0f, 0f, 0f, g.fy, far, wall, Shader.TileMode.CLAMP)
			g.isOpen -> LinearGradient(0f, 0f, 0f, g.fy,
				ufgMix(near, wall, 0.6f), ufgMix(near, day, 0.8f), Shader.TileMode.CLAMP)
			g.isAjar -> radial(g.dx + g.dw - px(14f), g.fy, px(360f), px(440f),
				intArrayOf(ufgMix(near, day, 0.8f), near, ufgMix(near, wall, 0.45f), wall, ufgMix(wall, far, 0.6f)),
				floatArrayOf(0f, 0.24f, 0.46f, 0.72f, 1f))
			else -> radial(g.cx, g.fy, px(300f), px(360f),
				intArrayOf(near, ufgMix(near, wall, 0.55f), wall, ufgMix(wall, far, 0.5f), far),
				floatArrayOf(0f, 0.3f, 0.62f, 0.82f, 1f))
		}
	}

	private fun makeFloor(g: Geometry)
	{
		val reach = g.floorEnd - g.fy
		val limited = g.floorEnd < height

		floorPaint.shader = if (!night)
		{
			when
			{
				g.isOpen -> LinearGradient(0f, g.fy, 0f, g.fy + max(reach, px(228f)),
					intArrayOf(ufgMix(floorHi, near, 0.4f), floorHi, floor, floor),
					floatArrayOf(0f, px(96f) / max(reach, px(228f)), px(228f) / max(reach, px(228f)), 1f),
					Shader.TileMode.CLAMP)
				g.isAjar && limited -> LinearGradient(0f, g.fy, 0f, g.floorEnd,
					intArrayOf(ufgMix(floorHi, near, 0.7f), floorHi, floor),
					floatArrayOf(0f, min(px(160f) / reach, 0.5f), 1f), Shader.TileMode.CLAMP)
				g.isAjar -> LinearGradient(0f, g.fy, 0f, height.toFloat(),
					ufgMix(floorHi, near, 0.7f), floorHi, Shader.TileMode.CLAMP)
				else -> LinearGradient(0f, g.fy, 0f, g.floorEnd, floorHi, floor, Shader.TileMode.CLAMP)
			}
		}
		else
		{
			// In dark the floor is lit before the door, and falls to its own tone
			// by a bar pinned over it (DESIGN.md: --floor-r)
			fun fall(rx: Float, ry: Float, flatAt: Float, colors: IntArray, stops: FloatArray): Shader
			{
				val reachY = if (limited) min(ry, reach / flatAt) else ry
				return radial(g.cx, g.fy, rx, reachY, colors, stops)
			}

			when
			{
				g.isOpen -> fall(px(460f), px(240f), 0.94f,
					intArrayOf(ufgMix(near, day, 0.7f), ufgMix(near, floor, 0.5f), floor, floor),
					floatArrayOf(0f, 0.46f, 0.94f, 1f))
				g.isAjar -> fall(px(440f), px(480f), 0.82f,
					intArrayOf(ufgMix(near, day, 0.8f), ufgMix(near, floor, 0.55f), floor, floor),
					floatArrayOf(0f, 0.4f, 0.82f, 1f))
				else -> fall(px(380f), px(420f), 0.75f,
					intArrayOf(near, ufgMix(near, floor, 0.5f), floor, floor),
					floatArrayOf(0f, 0.35f, 0.75f, 1f))
			}
		}
	}

	/** The shaft's path: from under the door, widening toward us. */
	private fun shaftPath(path: Path, g: Geometry, scale: Float)
	{
		val spread = dp(R.dimen.ufg_shaft_spread)
		val bottom = g.fy + g.shaftLength

		path.reset()
		path.moveTo(g.dx * scale, g.fy * scale)
		path.lineTo((g.dx + g.dw) * scale, g.fy * scale)
		path.lineTo((g.dx + g.dw + spread) * scale, bottom * scale)
		path.lineTo((g.dx - spread) * scale, bottom * scale)
		path.close()
	}

	/** In light, a crisp layer of the shaft lies over the soft one, bright at the strip and gone by half way. */
	private fun makeCrisp(g: Geometry)
	{
		crisp.reset()

		if (night)
		{
			return
		}

		shaftPath(crisp, g, 1f)

		val (colors, stops) = when
		{
			g.isOpen -> intArrayOf(sun, ufgMix(day, sun, 0.92f), ufgFade(day, 0.5f), ufgFade(day, 0f)) to
				floatArrayOf(0f, 0.16f, 0.44f, 0.76f)
			g.isAjar -> intArrayOf(sun, sun, ufgMix(day, sun, 0.92f), ufgFade(day, 0.54f), ufgFade(day, 0f)) to
				floatArrayOf(0f, 0.06f, 0.18f, 0.4f, 0.7f)
			else -> intArrayOf(sun, ufgFade(day, 0.9f), ufgFade(day, 0.4f), ufgFade(day, 0f)) to
				floatArrayOf(0f, 0.1f, 0.3f, 0.55f)
		}

		crispPaint.shader = LinearGradient(0f, g.fy, 0f, g.fy + g.shaftLength, colors, stops, Shader.TileMode.CLAMP)
	}

	/**
	 * The soft layer, at most a quarter of each side: drawn once here, on the
	 * bitmap's own software canvas.
	 */
	private fun makeSoft(g: Geometry)
	{
		soft?.recycle()
		soft = null

		// One soft pixel to two dp, never more than a quarter of each side, and
		// never more than SOFT_MAX_BYTES (plan, section 10): what is soft bears it
		var s = min(SOFT_SCALE, 1f / (SOFT_DP_PER_PIXEL * density))
		val area = width.toFloat() * height * s * s

		if (area > SOFT_MAX_PIXELS)
		{
			s *= sqrt(SOFT_MAX_PIXELS / area)
		}

		val w = ceil(width * s).toInt().coerceAtLeast(1)
		val h = ceil(height * s).toInt().coerceAtLeast(1)

		val bitmap = try
		{
			Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
		}
		catch (e: OutOfMemoryError)
		{
			// The flat gradients stand without it
			NacLog.w("Up for Good: no room for the soft layer of the light: $e")
			return
		}

		val canvas = Canvas(bitmap)

		if (!night && !g.isOpen)
		{
			drawWash(canvas, g, s)
		}

		// The door's own soft shadow, on its hinge side, away from the light
		if (!g.isOpen)
		{
			val doorRect = RectF(g.dx, g.dt, g.dx + g.dw, g.fy)

			glow(canvas, doorRect, -px(18f), 0f, px(36f), -px(10f), shade, s)
			glow(canvas, doorRect, -px(3f), 0f, px(6f), -px(2f), shade, s)
		}

		drawShaft(canvas, g, s)

		val strip = dp(R.dimen.ufg_door_strip)
		val crack = dp(R.dimen.ufg_door_crack)

		when
		{
			g.isOpen ->
			{
				// The doorway's own light, a halo on the wall at both sides
				val doorway = RectF(g.dx, g.dt, g.dx + g.dw, g.fy)

				glow(canvas, doorway, 0f, 0f, px(12f), px(2f), day, s)
				glow(canvas, doorway, 0f, 0f, px(44f), px(10f), ufgFade(day, 0.6f), s)
			}
			g.isAjar ->
			{
				val gap = RectF(g.dx + g.dw - dp(R.dimen.ufg_door_gap), g.dt, g.dx + g.dw, g.fy - strip)
				// Ajar, the strip ends with the gap: there is no crack beside it
				val under = RectF(g.dx, g.fy - strip, g.dx + g.dw, g.fy)

				glow(canvas, gap, 0f, 0f, px(10f), px(2f), day, s)
				glow(canvas, gap, 0f, 0f, px(40f), px(10f), ufgFade(day, 0.64f), s)
				glow(canvas, gap, 0f, 0f, px(112f), px(28f), ufgFade(day, 0.34f), s)
				glow(canvas, under, 0f, 0f, px(12f), px(3f), day, s)
				glow(canvas, under, 0f, -px(4f), px(36f), px(10f), ufgFade(day, 0.64f), s)
			}
			else ->
			{
				val crackRect = RectF(g.dx + g.dw, g.dt, g.dx + g.dw + crack, g.fy - strip)
				val under = RectF(g.dx, g.fy - strip, g.dx + g.dw + crack, g.fy)

				glow(canvas, crackRect, 0f, 0f, px(6f), px(1f), day, s)
				glow(canvas, crackRect, 0f, 0f, px(24f), px(4f), ufgFade(day, 0.6f), s)
				glow(canvas, crackRect, 0f, 0f, px(64f), px(12f), ufgFade(day, 0.3f), s)
				glow(canvas, under, 0f, 0f, px(10f), px(2f), day, s)
				glow(canvas, under, 0f, -px(4f), px(28f), px(6f), ufgFade(day, 0.55f), s)
			}
		}

		soft = bitmap
	}

	/** In light, the crack lights the wall beside it: a band falling off away from the door, from its head down. */
	private fun drawWash(canvas: Canvas, g: Geometry, s: Float)
	{
		val left = g.dx + g.dw
		val wide = dp(if (g.isAjar) R.dimen.ufg_wash_ajar else R.dimen.ufg_wash_shut)
		val band = Paint(Paint.ANTI_ALIAS_FLAG)

		band.shader = if (g.isAjar)
		{
			LinearGradient(left * s, 0f, (left + wide) * s, 0f,
				intArrayOf(near, ufgFade(near, 0.64f), ufgFade(near, 0.24f), ufgFade(near, 0f)),
				floatArrayOf(0f, px(56f) / wide, px(136f) / wide, 1f), Shader.TileMode.CLAMP)
		}
		else
		{
			LinearGradient(left * s, 0f, (left + wide) * s, 0f,
				intArrayOf(ufgFade(near, 0.92f), ufgFade(near, 0.5f), ufgFade(near, 0.16f), ufgFade(near, 0f)),
				floatArrayOf(0f, px(40f) / wide, px(96f) / wide, 1f), Shader.TileMode.CLAMP)
		}

		canvas.drawRect(left * s, 0f, (left + wide) * s, g.fy * s, band)

		// From the door's head down: the band is masked in over the head
		val mask = Paint()
		val from = (g.dt - px(8f)) * s
		val fy = g.fy * s

		mask.xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
		mask.shader = if (g.isAjar)
		{
			val half = (g.dt + px(64f)) * s
			val full = max((g.fy - px(96f)) * s, half + 1f)
			LinearGradient(0f, from, 0f, full, intArrayOf(Color.TRANSPARENT, 0x80000000.toInt(), Color.BLACK),
				floatArrayOf(0f, ((half - from) / (full - from)).coerceIn(0f, 1f), 1f), Shader.TileMode.CLAMP)
		}
		else
		{
			LinearGradient(0f, from, 0f, (g.dt + px(72f)) * s, Color.TRANSPARENT, Color.BLACK, Shader.TileMode.CLAMP)
		}

		// A pixel wider than the band on each side: where the band's edge falls
		// part way into a pixel, its smoothed edge lies outside a mask of the same
		// size and stood unmasked above the door's head, a thin line from the top
		// of the screen (seen in landscape). Nothing else is on the layer yet
		canvas.drawRect(left * s - 1f, 0f, (left + wide) * s + 1f, fy, mask)
	}

	private fun drawShaft(canvas: Canvas, g: Geometry, s: Float)
	{
		val path = Path()
		val paint = Paint(Paint.ANTI_ALIAS_FLAG)
		val blur = shaftBlur() * s
		val (alphas, stops) = shaftFall(g)
		val colors = IntArray(alphas.size) { ufgFade(day, alphas[it]) }

		shaftPath(path, g, s)
		paint.shader = LinearGradient(0f, g.fy * s, 0f, (g.fy + g.shaftLength) * s, colors, stops, Shader.TileMode.CLAMP)
		paint.alpha = (255 * shaftStrength(g)).roundToInt()
		paint.maskFilter = BlurMaskFilter(blur.coerceAtLeast(0.5f), BlurMaskFilter.Blur.NORMAL)
		canvas.drawPath(path, paint)
	}

	/** The soft width of the shaft's edges, in the room's pixels: drawn by [drawShaft], read by [shaftAt]. */
	private fun shaftBlur(): Float = px(if (night) 10f else 14f) * BLUR_PER_CSS_BLUR

	/** The whole shaft's strength in this state, as a share of full: drawn by [drawShaft], read by [shaftAt]. */
	private fun shaftStrength(g: Geometry): Float = when
	{
		!night -> 1f
		g.isOpen -> 0.64f
		g.isAjar -> ajarShaft
		else -> 0.74f
	}

	/**
	 * The shaft's fall-off from the strip toward us: the daylight's alpha at
	 * each stop, and where the stops stand along its length (0 at the floor
	 * line, 1 at its end). Drawn by [drawShaft], read by [shaftAt].
	 */
	private fun shaftFall(g: Geometry): Pair<FloatArray, FloatArray> = when
	{
		night -> floatArrayOf(1f, 0.8f, 0.58f, 0.32f, 0.11f, 0f) to floatArrayOf(0f, 0.06f, 0.2f, 0.45f, 0.75f, 1f)
		g.isOpen -> floatArrayOf(1f, 0.7f, 0.26f, 0f) to floatArrayOf(0f, 0.3f, 0.72f, 1f)
		g.isAjar -> floatArrayOf(0.86f, 0.62f, 0.26f, 0f) to floatArrayOf(0f, 0.3f, 0.7f, 1f)
		else -> floatArrayOf(0.7f, 0.46f, 0.16f, 0f) to floatArrayOf(0f, 0.3f, 0.7f, 1f)
	}

	/**
	 * How strong the shaft's daylight is at a point of the room, in the
	 * room's own pixels: 0 to 1 of a shaft at full alpha (0.5.0, the press
	 * shade in dark). It is the drawing's own shaft: the same door, state,
	 * floor end, edges at that height, fall-off and strength, softened across
	 * each edge over the same width as its blur. It is 0 above the floor
	 * line, past the shaft's end, off its edges, and in a room with no door.
	 * Read on layout, on scroll and when the door's state changes; never while
	 * drawing.
	 */
	fun shaftAt(x: Float, y: Float): Float
	{
		val g = geometry ?: return 0f
		val along = (y - g.fy) / g.shaftLength

		if ((kind != UfgRoomKind.DOOR) || (along < 0f) || (along > 1f))
		{
			return 0f
		}

		val spread = dp(R.dimen.ufg_shaft_spread) * along
		val inside = min(x - (g.dx - spread), (g.dx + g.dw + spread) - x)
		val soft = shaftBlur()
		val edge = ((inside + soft) / (2 * soft)).coerceIn(0f, 1f)
		val (alphas, stops) = shaftFall(g)

		return shaftStrength(g) * edge * ufgAlong(along, alphas, stops)
	}

	/**
	 * A CSS box-shadow, drawn soft onto the soft layer's own canvas.
	 *
	 * @param blur The CSS blur radius (a Gaussian of half that deviation).
	 * @param spread Grows (or shrinks) the shape before it is blurred.
	 */
	private fun glow(canvas: Canvas, shape: RectF, dx: Float, dy: Float, blur: Float, spread: Float, color: Int, s: Float)
	{
		val rect = RectF(shape)
		val paint = Paint(Paint.ANTI_ALIAS_FLAG)

		rect.inset(-spread, -spread)
		rect.offset(dx, dy)

		if ((rect.width() <= 0f) || (rect.height() <= 0f))
		{
			return
		}

		rect.set(rect.left * s, rect.top * s, rect.right * s, rect.bottom * s)
		paint.color = color
		paint.maskFilter = BlurMaskFilter((blur * BLUR_PER_CSS_BLUR * s).coerceAtLeast(0.5f), BlurMaskFilter.Blur.NORMAL)
		canvas.drawRect(rect, paint)
	}

	override fun draw(canvas: Canvas)
	{
		val b = bounds

		if ((b.width() <= 0) || (b.height() <= 0))
		{
			return
		}

		when (kind)
		{
			UfgRoomKind.SIDE ->
			{
				canvas.drawRect(b, wallPaint)
				canvas.drawRect(b, poolPaint)
				return
			}

			UfgRoomKind.OUTSIDE ->
			{
				val left = b.left.toFloat()
				val right = b.right.toFloat()

				canvas.drawRect(left, b.top.toFloat(), right, groundY, wallPaint)
				canvas.drawRect(left, groundY, right, b.bottom.toFloat(), groundPaint)
				canvas.drawRect(left, groundY - px(HORIZON), right, groundY, glowPaint)
				canvas.drawRect(left, groundY - px(12f), right, groundY, bandPaint)
				canvas.drawRect(left, groundY, right, groundY + dp(R.dimen.ufg_floor_line), linePaint)
				return
			}

			UfgRoomKind.DOOR -> {}
		}

		canvas.drawRect(b.left.toFloat(), b.top.toFloat(), b.right.toFloat(), floorY, wallPaint)

		if (!hasDoor)
		{
			return
		}

		canvas.drawRect(b.left.toFloat(), floorY, b.right.toFloat(), b.bottom.toFloat(), floorPaint)

		soft?.let {
			softRect.set(b.left.toFloat(), b.top.toFloat(), b.left + width.toFloat(), b.top + height.toFloat())
			canvas.drawBitmap(it, null, softRect, softPaint)
		}

		if (!crisp.isEmpty)
		{
			canvas.drawPath(crisp, crispPaint)
		}

		canvas.drawRect(b.left.toFloat(), floorY, b.right.toFloat(), floorY + dp(R.dimen.ufg_floor_line), linePaint)
	}

	override fun setAlpha(alpha: Int) {}

	override fun setColorFilter(colorFilter: ColorFilter?) {}

	@Deprecated("Deprecated in Java")
	override fun getOpacity(): Int = PixelFormat.OPAQUE

	companion object
	{
		/** At most a quarter of each side. */
		private const val SOFT_SCALE = 0.25f

		/** The ajar shaft's strength in dark, on the ringing and window screens. */
		const val AJAR_SHAFT = 0.84f

		/** The same on the main screen, where a quiet label stands in the shaft (DESIGN.md, section 2). */
		const val AJAR_SHAFT_MAIN = 0.64f

		/** One soft pixel stands for this many dp. */
		private const val SOFT_DP_PER_PIXEL = 2f

		/** Under half a megabyte a layer, at four bytes a pixel (plan, section 10). */
		private const val SOFT_MAX_PIXELS = 120_000f

		/**
		 * CSS blurs with a Gaussian of half the blur radius; Android's blur
		 * radius is about 1.73 deviations. So a CSS blur of b is a radius of
		 * about 0.87 b here.
		 */
		private const val BLUR_PER_CSS_BLUR = 0.87f

		/** A small door low on the page: how far down the wall is palest, in dp. */
		private const val LOW_DOOR_PALE = 216f

		/** A room with no door: the wall's gradient runs at this angle, as drawn. */
		private const val SIDE_WALL_ANGLE = 168f

		/** The pool's centre lies this far beyond the corner, each way, in dp. */
		private const val POOL_BEYOND = 32f

		/** The pool's two radii in dp, and how far its long axis turns below the horizontal. */
		private const val POOL_LONG = 440f
		private const val POOL_SHORT = 210f
		private const val POOL_TURN = 60f

		/** Outside: how far below the line the ground reaches its lower tone, and how high the horizon's glow rises, in dp. */
		private const val GROUND_FALL = 296f
		private const val HORIZON = 200f
	}

}

/** The kinds of room (DESIGN.md, section 2). */
enum class UfgRoomKind { DOOR, SIDE, OUTSIDE }

/**
 * A screen's room: draws [UfgRoomDrawable] behind what stands in it, and tells
 * it where the door (R.id.ufg_door) stands whenever it is laid out, so the
 * light falls from the door wherever the column puts it.
 */
class UfgRoomLayout @JvmOverloads constructor(
	context: Context,
	attrs: AttributeSet? = null
) : FrameLayout(context, attrs)
{

	val room = UfgRoomDrawable(context)
	private val place = Rect()
	private val doorRect = RectF()

	/** What kind of room this is: with a door (the default), with none, or outside. */
	val kind: UfgRoomKind

	/** Outside, at the largest text: the horizon's glow keeps to the right edge. */
	var isLarge: Boolean = false

	/** Outside, turned on its side: what the horizon's glow stands behind (0.5.0, part B). */
	var glowBehind: View? = null

	/** Where the floor must reach its own tone: the top of a bar pinned over it, or 0 for the foot. */
	var floorEnd: Int = 0
		set(value)
		{
			if (field != value)
			{
				field = value
				prepareRoom()
			}
		}

	init
	{
		val a = context.obtainStyledAttributes(attrs, R.styleable.UfgRoomLayout)

		val k = a.getInt(R.styleable.UfgRoomLayout_ufgRoomKind, 0)

		a.recycle()
		kind = if (k == KIND_LOW_DOOR) UfgRoomKind.DOOR else UfgRoomKind.entries[k]
		room.lowDoor = (k == KIND_LOW_DOOR)
		background = room
	}

	/**
	 * What samples this room's light (a press shade's host, 0.5.0), told when
	 * the light changes: the door's state, its place, or the floor's end. The
	 * columns in the room are laid out before the room is prepared, so they
	 * cannot read the new light from their own layout.
	 */
	private val lightWatchers = mutableListOf<() -> Unit>()

	/** The room's light as last told to [lightWatchers]. */
	private var lightTold = -1

	fun watchLight(watcher: () -> Unit)
	{
		lightWatchers.add(watcher)
	}

	fun unwatchLight(watcher: () -> Unit)
	{
		lightWatchers.remove(watcher)
	}

	override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int)
	{
		super.onLayout(changed, left, top, right, bottom)
		prepareRoom()
	}

	override fun onDetachedFromWindow()
	{
		super.onDetachedFromWindow()
		room.release()
	}

	private fun prepareRoom()
	{
		prepareLight()

		if (room.lightVersion != lightTold)
		{
			lightTold = room.lightVersion
			lightWatchers.toList().forEach { it() }
		}
	}

	private fun prepareLight()
	{
		when (kind)
		{
			UfgRoomKind.SIDE ->
			{
				room.prepareSide(width, height)
				return
			}

			UfgRoomKind.OUTSIDE ->
			{
				val line = findViewById<View>(R.id.ufg_ground) ?: return

				place.set(0, 0, line.width, line.height)
				offsetDescendantRectToMyCoords(line, place)

				val ground = place.top.toFloat()
				val glowAt = glowBehind?.takeIf { it.visibility == View.VISIBLE }?.let {
					place.set(0, 0, it.width, it.height)
					offsetDescendantRectToMyCoords(it, place)
					place.exactCenterX()
				}

				room.prepareOutside(width, height, ground, isLarge, glowAt)
				return
			}

			UfgRoomKind.DOOR -> {}
		}

		val door = findViewById<UfgDoorView>(R.id.ufg_door)

		if ((door == null) || (door.visibility != View.VISIBLE) || (width == 0))
		{
			room.prepare(width, height, null, 0f, floorEnd)
			return
		}

		place.set(0, 0, door.width, door.height)
		offsetDescendantRectToMyCoords(door, place)
		val crack = if (door.isOpen) 0 else door.crackWidth

		doorRect.set(place.left.toFloat(), place.top.toFloat(), (place.right - crack).toFloat(), place.bottom.toFloat())

		// The room is lit by the door's state, not by each step of its opening
		// (0.4.0): the soft layer is made once a state, never once a frame
		room.prepare(width, height, RectF(doorRect), door.state, floorEnd)
	}

	companion object
	{
		/** ufgRoomKind="lowdoor": a room with a small door low on the page. */
		private const val KIND_LOW_DOOR = 3
	}

}

/* ------------------------------------------------------------------------ */
/* The door                                                                  */
/* ------------------------------------------------------------------------ */

/**
 * The door, in its three states (DESIGN.md, section 2), driven by one number:
 * 0 shut, 1 ajar (the leaf stands back from the latch side and the gap is a
 * slice of the morning), 2 open (the doorway is the morning, and what stands
 * in it is the list of this morning's habits). The opening movement (run 3)
 * runs this one number.
 *
 * Its children stand on the leaf, as ordinary views: R.id.ufg_door_leaf while
 * shut or ajar, R.id.ufg_door_open while open. The padding is the leaf's, set
 * here by state.
 */
class UfgDoorView @JvmOverloads constructor(
	context: Context,
	attrs: AttributeSet? = null
) : FrameLayout(context, attrs)
{

	private val res = context.resources
	private val density = res.displayMetrics.density
	private val night = ufgIsNight(context)

	private val doorHi = ufgColor(context, R.color.ufg_door_hi)
	private val doorLo = ufgColor(context, R.color.ufg_door_lo)
	private val edge = ufgColor(context, R.color.ufg_edge)
	private val sun = ufgColor(context, R.color.ufg_sun)
	private val day = ufgColor(context, R.color.ufg_day)
	private val skyHi = ufgColor(context, R.color.ufg_sky_hi)
	private val skyLo = ufgColor(context, R.color.ufg_sky_lo)
	private val shade = ufgColor(context, R.color.ufg_shade)

	val crackWidth = res.getDimensionPixelSize(R.dimen.ufg_door_crack)
	private val thickness = res.getDimension(R.dimen.ufg_door_thickness)
	private val strip = res.getDimension(R.dimen.ufg_door_strip)
	private val gapMost = res.getDimension(R.dimen.ufg_door_gap)
	private val pullW = res.getDimension(R.dimen.ufg_door_pull_w)
	private val pullH = res.getDimension(R.dimen.ufg_door_pull_h)

	private val leafPaint = Paint()
	private val footPaint = Paint()
	private val nearCrackPaint = Paint()
	private val thickPaint = Paint()
	private val thickHaloPaint = Paint()
	private val thickGlowPaint = Paint()
	private val gapPaint = Paint()
	private val sunPaint = Paint().apply { color = sun }
	private val doorwayPaint = Paint()
	private val thresholdPaint = Paint()
	private val pullPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = ufgColor(context, R.color.ufg_pull) }
	private val pullLitPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = sun }
	private val pullShadePaint = Paint()
	private val smallSkyPaint = Paint()
	private val smallGlowPaint = Paint()
	private val smallGroundPaint = Paint()
	private val groundLinePaint = Paint().apply { color = ufgColor(context, R.color.ufg_floor_line) }
	private val outGround = ufgColor(context, R.color.ufg_out_ground)
	private val outGroundLo = ufgColor(context, R.color.ufg_out_ground_lo)
	private val rect = RectF()
	private var shadersFor = ""

	/**
	 * Where the pull's top stands below the leaf's top, as each door is drawn
	 * (the alarm's page, the plan, the guide and the doors at the largest text
	 * do not keep the share below), or -1 to stand at that share.
	 */
	private val pullTopShut: Float

	/**
	 * The same while the door is ajar, where it is drawn otherwise (0.5.0,
	 * the main door: the pull under the time now when shut, under the
	 * deadline ajar); where it is not, the same as shut.
	 */
	private val pullTopAjar: Float

	init
	{
		val a = context.obtainStyledAttributes(attrs, R.styleable.UfgDoorView)
		val large = ufgLargeText(context)

		fun read(normal: Int, atLarge: Int, otherwise: Float): Float =
			a.getDimension(if (large && a.hasValue(atLarge)) atLarge else normal, otherwise)

		pullTopShut = read(R.styleable.UfgDoorView_ufgPullTop, R.styleable.UfgDoorView_ufgPullTopLarge, -1f)
		pullTopAjar = if (a.hasValue(R.styleable.UfgDoorView_ufgPullTopAjar))
			read(R.styleable.UfgDoorView_ufgPullTopAjar, R.styleable.UfgDoorView_ufgPullTopAjarLarge, -1f)
		else
			pullTopShut
		a.recycle()
	}

	/** Where the pull's top stands as drawn in this state, or -1 to stand at the share. */
	private val pullTopSet: Float
		get() = if (isAjar) pullTopAjar else pullTopShut

	/**
	 * 0 shut, 1 ajar, 2 open. Between 1 and 2 (the door opening, 0.4.0) it
	 * draws as ajar, and the screen's sweep of daylight (UfgSweepDrawable)
	 * carries the movement: nothing is laid out again until it is open.
	 */
	var opening: Float = 0f
		set(value)
		{
			val clamped = value.coerceIn(0f, 2f)

			if (field != clamped)
			{
				val before = state

				field = clamped

				if (state == before)
				{
					invalidate()
				}
				else
				{
					applyState()
				}
			}
		}

	/** The door's state, as the room is lit by it: 0 shut, 1 ajar, 2 open. */
	val state: Float
		get() = when
		{
			isOpen -> 2f
			isAjar -> 1f
			else -> 0f
		}

	/**
	 * Open, the doorway shows a small morning (the first-run guide, 0.4.0):
	 * the sky, the horizon's daylight on a ground line, and the pale ground
	 * below it, as the outdoor screen draws them.
	 */
	var smallMorning: Boolean = false
		set(value)
		{
			field = value
			shadersFor = ""
			invalidate()
		}

	/** The door runs off the top of the screen (the main screen): no head, and the bar's inset above its words. */
	var runsOffTop: Boolean = false
		set(value)
		{
			field = value
			applyState()
		}

	/** The leaf's padding on the hinge side: wider where the door runs off the screen's edge (the ringing door at 200%). */
	var leafStart: Int = (20 * context.resources.displayMetrics.density).roundToInt()
		set(value)
		{
			field = value
			applyState()
		}

	/** The status bar's height, when the door runs off the top behind it. */
	var topInset: Int = 0
		set(value)
		{
			if (field != value)
			{
				field = value
				applyState()
			}
		}

	/**
	 * How much of its drawn height the door has given up on a short screen
	 * (UfgDoorFit), in px: the pull keeps the place it has at the drawn height.
	 */
	var heightGivenUp: Int = 0

	/**
	 * The door grows past the height it is set to when the words on its leaf
	 * need more (0.5.0, part B: the ringing screen and the window upright,
	 * where a long plan was cut at the door's foot); the room then scrolls.
	 */
	var growsWithWords: Boolean = false
		set(value)
		{
			field = value
			requestLayout()
		}

	/**
	 * The least height at which everything on the leaf stands whole: its
	 * words at their measured heights, and what stretches between them at its
	 * least. Read once the door is measured.
	 */
	val leafNeeds: Int
		get()
		{
			val leaf = findViewById<ViewGroup>(R.id.ufg_door_leaf) ?: return 0
			var need = paddingTop + paddingBottom + leaf.paddingTop + leaf.paddingBottom

			for (i in 0 until leaf.childCount)
			{
				val child = leaf.getChildAt(i)
				val params = child.layoutParams as? LinearLayout.LayoutParams ?: continue

				if (child.visibility == View.GONE)
				{
					continue
				}

				need += params.topMargin + params.bottomMargin +
					if (params.weight > 0f) child.minimumHeight else child.measuredHeight
			}

			return need
		}

	val isOpen: Boolean
		get() = opening >= 2f

	val isAjar: Boolean
		get() = !isOpen && (opening >= 1f)

	/**
	 * The press shades of what is tapped on the door (0.5.0): the time on an
	 * alarm's leaf, the rows in the open doorway. On the door's own face,
	 * flat, short of its crack.
	 */
	private val press = UfgPressHost(this, samplesShaft = false) { if (isOpen) 0 else crackWidth }

	init
	{
		setWillNotDraw(false)

		// A serif figure's side may reach past the leaf's padding (the time
		// stands 4 dp into it, as drawn), and must not be cut there
		clipToPadding = false
		clipChildren = false

		// The drawing is decoration: what the door says is in its words
		importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
		setTag(R.id.ufg_tag_press_host, press)
	}

	override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int)
	{
		super.onLayout(changed, left, top, right, bottom)
		press.layOut()
	}

	override fun dispatchDraw(canvas: Canvas)
	{
		press.draw(canvas)
		super.dispatchDraw(canvas)
	}

	override fun onFinishInflate()
	{
		super.onFinishInflate()
		applyState()
	}

	/**
	 * A door that runs off the top is drawn on behind the status bar, but a
	 * touch that starts there is not taken, by the door or by anything on it
	 * (0.4.0, part B; APPS.md, item 29): it is tapped below the bar.
	 */
	override fun dispatchTouchEvent(event: MotionEvent): Boolean
	{
		if ((event.actionMasked == MotionEvent.ACTION_DOWN) && (topInset > 0))
		{
			// Where the touch is in the window, as the door may have been
			// scrolled up under the bar
			getLocationInWindow(whereInWindow)

			if (whereInWindow[1] + event.y < topInset)
			{
				return false
			}
		}

		return super.dispatchTouchEvent(event)
	}

	private val whereInWindow = IntArray(2)

	private fun dp(value: Float): Int = (value * density).roundToInt()

	/** The leaf's padding and which words stand on it, by state. */
	private fun applyState()
	{
		val top = if (runsOffTop) dp(16f) + topInset else dp(20f)

		if (isOpen)
		{
			setPadding(leafStart, if (runsOffTop) dp(20f) + topInset else dp(20f), dp(20f), dp(12f))
		}
		else
		{
			val gap = gapMost * opening.coerceIn(0f, 1f)
			val right = crackWidth + gap + thickness + if (isAjar) dp(8f) else dp(20f)

			setPadding(leafStart, top, right.roundToInt(), (strip + dp(16f)).roundToInt())
		}

		findViewById<View>(R.id.ufg_door_leaf)?.visibility = if (isOpen) View.GONE else View.VISIBLE
		findViewById<View>(R.id.ufg_door_open)?.visibility = if (isOpen) View.VISIBLE else View.GONE
		shadersFor = ""
		requestLayout()
		invalidate()
	}

	override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int)
	{
		// A door of a set height that runs off the top reaches up behind the
		// status bar as well, so the part below the bar keeps its drawn height
		var spec = if (runsOffTop && (topInset > 0) && (MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.EXACTLY))
			MeasureSpec.makeMeasureSpec(MeasureSpec.getSize(heightMeasureSpec) + topInset, MeasureSpec.EXACTLY)
		else
			heightMeasureSpec

		measuring = if (MeasureSpec.getMode(spec) == MeasureSpec.EXACTLY) MeasureSpec.getSize(spec) else 0

		if (growsWithWords && (measuring > 0) && !isOpen)
		{
			measuring = max(measuring, wordsNeed(widthMeasureSpec))
			spec = MeasureSpec.makeMeasureSpec(measuring, MeasureSpec.EXACTLY)
		}

		super.onMeasure(widthMeasureSpec, spec)
	}

	/**
	 * The door's height at which its leaf's words all stand whole, measured
	 * with no bound on their height: at a set height a long text is measured
	 * no taller than the leaf, so [leafNeeds] would not see what it lacks.
	 */
	private fun wordsNeed(widthMeasureSpec: Int): Int
	{
		val leaf = findViewById<View>(R.id.ufg_door_leaf) ?: return 0

		measureChildWithMargins(leaf, widthMeasureSpec, 0, MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED), 0)
		return leaf.measuredHeight + paddingTop + paddingBottom
	}

	/** The door's height while it is being measured, where that height is set; 0 where it is not. */
	private var measuring = 0

	/**
	 * Where the pull's top will stand below the door's top, for the height the
	 * door is being measured at: for a time on the leaf to tell, while it is
	 * measured, whether the pull stands beside its line. Null where that height
	 * is not set, or the door is open.
	 */
	val pullTopMeasuring: Float?
		get() = if ((measuring > 0) && !isOpen) pullTop(measuring - strip) else null

	override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int)
	{
		super.onSizeChanged(w, h, oldw, oldh)
		shadersFor = ""
	}

	/** The shaders for this size and state; made once, outside the drawing itself. */
	private fun makeShaders()
	{
		// Between ajar and open the door draws as ajar: nothing to make again
		val key = "$width:$height:${if (isOpen) 2f else opening.coerceAtMost(1f)}"

		if (key == shadersFor)
		{
			return
		}

		shadersFor = key

		val h = height.toFloat()
		val leafBottom = h - strip
		val doorW = (width - crackWidth).toFloat()
		val leafRight = leafRight(doorW)

		leafPaint.shader = LinearGradient(0f, 0f, 0f, leafBottom,
			intArrayOf(doorHi, doorHi, doorLo), floatArrayOf(0f, 0.36f, 1f), Shader.TileMode.CLAMP)

		// The leaf's foot, lit from the floor; higher while ajar
		footPaint.shader = if (isAjar)
		{
			LinearGradient(0f, leafBottom, 0f, leafBottom - dp(136f),
				intArrayOf(ufgFade(day, 0.8f), ufgFade(day, 0.3f), ufgFade(day, 0f)),
				floatArrayOf(0f, 72f / 136f, 1f), Shader.TileMode.CLAMP)
		}
		else
		{
			LinearGradient(0f, leafBottom, 0f, leafBottom - dp(64f), ufgFade(day, 0.7f), ufgFade(day, 0f),
				Shader.TileMode.CLAMP)
		}

		// The crack's halo falling back on the leaf beside it
		nearCrackPaint.shader = LinearGradient(leafRight, 0f, leafRight - dp(if (isAjar) 72f else 48f), 0f,
			ufgFade(day, if (isAjar) 0.34f else 0.22f), ufgFade(day, 0f), Shader.TileMode.CLAMP)

		thickPaint.shader = if (isAjar)
		{
			LinearGradient(0f, 0f, 0f, leafBottom,
				intArrayOf(ufgMix(edge, doorHi, 0.46f), ufgMix(edge, doorLo, 0.64f), ufgMix(edge, doorLo, 0.86f)),
				floatArrayOf(0f, 0.6f, 1f), Shader.TileMode.CLAMP)
		}
		else
		{
			LinearGradient(0f, 0f, 0f, leafBottom, ufgMix(edge, doorHi, 0.8f), edge, Shader.TileMode.CLAMP)
		}

		// In light the crack's halo and the strip's glow lie over the
		// thickness too, as the drawing's do (screens.css: .crack and .strip
		// paint their box-shadows over the leaf's ::after); part B's third
		// mending round. Dark matched as built, and is left as it was
		if (!night)
		{
			thickHaloPaint.shader = LinearGradient(leafRight, 0f, leafRight + thickness, 0f,
				IntArray(CRACK_HALO_ON_EDGE.size) { ufgFade(day, CRACK_HALO_ON_EDGE[it]) }, null, Shader.TileMode.CLAMP)

			val glow = if (isAjar) AJAR_GLOW_ON_EDGE else SHUT_GLOW_ON_EDGE
			val reach = glow.last().first

			thickGlowPaint.shader = LinearGradient(0f, leafBottom, 0f, leafBottom - dp(reach),
				IntArray(glow.size) { ufgFade(day, glow[it].second) },
				FloatArray(glow.size) { glow[it].first / reach }, Shader.TileMode.CLAMP)
		}

		// The gap is a slice of the morning: the sky at its head, daylight toward the floor
		val gapHi = ufgMix(skyLo, sun, if (night) 0.46f else 0.62f)

		gapPaint.shader = LinearGradient(0f, 0f, 0f, leafBottom,
			intArrayOf(gapHi, ufgMix(gapHi, sun, 0.6f), sun, sun), floatArrayOf(0f, 0.5f, 0.86f, 1f),
			Shader.TileMode.CLAMP)

		// Open: the doorway is the morning itself
		doorwayPaint.shader = if (night)
		{
			LinearGradient(0f, 0f, 0f, h, intArrayOf(skyHi, skyLo, skyLo), floatArrayOf(0f, 0.6f, 1f),
				Shader.TileMode.CLAMP)
		}
		else
		{
			LinearGradient(0f, 0f, 0f, h, intArrayOf(skyHi, skyLo, ufgMix(skyLo, sun, 0.3f), sun),
				floatArrayOf(0f, 0.46f, 0.8f, 1f), Shader.TileMode.CLAMP)
		}
		thresholdPaint.shader = LinearGradient(0f, h, 0f, h - dp(16f),
			intArrayOf(sun, ufgFade(sun, 0.5f), ufgFade(sun, 0f)), floatArrayOf(0f, 0.25f, 1f), Shader.TileMode.CLAMP)

		// A small morning: the sky down to the horizon, the daylight lying on
		// the ground line, the ground palest at the line
		val horizon = h * HORIZON_AT

		smallSkyPaint.shader = LinearGradient(0f, 0f, 0f, horizon,
			intArrayOf(skyHi, ufgMix(skyHi, skyLo, 0.45f), skyLo), floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)

		// The daylight rising from it (0.5.0, part B: as drawn, the .small-morning of screens.css)
		smallGlowPaint.shader = radial(width / 2f, horizon, dp(SMALL_GLOW_ACROSS).toFloat(), dp(SMALL_GLOW).toFloat(),
			intArrayOf(sun, ufgFade(sun, 0.6f), ufgFade(sun, 0f)), floatArrayOf(0f, 0.36f, 1f))
		smallGroundPaint.shader = LinearGradient(0f, horizon, 0f, h, outGround, outGroundLo, Shader.TileMode.CLAMP)

		val pull = pullLeft(leafRight)

		pullShadePaint.shader = LinearGradient(pull, 0f, pull - dp(5f), 0f, ufgFade(shade, 0.45f), ufgFade(shade, 0f),
			Shader.TileMode.CLAMP)
	}

	private fun leafRight(doorW: Float): Float = doorW - thickness - gapMost * opening.coerceIn(0f, 1f)

	private fun pullLeft(leafRight: Float): Float = leafRight - dp(if (isAjar) 12f else 16f) - pullW

	/**
	 * How far the pull, and the 8 dp kept clear of it, reach into the leaf's
	 * words from their end (a time on the pull's level keeps out of it). Taken
	 * from the door's right edge, so that it holds before the door is laid out.
	 */
	val pullReach: Int
		get() = (-paddingRight - pullLeft(leafRight(-crackWidth.toFloat())) + dp(PULL_CLEAR)).roundToInt()

	/** Where the pull is drawn from, across the door, as laid out. */
	val pullStart: Float
		get() = pullLeft(leafRight((width - crackWidth).toFloat()))

	/**
	 * How far past the end of the leaf's words the leaf's face ends, in whole
	 * pixels, rounded down (0.5.0, plan section 14): a large time's ink may
	 * reach that far, and no further. Taken from the door's right padding, so
	 * that it holds before the door is laid out.
	 */
	val faceReach: Int
		get() = (paddingRight - crackWidth - gapMost * opening.coerceIn(0f, 1f) - thickness).toInt().coerceAtLeast(0)

	/** Where the leaf's face ends, across the door, as laid out (0.5.0, read by the screens test). */
	internal val faceEdge: Float
		get() = leafRight((width - crackWidth).toFloat())

	/** The pull's top and foot below the door's top, as laid out (0.5.0, read by the screens test). */
	internal val pullSpan: ClosedFloatingPointRange<Float>
		get() = pullTop(height - strip).let { it..(it + pullH) }

	/**
	 * Where the pull stands as drawn, or a little under half way down the leaf, on the 4 dp grid. A
	 * door whose height is what the room leaves (the ringing door turned, A2) may be too short for
	 * the place drawn: the pull then stands as low as the leaf allows, 8 dp above its foot.
	 */
	private fun pullTop(leafBottom: Float): Float
	{
		if (pullTopSet >= 0f)
		{
			val drawn = pullTopSet + if (runsOffTop) topInset else 0

			return min(drawn, leafBottom - pullH - dp(PULL_ABOVE_FOOT)).coerceAtLeast(0f)
		}

		val grid = 4 * density
		return (Math.round((leafBottom + heightGivenUp) * PULL_AT / grid) * grid).toFloat()
	}

	override fun onDraw(canvas: Canvas)
	{
		makeShaders()

		val h = height.toFloat()

		if (isOpen && smallMorning)
		{
			val w = width.toFloat()
			val horizon = h * HORIZON_AT

			canvas.drawRect(0f, 0f, w, horizon, smallSkyPaint)
			canvas.drawRect(0f, horizon - dp(SMALL_GLOW), w, horizon, smallGlowPaint)
			canvas.drawRect(0f, horizon, w, h, smallGroundPaint)
			canvas.drawRect(0f, horizon, w, horizon + res.getDimension(R.dimen.ufg_floor_line), groundLinePaint)
			return
		}

		if (isOpen)
		{
			canvas.drawRect(0f, 0f, width.toFloat(), h, doorwayPaint)

			if (night)
			{
				canvas.drawRect(0f, h - dp(16f), width.toFloat(), h, thresholdPaint)
			}

			return
		}

		val doorW = (width - crackWidth).toFloat()
		val leafBottom = h - strip
		val leafRight = leafRight(doorW)

		// The leaf, its foot lit from the floor, and the crack's light on it
		canvas.drawRect(0f, 0f, leafRight, leafBottom, leafPaint)
		canvas.drawRect(0f, 0f, leafRight, leafBottom, footPaint)
		canvas.drawRect(max(0f, leafRight - dp(72f)), 0f, leafRight, leafBottom, nearCrackPaint)

		// Its thickness on the latch side, lit most toward the floor; in light,
		// with the crack's halo and the strip's glow over it
		canvas.drawRect(leafRight, 0f, leafRight + thickness, leafBottom, thickPaint)

		if (!night)
		{
			if (!isAjar)
			{
				canvas.drawRect(leafRight, 0f, leafRight + thickness, leafBottom, thickHaloPaint)
			}

			val glowReach = (if (isAjar) AJAR_GLOW_ON_EDGE else SHUT_GLOW_ON_EDGE).last().first

			canvas.drawRect(leafRight, max(0f, leafBottom - dp(glowReach)), leafRight + thickness, leafBottom,
				thickGlowPaint)
		}

		if (isAjar)
		{
			canvas.drawRect(leafRight + thickness, 0f, doorW, leafBottom, gapPaint)
		}
		else
		{
			canvas.drawRect(doorW, 0f, doorW + crackWidth, leafBottom, sunPaint)
		}

		// The strip of daylight under the door: as far as the crack, or, ajar,
		// where there is no crack, as far as the gap
		canvas.drawRect(0f, leafBottom, if (isAjar) doorW else doorW + crackWidth, h, sunPaint)

		// The pull: flat, its side toward the light catching a line of daylight,
		// its shadow falling away from it
		val left = pullLeft(leafRight)
		val top = pullTop(leafBottom)
		val radius = pullW / 2

		canvas.drawRect(left - dp(5f), top + dp(3f), left, top + pullH, pullShadePaint)
		rect.set(left, top, left + pullW, top + pullH)
		canvas.drawRoundRect(rect, radius, radius, pullLitPaint)
		rect.set(left, top, left + pullW - 2 * density, top + pullH)
		canvas.drawRoundRect(rect, radius, radius, pullPaint)
	}

	companion object
	{
		/** Where the pull stands, as a share of the leaf's height (164 of 384 on the ringing door, 88 of 204 on main). */
		private const val PULL_AT = 0.43f

		/** What a time beside the pull keeps clear of it, in dp. */
		private const val PULL_CLEAR = 8f

		/** The least a pull stands above the leaf's foot, in dp. */
		private const val PULL_ABOVE_FOOT = 8f

		/** A small morning's horizon, as a share of the doorway's height (132 of 200 in the guide's drawing). */
		private const val HORIZON_AT = 0.66f

		/** How high the horizon's daylight reaches up a small morning's sky, and across it from its middle, in dp. */
		private const val SMALL_GLOW = 72f
		private const val SMALL_GLOW_ACROSS = 200f

		/**
		 * The crack's halo over the leaf's thickness, in light: the share of
		 * daylight across its 8 dp, from the leaf's side to the crack's. These
		 * are the drawing's three box-shadows on the crack (screens.css,
		 * .crack: 6 px spread 1 at full, 24 px spread 4 at 60 %, 64 px spread
		 * 12 at 30 %) laid one over another, each blur a Gaussian of half its
		 * length, at 8, 6, 4, 2 and 0 dp from the crack.
		 */
		private val CRACK_HALO_ON_EDGE = floatArrayOf(0.234f, 0.278f, 0.366f, 0.501f, 0.614f)

		/**
		 * The strip's glow up the leaf's thickness, in light, shut: pairs of
		 * the height above the strip in dp and the share of daylight there,
		 * from the drawing's two box-shadows on the strip (screens.css,
		 * .strip: 10 px spread 2 at full; 4 px up, 28 px spread 6 at 55 %),
		 * worked out as for [CRACK_HALO_ON_EDGE]; under 1 % at 40 dp.
		 */
		private val SHUT_GLOW_ON_EDGE = listOf(0f to 0.739f, 4f to 0.526f, 8f to 0.338f, 12f to 0.23f,
			16f to 0.168f, 24f to 0.083f, 32f to 0.031f, 40f to 0f)

		/** As [SHUT_GLOW_ON_EDGE], ajar (.door.ajar .strip: 12 px spread 3 at full; 4 px up, 36 px spread 10 at 64 %). */
		private val AJAR_GLOW_ON_EDGE = listOf(0f to 0.781f, 4f to 0.63f, 8f to 0.467f, 12f to 0.347f,
			16f to 0.272f, 24f to 0.174f, 32f to 0.098f, 40f to 0.047f, 48f to 0.019f, 56f to 0f)
	}

}

/**
 * The door opening (DESIGN.md, section 6; 0.4.0): the morning sweeps across
 * the screen from the door's latch side, both ways, as [share] goes from 0 to
 * 1, until the screen is the morning. It stands in front of the window's
 * screen while the door opens, and only then. Its one gradient is the
 * morning's own sky, as the open doorway draws it.
 *
 * @param from Where the latch side stands, across the screen, in pixels.
 */
class UfgSweepDrawable(context: Context, private val from: Float) : Drawable()
{

	private val night = ufgIsNight(context)
	private val sun = ufgColor(context, R.color.ufg_sun)
	private val skyHi = ufgColor(context, R.color.ufg_sky_hi)
	private val skyLo = ufgColor(context, R.color.ufg_sky_lo)
	private val paint = Paint()

	/** How far it has swept: 0 nothing, 1 the whole screen. */
	var share: Float = 0f
		set(value)
		{
			field = value.coerceIn(0f, 1f)
			invalidateSelf()
		}

	override fun onBoundsChange(bounds: Rect)
	{
		super.onBoundsChange(bounds)

		val top = bounds.top.toFloat()
		val bottom = bounds.bottom.toFloat()

		paint.shader = if (night)
			LinearGradient(0f, top, 0f, bottom, intArrayOf(skyHi, skyLo, skyLo), floatArrayOf(0f, 0.6f, 1f),
				Shader.TileMode.CLAMP)
		else
			LinearGradient(0f, top, 0f, bottom, intArrayOf(skyHi, skyLo, ufgMix(skyLo, sun, 0.3f), sun),
				floatArrayOf(0f, 0.46f, 0.8f, 1f), Shader.TileMode.CLAMP)
	}

	override fun draw(canvas: Canvas)
	{
		val b = bounds

		if (share <= 0f)
		{
			return
		}

		val left = from - (from - b.left) * share
		val right = from + (b.right - from) * share

		canvas.drawRect(left, b.top.toFloat(), right, b.bottom.toFloat(), paint)
	}

	override fun setAlpha(alpha: Int) {}

	override fun setColorFilter(colorFilter: ColorFilter?) {}

	@Deprecated("Deprecated in Java")
	override fun getOpacity(): Int = PixelFormat.TRANSLUCENT

}

/**
 * A time and its AM or PM: side by side on their baseline where both fit;
 * where they do not, AM stands on a line of its own; and a time wider than
 * its place is set at the largest size that fits, never under 96 (DESIGN.md,
 * section 4). A row set to keep AM beside the time (`ufgAmpm`) sets the time
 * smaller instead, until both fit on one line; a row on a door at the pull's
 * level (`ufgClearOfPull`) keeps 8 dp clear of the pull.
 *
 * 0.5.0: the main door's row (`ufgHourSlot`) keeps the figures as wide as
 * the widest minute of the hour shown, so that AM or PM beside them stands
 * still as the minutes change. A row on the ringing or window door
 * (`ufgShrinkToFit`, the owner's "Shrink to fit", 21 December 2026) sets a
 * time whose ink would reach past the leaf's face, or, where the pull stands
 * beside its line, within 8 dp of the pull, as much smaller as keeps it
 * clear, under 96 if need be. The fit is made here, where the 96 floor and
 * the pull's clearance are already measured, because only the row knows its
 * text and size as it is measured; the door gives the face's and the pull's
 * reach from its padding, before it is laid out (`faceReach`, `pullReach`).
 *
 * Its two children are the time and the AM or PM, in that order.
 */
class UfgTimeRow @JvmOverloads constructor(
	context: Context,
	attrs: AttributeSet? = null
) : ViewGroup(context, attrs)
{

	private val gap = (8 * resources.displayMetrics.density).roundToInt()
	private val smallest = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, SMALLEST_TIME, resources.displayMetrics)
	private var stacked = false

	/** The time's line height as the design sets it, or 0 for the font's own. */
	private val lineHeight: Float

	/** How far the time's own box reaches above and below its line, each way (read by the screens test). */
	internal var trim = 0
		private set

	/** The time's own size, before any fitting. */
	private var ownSize = 0f

	/** AM or PM never goes under the time: the time is set smaller instead. */
	private val ampmBeside: Boolean

	/** The row's end stands level with a door's pull, and keeps clear of it. */
	private val clearOfPull: Boolean

	/**
	 * The margin at the start of AM's text ([ufgInkMargin]): AM is laid out
	 * as much further left, so that its letters start where they would
	 * (0.5.0, run 1a).
	 */
	private var ampmMargin = 0

	/** The figures keep the width of the hour's widest minute (0.5.0, the main door). */
	private val hourSlot: Boolean

	/** A time too wide for the leaf's face or the pull is set smaller to clear them (0.5.0). */
	private val shrinkToFit: Boolean

	/** What the time shows at each minute of the hour shown, for [hourSlot]; empty until shown. */
	private var hourMinutes: List<String> = emptyList()

	/** What [hourMinutes] was worked out for: the hour, the clock's format, the language and the zone. */
	private var hourMinutesFor = ""

	private val inkBounds = Rect()

	init
	{
		val a = context.obtainStyledAttributes(attrs, R.styleable.UfgTimeRow)

		lineHeight = a.getDimension(R.styleable.UfgTimeRow_ufgLineHeight, 0f)
		ampmBeside = when (a.getInt(R.styleable.UfgTimeRow_ufgAmpm, AMPM_STACK))
		{
			AMPM_BESIDE -> true
			AMPM_BESIDE_AT_NORMAL_TEXT -> !ufgLargeText(context)
			else -> false
		}
		clearOfPull = a.getBoolean(R.styleable.UfgTimeRow_ufgClearOfPull, false)
		hourSlot = a.getBoolean(R.styleable.UfgTimeRow_ufgHourSlot, false)
		shrinkToFit = a.getBoolean(R.styleable.UfgTimeRow_ufgShrinkToFit, false)
		a.recycle()
	}

	/** The time's widest width at [size]: its text's, or the hour's widest minute's ([hourSlot]). */
	private fun widthAt(time: TextView, size: Float): Float = time.paint.let {
		val keep = it.textSize
		it.textSize = size
		val w = max(it.measureText(time.text.toString()), UfgMainLogic.hourSlot(hourMinutes, it::measureText))
		it.textSize = keep
		w
	}

	/** Where the time's ink ends, from where its text starts, at [size], in px (`getTextBounds`). */
	private fun inkEndAt(time: TextView, size: Float): Float = time.paint.let {
		val keep = it.textSize
		val text = time.text.toString()
		it.textSize = size
		it.getTextBounds(text, 0, text.length, inkBounds)
		it.textSize = keep
		inkBounds.right.toFloat()
	}

	/** Measure the time as it is set: as wide as its slot where it keeps one ([hourSlot]). */
	private fun measureTime(time: TextView, free: Int)
	{
		time.measure(free, free)

		if (hourSlot && hourMinutes.isNotEmpty())
		{
			val slot = ceil(UfgMainLogic.hourSlot(hourMinutes, time.paint::measureText)).toInt() +
				time.compoundPaddingLeft + time.compoundPaddingRight

			if (time.measuredWidth < slot)
			{
				time.measure(MeasureSpec.makeMeasureSpec(slot, MeasureSpec.EXACTLY), free)
			}
		}
	}

	override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int)
	{
		val time = getChildAt(0) as TextView
		val ampm = getChildAt(1) as? TextView
		val door = if (clearOfPull || shrinkToFit) doorAbove() else null
		val pull = if (clearOfPull) door?.pullReach ?: 0 else 0
		val pullAtLine = (door != null) && pullBesideLine(door)
		val pullBeside = clearOfPull && pullAtLine
		val unbounded = MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.UNSPECIFIED
		val full = MeasureSpec.getSize(widthMeasureSpec) - paddingLeft - paddingRight
		val room = if (unbounded) Int.MAX_VALUE else full - max(pull, 0)
		val free = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
		val showsAmpm = (ampm != null) && (ampm.visibility != View.GONE)

		if (ownSize == 0f)
		{
			ownSize = time.textSize
		}

		if (showsAmpm)
		{
			ampm?.measure(free, free)
		}

		ampmMargin = if (showsAmpm) ampm?.let(::ufgInkMargin) ?: 0 else 0

		val ampmOwnW = if (showsAmpm) (ampm?.measuredWidth ?: 0) - ampmMargin else 0
		val ampmW = if (showsAmpm) ampmOwnW + gap else 0

		// A time wider than its place takes the largest size that fits; one
		// that keeps AM beside it, the largest at which both fit
		val natural = widthAt(time, ownSize)
		val place = if (ampmBeside) room - ampmW else room
		var size = when
		{
			natural <= place -> ownSize
			ampmBeside -> max(1f, ownSize * place / natural)
			pullBeside -> max(1f, ownSize * room / natural)
			else -> max(smallest, ownSize * room / natural)
		}

		if (time.textSize != size)
		{
			time.setTextSize(TypedValue.COMPLEX_UNIT_PX, size)
		}

		measureTime(time, free)

		// The width measured is rounded up from the text's: step down a pixel
		// at a time until it fits
		while ((ampmBeside || pullBeside) && (time.measuredWidth > place) && (time.textSize > 1f))
		{
			time.setTextSize(TypedValue.COMPLEX_UNIT_PX, time.textSize - 1f)
			measureTime(time, free)
		}

		// Shrink to fit (0.5.0): the ink ends at the leaf's face, and 8 dp
		// short of a pull beside the line; a time already clear keeps its size
		val limit = if (shrinkToFit && (door != null) && !unbounded)
		{
			val face = full + door.faceReach

			if (pullAtLine) min(face, full - door.pullReach) else face
		}
		else
		{
			Int.MAX_VALUE
		}

		if (limit != Int.MAX_VALUE)
		{
			val start = time.compoundPaddingLeft

			if (start + inkEndAt(time, time.textSize) > limit)
			{
				val fitted = UfgMainLogic.fitSize(time.textSize, limit - start) { inkEndAt(time, it) }

				time.setTextSize(TypedValue.COMPLEX_UNIT_PX, fitted)
				measureTime(time, free)
				size = fitted
			}

			// Where AM is kept beside the time (the window upright at normal
			// text), the time is set smaller instead, so that both keep clear
			while (showsAmpm && ampmBeside && (time.measuredWidth + ampmW > limit) && (time.textSize > 1f))
			{
				time.setTextSize(TypedValue.COMPLEX_UNIT_PX, time.textSize - 1f)
				measureTime(time, free)
				size = time.textSize
			}
		}

		// The figures stand in the design's line as on the page: the font's
		// own box is taller than the line, by the same amount above and below
		val line = lineHeight * size / ownSize

		trim = if (line > 0f) ((time.measuredHeight - line) / 2).roundToInt().coerceAtLeast(0) else 0

		val timeH = time.measuredHeight - 2 * trim

		// AM or PM beside the time keeps the same limit as the time's ink (the
		// lead's mend of run 1b-i): where both do not stand clear of the face
		// and the pull, AM goes on a line of its own under the time
		stacked = showsAmpm && !ampmBeside && (time.measuredWidth + ampmW > min(room, limit))

		val width: Int
		val height: Int

		if (!showsAmpm)
		{
			width = time.measuredWidth
			height = timeH
		}
		else if (stacked)
		{
			width = max(time.measuredWidth, ampmOwnW)
			height = timeH + (ampm?.measuredHeight ?: 0)
		}
		else
		{
			val a = ampm ?: return
			val above = max(time.baseline - trim, a.baseline)
			val below = max(timeH - (time.baseline - trim), a.measuredHeight - a.baseline)

			width = time.measuredWidth + ampmW
			height = above + below
		}

		setMeasuredDimension(resolveSize(width + paddingLeft + paddingRight, widthMeasureSpec),
			resolveSize(height + paddingTop + paddingBottom, heightMeasureSpec))
	}

	override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int)
	{
		val time = getChildAt(0)
		val ampm = getChildAt(1)
		val left = paddingLeft
		val top = paddingTop

		if ((ampm == null) || (ampm.visibility == View.GONE))
		{
			time.layout(left, top - trim, left + time.measuredWidth, top - trim + time.measuredHeight)
		}
		else if (stacked)
		{
			val below = top + time.measuredHeight - 2 * trim

			val ampmLeft = left - ampmMargin

			time.layout(left, top - trim, left + time.measuredWidth, top - trim + time.measuredHeight)
			ampm.layout(ampmLeft, below, ampmLeft + ampm.measuredWidth, below + ampm.measuredHeight)
		}
		else
		{
			val above = max(time.baseline - trim, ampm.baseline)
			val timeTop = top + above - time.baseline
			val ampmTop = top + above - ampm.baseline
			val ampmLeft = left + time.measuredWidth + gap - ampmMargin

			time.layout(left, timeTop, left + time.measuredWidth, timeTop + time.measuredHeight)
			ampm.layout(ampmLeft, ampmTop, ampmLeft + ampm.measuredWidth, ampmTop + ampm.measuredHeight)
		}
	}

	override fun getBaseline(): Int
	{
		val time = getChildAt(0) ?: return -1
		return time.top + time.baseline
	}

	/**
	 * Show a time of day, split as the phone writes it. Read out whole, as one
	 * heading, not as a figure and two letters.
	 *
	 * @param moves The time follows the minute: a row with an hour's slot
	 *              keeps it. One that stands (a deadline; 0.5.0, part B) takes
	 *              its own width, and AM or PM the drawn gap.
	 */
	fun show(context: Context, millis: Long, zone: java.util.TimeZone? = null, moves: Boolean = true)
	{
		val (time, ampm) = ufgTimeParts(context, millis, zone)
		val timeView = getChildAt(0) as TextView
		val ampmView = getChildAt(1) as? TextView

		if (hourSlot && moves)
		{
			showHour(context, millis, zone ?: java.util.TimeZone.getDefault())
		}
		else if (hourMinutes.isNotEmpty())
		{
			hourMinutes = emptyList()
			hourMinutesFor = ""
			requestLayout()
		}

		timeView.text = time
		ampmView?.text = ampmView?.let { ufgInkFromStart(it, ampm) }
		ampmView?.visibility = if (ampm.isEmpty()) View.GONE else View.VISIBLE
		contentDescription = ufgTime(context, millis)
	}

	/**
	 * The minutes of the hour [millis] falls in, as the time shows them, for
	 * [hourSlot]: worked out again on a new hour, or a change of the clock's
	 * format, the language or the zone; measured again at each layout.
	 */
	private fun showHour(context: Context, millis: Long, zone: java.util.TimeZone)
	{
		val hour = UfgMainLogic.minuteOf(millis, zone) - java.util.Calendar.getInstance(zone)
			.apply { timeInMillis = millis }.get(java.util.Calendar.MINUTE) * 60_000L
		val key = "$hour:${android.text.format.DateFormat.is24HourFormat(context)}:" +
			"${java.util.Locale.getDefault()}:${zone.id}"

		if (key != hourMinutesFor)
		{
			hourMinutesFor = key
			hourMinutes = UfgMainLogic.minutesOfHour(millis, zone) { at, shown -> ufgTimeParts(context, at, shown).first }
			requestLayout()
		}
	}

	override fun onFinishInflate()
	{
		super.onFinishInflate()
		importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES

		for (i in 0 until childCount)
		{
			getChildAt(i).importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
		}

		ViewCompat.setAccessibilityHeading(this, true)
	}

	/**
	 * The pull's top stands above the foot of the time's line, as the row is
	 * being measured: the pull is beside the time, not under it (a door too
	 * short for the pull's place under the line, DESIGN.md, section 5, the
	 * window turned). The time may then be set under 96, to keep 8 dp clear of
	 * the pull sideways. The line is taken at the time's own size, so that
	 * setting the time smaller does not change the answer.
	 */
	private fun pullBesideLine(door: UfgDoorView): Boolean
	{
		val pullTop = door.pullTopMeasuring ?: return false
		val top = topInDoor(door) ?: return false

		return (lineHeight > 0f) && (pullTop < top + lineHeight)
	}

	/**
	 * This row's top below the door's top, from what its parents have
	 * measured so far: the rows above it in each vertical LinearLayout, their
	 * margins and the paddings, up to the door. Null where a parent between is
	 * laid out some other way.
	 */
	private fun topInDoor(door: UfgDoorView): Int?
	{
		var at: View = this
		var top = 0

		while (true)
		{
			val parent = at.parent as? ViewGroup ?: return null

			top += (at.layoutParams as? ViewGroup.MarginLayoutParams)?.topMargin ?: 0

			if (parent === door)
			{
				return top + door.paddingTop
			}

			if ((parent !is LinearLayout) || (parent.orientation != LinearLayout.VERTICAL))
			{
				return null
			}

			top += parent.paddingTop

			for (i in 0 until parent.indexOfChild(at))
			{
				val above = parent.getChildAt(i)

				if (above.visibility != View.GONE)
				{
					val params = above.layoutParams as? ViewGroup.MarginLayoutParams

					top += above.measuredHeight + (params?.topMargin ?: 0) + (params?.bottomMargin ?: 0)
				}
			}

			at = parent
		}
	}

	/** The door this row stands on, if any. */
	private fun doorAbove(): UfgDoorView?
	{
		var at = parent

		while (at is View)
		{
			if (at is UfgDoorView)
			{
				return at
			}

			at = at.parent
		}

		return null
	}

	companion object
	{
		/** A door's time is never set smaller than this (DESIGN.md, section 4). */
		private const val SMALLEST_TIME = 96f

		/** The values of `ufgAmpm`. */
		private const val AMPM_STACK = 0
		private const val AMPM_BESIDE = 1
		private const val AMPM_BESIDE_AT_NORMAL_TEXT = 2
	}

}

/**
 * A time of day as the phone writes it, in two parts: the time ("6:30") and
 * its AM or PM, which is "" on a 24-hour clock.
 */
fun ufgTimeParts(context: Context, millis: Long, zone: java.util.TimeZone? = null): Pair<String, String>
{
	val locale = java.util.Locale.getDefault()

	if (android.text.format.DateFormat.is24HourFormat(context))
	{
		return ufgTime(context, millis, zone) to ""
	}

	val pattern = android.text.format.DateFormat.getBestDateTimePattern(locale, "hmm")
	val timeOnly = pattern.replace("a", "").trim()
	val date = java.util.Date(millis)

	// 0.5.0: in the zone given, where one is (the main door's one clock)
	fun format(pattern: String) = java.text.SimpleDateFormat(pattern, locale)
		.apply { zone?.let { timeZone = it } }
		.format(date)

	return format(timeOnly) to format("a")
}

/** The same, for an hour and minute of today. */
fun ufgTimeParts(context: Context, hour: Int, minute: Int): Pair<String, String>
{
	val millis = java.util.Calendar.getInstance().apply {
		set(java.util.Calendar.HOUR_OF_DAY, hour)
		set(java.util.Calendar.MINUTE, minute)
	}.timeInMillis

	return ufgTimeParts(context, millis)
}

/**
 * AM or PM as a large time shows it (0.5.0, run 1a). Instrument Serif's "A"
 * reaches 0.018 em left of where its text starts, and a TextView cuts what
 * it draws at that start (its clip is its padding's edge, whatever the
 * padding): the text is given a margin at its start as wide as the reach,
 * in whole pixels, by `getTextBounds` with the view's own paint. The view
 * is then that much wider, and whoever places it stands it as much further
 * left ([ufgInkMargin]), so that its letters start where they did. A text
 * whose ink starts at or after its start (the figures, "PM") is unchanged.
 */
fun ufgInkFromStart(view: TextView, text: String): CharSequence
{
	if (text.isEmpty())
	{
		return text
	}

	val bounds = Rect()

	view.paint.getTextBounds(text, 0, text.length, bounds)

	var reach = max(0, -bounds.left)

	// 0.5.0, run 1b: with AM tracked 0.06 em, the bounds are shifted right by
	// half the spacing, where the glyph is drawn without that shift (seen in
	// the screens test at 2.625 and 200%: two columns of the "A" cut). The
	// reach without the spacing is taken where it is the larger; a margin a
	// little too wide moves nothing, as AM is placed back by it
	if (view.paint.letterSpacing != 0f)
	{
		android.text.TextPaint(view.paint).apply { letterSpacing = 0f }.getTextBounds(text, 0, text.length, bounds)
		reach = max(reach, -bounds.left)
	}

	if (reach == 0)
	{
		return text
	}

	return SpannableString(text).apply {
		setSpan(LeadingMarginSpan.Standard(reach), 0, length, Spanned.SPAN_INCLUSIVE_INCLUSIVE)
	}
}

/** The margin [ufgInkFromStart] gave the text a view shows: 0 if none. */
fun ufgInkMargin(view: TextView): Int
{
	val text = view.text as? Spanned ?: return 0

	return text.getSpans(0, text.length, LeadingMarginSpan.Standard::class.java).sumOf { it.getLeadingMargin(true) }
}

/**
 * An alarm row's line under its days on the main screen (0.5.0, plan 4E):
 * the label and how long to stay up on one line where they fit, otherwise
 * the label with its comma on a line of its own and "stay up …" on the next,
 * the label cut at its line's end where it is wider
 * ([UfgMainLogic.alarmLabelLines]). Never set smaller. The lines are decided
 * when it is measured, for the width it is given.
 */
class UfgAlarmLabelView @JvmOverloads constructor(
	context: Context,
	attrs: AttributeSet? = null
) : androidx.appcompat.widget.AppCompatTextView(context, attrs)
{

	private val ellipsis = context.getString(R.string.ufg_cut_ellipsis)

	/** The label and its parts, or null for a line shown as it is ("Off"). */
	private var parts: Parts? = null

	private class Parts(val whole: String, val label: String, val head: String, val tail: String)

	/** A line shown as it is. */
	fun showPlain(line: String)
	{
		parts = null
		text = line
	}

	/** A label alone (no outside code is paired, so no window opens): two lines at most, cut at the end of the second. */
	fun showName(name: String)
	{
		showPlain(name)
		maxLines = 2
		ellipsize = android.text.TextUtils.TruncateAt.END
	}

	/**
	 * The label's line, decided by the width.
	 *
	 * @param whole The label and how long to stay up, on one line.
	 * @param head The label with its comma.
	 * @param tail How long to stay up, after the comma.
	 */
	fun showLabel(whole: String, label: String, head: String, tail: String)
	{
		parts = Parts(whole, label, head, tail)
		text = whole
		requestLayout()
	}

	override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int)
	{
		val parts = parts

		if ((parts != null) && (MeasureSpec.getMode(widthMeasureSpec) != MeasureSpec.UNSPECIFIED))
		{
			val room = (MeasureSpec.getSize(widthMeasureSpec) - totalPaddingLeft - totalPaddingRight).toFloat()
			val lines = UfgMainLogic.alarmLabelLines(parts.whole, parts.label, parts.head, parts.tail, room, ellipsis) {
				paint.measureText(it)
			}
			val shown = lines.joinToString("\n")

			if (text.toString() != shown)
			{
				text = shown
			}
		}

		super.onMeasure(widthMeasureSpec, heightMeasureSpec)
	}

}

/* ------------------------------------------------------------------------ */
/* Things touched                                                            */
/* ------------------------------------------------------------------------ */

/**
 * The knob (DESIGN.md, section 2): a ring stands only where something is
 * scanned or ticked. It is empty until then; done, the ring turns ink and
 * holds a tick. It never carries a fill. Flat, 22 dp across, centred in the
 * view.
 */
class UfgKnobView @JvmOverloads constructor(
	context: Context,
	attrs: AttributeSet? = null
) : View(context, attrs), Checkable
{

	private val density = resources.displayMetrics.density
	private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
	private val tickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
		style = Paint.Style.STROKE
		strokeCap = Paint.Cap.SQUARE
		strokeJoin = Paint.Join.MITER
	}
	private val tick = Path()
	private var checked = false

	/** It stands outside (the morning's list): the outside tones. */
	var isOutside: Boolean = false
		set(value)
		{
			field = value
			invalidate()
		}

	/** The scanner's answer: the ring drawn 32 dp across, its tick to match. */
	var isLarge: Boolean = false
		set(value)
		{
			field = value
			invalidate()
		}

	override fun isChecked(): Boolean = checked

	override fun setChecked(value: Boolean)
	{
		if (checked != value)
		{
			checked = value
			invalidate()
			sendAccessibilityEvent(AccessibilityEvent.TYPE_VIEW_CLICKED)
		}
	}

	override fun toggle()
	{
		isChecked = !checked
	}

	override fun getAccessibilityClassName(): CharSequence = android.widget.CheckBox::class.java.name

	override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo)
	{
		super.onInitializeAccessibilityNodeInfo(info)
		info.isCheckable = true
		info.isChecked = checked
	}

	override fun onDraw(canvas: Canvas)
	{
		super.onDraw(canvas)

		val k = if (isLarge) KNOB_LARGE / KNOB else 1f
		val d = density * k
		val size = KNOB * d
		val cx = width / 2f
		val cy = height / 2f
		val stroke = 1.5f * density
		val radius = (size - stroke) / 2
		val ink = ufgColor(context, R.color.ufg_ink)

		ring.strokeWidth = stroke
		ring.color = if (checked) ink else ufgColor(context, if (isOutside) R.color.ufg_ctl_out else R.color.ufg_ctl)
		canvas.drawCircle(cx, cy, radius, ring)

		if (checked)
		{
			val left = cx - size / 2
			val top = cy - size / 2

			tick.reset()
			tick.moveTo(left + 6.3f * d, top + 11.4f * d)
			tick.lineTo(left + 9.6f * d, top + 14.6f * d)
			tick.lineTo(left + 15.8f * d, top + 7.6f * d)
			tickPaint.strokeWidth = 2f * density
			tickPaint.color = ink
			canvas.drawPath(tick, tickPaint)
		}
	}

	companion object
	{
		private const val KNOB = 22f
		private const val KNOB_LARGE = 32f
	}

}

/**
 * The place mark (DESIGN.md, section 2): where a code is only named or
 * opened, with nothing to tick, a flat filled square of 14 dp in its place's
 * colour, standing in a knob's 22 dp slot so names keep their left edge. The
 * room's dimmest tone for the inside code, daylight for the outside code and
 * its backup. No gradient, glow or outline. Decoration: the words beside it
 * say the same.
 */
class UfgPlaceView @JvmOverloads constructor(
	context: Context,
	attrs: AttributeSet? = null
) : View(context, attrs)
{

	private val side = resources.getDimension(R.dimen.ufg_place)
	private val inside = ufgColor(context, R.color.ufg_place_in)
	private val outside = ufgColor(context, R.color.ufg_place_out)
	private val fill = Paint().apply { color = inside }

	/** The outside code or its backup: daylight. */
	var isOutside: Boolean = false
		set(value)
		{
			field = value
			fill.color = if (value) outside else inside
			invalidate()
		}

	init
	{
		importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
	}

	override fun onDraw(canvas: Canvas)
	{
		super.onDraw(canvas)

		val left = (width - side) / 2f
		val top = (height - side) / 2f

		canvas.drawRect(left, top, left + side, top + side, fill)
	}

}

/**
 * A switch: drawn 44 by 26 at the right of its area (52 by 64). On, it takes
 * the key tone; off, an outline with its knob at the left; unavailable,
 * dashed. Read out as a switch.
 */
class UfgSwitchView @JvmOverloads constructor(
	context: Context,
	attrs: AttributeSet? = null
) : View(context, attrs), Checkable
{

	private val density = resources.displayMetrics.density
	private val body = Paint(Paint.ANTI_ALIAS_FLAG)
	private val knob = Paint(Paint.ANTI_ALIAS_FLAG)
	private val dashes = DashPathEffect(floatArrayOf(4 * density, 3 * density), 0f)
	private val rect = RectF()
	private var checked = false

	override fun isChecked(): Boolean = checked

	override fun setChecked(value: Boolean)
	{
		if (checked != value)
		{
			checked = value
			invalidate()
		}
	}

	override fun toggle()
	{
		isChecked = !checked
	}

	override fun getAccessibilityClassName(): CharSequence = android.widget.Switch::class.java.name

	override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo)
	{
		super.onInitializeAccessibilityNodeInfo(info)
		info.isCheckable = true
		info.isChecked = checked
	}

	override fun onDraw(canvas: Canvas)
	{
		super.onDraw(canvas)

		val d = density
		val w = 44 * d
		val h = 26 * d
		val stroke = 1.5f * d
		val right = width.toFloat()
		val top = (height - h) / 2
		val key = ufgColor(context, R.color.ufg_key)
		val ctl = ufgColor(context, R.color.ufg_ctl)

		rect.set(right - w, top, right, top + h)
		body.pathEffect = if (isEnabled) null else dashes

		if (checked && !isEnabled)
		{
			// Up for Good: on and locked, drawn as every unavailable thing is
			// (DESIGN.md, section 5): a faint quiet fill, a dashed quiet
			// outline, and the knob in quiet at the right, so "on" still reads.
			// A solid quiet fill was almost the key's own tone in dark.
			val quiet = ufgColor(context, R.color.ufg_quiet)

			body.style = Paint.Style.FILL
			body.color = quiet
			body.alpha = LOCKED_FILL_ALPHA
			body.pathEffect = null
			canvas.drawRoundRect(rect, h / 2, h / 2, body)
			rect.inset(stroke / 2, stroke / 2)
			body.style = Paint.Style.STROKE
			body.strokeWidth = stroke
			body.color = quiet
			body.pathEffect = dashes
			canvas.drawRoundRect(rect, rect.height() / 2, rect.height() / 2, body)
			knob.color = quiet
			canvas.drawCircle(right - w + 21.5f * d + 9.5f * d, top + h / 2, 8 * d, knob)
		}
		else if (checked)
		{
			body.style = Paint.Style.FILL
			body.color = key
			canvas.drawRoundRect(rect, h / 2, h / 2, body)
			knob.color = ufgColor(context, R.color.ufg_key_text)
			canvas.drawCircle(right - w + 21.5f * d + 9.5f * d, top + h / 2, 8 * d, knob)
		}
		else
		{
			rect.inset(stroke / 2, stroke / 2)
			body.style = Paint.Style.STROKE
			body.strokeWidth = stroke
			body.color = ctl
			canvas.drawRoundRect(rect, rect.height() / 2, rect.height() / 2, body)
			knob.color = ctl
			canvas.drawCircle(right - w + 3.5f * d + 1.5f * d + 8 * d, top + h / 2, 8 * d, knob)
		}
	}

	companion object
	{

		/** About 18% of quiet: a tint, so the dashed outline carries the shape. */
		private const val LOCKED_FILL_ALPHA = 46

	}

}

/**
 * The row mark (DESIGN.md, section 2): a fine chevron, 7 dp, 1.5 dp stroke,
 * the back key's drawing turned to point right. In the outline colour at the
 * end of a row; beside the door, in the word's own ink.
 */
class UfgMarkDrawable(
	context: Context,
	private val color: Int,
	private val pointsLeft: Boolean = false
) : Drawable()
{

	private val density = context.resources.displayMetrics.density
	private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
		style = Paint.Style.STROKE
		strokeWidth = 1.5f * density
		strokeCap = Paint.Cap.SQUARE
		strokeJoin = Paint.Join.MITER
	}
	private val path = Path()

	override fun getIntrinsicWidth(): Int = (MARK_W * density).roundToInt()

	override fun getIntrinsicHeight(): Int = (MARK_H * density).roundToInt()

	override fun draw(canvas: Canvas)
	{
		val b = bounds
		val arm = 7 * density * 0.7071f
		val cx = b.exactCenterX() + arm / 2 - 0.75f * density
		val cy = b.exactCenterY()

		paint.color = color
		path.reset()

		// The back key's own drawing points left
		if (pointsLeft)
		{
			val lx = b.exactCenterX() - arm / 2 + 0.75f * density

			path.moveTo(lx + arm, cy - arm)
			path.lineTo(lx, cy)
			path.lineTo(lx + arm, cy + arm)
		}
		else
		{
			path.moveTo(cx - arm, cy - arm)
			path.lineTo(cx, cy)
			path.lineTo(cx - arm, cy + arm)
		}

		canvas.drawPath(path, paint)
	}

	override fun setAlpha(alpha: Int)
	{
		paint.alpha = alpha
	}

	override fun setColorFilter(colorFilter: ColorFilter?)
	{
		paint.colorFilter = colorFilter
	}

	@Deprecated("Deprecated in Java")
	override fun getOpacity(): Int = PixelFormat.TRANSLUCENT

	companion object
	{
		private const val MARK_W = 8f
		private const val MARK_H = 12f
	}

}

/* ------------------------------------------------------------------------ */
/* The press shade (0.5.0)                                                   */
/* ------------------------------------------------------------------------ */

/**
 * A row's press shade (DESIGN.md, section 4, "A row pressed"; plan 4E, 9.5,
 * 10.6, 11.6), set as the row's background. It is the one owner of whether
 * the shade shows, from the row's own state: enabled, and pressed or
 * focused. It draws nothing on the row: the row stands inside the 24 dp
 * margin, and the shade reaches 8 dp from the screen's edge, so the nearest
 * [UfgPressHost] among the row's parents, a full-width view inside the
 * scroll, draws it behind the row's words.
 *
 * @param switchArea A part of the row with a tap of its own (an alarm's switch): the shade never covers it.
 */
class UfgPressDrawable(val switchArea: View? = null) : Drawable()
{

	/** Enabled, and pressed or focused. */
	var isLit = false
		private set

	/** Lit by a keyboard's focus: the shade then has an outline (0.5.0, part B). */
	var isFocused = false
		private set

	override fun isStateful(): Boolean = true

	override fun onStateChange(state: IntArray): Boolean
	{
		val focused = (android.R.attr.state_enabled in state) && (android.R.attr.state_focused in state)
		val lit = focused || ((android.R.attr.state_enabled in state) && (android.R.attr.state_pressed in state))

		if ((lit != isLit) || (focused != isFocused))
		{
			isLit = lit
			isFocused = focused
			(callback as? View)?.let { ufgPressHostOf(it)?.invalidate() }
		}

		// Nothing this drawable draws on the row itself changes
		return false
	}

	override fun draw(canvas: Canvas)
	{
		// Drawn by its host ([UfgPressHost]), beyond the row's own bounds
	}

	override fun setAlpha(alpha: Int) {}

	override fun setColorFilter(colorFilter: ColorFilter?) {}

	@Deprecated("Deprecated in Java")
	override fun getOpacity(): Int = PixelFormat.TRANSPARENT

}

/**
 * A row that opens a page (or ticks, or turns on) takes the press shade in
 * place of the platform's ripple, which is radial light from the wrong
 * source (DESIGN.md, section 4).
 *
 * @param switchArea A part of the row with a tap of its own: the shade ends where it starts.
 */
fun ufgPressRow(row: View, switchArea: View? = null)
{
	row.background = UfgPressDrawable(switchArea)

	// The host finds its rows when it is laid out
	row.requestLayout()
}

/** The press host that draws a row's shade: the nearest among its parents, or null. */
fun ufgPressHostOf(row: View): UfgPressHost?
{
	var at = row.parent

	while (at is View)
	{
		(at.getTag(R.id.ufg_tag_press_host) as? UfgPressHost)?.let { return it }
		at = at.parent
	}

	return null
}

/**
 * Draws the press shades of the rows under a full-width view (a column, a
 * pane, a door's leaf or doorway, the notices' panel) behind the rows' words
 * (0.5.0). The view calls [layOut] once laid out, [draw] before drawing its
 * children, and [attached] and [detached] with its own.
 *
 * Each shade is placed in the host's own coordinates when the host is laid
 * out: from 16 dp before the row to 16 dp after it (8 dp from the screen's
 * edge for a row on the 24 dp margin), kept inside the host; the row's
 * height less 8 dp; fully rounded. On an alarm's row it ends where the
 * switch's area starts. Where the switch stands on the row's first line only
 * (at 200%), the shade runs the row's full width below the switch's area.
 *
 * Its tone: the key tone at 12% in light, and the quiet tone at 12% in dark,
 * flat. In dark, where the host stands in a room with a door, has no ground
 * of its own and [samplesShaft], the shade follows the shaft under it:
 * sampled across the row's width at the row's height ([UfgRoomDrawable.shaftAt]),
 * it dims toward the wall's middle tone at 30% where the shaft is strong.
 * The tone is asked again on layout, on scroll and when the room's light
 * changes (its door's state, place or floor end); never while drawing. The
 * paths and shaders are made then too.
 *
 * @param rightInset What of the host's right edge is not its face (a door's crack), in px.
 */
class UfgPressHost(
	private val host: ViewGroup,
	private val samplesShaft: Boolean,
	private val rightInset: () -> Int = { 0 })
{

	private class Shade(val drawable: UfgPressDrawable, val row: View)
	{
		val path = Path()
		val paint = Paint(Paint.ANTI_ALIAS_FLAG)

		/** The shade's box in the host, where it is sampled. */
		val box = RectF()
	}

	private val density = host.resources.displayMetrics.density
	private val night = ufgIsNight(host.context)
	private val flat = ufgColor(host.context, R.color.ufg_press)
	private val onShaft = ufgFade(ufgColor(host.context, R.color.ufg_wall), ON_SHAFT_ALPHA)
	private val focus = Paint(Paint.ANTI_ALIAS_FLAG).apply {
		style = Paint.Style.STROKE
		strokeWidth = host.resources.getDimension(R.dimen.ufg_focus)
		color = ufgColor(host.context, R.color.ufg_ink)
	}
	private val place = Rect()
	private val inRoom = Rect()

	/** An array, so that drawing them allocates nothing. */
	private var shades: Array<Shade> = emptyArray()

	/** The room watched for its light, while attached. */
	private var room: UfgRoomLayout? = null

	/** What the tones were last sampled for. */
	private var toned = ""

	private val lightChanged: () -> Unit = { retone() }
	private val scrolled = ViewTreeObserver.OnScrollChangedListener { retone() }

	fun attached()
	{
		if (!night || !samplesShaft)
		{
			return
		}

		host.viewTreeObserver.addOnScrollChangedListener(scrolled)
		room = roomOf(host)?.also { it.watchLight(lightChanged) }
	}

	fun detached()
	{
		if (!night || !samplesShaft)
		{
			return
		}

		host.viewTreeObserver.removeOnScrollChangedListener(scrolled)
		room?.unwatchLight(lightChanged)
		room = null
	}

	/** Find the rows whose shade this host draws, and place each shade: after the host is laid out. */
	fun layOut()
	{
		val found = mutableListOf<Shade>()

		collect(host, found)
		found.forEach { place(it) }
		shades = found.toTypedArray()
		toned = ""
		retone()
	}

	/** The lit shades, behind the host's children. Allocates nothing. */
	fun draw(canvas: Canvas)
	{
		for (shade in shades)
		{
			if (shade.drawable.isLit && !shade.path.isEmpty)
			{
				canvas.drawPath(shade.path, shade.paint)

				if (shade.drawable.isFocused)
				{
					canvas.drawPath(shade.path, focus)
				}
			}
		}
	}

	fun invalidate()
	{
		host.invalidate()
	}

	/** Every row with a press shade under [group], down to the first host inside it, which draws its own. */
	private fun collect(group: ViewGroup, into: MutableList<Shade>)
	{
		for (i in 0 until group.childCount)
		{
			val child = group.getChildAt(i)

			if (child.visibility != View.VISIBLE)
			{
				continue
			}

			(child.background as? UfgPressDrawable)?.let { into.add(Shade(it, child)) }

			if ((child is ViewGroup) && (child.getTag(R.id.ufg_tag_press_host) == null))
			{
				collect(child, into)
			}
		}
	}

	private fun place(shade: Shade)
	{
		val reach = SHADE_REACH * density
		val inset = SHADE_INSET * density

		place.set(0, 0, shade.row.width, shade.row.height)
		host.offsetDescendantRectToMyCoords(shade.row, place)

		val left = max(0f, place.left - reach)
		var right = min((host.width - rightInset()).toFloat(), place.right + reach)
		val top = place.top + inset
		val bottom = place.bottom - inset
		val switch = shade.drawable.switchArea?.takeIf { (it.visibility == View.VISIBLE) && (it.width > 0) }
		var below = bottom

		shade.path.reset()

		if (switch != null)
		{
			place.set(0, 0, switch.width, switch.height)
			host.offsetDescendantRectToMyCoords(switch, place)

			// The switch's area runs the row's height (64 dp of the row's 80,
			// ending 4 dp above the shade's foot): the shade ends where it
			// starts. Standing on the first line only, with a line or more of
			// the row under it (200%), the shade also runs the row's full
			// width below it
			if ((bottom - place.bottom) < UNDER_SWITCH_LEAST * density)
			{
				right = min(right, place.left.toFloat())
			}
			else
			{
				below = place.bottom.toFloat()

				val radius = min(below - top, bottom - below) / 2
				val first = Path().apply {
					addRoundRect(left, top, min(right, place.left.toFloat()), bottom, radius, radius, Path.Direction.CW)
				}
				val rest = Path().apply { addRoundRect(left, below, right, bottom, radius, radius, Path.Direction.CW) }

				shade.path.op(first, rest, Path.Op.UNION)
			}
		}

		shade.box.set(left, top, right, bottom)

		if ((below == bottom) && (right > left) && (bottom > top))
		{
			val radius = (bottom - top) / 2

			shade.path.addRoundRect(left, top, right, bottom, radius, radius, Path.Direction.CW)
		}
	}

	/**
	 * Each shade's tone: flat, or in dark where the shaft can lie under it,
	 * by the shaft's strength across the row at its height. Only what changed
	 * since the last time is sampled again: the room's light or the host's
	 * place in the room.
	 */
	private fun retone()
	{
		val room = if (night && samplesShaft && (host.background == null)) roomOf(host) else null

		if (room == null)
		{
			if (toned != FLAT)
			{
				toned = FLAT
				shades.forEach { toneFlat(it) }
			}

			return
		}

		inRoom.set(0, 0, host.width, host.height)
		room.offsetDescendantRectToMyCoords(host, inRoom)

		val key = "${room.room.lightVersion}:${inRoom.left}:${inRoom.top}"

		if (key == toned)
		{
			return
		}

		toned = key
		shades.forEach { tone(it, room.room, inRoom.left.toFloat(), inRoom.top.toFloat()) }
		host.invalidate()
	}

	private fun toneFlat(shade: Shade)
	{
		shade.paint.shader = null
		shade.paint.color = flat
	}

	private fun tone(shade: Shade, light: UfgRoomDrawable, dx: Float, dy: Float)
	{
		val box = shade.box
		val y = box.centerY() + dy
		val shares = FloatArray(SAMPLES) { i ->
			min(1f, light.shaftAt(box.left + box.width() * i / (SAMPLES - 1) + dx, y) / ON_SHAFT)
		}

		if (shares.all { it <= 0f } || (box.width() <= 0f))
		{
			toneFlat(shade)
			return
		}

		// Opaque, because a paint's alpha also fades its shader
		shade.paint.color = Color.BLACK
		shade.paint.shader = LinearGradient(box.left, 0f, box.right, 0f,
			IntArray(SAMPLES) { ufgMix(onShaft, flat, shares[it]) }, null, Shader.TileMode.CLAMP)
	}

	private fun roomOf(view: View): UfgRoomLayout?
	{
		var at = view.parent

		while (at is View)
		{
			if (at is UfgRoomLayout)
			{
				return at.takeIf { it.kind == UfgRoomKind.DOOR }
			}

			at = at.parent
		}

		return null
	}

	companion object
	{
		/** How far the shade reaches past each end of its row, and is inset from its top and foot, in dp. */
		private const val SHADE_REACH = 16f
		private const val SHADE_INSET = 4f

		/** The least of the shade under a switch's area, in dp, for the shade to run on below it. */
		private const val UNDER_SWITCH_LEAST = 24f

		/** On the shaft, the wall's middle tone at 30% (DESIGN.md, section 4). */
		private const val ON_SHAFT_ALPHA = 0.3f

		/**
		 * Where the shaft is as strong as this or more, the shade is all the
		 * tone on the shaft: a shut door's shaft (0.74) at its 0.2 stop (0.58),
		 * so that the first alarm row under the main door, as drawn on
		 * main-pressed, is the wall's tone on the shaft, and the code rows,
		 * where the shaft has faded, are the quiet tone off it.
		 */
		private const val ON_SHAFT = 0.74f * 0.58f

		/** How many points across a row the shaft is sampled at. */
		private const val SAMPLES = 9

		private const val FLAT = "flat"
	}

}

/**
 * What stands in front of the room (sheets, the notices panel, the typing
 * prompts): opaque, in the raised tone, flat, square, with a fine lit edge
 * along its top, as if it caught the daylight from the door.
 */
class UfgRaisedDrawable(context: Context) : Drawable()
{

	private val ground = Paint().apply { color = ufgColor(context, R.color.ufg_raised) }
	private val lit = Paint().apply { color = ufgColor(context, R.color.ufg_glass_edge) }
	private val edge = context.resources.getDimension(R.dimen.ufg_lit_edge)

	override fun draw(canvas: Canvas)
	{
		val b = bounds

		canvas.drawRect(b, ground)
		canvas.drawRect(b.left.toFloat(), b.top.toFloat(), b.right.toFloat(), b.top + edge, lit)
	}

	override fun setAlpha(alpha: Int) {}

	override fun setColorFilter(colorFilter: ColorFilter?) {}

	@Deprecated("Deprecated in Java")
	override fun getOpacity(): Int = PixelFormat.OPAQUE

}

/**
 * A page with no door, or outside (run 2): the insets and the bar, set once
 * (plan, sections 10 and 11). The column takes the status bar and any side
 * insets; a bar pinned at the foot takes the bottom inset (and the keyboard's,
 * where asked) as its own padding, and the column's bottom padding is the
 * bar's measured height, so the last row scrolls clear. With no bar the
 * column takes the bottom inset itself.
 */
fun ufgPageScreen(root: View, column: View, bar: View? = null, withKeyboard: Boolean = false)
{
	val margin = root.resources.getDimensionPixelSize(R.dimen.ufg_margin)

	ufgInsets(root, withKeyboard) { insets ->
		val (left, right) = insets.sides(margin)

		ufgKeepGestures(column, insets)
		ufgPadBy(column, PAD_INSETS, left = left, top = insets.top, right = right,
			bottom = if (bar == null) insets.bottom else 0)
		bar?.let { ufgPadBy(it, PAD_INSETS, left = left, right = right, bottom = insets.bottom) }
	}

	bar?.addOnLayoutChangeListener { _, _, top, _, bottom, _, oldTop, _, oldBottom ->
		if ((bottom - top) != (oldBottom - oldTop))
		{
			// Not from inside the layout pass that reported it
			bar.post { ufgPadBy(column, PAD_BAR, bottom = bar.height) }
		}
	}

	if (withKeyboard)
	{
		(column.parent as? View)?.let { above -> (above as? ScrollView) ?: above.parent as? ScrollView }
			?.let { UfgFieldKeeper(it, column, bar) }
	}
}

/**
 * A page with no door (DESIGN.md, section 2): its room stands still behind
 * the scrolling column, and a bar pinned at its foot shows the wall's own foot
 * until it stands in front ([ufgBarFront]).
 */
fun ufgSidePage(room: UfgRoomLayout, column: View, bar: View? = null, withKeyboard: Boolean = false)
{
	ufgPageScreen(room, column, bar, withKeyboard)
	bar?.let { ufgBarFront(room, it, false) }
}

/**
 * A pinned bar on a page with no door: on the wall's own foot, or (a page
 * while locked) raised in front of the room, with a lit top edge and its
 * padding a little tighter, as drawn.
 *
 * @param footDp The bar's padding below its keys while on the wall.
 */
fun ufgBarFront(room: UfgRoomLayout, bar: View, front: Boolean, footDp: Int = 24)
{
	val density = bar.resources.displayMetrics.density
	val inner = (bar as? ViewGroup)?.getChildAt(0) ?: bar

	bar.background = if (front) UfgRaisedDrawable(bar.context) else UfgRoomSliceDrawable(room, bar)
	ufgPadBy(inner, PAD_LAYOUT, top = ((if (front) 12 else 16) * density).roundToInt(),
		bottom = ((if (front) 20 else footDp) * density).roundToInt())
}

/**
 * The back key at the top of a page: the row mark's drawing turned to point
 * left, in the words' own colour, 12 dp before them. It closes the page.
 *
 * @param namesPage Its words name the page it returns to, and are spoken as
 *                  "Back to" it (0.5.0, part B); if not, they stand as they are.
 */
fun ufgBackKey(activity: android.app.Activity, id: Int, namesPage: Boolean = true)
{
	activity.findViewById<TextView>(id).apply {
		if (namesPage)
		{
			contentDescription = activity.getString(R.string.ufg_back_to, text)
		}

		setCompoundDrawablesRelativeWithIntrinsicBounds(
			UfgMarkDrawable(context, currentTextColor, pointsLeft = true), null, null, null)
		compoundDrawablePadding = resources.getDimensionPixelSize(R.dimen.ufg_s8)
		setOnClickListener { activity.finish() }
	}
}

/**
 * A pinned bar's ground on a page whose room does not scroll: the room itself,
 * drawn where the bar stands, so the two meet without a seam (DESIGN.md,
 * section 2) and what scrolls under the bar is hidden.
 */
class UfgRoomSliceDrawable(private val room: UfgRoomLayout, private val target: View) : Drawable()
{

	override fun draw(canvas: Canvas)
	{
		var x = 0f
		var y = 0f
		var view: View = target

		while (view !== room)
		{
			val parent = view.parent as? View ?: return

			x += view.left - parent.scrollX
			y += view.top - parent.scrollY
			view = parent
		}

		canvas.save()
		canvas.translate(-x, -y)
		room.room.draw(canvas)
		canvas.restore()
	}

	override fun setAlpha(alpha: Int) {}

	override fun setColorFilter(colorFilter: ColorFilter?) {}

	@Deprecated("Deprecated in Java")
	override fun getOpacity(): Int = PixelFormat.OPAQUE

}

/**
 * A soft shadow under a square thing (a pane, a printed sheet), as CSS draws
 * box-shadow: offset, blurred, spread, and only outside the thing itself, so
 * it never shows through glass. It is drawn with gradients made once for the
 * size, four edges and four corners, with no soft layer and no mask filter.
 */
class UfgShadow(context: Context)
{

	private val density = context.resources.displayMetrics.density
	private val edges = Array(4) { Paint() }
	private val corners = Array(4) { Paint(Paint.ANTI_ALIAS_FLAG) }
	private val inner = RectF()
	private var reach = 0f
	private var made = ""
	private var color = 0

	/**
	 * @param dx, dy, blur, spread As in CSS box-shadow, in dp.
	 */
	fun prepare(w: Int, h: Int, dx: Float, dy: Float, blur: Float, spread: Float, color: Int)
	{
		val key = "$w:$h:$dx:$dy:$blur:$spread:$color"

		if (key == made)
		{
			return
		}

		made = key
		this.color = color

		// The shadow's own box, and the band either side of its edge where
		// the blur fades it: from its full tone inside to nothing outside
		val b = blur * density / 2
		val l = (dx - spread) * density
		val t = (dy - spread) * density
		val r = w + (dx + spread) * density
		val bottom = h + (dy + spread) * density

		reach = 2 * b
		inner.set(l + b, t + b, r - b, bottom - b)

		if (inner.width() < 0)
		{
			inner.left = (l + r) / 2
			inner.right = inner.left
		}

		if (inner.height() < 0)
		{
			inner.top = (t + bottom) / 2
			inner.bottom = inner.top
		}

		val colors = intArrayOf(color, ufgFade(color, 0.84f), ufgFade(color, 0.5f), ufgFade(color, 0.16f), ufgFade(color, 0f))
		val stops = floatArrayOf(0f, 0.25f, 0.5f, 0.75f, 1f)

		edges[0].shader = LinearGradient(0f, inner.top, 0f, inner.top - reach, colors, stops, Shader.TileMode.CLAMP)
		edges[1].shader = LinearGradient(inner.right, 0f, inner.right + reach, 0f, colors, stops, Shader.TileMode.CLAMP)
		edges[2].shader = LinearGradient(0f, inner.bottom, 0f, inner.bottom + reach, colors, stops, Shader.TileMode.CLAMP)
		edges[3].shader = LinearGradient(inner.left, 0f, inner.left - reach, 0f, colors, stops, Shader.TileMode.CLAMP)

		val points = listOf(inner.left to inner.top, inner.right to inner.top, inner.right to inner.bottom,
			inner.left to inner.bottom)

		points.forEachIndexed { i, (x, y) ->
			corners[i].shader = if (reach > 0) RadialGradient(x, y, reach, colors, stops, Shader.TileMode.CLAMP) else null
		}
	}

	/** Draw it around a thing of this size, at the canvas's origin, never over it. */
	fun draw(canvas: Canvas, w: Int, h: Int)
	{
		if (made.isEmpty() || (reach <= 0))
		{
			return
		}

		val save = canvas.save()

		if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
		{
			canvas.clipOutRect(0, 0, w, h)
		}
		else
		{
			@Suppress("DEPRECATION")
			canvas.clipRect(0f, 0f, w.toFloat(), h.toFloat(), android.graphics.Region.Op.DIFFERENCE)
		}

		val i = inner

		// Under the thing itself the shadow is whole; only what shows past it is drawn
		fill.color = color
		canvas.drawRect(i.left, i.top, i.right, i.bottom, fill)
		canvas.drawRect(i.left, i.top - reach, i.right, i.top, edges[0])
		canvas.drawRect(i.right, i.top, i.right + reach, i.bottom, edges[1])
		canvas.drawRect(i.left, i.bottom, i.right, i.bottom + reach, edges[2])
		canvas.drawRect(i.left - reach, i.top, i.left, i.bottom, edges[3])
		canvas.drawRect(i.left - reach, i.top - reach, i.left, i.top, corners[0])
		canvas.drawRect(i.right, i.top - reach, i.right + reach, i.top, corners[1])
		canvas.drawRect(i.right, i.bottom, i.right + reach, i.bottom + reach, corners[2])
		canvas.drawRect(i.left - reach, i.bottom, i.left, i.bottom + reach, corners[3])
		canvas.restoreToCount(save)
	}

	private val fill = Paint()

}

/**
 * A pane of glass (DESIGN.md, section 2): a place, so square. Translucent, so
 * the wall and the daylight on it show through; a fine bright edge on its lit
 * sides (top and left); a restrained soft shadow on the other two, away from
 * the light, which falls outside the pane (what holds a pane does not clip
 * its children). Its glass can be denser, under words centred on it; on the
 * scanner it holds an answer (the morning outside, or the room's lit tone) or
 * the camera. A printed sheet is drawn by the same class: paper, its own
 * smaller shadow, no edges.
 */
class UfgPaneLayout @JvmOverloads constructor(
	context: Context,
	attrs: AttributeSet? = null
) : LinearLayout(context, attrs)
{

	private val density = resources.displayMetrics.density
	private val night = ufgIsNight(context)

	/** The glass, by kind (PANE_*). */
	var fill: Int = FILL_GLASS
		set(value)
		{
			if (field != value)
			{
				field = value

				if ((width > 0) && (height > 0))
				{
					makeFill(width.toFloat(), height.toFloat())
				}

				invalidate()
			}
		}

	private val glass = Paint()
	private val sheen = Paint()
	private val edgeLit = Paint().apply { color = ufgColor(context, R.color.ufg_glass_edge) }
	private val edgeSoft = Paint().apply { color = ufgColor(context, R.color.ufg_pane_inner_light) }
	private val edgeDim = Paint().apply { color = ufgColor(context, R.color.ufg_glass_dim) }
	private val shadow = UfgShadow(context)

	/** The press shades of the rows on the pane, drawn on its glass, flat (0.5.0). */
	private val press = UfgPressHost(this, samplesShaft = false)

	init
	{
		val a = context.obtainStyledAttributes(attrs, R.styleable.UfgPaneLayout)

		fill = a.getInt(R.styleable.UfgPaneLayout_ufgPaneFill, FILL_GLASS)
		a.recycle()
		orientation = VERTICAL
		setWillNotDraw(false)
		setTag(R.id.ufg_tag_press_host, press)
	}

	override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int)
	{
		super.onLayout(changed, l, t, r, b)
		press.layOut()
	}

	override fun dispatchDraw(canvas: Canvas)
	{
		press.draw(canvas)
		super.dispatchDraw(canvas)
	}

	private fun px(value: Float): Float = value * density

	override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int)
	{
		super.onSizeChanged(w, h, oldw, oldh)
		makeFill(w.toFloat(), h.toFloat())

		// CSS: 4px 8px 16px -8px in light, 8px 12px 28px -8px in dark; a sheet 3px 4px 10px -2px
		when
		{
			fill == FILL_PAPER -> shadow.prepare(w, h, 3f, 4f, 10f, -2f, ufgColor(context, R.color.ufg_shade))
			night -> shadow.prepare(w, h, 8f, 12f, 28f, -8f, ufgColor(context, R.color.ufg_shade))
			else -> shadow.prepare(w, h, 4f, 8f, 16f, -8f, ufgColor(context, R.color.ufg_pane_shade))
		}
	}

	/** The glass, by kind: shaders made here, never while drawing. */
	private fun makeFill(w: Float, h: Float)
	{
		val c = context
		val sun = ufgColor(c, R.color.ufg_sun)
		val skyHi = ufgColor(c, R.color.ufg_sky_hi)
		val skyLo = ufgColor(c, R.color.ufg_sky_lo)
		val near = ufgColor(c, R.color.ufg_near)
		val lit = ufgColor(c, R.color.ufg_glass_lit)

		// From the lit corner (the upper left) down and to the right, as CSS draws a 135 degree gradient
		fun fromLitCorner(colors: IntArray, stops: FloatArray): Shader
		{
			val half = (w + h) * 0.7071f / 2

			return LinearGradient(w / 2 - half * 0.7071f, h / 2 - half * 0.7071f, w / 2 + half * 0.7071f,
				h / 2 + half * 0.7071f, colors, stops, Shader.TileMode.CLAMP)
		}

		sheen.shader = null
		glass.shader = null

		// Opaque, because a paint's alpha also fades its shader: a fill drawn by a
		// shader carries its own alpha in the shader's colours
		glass.color = Color.BLACK

		when (fill)
		{
			FILL_DENSE ->
			{
				glass.color = ufgColor(c, R.color.ufg_glass_dense)
				sheen.shader = fromLitCorner(intArrayOf(lit, ufgFade(lit, 0f)), floatArrayOf(0f, 0.55f))
			}

			FILL_OUTDOOR ->
			{
				glass.shader = if (night)
					LinearGradient(0f, 0f, 0f, h, intArrayOf(skyHi, skyLo, skyLo), floatArrayOf(0f, 0.6f, 1f), Shader.TileMode.CLAMP)
				else
					LinearGradient(0f, 0f, 0f, h, intArrayOf(skyHi, skyLo, ufgMix(skyLo, sun, 0.3f), sun),
						floatArrayOf(0f, 0.5f, 0.88f, 1f), Shader.TileMode.CLAMP)

				// In dark the daylight at its source is a band at the foot
				if (night)
				{
					sheen.shader = LinearGradient(0f, h, 0f, h - px(16f), intArrayOf(sun, ufgFade(sun, 0.5f), ufgFade(sun, 0f)),
						floatArrayOf(0f, 0.25f, 1f), Shader.TileMode.CLAMP)
				}
			}

			FILL_INDOOR ->
			{
				val toward = ufgColor(c, if (night) R.color.ufg_wall else R.color.ufg_page_hi)
				val half = (w * 0.5f + h * 0.866f) / 2

				// As CSS draws a 150 degree gradient: palest at the upper left, toward the doorway
				glass.shader = LinearGradient(w / 2 - 0.5f * half, h / 2 - 0.866f * half, w / 2 + 0.5f * half,
					h / 2 + 0.866f * half, near, ufgMix(near, toward, 0.6f), Shader.TileMode.CLAMP)
			}

			FILL_CAMERA -> glass.color = ufgColor(c, R.color.ufg_camera_ground)

			FILL_PAPER -> glass.color = ufgColor(c, R.color.ufg_paper)

			else -> glass.shader = fromLitCorner(intArrayOf(lit, ufgColor(c, R.color.ufg_glass)), floatArrayOf(0f, 0.55f))
		}
	}

	override fun draw(canvas: Canvas)
	{
		shadow.draw(canvas, width, height)
		super.draw(canvas)
	}

	override fun onDraw(canvas: Canvas)
	{
		val w = width.toFloat()
		val h = height.toFloat()

		canvas.drawRect(0f, 0f, w, h, glass)

		if (sheen.shader != null)
		{
			canvas.drawRect(0f, 0f, w, h, sheen)
		}

		// A fine bright edge on the lit sides; in light, a softer band inside it
		if ((fill != FILL_PAPER) && (fill != FILL_CAMERA))
		{
			val edge = resources.getDimension(R.dimen.ufg_lit_edge)
			val dim = px(1f)

			if (!night)
			{
				canvas.drawRect(0f, 0f, w, px(3f), edgeSoft)
				canvas.drawRect(0f, px(3f), px(3f), h, edgeSoft)
			}

			canvas.drawRect(0f, 0f, w, edge, edgeLit)
			canvas.drawRect(0f, edge, edge, h, edgeLit)
			canvas.drawRect(edge, h - dim, w, h, edgeDim)
			canvas.drawRect(w - dim, edge, w, h - dim, edgeDim)
		}

		super.onDraw(canvas)
	}

	companion object
	{
		const val FILL_GLASS = 0
		const val FILL_DENSE = 1
		const val FILL_OUTDOOR = 2
		const val FILL_INDOOR = 3
		const val FILL_CAMERA = 4
		const val FILL_PAPER = 5
	}

}

/**
 * A chosen pill's tick (DESIGN.md, section 5): a small check in the key's own
 * text colour, before its words. Flat.
 *
 * @param shift How far across from its bounds it is drawn, in pixels.
 */
class UfgTickDrawable(
	context: Context,
	private val color: Int,
	private val shift: () -> Float = { 0f }
) : Drawable()
{

	private val density = context.resources.displayMetrics.density
	private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
		style = Paint.Style.STROKE
		strokeWidth = 2f * density
		strokeCap = Paint.Cap.SQUARE
		strokeJoin = Paint.Join.MITER
	}
	private val path = Path()

	override fun getIntrinsicWidth(): Int = (TICK_W * density).roundToInt()

	override fun getIntrinsicHeight(): Int = (TICK_H * density).roundToInt()

	override fun draw(canvas: Canvas)
	{
		val b = bounds
		val d = density
		val left = b.left + shift()

		paint.color = color
		path.reset()
		path.moveTo(left + 1f * d, b.top + 6.5f * d)
		path.lineTo(left + 3.8f * d, b.top + 9.5f * d)
		path.lineTo(left + 8.5f * d, b.top + 2.5f * d)
		canvas.drawPath(path, paint)
	}

	override fun setAlpha(alpha: Int)
	{
		paint.alpha = alpha
	}

	override fun setColorFilter(colorFilter: ColorFilter?)
	{
		paint.colorFilter = colorFilter
	}

	@Deprecated("Deprecated in Java")
	override fun getOpacity(): Int = PixelFormat.TRANSLUCENT

	companion object
	{
		private const val TICK_W = 10f
		private const val TICK_H = 12f
	}

}

/**
 * Mark one of a set of pills as the chosen one (DESIGN.md, section 5): filled
 * in the key tone, a tick just before its words. Read out as selected.
 */
fun ufgChoose(pill: TextView, chosen: Boolean)
{
	pill.isSelected = chosen
	pill.setCompoundDrawablesRelativeWithIntrinsicBounds(
		if (chosen) UfgTickDrawable(pill.context, ufgColor(pill.context, R.color.ufg_key_text)) { tickShift(pill) }
		else null, null, null, null)
	pill.compoundDrawablePadding = pill.resources.getDimensionPixelSize(R.dimen.ufg_s8)
}

/**
 * The words of a pill stand centred in the room after its tick, and the tick
 * would stand at the pill's start, apart from them: moved in by half the room
 * the words leave, it stands just before them, and the two are centred
 * together.
 */
private fun tickShift(pill: TextView): Float
{
	val layout = pill.layout ?: return 0f
	val words = (0 until layout.lineCount).maxOfOrNull { layout.getLineWidth(it) } ?: return 0f
	val room = pill.width - pill.compoundPaddingLeft - pill.compoundPaddingRight
	val shift = max(0f, (room - words) / 2)

	return if (pill.layoutDirection == View.LAYOUT_DIRECTION_RTL) -shift else shift
}

/**
 * The camera's four corners to aim by (DESIGN.md, section 8): 24 dp strokes,
 * 3 dp thick, at the corners of a 156 dp square in the middle of the
 * camera's square. Nothing else is drawn over the camera's picture.
 */
class UfgAimView @JvmOverloads constructor(
	context: Context,
	attrs: AttributeSet? = null
) : View(context, attrs)
{

	private val density = resources.displayMetrics.density
	private val paint = Paint().apply { color = ufgColor(context, R.color.ufg_aim) }

	/** A dark edge under each pale stroke, so that the corners read over white paper too (0.4.0, part B). */
	private val edge = Paint().apply { color = ufgColor(context, R.color.ufg_aim_edge) }

	init
	{
		importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
	}

	override fun onDraw(canvas: Canvas)
	{
		val side = SIDE * density
		val l = (width - side) / 2
		val top = (height - side) / 2

		// The dark edge first, a little wider all round; the pale strokes on it
		drawCorners(canvas, l, top, side, EDGE * density, edge)
		drawCorners(canvas, l, top, side, 0f, paint)
	}

	/** The four corners, each two strokes meeting at the corner, grown by [grow] on every side. */
	private fun drawCorners(canvas: Canvas, l: Float, top: Float, side: Float, grow: Float, with: Paint)
	{
		val arm = ARM * density + grow
		val t = THICK * density + 2 * grow
		val left = l - grow
		val up = top - grow
		val r = l + side + grow
		val b = top + side + grow

		canvas.drawRect(left, up, left + arm + grow, up + t, with)
		canvas.drawRect(left, up, left + t, up + arm + grow, with)
		canvas.drawRect(r - arm - grow, up, r, up + t, with)
		canvas.drawRect(r - t, up, r, up + arm + grow, with)
		canvas.drawRect(left, b - t, left + arm + grow, b, with)
		canvas.drawRect(left, b - arm - grow, left + t, b, with)
		canvas.drawRect(r - arm - grow, b - t, r, b, with)
		canvas.drawRect(r - t, b - arm - grow, r, b, with)
	}

	companion object
	{
		private const val SIDE = 156f
		private const val ARM = 24f
		private const val THICK = 3f

		/** How far the dark edge reaches past each pale stroke, in dp. */
		private const val EDGE = 1.5f
	}

}

/**
 * The doorway we came through, seen from outside on the morning list
 * (design/mockups/outdoors.html; DESIGN.md, section 2): the dim room within,
 * dimmest under the lintel; the wall's thickness as a 6 dp reveal on each
 * side, lit by the horizon most toward the ground and most on the right; the
 * room's own floor, 48 dp, and the daylight falling in across the threshold,
 * narrowing as it goes in. No outline. Every shader is made when the size is
 * known, never while drawing.
 */
class UfgDoorwayView @JvmOverloads constructor(
	context: Context,
	attrs: AttributeSet? = null
) : View(context, attrs)
{

	private val density = resources.displayMetrics.density
	private val night = ufgIsNight(context)

	private val base = Paint()
	private val left = Paint()
	private val right = Paint()
	private val shade = Paint()
	private val floor = Paint()
	private val light = Paint(Paint.ANTI_ALIAS_FLAG)
	private val threshold = Path()

	init
	{
		importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
	}

	override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int)
	{
		super.onSizeChanged(w, h, oldw, oldh)

		val far = ufgColor(context, R.color.ufg_far)
		val wall = ufgColor(context, R.color.ufg_wall)
		val edge = ufgColor(context, R.color.ufg_edge)
		val sun = ufgColor(context, R.color.ufg_sun)
		val day = ufgColor(context, R.color.ufg_day)
		val hf = h.toFloat()
		val reveal = REVEAL * density
		val floorTop = hf - FLOOR * density

		base.shader = LinearGradient(0f, 0f, 0f, hf, intArrayOf(far, far, wall), floatArrayOf(0f, 0.2f, 0.76f),
			Shader.TileMode.CLAMP)
		left.shader = LinearGradient(0f, 0f, 0f, hf,
			intArrayOf(ufgMix(edge, far, 0.26f), ufgMix(edge, far, 0.56f), ufgMix(sun, edge, 0.7f)),
			floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
		right.shader = LinearGradient(0f, 0f, 0f, hf,
			intArrayOf(ufgMix(edge, far, 0.4f), ufgMix(edge, far, 0.78f), sun),
			floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
		shade.shader = LinearGradient(0f, 0f, 0f, hf * 0.44f, ufgColor(context, R.color.ufg_shade),
			Color.TRANSPARENT, Shader.TileMode.CLAMP)

		if (night)
		{
			floor.shader = null
			floor.color = ufgColor(context, R.color.ufg_floor)
		}
		else
		{
			floor.shader = LinearGradient(0f, floorTop, 0f, hf, ufgColor(context, R.color.ufg_floor),
				ufgColor(context, R.color.ufg_floor_hi), Shader.TileMode.CLAMP)
		}

		light.shader = LinearGradient(0f, hf, 0f, floorTop,
			intArrayOf(if (night) ufgMix(sun, day, 0.8f) else sun, ufgFade(day, if (night) 0.7f else 0.8f), ufgFade(day, 0f)),
			floatArrayOf(0f, 0.3f, 1f), Shader.TileMode.CLAMP)

		// The daylight across the threshold, narrowing into the room
		val inner = w - 2 * reveal

		threshold.reset()
		threshold.moveTo(reveal, hf)
		threshold.lineTo(reveal + inner, hf)
		threshold.lineTo(reveal + inner * 0.82f, floorTop)
		threshold.lineTo(reveal + inner * 0.22f, floorTop)
		threshold.close()
	}

	override fun onDraw(canvas: Canvas)
	{
		val w = width.toFloat()
		val h = height.toFloat()
		val reveal = REVEAL * density

		canvas.drawRect(0f, 0f, w, h, base)
		canvas.drawRect(0f, 0f, reveal, h, left)
		canvas.drawRect(w - reveal, 0f, w, h, right)
		canvas.drawRect(0f, 0f, w, h * 0.44f, shade)
		canvas.drawRect(reveal, h - FLOOR * density, w - reveal, h, floor)
		canvas.drawPath(threshold, light)
	}

	companion object
	{
		private const val REVEAL = 6f
		private const val FLOOR = 48f
	}

}
