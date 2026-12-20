package com.ririv.infinity.androiddeviceapi

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.net.Uri
import org.json.JSONObject

object MediaPlayerStore {
    private var mediaPlayer: MediaPlayer? = null
    private var currentSource: String? = null

    @Synchronized
    fun start(context: Context, source: String) {
        stop()
        mediaPlayer = MediaPlayer().apply {
            setAudioAttributes(
                AudioAttributes.Builder()
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .build(),
            )
            setDataSource(context, Uri.parse(source))
            prepare()
            start()
        }
        currentSource = source
    }

    @Synchronized
    fun stop() {
        mediaPlayer?.runCatching {
            stop()
            reset()
            release()
        }
        mediaPlayer = null
        currentSource = null
    }

    @Synchronized
    fun info(): JSONObject {
        val player = mediaPlayer
        return JSONObject()
            .put("active", player != null)
            .put("source", currentSource)
            .put("playing", player?.isPlaying ?: false)
            .put("position", player?.currentPosition ?: 0)
            .put("duration", player?.duration ?: 0)
    }
}
