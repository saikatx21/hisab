package com.example.pos.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.view.MotionEvent
import android.view.View
import com.example.pos.R

/** Small, touch-friendly signature capture surface used on the company profile. */
class SignaturePadView(context: Context) : View(context) {
    private val path = Path()
    var hasSignature: Boolean = false
        private set
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.BLACK
        style = Paint.Style.STROKE
        strokeWidth = 5f * resources.displayMetrics.density
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    init {
        setBackgroundColor(Color.WHITE)
        contentDescription = context.getString(R.string.signature_drawing_area)
    }

    fun clear() {
        path.reset()
        hasSignature = false
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        canvas.drawPath(path, paint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                path.moveTo(event.x, event.y)
                hasSignature = true
                invalidate()
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                for (index in 0 until event.historySize) {
                    path.lineTo(event.getHistoricalX(index), event.getHistoricalY(index))
                }
                path.lineTo(event.x, event.y)
                invalidate()
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                performClick()
                return true
            }
        }
        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    fun drawSignature(canvas: Canvas, width: Int, height: Int) {
        val scale = minOf(width.toFloat() / this.width.coerceAtLeast(1), height.toFloat() / this.height.coerceAtLeast(1))
        canvas.save()
        canvas.translate((width - this.width * scale) / 2f, (height - this.height * scale) / 2f)
        canvas.scale(scale, scale)
        canvas.drawPath(path, paint)
        canvas.restore()
    }
}
