package com.example.pos.ui.shell

import android.content.Context
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.ViewConfiguration
import androidx.core.widget.NestedScrollView
import kotlin.math.abs

/** Lets Home switch its content tabs with a deliberate horizontal swipe. */
class HomeSwipeScrollView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : NestedScrollView(context, attrs, defStyleAttr) {

    var onHorizontalSwipe: ((towardParties: Boolean) -> Unit)? = null

    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private val swipeDistance = (72 * resources.displayMetrics.density).toInt()
    private var downX = 0f
    private var downY = 0f
    private var horizontalSwipe = false

    override fun onInterceptTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                horizontalSwipe = false
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = event.x - downX
                val dy = event.y - downY
                if (abs(dx) > touchSlop && abs(dx) > abs(dy) * 1.25f) {
                    horizontalSwipe = true
                    parent?.requestDisallowInterceptTouchEvent(true)
                }
            }
        }
        return horizontalSwipe || super.onInterceptTouchEvent(event)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!horizontalSwipe) return super.onTouchEvent(event)

        when (event.actionMasked) {
            MotionEvent.ACTION_UP -> {
                val dx = event.x - downX
                horizontalSwipe = false
                if (abs(dx) >= swipeDistance) onHorizontalSwipe?.invoke(dx < 0)
            }
            MotionEvent.ACTION_CANCEL -> horizontalSwipe = false
        }
        return true
    }
}
