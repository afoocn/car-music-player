package com.luanming.carmusic

import android.os.Bundle
import android.widget.ArrayAdapter
import android.widget.ListView
import com.luanming.carmusic.util.Settings

class ThemeActivity : BaseThemeActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_theme)

        findViewById<android.widget.Button>(R.id.btn_back).setOnClickListener { finish() }

        val listView = findViewById<ListView>(R.id.lv_theme)
        val items = arrayOf(
            Settings.THEME_RED to getString(R.string.theme_red),
            Settings.THEME_BLUE to getString(R.string.theme_blue),
            Settings.THEME_GREEN to getString(R.string.theme_green),
            Settings.THEME_PURPLE to getString(R.string.theme_purple),
            Settings.THEME_ORANGE to getString(R.string.theme_orange)
        )
        val cur = Settings.getTheme(this)
        val display = items.map { (k, label) -> if (k == cur) "✓  $label" else "    $label" }

        listView.adapter = ArrayAdapter(this, android.R.layout.simple_list_item_1, display)
        listView.setOnItemClickListener { _, _, pos, _ ->
            Settings.setTheme(this, items[pos].first)
            // 重新套用主题：当前页立即生效
            recreate()
        }
    }
}
