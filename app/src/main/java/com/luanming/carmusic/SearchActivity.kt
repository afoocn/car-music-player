package com.luanming.carmusic

import android.content.Intent
import android.os.AsyncTask
import android.os.Bundle
import android.view.View
import android.widget.*
import com.luanming.carmusic.api.ApiClient
import com.luanming.carmusic.model.Song
import com.luanming.carmusic.player.MusicPlayer
import com.luanming.carmusic.util.ImageLoader

class SearchActivity : BaseThemeActivity() {

    private lateinit var listView: ListView
    private lateinit var progress: ProgressBar
    private lateinit var emptyText: TextView
    private val songs = ArrayList<Song>()
    private lateinit var adapter: SongAdapter

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_search)

        val input = findViewById<EditText>(R.id.et_search)
        listView = findViewById(R.id.lv_search)
        progress = findViewById(R.id.pb_search)
        emptyText = findViewById(R.id.tv_search_empty)

        adapter = SongAdapter()
        listView.adapter = adapter

        findViewById<Button>(R.id.btn_back).setOnClickListener { finish() }

        findViewById<Button>(R.id.btn_search_go).setOnClickListener {
            doSearch(input.text.toString())
        }
    }

    private fun showAddMenu(anchor: View, song: Song) {
        val menu = PopupMenu(this, anchor)
        menu.menu.add(0, 1, 0, R.string.menu_play_next)
        menu.menu.add(0, 2, 0, R.string.menu_add_queue)
        menu.setOnMenuItemClickListener {
            when (it.itemId) {
                1 -> {
                    MusicPlayer.playNext(this, song)
                    Toast.makeText(this, R.string.toast_added_next, Toast.LENGTH_SHORT).show()
                }
                2 -> {
                    MusicPlayer.appendToQueue(this, song)
                    Toast.makeText(this, R.string.toast_added_queue, Toast.LENGTH_SHORT).show()
                }
            }
            true
        }
        menu.show()
    }

    private fun doSearch(kw: String) {
        if (kw.isBlank()) return
        progress.visibility = View.VISIBLE
        emptyText.visibility = View.GONE
        SearchTask().execute(kw)
    }

    private inner class SearchTask : AsyncTask<String, Void, List<Song>>() {
        override fun doInBackground(vararg params: String): List<Song> {
            return ApiClient.search(params[0])
        }

        override fun onPostExecute(result: List<Song>) {
            progress.visibility = View.GONE
            songs.clear()
            songs.addAll(result)
            adapter.notifyDataSetChanged()
            emptyText.visibility = if (result.isEmpty()) View.VISIBLE else View.GONE
        }
    }

    private inner class SongAdapter : BaseAdapter() {
        override fun getCount() = songs.size
        override fun getItem(p: Int) = songs[p]
        override fun getItemId(p: Int) = p.toLong()
        override fun getView(p: Int, convertView: View?, parent: android.view.ViewGroup): View {
            val v = convertView ?: layoutInflater.inflate(R.layout.list_item_song, parent, false)
            val s = songs[p]
            v.findViewById<TextView>(R.id.item_name).text = s.name
            v.findViewById<TextView>(R.id.item_artist).text = s.artist
            ImageLoader.load(v.findViewById(R.id.item_cover), this@SearchActivity, s.coverUrl)
            v.setOnClickListener {
                MusicPlayer.playQueue(this@SearchActivity, songs, p)
                startActivity(Intent(this@SearchActivity, PlayerActivity::class.java))
            }
            v.findViewById<ImageButton>(R.id.item_add).setOnClickListener {
                showAddMenu(it, s)
            }
            return v
        }
    }
}
