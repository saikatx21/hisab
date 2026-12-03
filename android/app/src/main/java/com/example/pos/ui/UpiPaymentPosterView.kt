package com.example.pos.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.View
import androidx.core.content.res.ResourcesCompat
import com.example.pos.R
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter

/** Draws the supplied payment poster with a fresh amount-bound UPI QR. */
class UpiPaymentPosterView @JvmOverloads constructor(
    context: Context,
    private val paymentUri: String,
    private val vpa: String,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    private val poster = BitmapFactory.decodeResource(resources, R.drawable.upi_payment_poster)
    private val qr = makeQr(paymentUri)
    private val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { isFilterBitmap = false }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textAlign = Paint.Align.CENTER
        typeface = ResourcesCompat.getFont(context, R.font.navi_body_demibold) ?: Typeface.DEFAULT_BOLD
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val density = resources.displayMetrics.density
        val desiredWidth = (340 * density).toInt()
        val widthLimit = when (MeasureSpec.getMode(widthMeasureSpec)) {
            MeasureSpec.UNSPECIFIED -> desiredWidth
            else -> minOf(desiredWidth, MeasureSpec.getSize(widthMeasureSpec))
        }
        val heightLimit = when (MeasureSpec.getMode(heightMeasureSpec)) {
            MeasureSpec.UNSPECIFIED -> Int.MAX_VALUE
            else -> MeasureSpec.getSize(heightMeasureSpec)
        }
        val width = minOf(widthLimit, (heightLimit * 1086f / 1448f).toInt())
        val height = (width * 1448f / 1086f).toInt()
        setMeasuredDimension(width, height)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val scale = minOf(width / 1086f, height / 1448f)
        val left = (width - 1086f * scale) / 2f
        val top = (height - 1448f * scale) / 2f
        canvas.save()
        canvas.translate(left, top)
        canvas.scale(scale, scale)
        canvas.drawBitmap(poster, null, RectF(0f, 0f, 1086f, 1448f), bitmapPaint)

        // Cover only the template QR window; keep its border and surrounding marks.
        val qrWindow = RectF(180f, 291f, 910f, 966f)
        val white = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
        canvas.drawRect(qrWindow, white)
        // The poster's inner opening is wider than it is tall. Center a true
        // square inside that opening so the QR has even margins and stays sharp.
        canvas.drawBitmap(qr, null, RectF(207f, 293f, 879f, 965f), bitmapPaint)

        // The template's printed sample VPA must never disagree with the shop settings.
        val label = RectF(180f, 990f, 907f, 1082f)
        val navy = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(8, 28, 103) }
        canvas.drawRect(label, navy)
        val displayVpa = "UPI ID : ${vpa.trim()}"
        textPaint.textSize = 47f
        while (textPaint.measureText(displayVpa) > label.width() - 42f && textPaint.textSize > 26f) {
            textPaint.textSize -= 1f
        }
        val baseline = label.centerY() - (textPaint.ascent() + textPaint.descent()) / 2f
        canvas.drawText(displayVpa, label.centerX(), baseline, textPaint)
        canvas.restore()
    }

    companion object {
        private fun makeQr(value: String): Bitmap {
            val matrix = QRCodeWriter().encode(
                value,
                BarcodeFormat.QR_CODE,
                672,
                672,
                mapOf(EncodeHintType.MARGIN to 4),
            )
            val pixels = IntArray(matrix.width * matrix.height)
            for (y in 0 until matrix.height) {
                for (x in 0 until matrix.width) {
                    pixels[y * matrix.width + x] = if (matrix[x, y]) Color.BLACK else Color.WHITE
                }
            }
            return Bitmap.createBitmap(matrix.width, matrix.height, Bitmap.Config.ARGB_8888).apply {
                setPixels(pixels, 0, matrix.width, 0, 0, matrix.width, matrix.height)
            }
        }
    }
}
