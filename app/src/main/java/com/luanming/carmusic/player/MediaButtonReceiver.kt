package com.luanming.carmusic.player

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.view.KeyEvent

/**
 * 统一接收两类按键事件：
 * 1) 系统/车机硬件的媒体按键（ACTION_MEDIA_BUTTON，如方控上一首/下一首/播放暂停、耳机线控）；
 * 2) 通知栏里我们自己放的控制按钮（通过自定义 action 发广播过来）。
 * 两种都转发到 MusicPlayer 单例，保证后台也能被控制。
 *
 * 注意：4.2 上要让系统把物理媒体按键派发给本应用，需在 PlaybackService 里用
 * AudioManager.registerMediaButtonEventReceiver 注册（见 PlaybackService.onCreate），
 * 并在 Manifest 中为本 receiver 声明 MEDIA_BUTTON 的 intent-filter。
 */
class MediaButtonReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_MEDIA_BUTTON -> {
                @Suppress("DEPRECATION")
                val ke = intent.getParcelableExtra<KeyEvent>(Intent.EXTRA_KEY_EVENT) ?: return
                if (ke.action != KeyEvent.ACTION_DOWN) return
                // 仅在当前有可控制的歌曲时才拦截（播放中或有已加载的曲目），
                // 否则放行广播，让其它音乐 App 正常处理，避免抢占其按键。
                if (MusicPlayer.current == null && !MusicPlayer.isPlaying()) return
                handleKey(ke.keyCode)
                // 本应用接管了按键：截断有序广播，避免被其它播放器二次响应
                if (isOrderedBroadcast) abortBroadcast()
            }
            ACTION_TOGGLE -> MusicPlayer.toggle()
            ACTION_NEXT -> MusicPlayer.next()
            ACTION_PREV -> MusicPlayer.prev()
        }
    }

    private fun handleKey(code: Int) {
        when (code) {
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
            KeyEvent.KEYCODE_HEADSETHOOK -> MusicPlayer.toggle()
            KeyEvent.KEYCODE_MEDIA_PLAY -> if (!MusicPlayer.isPlaying()) MusicPlayer.toggle()
            KeyEvent.KEYCODE_MEDIA_PAUSE -> if (MusicPlayer.isPlaying()) MusicPlayer.toggle()
            KeyEvent.KEYCODE_MEDIA_NEXT -> MusicPlayer.next()
            KeyEvent.KEYCODE_MEDIA_PREVIOUS -> MusicPlayer.prev()
        }
    }

    companion object {
        const val ACTION_TOGGLE = "com.luanming.carmusic.action.MEDIA_TOGGLE"
        const val ACTION_NEXT = "com.luanming.carmusic.action.MEDIA_NEXT"
        const val ACTION_PREV = "com.luanming.carmusic.action.MEDIA_PREV"
    }
}
