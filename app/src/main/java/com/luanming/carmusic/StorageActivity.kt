package com.luanming.carmusic

import android.app.AlertDialog
import android.os.Bundle
import android.os.Environment
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.widget.*
import com.luanming.carmusic.player.ProxyServer
import com.luanming.carmusic.util.Settings
import java.io.File

class StorageActivity : BaseThemeActivity() {

    private lateinit var etCacheDir: EditText
    private lateinit var etMediaDir: EditText
    private lateinit var tvCacheCurrent: TextView
    private lateinit var tvCacheSize: TextView
    private lateinit var rgMedia: RadioGroup
    private lateinit var llMediaCustom: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_storage)

        etCacheDir = findViewById(R.id.et_cache_dir)
        etMediaDir = findViewById(R.id.et_media_dir)
        tvCacheCurrent = findViewById(R.id.tv_cache_current)
        tvCacheSize = findViewById(R.id.tv_cache_size)
        rgMedia = findViewById(R.id.rg_media)
        llMediaCustom = findViewById(R.id.ll_media_custom)

        findViewById<Button>(R.id.btn_back).setOnClickListener { finish() }

        // ---- 缓存目录 ----
        etCacheDir.setText(Settings.getCacheDir(this))
        etCacheDir.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, a: Int) {}
            override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) {
                Settings.setCacheDir(this@StorageActivity, s.toString())
                refreshCacheInfo()
            }
        })
        findViewById<Button>(R.id.btn_cache_pick).setOnClickListener {
            showDirPicker(etCacheDir)
        }

        // ---- 清除缓存 ----
        findViewById<Button>(R.id.btn_clear_cache).setOnClickListener { clearCache() }

        // ---- 封面/歌词存放位置 ----
        val mode = Settings.getMediaStoreMode(this)
        rgMedia.check(if (mode == Settings.MEDIA_STORE_CUSTOM) R.id.rb_custom else R.id.rb_same)
        llMediaCustom.visibility = if (mode == Settings.MEDIA_STORE_CUSTOM) View.VISIBLE else View.GONE
        etMediaDir.setText(Settings.getMediaDir(this))
        etMediaDir.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, a: Int) {}
            override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) {
                Settings.setMediaDir(this@StorageActivity, s.toString())
            }
        })
        rgMedia.setOnCheckedChangeListener { _, id ->
            val m = if (id == R.id.rb_custom) Settings.MEDIA_STORE_CUSTOM else Settings.MEDIA_STORE_SAME_DIR
            Settings.setMediaStoreMode(this@StorageActivity, m)
            llMediaCustom.visibility = if (m == Settings.MEDIA_STORE_CUSTOM) View.VISIBLE else View.GONE
        }
        findViewById<Button>(R.id.btn_media_pick).setOnClickListener {
            showDirPicker(etMediaDir)
        }

        refreshCacheInfo()
    }

    private fun refreshCacheInfo() {
        val cfg = Settings.getCacheDir(this).trim()
        val dir = if (cfg.isNotEmpty()) File(cfg) else ProxyServer.cacheDirFor(this)
        val resolved = if (cfg.isNotEmpty())
            if (dir != null && dir.isDirectory) dir.absolutePath else getString(R.string.storage_cache_invalid)
        else dir?.absolutePath ?: ""
        tvCacheCurrent.text = getString(R.string.storage_cache_current, resolved)
        tvCacheSize.text = getString(R.string.storage_cache_size, formatSize(ProxyServer.getCacheSize(this)))
    }

    private fun clearCache() {
        val size = ProxyServer.getCacheSize(this)
        if (size <= 0) {
            Toast.makeText(this, R.string.storage_cache_empty, Toast.LENGTH_SHORT).show()
            return
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.storage_clear_cache)
            .setMessage(getString(R.string.storage_clear_confirm, formatSize(size)))
            .setPositiveButton(R.string.storage_clear_ok) { _, _ ->
                val freed = ProxyServer.clearCache(this)
                Toast.makeText(
                    this,
                    getString(R.string.storage_cache_cleared, formatSize(freed)),
                    Toast.LENGTH_SHORT
                ).show()
                refreshCacheInfo()
            }
            .setNegativeButton(R.string.btn_back, null)
            .show()
    }

    /**
     * 弹出目录选择对话框（复用 dialog_dir_picker）：可逐级浏览子目录，
     * 点列表项进入子目录，点「选择此目录」把当前路径填入目标输入框。
     * 适配 Android 4.2（无 Storage Access Framework，需自建浏览器）。
     */
    private fun showDirPicker(et: EditText) {
        val view = layoutInflater.inflate(R.layout.dialog_dir_picker, null)
        val pathEt = view.findViewById<EditText>(R.id.dp_path)
        val list = view.findViewById<ListView>(R.id.dp_list)

        var cur = File(Environment.getExternalStorageDirectory().absolutePath)
        val seed = et.text.toString().trim()
        if (seed.isNotEmpty()) {
            val sf = File(seed)
            if (sf.isDirectory) cur = sf
        }

        val update = {
            pathEt.setText(cur.absolutePath)
            val items = ArrayList<String>()
            items.add(getString(R.string.dp_up))
            cur.listFiles()?.filter { it.isDirectory && !it.name.startsWith(".") }
                ?.sortedBy { it.name.lowercase() }
                ?.forEach { items.add(it.name) }
            // 用自定义布局：目录名不截断（simple_list_item_1 的 singleLine 会把长目录名截成"…"）
            list.adapter = ArrayAdapter(this, R.layout.list_item_dir, android.R.id.text1, items)
        }

        list.setOnItemClickListener { _, _, pos, _ ->
            if (pos == 0) {
                cur = cur.parentFile ?: cur
            } else {
                val name = list.adapter.getItem(pos) as String
                cur = File(cur, name)
            }
            update()
        }

        update()
        AlertDialog.Builder(this)
            .setTitle(R.string.storage_choose_dir)
            .setView(view)
            .setPositiveButton(R.string.storage_choose_dir) { _, _ ->
                val p = pathEt.text.toString().trim()
                if (p.isNotEmpty()) {
                    et.setText(p)
                    if (et === etCacheDir) refreshCacheInfo()
                    Toast.makeText(this, getString(R.string.storage_dir_set, p), Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton(R.string.btn_back, null)
            .show()
    }

    private fun formatSize(bytes: Long): String {
        if (bytes <= 0) return "0 B"
        val units = arrayOf("B", "KB", "MB", "GB")
        var v = bytes.toDouble()
        var i = 0
        while (v >= 1024 && i < units.size - 1) {
            v /= 1024.0
            i++
        }
        return "%.1f %s".format(v, units[i])
    }
}
