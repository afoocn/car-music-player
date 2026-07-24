package com.luanming.carmusic

import android.media.MediaMetadataRetriever
import android.app.AlertDialog
import android.os.AsyncTask
import android.os.Bundle
import android.os.Environment
import android.view.View
import android.widget.*
import com.luanming.carmusic.util.LocalMeta
import com.luanming.carmusic.util.LocalStore
import com.luanming.carmusic.util.Settings
import java.io.File

class LocalScanActivity : BaseThemeActivity() {

    private lateinit var lvDirs: ListView
    private lateinit var etDir: EditText
    private lateinit var cbScanAll: CheckBox
    private lateinit var cbExclude: CheckBox
    private lateinit var etMin: EditText
    private lateinit var tvStatus: TextView
    private val audioExts = setOf("mp3", "flac", "m4a", "aac", "wav", "ogg", "wma", "ape")
    private val skipDirs = setOf(
        "/system", "/proc", "/sys", "/data", "/cache", "/dev", "/acct", "/sbin", "/vendor", "/etc"
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_local_scan)

        lvDirs = findViewById(R.id.lv_dirs)
        etDir = findViewById(R.id.et_dir)
        cbScanAll = findViewById(R.id.cb_scan_all)
        cbExclude = findViewById(R.id.cb_exclude)
        etMin = findViewById(R.id.et_min)
        tvStatus = findViewById(R.id.tv_scan_status)

        cbScanAll.isChecked = Settings.getScanAll(this)
        cbExclude.isChecked = Settings.getExcludeShort(this)
        etMin.setText(Settings.getMinDuration(this).toString())

        findViewById<Button>(R.id.btn_back).setOnClickListener { finish() }
        findViewById<Button>(R.id.btn_add_dir).setOnClickListener {
            val d = etDir.text.toString().trim()
            if (d.isNotEmpty()) addDir() else showDirPicker()
        }
        findViewById<Button>(R.id.btn_scan).setOnClickListener { startScan() }

        lvDirs.setOnItemClickListener { _, _, pos, _ ->
            val dirs = Settings.getScanDirs(this).toList()
            if (pos in dirs.indices) {
                Settings.removeScanDir(this, dirs[pos])
                refreshDirs()
            }
        }

