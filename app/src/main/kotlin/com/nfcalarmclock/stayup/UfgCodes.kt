/*
 * Up for Good: pairing codes, and making one to print.
 * Added in 2026 to a fork of NFC Alarm Clock. GPL-3.0-or-later.
 */
package com.nfcalarmclock.stayup

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.Bundle
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.print.PageRange
import android.print.PrintAttributes
import android.print.PrintDocumentAdapter
import android.print.PrintDocumentInfo
import android.print.pdf.PrintedPdfDocument
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.core.content.res.ResourcesCompat
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.common.BitMatrix
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import com.nfcalarmclock.R
import java.io.FileOutputStream

object UfgCodes
{

	/**
	 * Pair what was scanned as the code of a slot.
	 *
	 * A code made in the app brings its own description (its subtitle) and
	 * its text is kept, so that the same code can be printed again. Of any
	 * other code only the hash is kept.
	 *
	 * @return null if it was paired, or the message saying why not.
	 */
	fun pair(context: Context, slot: StayUpSlot, hash: String, text: String): Int?
	{
		val store = StayUpStore(context)
		val config = store.config

		if (hash.isEmpty())
		{
			return R.string.ufg_scan_test_none
		}

		if (store.window.isOpen || StayUp.isRinging)
		{
			return R.string.ufg_setup_locked
		}

		// Each code has to be a different one
		if (StayUpSlot.entries.any { (it != slot) && (config.hash(it) == hash) })
		{
			return R.string.ufg_setup_same_code
		}

		val subtitle = StayUpLogic.subtitleOf(text)

		// A sheet made as one code is not taken as another: printing it again
		// from here would give a different code
		if ((subtitle != null) && (StayUpLogic.madeFor(text) != slot))
		{
			return R.string.ufg_code_wrong_kind
		}

		// Scanning the code that is already here keeps its description
		val label = if ((config.hash(slot) == hash) && config.label(slot).isNotEmpty()) config.label(slot)
			else subtitle ?: ""

		store.config = config.with(slot,
			hash = hash,
			label = label,
			text = if (subtitle != null) text else "")

		if ((slot == StayUpSlot.INSIDE) && (config.hash(slot) != hash))
		{
			store.insidePairedAt = System.currentTimeMillis()
		}

		if (store.draft(slot) == text)
		{
			store.setDraft(slot, "")
		}

		return null
	}

	/**
	 * Take a code out of a slot. The outside code can only be replaced.
	 */
	fun remove(context: Context, slot: StayUpSlot): Boolean
	{
		val store = StayUpStore(context)

		if ((slot == StayUpSlot.OUTSIDE) || store.window.isOpen || StayUp.isRinging)
		{
			return false
		}

		store.config = store.config.with(slot, "", "", "")
		return true
	}

	/**
	 * The squares of a QR code holding a text, with no margin.
	 */
	fun matrix(text: String): BitMatrix?
	{
		return try
		{
			QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0, mapOf(
				EncodeHintType.CHARACTER_SET to "UTF-8",
				EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M,
				EncodeHintType.MARGIN to 0))
		}
		catch (_: Exception)
		{
			null
		}
	}

	/**
	 * A QR code as a picture for the screen, about so many pixels across.
	 */
	fun bitmap(text: String, pixels: Int): Bitmap?
	{
		val matrix = matrix(text) ?: return null
		val n = matrix.width
		val small = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888)

		for (y in 0 until n)
		{
			for (x in 0 until n)
			{
				small.setPixel(x, y, if (matrix.get(x, y)) 0xFF16181D.toInt() else Color.WHITE)
			}
		}

		val scale = maxOf(1, pixels / n)

		return Bitmap.createScaledBitmap(small, n * scale, n * scale, false)
	}

}

/**
 * Prints one sheet: the code at the size asked for, the subtitle beneath it,
 * and a small line saying what the code is.
 *
 * A PDF page is measured in points, 72 to the inch, so a code drawn so many
 * points wide comes out that wide on paper as long as the printer prints at
 * actual size.
 */
