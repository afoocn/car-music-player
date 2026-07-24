package com.luanming.carmusic

import android.app.Activity
import android.os.Bundle
import android.view.View
import com.luanming.carmusic.util.Settings
import com.luanming.carmusic.util.Skin
import com.luanming.carmusic.util.Theme

/**
 * 统一处理主题/深色模式切换的基类。
 * - onCreate 时按当前主题 setTheme 并记录主题代际。
 * - onResume 时发现代际变化（用户在设置/主题页切换了主题），自动 recreate()，
 *   使所有已存在的 Activity 都能即时生效。
 */
open class BaseThemeActivity : Activity() {

    private var appliedThemeGen = -1

    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(Theme.styleRes(this))
        appliedThemeGen = Settings.getThemeGen(this)
        super.onCreate(savedInstanceState)
    }

    override fun onResume() {
        super.onResume()
        if (Settings.getThemeGen(this) != appliedThemeGen) {
            recreate()
        }
    }

    // setContentView 后整树重新着色：把 bg_*.xml 的"固定默认色"按当前主题 attr 替换，
    // 既绕开 API 17 对 <shape> 内 ?attr/ 颜色的崩溃，又保留换肤。
    override fun setContentView(layoutResID: Int) {
        super.setContentView(layoutResID)
        Skin.reskin(window.decorView, this)
    }

    override fun setContentView(view: View?) {
        super.setContentView(view)
        Skin.reskin(window.decorView, this)
    }
}