        val cnt = LocalStore.count(this)
        tvStatus.text = "上次扫描：$cnt 首（点击目录可删除）"
        refreshDirs()
    }

    private fun refreshDirs() {
        val dirs = Settings.getScanDirs(this).toList()
        lvDirs.adapter = ArrayAdapter(this, android.R.layout.simple_list_item_1, dirs)
    }

    private fun addDir() {
        val d = etDir.text.toString().trim()
        if (d.isEmpty()) {
            Toast.makeText(this, "请输入目录路径", Toast.LENGTH_SHORT).show()
            return
        }
        Settings.addScanDir(this, d)
        etDir.setText("")
        refreshDirs()
    }

    /**
     * 弹出目录选择对话框：可在文件系统中逐级浏览子目录，点列表项进入子目录，
     * 点「选择此目录」把当前路径加入扫描目录。路径输入框也可直接手写修改。
     * 适配 Android 4.2（无 Storage Access Framework，需自建浏览器）。
     */
    private fun showDirPicker() {
        val view = layoutInflater.inflate(R.layout.dialog_dir_picker, null)
        val pathEt = view.findViewById<EditText>(R.id.dp_path)
        val list = view.findViewById<ListView>(R.id.dp_list)

        var cur = File(Environment.getExternalStorageDirectory().absolutePath)
        val seed = etDir.text.toString().trim()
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
            list.adapter = ArrayAdapter(this, android.R.layout.simple_list_item_1, items)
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
            .setTitle(R.string.scan_add_dir)
            .setView(view)
            .setPositiveButton(R.string.scan_add_dir) { _, _ ->
                val p = pathEt.text.toString().trim()
                if (p.isNotEmpty()) {
                    Settings.addScanDir(this, p)
                    etDir.setText("")
                    refreshDirs()
                    Toast.makeText(this, "已添加目录：$p", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton(R.string.btn_back, null)
            .show()
    }

    private fun startScan() {
        Settings.setScanAll(this, cbScanAll.isChecked)
        Settings.setExcludeShort(this, cbExclude.isChecked)
        val min = etMin.text.toString().toIntOrNull() ?: 30
        Settings.setMinDuration(this, min)
        ScanTask().execute()
    }

    private inner class ScanTask : AsyncTask<Void, Int, List<LocalStore.LocalSong>>() {
        private var dlg: ProgressBar? = null

        override fun onPreExecute() {
            tvStatus.text = "扫描中，已找到 0 首…"
            findViewById<Button>(R.id.btn_scan).isEnabled = false
        }

        override fun doInBackground(vararg params: Void?): List<LocalStore.LocalSong> {
            val roots = ArrayList<File>()
            if (cbScanAll.isChecked) {
                roots.add(Environment.getExternalStorageDirectory())
                File("/storage").listFiles()?.forEach {
                    if (it.isDirectory) roots.add(it)
                }
            } else {
                Settings.getScanDirs(this@LocalScanActivity).forEach {
                    val f = File(it)
                    if (f.exists()) roots.add(f)
                }
            }
            val minMs = if (cbExclude.isChecked) Settings.getMinDuration(this@LocalScanActivity) * 1000L else 0L
            val result = ArrayList<LocalStore.LocalSong>()
            var count = 0
            for (root in roots) {
                walk(root, minMs, result) { count = it; publishProgress(count) }
            }
            return result
        }

        private fun walk(dir: File, minMs: Long, out: MutableList<LocalStore.LocalSong>, onCount: (Int) -> Unit) {
            if (!dir.isDirectory) return
            val path = try { dir.canonicalPath } catch (e: Exception) { dir.absolutePath }
            if (skipDirs.any { path.startsWith(it) } || path.startsWith("/.")) return
            val files = dir.listFiles() ?: return
            for (f in files) {
                if (f.isDirectory) {
                    walk(f, minMs, out, onCount)
                } else {
                    val ext = f.extension.lowercase()
                    if (ext in audioExts) {
                        val song = readMeta(f, minMs)
                        if (song != null) {
                            out.add(song)
                            onCount(out.size)
                        }
                    }
                }
            }
        }

        private fun readMeta(f: File, minMs: Long): LocalStore.LocalSong? {
            val retr = MediaMetadataRetriever()
            return try {
                retr.setDataSource(f.absolutePath)
                val dur = retr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                if (minMs > 0 && dur in 1 until minMs) return null
                val title = retr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)
                    ?: f.nameWithoutExtension
                val artist = retr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST) ?: ""
                val album = retr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM) ?: ""
                // 提取内嵌封面与歌词（若无则尝试同目录同名图片/.lrc），落点按存储设置决定
                val artPath = LocalMeta.readArt(this@LocalScanActivity, f.absolutePath, retr) ?: ""
                val lyricPath = LocalMeta.readLyric(this@LocalScanActivity, f.absolutePath, retr) ?: ""
                LocalStore.LocalSong(f.absolutePath, title, artist, album, dur, artPath, lyricPath)
            } catch (e: Exception) {
                null
            } finally {
                try { retr.release() } catch (e: Exception) {}
            }
        }

        override fun onProgressUpdate(vararg values: Int?) {
            val c = values.firstOrNull() ?: 0
            tvStatus.text = getString(R.string.scanning, c)
        }

        override fun onPostExecute(result: List<LocalStore.LocalSong>) {
            LocalStore.save(this@LocalScanActivity, result)
            findViewById<Button>(R.id.btn_scan).isEnabled = true
            if (result.isEmpty()) {
                tvStatus.text = getString(R.string.scan_empty)
            } else {
                tvStatus.text = getString(R.string.scan_done, result.size)
            }
        }
    }
}
