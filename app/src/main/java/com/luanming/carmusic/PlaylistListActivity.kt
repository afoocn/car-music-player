package com.luanming.carmusic

import android.content.Intent
import android.os.AsyncTask
import android.os.Bundle
import android.view.View
import android.widget.*
import com.luanming.carmusic.api.ApiClient
import com.luanming.carmusic.model.PlaylistBrief
import com.luanming.carmusic.util.ImageLoader
import com.luanming.carmusic.util.Settings

class PlaylistListActivity : BaseThemeActivity() {

    companion object {
        const val EXTRA_MODE = "mode"
        const val MODE_MINE = "mine"
        const val MODE_RECOMMEND = "recommend"
    }

    private lateinit var listView: ListView
    private lateinit var progress: ProgressBar
    private lateinit var titleView: TextView
    private lateinit var emptyText: TextView
    private val items = ArrayList<PlaylistBrief>()
    private lateinit var adapter: BriefAdapter
    private var mode = MODE_MINE

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_playlist_list)

        mode = intent.getStringExtra(EXTRA_MODE) ?: MODE_MINE
        titleView = findViewById(R.id.tv_plist_title)
        listView = findViewById(R.id.lv_plist)
        findViewById<Button>(R.id.btn_back).setOnClickListener { finish() }
        progress = findViewById(R.id.pb_plist)
        emptyText = findViewById(R.id.tv_plist_empty)
        adapter = BriefAdapter()
        listView.adapter = adapter

        titleView.text = when (mode) {
            MODE_MINE -> "我的歌单"
            else -> if (Settings.isLoggedIn(this)) "推荐歌单" else "推荐歌单 · 热门"
        }

        listView.setOnItemClickListener { _, _, pos, _ ->
            if (pos in items.indices) {
                val intent = Intent(this, PlaylistActivity::class.java)
                intent.putExtra("id", items[pos].id)
                intent.putExtra("type", "playlist")
                startActivity(intent)
            }
        }

        progress.visibility = View.VISIBLE
        emptyText.visibility = View.GONE
        LoadTask().execute()
    }

    private inner class LoadTask : AsyncTask<Void, Void, List<PlaylistBrief>>() {
        override fun doInBackground(vararg params: Void?): List<PlaylistBrief> {
            return if (mode == MODE_MINE) ApiClient.getMyPlaylists()
            else ApiClient.getRecommendedPlaylists()
        }

        override fun onPostExecute(result: List<PlaylistBrief>) {
            progress.visibility = View.GONE
            items.clear()
            items.addAll(result)
            adapter.notifyDataSetChanged()
            emptyText.visibility = if (result.isEmpty()) View.VISIBLE else View.GONE
        }
    }

    private inner class BriefAdapter : BaseAdapter() {
        override fun getCount() = items.size
        override fun getItem(p: Int) = items[p]
        override fun getItemId(p: Int) = p.toLong()
        override fun getView(p: Int, convertView: View?, parent: android.view.ViewGroup): View {
            val v = convertView ?: layoutInflater.inflate(R.layout.list_item_playlist, parent, false)
            val it = items[p]
            v.findViewById<TextView>(R.id.item_pl_name).text = it.name
            ImageLoader.load(v.findViewById(R.id.item_pl_cover), this@PlaylistListActivity, it.coverUrl)
            return v
        }
    }
}
