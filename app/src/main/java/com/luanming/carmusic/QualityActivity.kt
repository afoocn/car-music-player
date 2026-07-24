package com.luanming.carmusic

import android.os.Bundle
import android.widget.ArrayAdapter
import android.widget.ListView
import android.widget.Toast
import com.luanming.carmusic.util.Settings

class QualityActivity : BaseThemeActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_quality)

        findViewById<android.widget.Button>(R.id.btn_back).setOnClickListener { finish() }

        val listView = findViewById<ListView>(R.id.lv_quality)
        val options = arrayOf(
            Settings.QUALITY_STANDARD to "标准音质  · 128kbps · 最省流量",
            Settings.QUALITY_HIGHER to "较高音质  · 192kbps · 推荐",
            Settings.QUALITY_EXHIGH to "极高音质  · 320kbps · 最占流量"
        )
        val cur = Settings.getQuality(this)
        val display = options.map { (k, label) -> if (k == cur) "✓  $label" else "    $label" }

        listView.adapter = ArrayAdapter(this, android.R.layout.simple_list_item_1, display)
        listView.setOnItemClickListener { _, _, pos, _ ->
            Settings.setQuality(this, options[pos].first)
            Toast.makeText(this, "已保存：${options[pos].second}", Toast.LENGTH_SHORT).show()
            finish()
        }
    }
}
