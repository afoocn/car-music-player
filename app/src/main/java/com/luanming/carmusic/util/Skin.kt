package com.luanming.carmusic.util

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.view.ViewGroup
import com.luanming.carmusic.R

/**
 * 解决 Android 4.2（API 17）的崩溃：
 *   GradientDrawable 在 <shape> 里用 ?attr/ 主题属性作为 solid 颜色时，
 *   inflate 阶段无法解析主题引用，抛 UnsupportedOperationException("Can't convert to color")。
 *
 * 处理方式（两步走）：
 *   1) 各 bg_*.xml 的 solid 改为固定 @color/panel / @color/accent（消除崩溃）；
 *   2) 本工具在每个 Activity 的 setContentView 之后，遍历整棵 View 树，
 *      把背景是 GradientDrawable 的视图按"默认色 → 当前主题 attr 颜色"重新着色，
 *      从而既修崩溃又保留换肤（浅色/深色/各强调色）。
 */
object Skin {

    // 固定默认色（与 colors.xml 的 panel / accent 一致），用于判定 drawable 的"种类"
    private val PANEL_DEFAULT = Color.WHITE            // #FFFFFF
    private val ACCENT_DEFAULT = Color.parseColor("#E60026") // #E60026

    fun reskin(root: View, ctx: Context) {
        val panel = resolveColor(ctx, R.attr.appPanel)
        val accent = resolveColor(ctx, R.attr.appAccent)
        walk(root, panel, accent)
    }

    private fun resolveColor(ctx: Context, attr: Int): Int {
        return try {
            val ta = ctx.theme.obtainStyledAttributes(intArrayOf(attr))
            val c = ta.getColor(0, Color.BLACK)
            ta.recycle()
            c
        } catch (_: Throwable) {
            Color.BLACK
        }
    }

    private fun walk(v: View, panel: Int, accent: Int) {
        val d = v.background
        if (d is GradientDrawable) {
            when (readSolid(d)) {
                PANEL_DEFAULT -> d.setColor(panel)
                ACCENT_DEFAULT -> d.setColor(accent)
            }
        }
        if (v is ViewGroup) {
            for (i in 0 until v.childCount) walk(v.getChildAt(i), panel, accent)
        }
    }

    /** 读取 GradientDrawable 当前的 solid 颜色（API 17 无公开的 getColor()）。 */
    private fun readSolid(d: GradientDrawable): Int {
        // API 17：private int mSolidColor
        try {
            val f = GradientDrawable::class.java.getDeclaredField("mSolidColor")
            f.isAccessible = true
            return f.getInt(d)
        } catch (_: Throwable) {
        }
        // API 21+：private ColorStateList mSolidColors
        try {
            val f = GradientDrawable::class.java.getDeclaredField("mSolidColors")
            f.isAccessible = true
            val csl = f.get(d) ?: return -1
            val m = csl.javaClass.getMethod("getDefaultColor")
            return m.invoke(csl) as Int
        } catch (_: Throwable) {
        }
        return -1
    }
}
