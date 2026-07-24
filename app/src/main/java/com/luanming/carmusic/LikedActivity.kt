package com.luanming.carmusic

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.*
import com.luanming.carmusic.model.Song
import com.luanming.carmusic.player.MusicPlayer
import com.luanming.carmusic.util.LikedSongs

/**
 * 「我的红心」歌单：展示并播放本地 + 云端合并的红心收藏。
 * 点按列表项 → 以该列表为队列播放并从该项开始；长按列表项 → 取消红心。
 * 注：云端红心为只读合并（网易封了第三方客户端写接口），本列表内的歌曲仅作本地收藏/播放。
 */
class LikedActivity : BaseThemeActivity() {

    private lateinit var listView: ListView
    private lateinit var emptyText: TextView
    private var songs: List<Song> = emptyList()
    private lateinit var adapter: LikedAdapter

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_liked)

        listView = findViewById(R.id.lv_liked)
        emptyText = findViewById(R.id.tv_liked_empty)
        adapter = LikedAdapter()
        listView.adapter = adapter

        findViewById<Button>(R.id.btn_back).setOnClickListener { finish() }
    }

    override fun onResume() {
        super.onResume()
        songs = LikedSongs.getLikedSongs(this)
        adapter.notifyDataSetChanged()
        emptyText.visibility = if (songs.isEmpty()) View.VISIBLE else View.GONE
    }

    private inner class LikedAdapter : BaseAdapter() {
        override fun getCount() = songs.size
        override fun getItem(p: Int) = songs[p]
        override fun getItemId(p: Int) = p.toLong()

        override fun getView(p: Int, convertView: View?, parent: android.view.ViewGroup): View {
            val v = convertView ?: layoutInflater.inflate(R.layout.list_item_song, parent, false)
            val s = songs[p]
            val name = if (s.name.isBlank()) "网易云收藏 #${s.id}" else s.name
            val artist = if (s.artist.isBlank()) "未知歌手" else s.artist
            v.findViewById<TextView>(R.id.item_name).text = name
            v.findViewById<TextView>(R.id.item_artist).text = artist
            v.findViewById<ImageView>(R.id.item_cover).setImageDrawable(null)
            // 「我的红心」列表内不需要「加入」按钮，隐藏之
            v.findViewById<ImageButton>(R.id.item_add).visibility = View.GONE

            v.setOnClickListener {
                MusicPlayer.playQueue(this@LikedActivity, songs, p)
                startActivity(Intent(this@LikedActivity, PlayerActivity::class.java))
            }
            v.setOnLongClickListener {
                LikedSongs.setLiked(this@LikedActivity, s, false)
                songs = LikedSongs.getLikedSongs(this@LikedActivity)
                adapter.notifyDataSetChanged()
                emptyText.visibility = if (songs.isEmpty()) View.VISIBLE else View.GONE
                Toast.makeText(this@LikedActivity, R.string.like_local_cancel, Toast.LENGTH_SHORT).show()
                true
            }
            return v
        }
    }
}
