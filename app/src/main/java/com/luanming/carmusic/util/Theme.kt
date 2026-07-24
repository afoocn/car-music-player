package com.luanming.carmusic.util

import android.content.Context
import android.graphics.Color
import com.luanming.carmusic.R

/**
 * 主题切换辅助。各 Activity 在 onCreate 中调用 [styleRes] 得到当前主题样式后 setTheme()，
 * 即可让全屏背景、按钮、文字等随用户选择的主题色变化（通过 ?attr/app* 引用）。
 * 代码里需要取色时用 [accent]/[panel]/[sub]。
 */
object Theme {
    /** 根据主题色 + 深色开关返回对应样式 */
    fun styleRes(ctx: Context): Int {
        val dark = Settings.getDark(ctx)
        return when (Settings.getTheme(ctx)) {
            Settings.THEME_BLUE -> if (dark) R.style.ThemeBlueDark else R.style.ThemeBlue
            Settings.THEME_GREEN -> if (dark) R.style.ThemeGreenDark else R.style.ThemeGreen
            Settings.THEME_PURPLE -> if (dark) R.style.ThemePurpleDark else R.style.ThemePurple
            Settings.THEME_ORANGE -> if (dark) R.style.ThemeOrangeDark else R.style.ThemeOrange
            else -> if (dark) R.style.ThemeRedDark else R.style.ThemeRed
        }
    }

    fun isDark(ctx: Context): Boolean = Settings.getDark(ctx)

    private fun color(ctx: Context, attr: Int, fallback: Int): Int {
        val ta = ctx.theme.obtainStyledAttributes(intArrayOf(attr))
        val c = ta.getColor(0, fallback)
        ta.recycle()
        return c
    }

    fun accent(ctx: Context): Int = color(ctx, R.attr.appAccent, 0xFFE60026.toInt())
    fun panel(ctx: Context): Int = color(ctx, R.attr.appPanel, 0xFF1E2128.toInt())
    fun fg(ctx: Context): Int = color(ctx, R.attr.appFg, 0xFFFFFFFF.toInt())
    fun sub(ctx: Context): Int = color(ctx, R.attr.appSub, 0xFF9AA0A6.toInt())

    /**
     * 给定背景色，返回对比度更高的文字/图标色：
     * 亮背景（如浅色模式下的橙/绿/蓝强调色）返回近黑，暗背景（红/紫或深色模式）返回白。
     * 用相对亮度计算，避免「白字落在亮色强调按钮上看不清」的问题（浅色模式一键清除按钮曾因此难辨）。
     */
    fun textOn(bg: Int): Int {
        val r = Color.red(bg) / 255f
        val g = Color.green(bg) / 255f
        val b = Color.blue(bg) / 255f
        val rl = if (r <= 0.03928f) r / 12.92f else Math.pow(((r + 0.055f) / 1.055f).toDouble(), 2.4).toFloat()
        val gl = if (g <= 0.03928f) g / 12.92f else Math.pow(((g + 0.055f) / 1.055f).toDouble(), 2.4).toFloat()
        val bl = if (b <= 0.03928f) b / 12.92f else Math.pow(((b + 0.055f) / 1.055f).toDouble(), 2.4).toFloat()
        val lum = 0.2126f * rl + 0.7152f * gl + 0.0722f * bl
        return if (lum > 0.45f) Color.BLACK else Color.WHITE
    }
}
