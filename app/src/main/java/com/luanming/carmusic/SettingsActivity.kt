package com.luanming.carmusic

import android.content.Intent
import android.os.Bundle
import android.widget.ArrayAdapter
import android.widget.ListView
import com.luanming.carmusic.util.Settings

class SettingsActivity : BaseThemeActivity() {

    private lateinit var listView: ListView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)

        findViewById<android.widget.Button>(R.id.btn_back).setOnClickListener { finish() }

        listView = findViewById(R.id.lv_options)
        val options = ArrayAdapter(this, android.R.layout.simple_list_item_1, mutableListOf<String>())
        listView.adapter = options
        refreshList(options)

        listView.setOnItemClickListener { _, _, pos, _ ->
            when (pos) {
                0 -> startActivity(Intent(this, QualityActivity::class.java))
                1 -> startActivity(Intent(this, ThemeActivity::class.java))
                2 -> startActivity(Intent(this, LocalScanActivity::class.java))
                3 -> startActivity(Intent(this, StorageActivity::class.java))
                4 -> startActivity(Intent(this, MiniBarConfigActivity::class.java))
                5 -> {
                    Settings.setDark(this, !Settings.getDark(this))
                    recreate()
                }
            }
        }
    }

    private fun refreshList(adapter: ArrayAdapter<String>) {
        adapter.clear()
        adapter.add(getString(R.string.opt_quality))
        adapter.add(getString(R.string.opt_theme))
        adapter.add(getString(R.string.opt_scan))
        adapter.add(getString(R.string.opt_storage))
        adapter.add(getString(R.string.opt_mini_config))
        adapter.add(if (Settings.getDark(this)) "深色模式：开" else "深色模式：关")
        adapter.notifyDataSetChanged()
    }
}