class UfgCodePrintAdapter(
	private val context: Context,
	private val text: String,
	private val subtitle: String,
	private val kind: String,
	private val centimetres: Int
) : PrintDocumentAdapter()
{

	private var attributes: PrintAttributes? = null

	override fun onLayout(
		oldAttributes: PrintAttributes?,
		newAttributes: PrintAttributes,
		cancellationSignal: CancellationSignal?,
		callback: LayoutResultCallback,
		extras: Bundle?)
	{
		if (cancellationSignal?.isCanceled == true)
		{
			callback.onLayoutCancelled()
			return
		}

		attributes = newAttributes

		val info = PrintDocumentInfo.Builder("up-for-good-code.pdf")
			.setContentType(PrintDocumentInfo.CONTENT_TYPE_DOCUMENT)
			.setPageCount(1)
			.build()

		callback.onLayoutFinished(info, newAttributes != oldAttributes)
	}

	/**
	 * The page is made afresh on every call: the system may ask for it more
	 * than once after one layout, and nothing is left open between calls.
	 */
	override fun onWrite(
		pages: Array<out PageRange>?,
		destination: ParcelFileDescriptor,
		cancellationSignal: CancellationSignal?,
		callback: WriteResultCallback)
	{
		val attributes = attributes
		val matrix = UfgCodes.matrix(text)

		if ((attributes == null) || (matrix == null))
		{
			callback.onWriteFailed(null)
			return
		}

		if (cancellationSignal?.isCanceled == true)
		{
			callback.onWriteCancelled()
			return
		}

		val document = PrintedPdfDocument(context, attributes)
		var open: android.graphics.pdf.PdfDocument.Page? = null

		try
		{
			val page = document.startPage(0)

			open = page
			draw(page.canvas, page.info.contentRect.width().toFloat(),
				page.info.contentRect.height().toFloat(), matrix,
				page.info.pageHeight.toFloat(), page.info.contentRect.top.toFloat())
			document.finishPage(page)
			open = null

			FileOutputStream(destination.fileDescriptor).use { document.writeTo(it) }

			if (cancellationSignal?.isCanceled == true)
			{
				callback.onWriteCancelled()
			}
			else
			{
				callback.onWriteFinished(arrayOf(PageRange.ALL_PAGES))
			}
		}
		catch (e: Exception)
		{
			callback.onWriteFailed(e.toString())
		}
		finally
		{
			// A document cannot be closed with a page still open
			try
			{
				open?.let { document.finishPage(it) }
				document.close()
			}
			catch (_: Exception)
			{
			}
		}
	}

	/**
	 * Draw the sheet. The canvas of a printed page starts at the corner of
	 * the part of the paper that can be printed on.
	 */
	private fun draw(canvas: Canvas, width: Float, height: Float, matrix: BitMatrix,
		sheetHeight: Float, marginTop: Float)
	{
		val n = matrix.width
		val edge = 36f
		val wanted = centimetres * 72f / 2.54f

		// The words first, since the code has to leave room for them
		val face = ResourcesCompat.getFont(context, R.font.ufg_sans)
		val words = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
			color = Color.BLACK
			textSize = 15f
			typeface = face
			isFakeBoldText = true
		}
		val wide = maxOf(72f, minOf(width - 36f, maxOf(wanted, 220f))).toInt()
		val layout = StaticLayout.Builder.obtain(subtitle, 0, subtitle.length, words, wide)
			.setAlignment(Layout.Alignment.ALIGN_CENTER)
			.build()

		// Leave room beside the code for the white edge a scanner needs, and
		// beneath it for that edge, the subtitle and the small line. On small
		// paper the code comes out smaller than asked for; the preview shows it
		val quiet = QUIET_MODULES * (wanted / n)
		val size = maxOf(36f, minOf(wanted, width - 2 * quiet, height - edge - quiet - layout.height - 40f))
		val module = size / n

		// The code, the subtitle and the small line sit in the middle of the
		// sheet as one block. The middle is that of the paper, which is not
		// that of the part that can be printed on when a printer's top and
		// bottom margins differ. The block is never nearer the top than the
		// edge, and is kept on the page where it fits
		val block = size + QUIET_MODULES * module + 6f + layout.height + 20f
		val middle = (sheetHeight - block) / 2f - marginTop
		val top = maxOf(edge, minOf(middle, height - block))
		val left = (width - size) / 2f
		val ink = Paint().apply { color = Color.BLACK; style = Paint.Style.FILL; isAntiAlias = false }

		for (y in 0 until n)
		{
			var x = 0

			// One rectangle for each run of black squares
			while (x < n)
			{
				if (!matrix.get(x, y))
				{
					x++
					continue
				}

				val start = x

				while ((x < n) && matrix.get(x, y))
				{
					x++
				}

				canvas.drawRect(left + start * module, top + y * module,
					left + x * module, top + (y + 1) * module + 0.05f, ink)
			}
		}

		val wordsTop = top + size + QUIET_MODULES * module + 6f

		canvas.save()
		canvas.translate((width - wide) / 2f, wordsTop)
		layout.draw(canvas)
		canvas.restore()

		val small = Paint(Paint.ANTI_ALIAS_FLAG).apply {
			color = 0xFF5A5F6B.toInt()
			textSize = 9f
			typeface = face
			textAlign = Paint.Align.CENTER
		}

		canvas.drawText(kind, width / 2f, wordsTop + layout.height + 16f, small)
	}

	companion object
	{
		/** The white edge a QR code needs, in squares. */
		private const val QUIET_MODULES = 4
	}

}
