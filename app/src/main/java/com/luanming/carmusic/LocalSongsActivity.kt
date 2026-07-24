package com.luanming.carmusic

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.*
import com.luanming.carmusic.model.Song
import com.luanming.carmusic.player.MusicPlayer
import com.luanming.carmusic.util.LocalStore

class LocalSongsActivity : BaseThemeActivity() {

    private lateinit var listView: ListView
    private lateinit var emptyText: TextView
    private var songs: List<LocalStore.LocalSong> = emptyList()
    private lateinit var adapter: LocalSongAdapter

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_local_songs)

        listView = findViewById(R.id.lv_local)
        emptyText = findViewById(R.id.tv_local_empty)
        adapter = LocalSongAdapter()
        listView.adapter = adapter

        findViewById<Button>(R.id.btn_back).setOnClickListener { finish() }
        findViewById<Button>(R.id.btn_go_scan).setOnClickListener {
            startActivity(Intent(this, LocalScanActivity::class.java))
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

    override fun onResume() {
        super.onResume()
        songs = LocalStore.load(this)
        adapter.notifyDataSetChanged()
        emptyText.visibility = if (songs.isEmpty()) View.VISIBLE else View.GONE
    }

    private inner class LocalSongAdapter : BaseAdapter() {
        override fun getCount() = songs.size
        override fun getItem(p: Int) = songs[p]
        override fun getItemId(p: Int) = p.toLong()
        override fun getView(p: Int, convertView: View?, parent: android.view.ViewGroup): View {
            val v = convertView ?: layoutInflater.inflate(R.layout.list_item_song, parent, false)
            val s = songs[p]
            val artist = if (s.artist.isBlank()) "未知歌手" else s.artist
            v.findViewById<TextView>(R.id.item_name).text = s.title
            v.findViewById<TextView>(R.id.item_artist).text = artist
            v.findViewById<ImageView>(R.id.item_cover).setImageDrawable(null)
            v.setOnClickListener {
                val queue = songs.map {
                    Song(
                        id = System.currentTimeMillis(),
                        name = it.title,
                        artist = if (it.artist.isBlank()) "未知歌手" else it.artist,
                        album = it.album,
                        coverUrl = "",
                        localPath = it.path
                    )
                }
                MusicPlayer.playQueue(this@LocalSongsActivity, queue, p)
                startActivity(Intent(this@LocalSongsActivity, PlayerActivity::class.java))
            }
            val song = Song(
                id = System.currentTimeMillis(),
                name = s.title,
                artist = artist,
                album = s.album,
                coverUrl = "",
                localPath = s.path
            )
            v.findViewById<ImageButton>(R.id.item_add).setOnClickListener {
                showAddMenu(it, song)
            }
            return v
        }
    }
}
