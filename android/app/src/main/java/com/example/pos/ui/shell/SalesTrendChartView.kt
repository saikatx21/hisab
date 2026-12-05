package com.example.pos.ui.shell

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.view.View
import androidx.core.content.ContextCompat
import androidx.core.content.res.ResourcesCompat
import com.example.pos.R
import com.example.pos.ui.IndianDatePolicy
import com.example.pos.ui.IndianNumberPolicy
import org.json.JSONArray
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import kotlin.math.abs
import kotlin.math.max

/** Renders only the server-returned daily paise series; it never totals sales. */
internal class SalesTrendChartView(
    context: Context,
    private val days: JSONArray,
    todayPaise: Long?,
) : View(context) {
    private val density = resources.displayMetrics.density
    private val secondary = ContextCompat.getColorStateList(context, R.color.color_text_secondary)!!.defaultColor
    private val border = ContextCompat.getColorStateList(context, R.color.color_border)!!.defaultColor
    private val lineColor = ContextCompat.getColorStateList(context, R.color.color_brand_teal_dark)!!.defaultColor
    private val typeface = ResourcesCompat.getFont(context, R.font.navi_body_regular)
    private val points = (0 until days.length()).mapNotNull { index ->
        days.optJSONObject(index)?.let { day ->
            val date = day.optString("date")
            if (date.length < 10 || !day.has("total_paise")) null
            else Point(date, day.optLong("total_paise"))
        }
    }
    private val labels = points.joinToString(separator = "; ") { point ->
        "${formatDate(point.date)} ${formatRupees(point.amountPaise)}"
    }

    init {
        contentDescription = context.getString(R.string.dashboard_sales_graph_description) +
            ". $labels" + (todayPaise?.let { ". Today ${formatRupees(it)}" } ?: "")
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
        minimumHeight = (170 * density).toInt()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (points.isEmpty()) return
        val left = 34f * density
        val right = width - 14f * density
        val top = 18f * density
        val bottom = height - 34f * density
        if (right <= left || bottom <= top) return

        val minValue = minOf(0L, points.minOf { it.amountPaise }).toDouble()
        val maxValue = max(1L, points.maxOf { it.amountPaise }).toDouble()
        val span = maxValue - minValue
        val zeroY = bottom - ((0.0 - minValue) / span * (bottom - top)).toFloat()
        val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = border
            strokeWidth = density
        }
        val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = secondary
            textSize = 10f * density
            typeface = this@SalesTrendChartView.typeface
        }
        canvas.drawLine(left, top, right, top, gridPaint)
        canvas.drawLine(left, zeroY, right, zeroY, gridPaint)
        canvas.drawLine(left, bottom, right, bottom, gridPaint)

        val line = Path()
        val step = if (points.size == 1) 0f else (right - left) / (points.size - 1)
        points.forEachIndexed { index, point ->
            val x = left + step * index
            val y = bottom - ((point.amountPaise - minValue) / span * (bottom - top)).toFloat()
            if (index == 0) line.moveTo(x, y) else line.lineTo(x, y)
            val dayLabel = axisLabel(point.date, index)
            if (dayLabel != null) {
                val labelWidth = labelPaint.measureText(dayLabel)
                canvas.drawText(dayLabel, x - labelWidth / 2, height - 8f * density, labelPaint)
            }
        }

        canvas.drawPath(line, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = lineColor
            style = Paint.Style.STROKE
            strokeWidth = 2.5f * density
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        })
        points.forEachIndexed { index, point ->
            val x = left + step * index
            val y = bottom - ((point.amountPaise - minValue) / span * (bottom - top)).toFloat()
            canvas.drawCircle(x, y, 3.5f * density, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = lineColor
                style = Paint.Style.FILL
            })
        }

        val unitPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = secondary
            textSize = 9f * density
            typeface = this@SalesTrendChartView.typeface
        }
        val maxLabel = formatRupees(points.maxOf { it.amountPaise })
        val minLabel = formatRupees(points.minOf { it.amountPaise })
        canvas.drawText(maxLabel, 0f, top + 3f * density, unitPaint)
        if (abs(points.minOf { it.amountPaise }) > 0) {
            canvas.drawText(minLabel, 0f, bottom, unitPaint)
        }
    }

    private fun axisLabel(date: String, index: Int): String? {
        if (points.size > 8 && index != 0 && index % 7 != 0 && index != points.lastIndex) return null
        if (points.size > 8) return date.takeLast(2).toIntOrNull()?.toString()
        return formatWeekday(date)
    }

    private fun formatWeekday(date: String): String = runCatching {
        val parsed = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { timeZone = utc }.parse(date)
        parsed?.let { SimpleDateFormat("EE", Locale.getDefault()).apply { timeZone = utc }.format(it) }
    }.getOrNull() ?: date.takeLast(2)

    private fun formatDate(date: String): String = IndianDatePolicy.display(date)

    private fun formatRupees(paise: Long): String = IndianNumberPolicy.currencyFromPaise(paise)

    private data class Point(val date: String, val amountPaise: Long)

    private companion object {
        val utc: TimeZone get() = TimeZone.getTimeZone("UTC")
    }
}
