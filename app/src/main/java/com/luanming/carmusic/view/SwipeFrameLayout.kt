package com.luanming.carmusic.view

import android.content.Context
import android.util.AttributeSet
import android.view.MotionEvent
import android.widget.FrameLayout

/**
 * 可拦截水平滑动的 FrameLayout。
 * 当子控件（按钮等）位于内部时，水平滑动手势会被此容器拦截并触发 onSwipeLeft/onSwipeRight，
 * 而垂直滑动/点击等仍交给子控件处理。
 */
class SwipeFrameLayout @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : FrameLayout(context, attrs, defStyleAttr) {

    var onSwipeLeft: (() -> Unit)? = null
    var onSwipeRight: (() -> Unit)? = null

    private var downX = 0f
    private var downY = 0f
    private val threshold = 60f
    private var intercepting = false

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        when (ev.action) {
            MotionEvent.ACTION_DOWN -> {
                downX = ev.x
                downY = ev.y
                intercepting = false
            }
            MotionEvent.ACTION_MOVE -> {
                if (intercepting) return true
                val dx = ev.x - downX
                val dy = ev.y - downY
                if (Math.abs(dx) > Math.abs(dy) && Math.abs(dx) > threshold) {
                    intercepting = true
                    return true
                }
            }
        }
        return super.onInterceptTouchEvent(ev)
    }

    override fun onTouchEvent(ev: MotionEvent): Boolean {
        when (ev.action) {
            MotionEvent.ACTION_DOWN -> {
                downX = ev.x
                downY = ev.y
                return true
            }
            MotionEvent.ACTION_MOVE -> return true
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val dx = ev.x - downX
                val dy = ev.y - downY
                if (Math.abs(dx) > Math.abs(dy) && Math.abs(dx) > threshold) {
                    if (dx < 0) onSwipeLeft?.invoke() else onSwipeRight?.invoke()
                }
                intercepting = false
                return true
            }
        }
        return super.onTouchEvent(ev)
    }
}
