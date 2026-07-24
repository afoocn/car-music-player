package com.luanming.carmusic.view

import android.content.Context
import android.util.AttributeSet
import android.view.MotionEvent
import android.widget.ScrollView

/**
 * 歌词专用 ScrollView：
 * - 默认不显示滚动条，避免程序随歌曲进度自动滚动时反复出现滚动条。
 * - 用户手指按下拖动时显示滚动条，松开后延迟隐藏。
 */
class LyricScrollView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : ScrollView(context, attrs, defStyleAttr) {

    private val hideRunnable = Runnable { isVerticalScrollBarEnabled = false }

    init {
        isVerticalScrollBarEnabled = false
    }

    override fun onTouchEvent(ev: MotionEvent): Boolean {
        when (ev.action) {
            MotionEvent.ACTION_DOWN -> {
                removeCallbacks(hideRunnable)
                isVerticalScrollBarEnabled = true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                postDelayed(hideRunnable, 600)
            }
        }
        return super.onTouchEvent(ev)
    }
}
