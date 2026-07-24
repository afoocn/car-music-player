package com.luanming.carmusic.player

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.IBinder
import android.os.PowerManager
import com.luanming.carmusic.MainMenuActivity
import com.luanming.carmusic.R
import com.luanming.carmusic.model.Song

/**
 * 前台保活服务：让播放器在 APP 切到后台后依然存活。
 * - 通过 startForeground 常驻通知，避免进程被系统/LMK 回收；
 * - 持有一个 PARTIAL_WAKE_LOCK，保证两首歌切换瞬间 CPU 不休眠，
 *   从而让 onCompletion -> next() -> 下一首准备/开始 的链路不被打断；
 * - 作为 MusicPlayer 的常驻监听，在歌曲变化 / 播放暂停时刷新通知，
 *   让通知栏正确显示当前播放状态与可点的上一首/播放暂停/下一首按钮；
 * - 通过 AudioManager.registerMediaButtonEventReceiver 注册媒体按键，
 *   使车机方控 / 耳机线控的上一首、下一首、播放暂停能控制本应用。
 *
 * 适用 API 17（Android 4.2）：前台服务无需 FOREGROUND_SERVICE 权限，
 * 唤醒锁需要 WAKE_LOCK 权限；通知媒体按钮用 Notification.Builder.addAction。
 */
class PlaybackService : Service(), MusicPlayer.Listener {

    private var wakeLock: PowerManager.WakeLock? = null
    private var playing = false
    private var currentSong: Song? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        // 注册媒体按键接收（4.2 方式：AudioManager 注册 + 静态声明 receiver）
        try {
            val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
            am.registerMediaButtonEventReceiver(ComponentName(this, MediaButtonReceiver::class.java))
        } catch (e: Exception) {
        }
        MusicPlayer.addListener(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        playing = MusicPlayer.isPlaying()
        startForeground(NOTIF_ID, buildNotification())
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        if (wakeLock == null) {
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "carmusic:playback")
            wakeLock?.setReferenceCounted(false)
        }
        wakeLock?.acquire()
        // 被系统杀死后尝试重启，保证后台连续播放
        return START_STICKY
    }

    override fun onDestroy() {
        try {
            val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
            am.unregisterMediaButtonEventReceiver(ComponentName(this, MediaButtonReceiver::class.java))
        } catch (e: Exception) {
        }
        MusicPlayer.removeListener(this)
        try { wakeLock?.release() } catch (e: Exception) { }
        wakeLock = null
        super.onDestroy()
    }

    // ---- MusicPlayer.Listener：随播放状态刷新通知 ----
    override fun onSongChanged(song: Song) {
        currentSong = song
        updateNotification()
    }

    override fun onPlay(song: Song) {
        currentSong = song
        playing = true
        updateNotification()
    }

    override fun onToggle(p: Boolean) {
        playing = p
        updateNotification()
    }

    override fun onStopped() {
        playing = false
        updateNotification()
    }

    private fun updateNotification() {
        try { startForeground(NOTIF_ID, buildNotification()) } catch (e: Exception) { }
    }

    private fun buildNotification(): Notification {
        val song = currentSong ?: MusicPlayer.current
        val title = song?.name ?: getString(R.string.app_name)
        val text = if (song != null) song.artist else "正在后台播放"

        val contentIntent = Intent(this, MainMenuActivity::class.java)
        contentIntent.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val pi = PendingIntent.getActivity(this, 0, contentIntent, PendingIntent.FLAG_UPDATE_CURRENT)

        val nb = Notification.Builder(this)
            .setContentTitle(title)
            .setContentText(text)
            .setSmallIcon(R.drawable.ic_notif)
            .setContentIntent(pi)
            .setOngoing(true)

        val prevPi = PendingIntent.getBroadcast(
            this, 1,
            Intent(this, MediaButtonReceiver::class.java).setAction(MediaButtonReceiver.ACTION_PREV),
            PendingIntent.FLAG_UPDATE_CURRENT
        )
        val togglePi = PendingIntent.getBroadcast(
            this, 2,
            Intent(this, MediaButtonReceiver::class.java).setAction(MediaButtonReceiver.ACTION_TOGGLE),
            PendingIntent.FLAG_UPDATE_CURRENT
        )
        val nextPi = PendingIntent.getBroadcast(
            this, 3,
            Intent(this, MediaButtonReceiver::class.java).setAction(MediaButtonReceiver.ACTION_NEXT),
            PendingIntent.FLAG_UPDATE_CURRENT
        )

        nb.addAction(R.drawable.ic_prev, getString(R.string.btn_prev), prevPi)
        nb.addAction(
            if (playing) R.drawable.ic_pause else R.drawable.ic_play,
            getString(if (playing) R.string.btn_pause else R.string.btn_play),
            togglePi
        )
        nb.addAction(R.drawable.ic_next, getString(R.string.btn_next), nextPi)

        return nb.build()
    }

    companion object {
        const val NOTIF_ID = 1001
    }
}
