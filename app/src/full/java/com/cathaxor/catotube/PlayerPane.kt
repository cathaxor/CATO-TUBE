package com.cathaxor.catotube

import android.content.ComponentName
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import androidx.media3.ui.PlayerView
import com.google.common.util.concurrent.MoreExecutors

@androidx.annotation.OptIn(UnstableApi::class)
internal class PlayerPane(
    activity: MainActivity,
    title: String,
    url: String,
    mime: String,
    headers: Map<String, String>,
) {
    private val connection = MediaController.Builder(activity,
        SessionToken(activity, ComponentName(activity, PlaybackService::class.java))).buildAsync()
    private var controller: MediaController? = null
    private var closed = false
    private var autoplay = true
    private val music = if (mime.startsWith("audio/")) MusicControls(activity) else null
    private val video = if (music == null) PlayerView(activity).apply {
        setShowSubtitleButton(true)
        setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
    } else null
    val view: View = music?.view ?: requireNotNull(video)
    private val listener = object : Player.Listener {
        override fun onPlayerError(error: PlaybackException) {
            Toast.makeText(activity, "Playback failed · ${error.errorCodeName}", Toast.LENGTH_LONG).show()
        }
    }

    init {
        connection.addListener({
            if (!closed) {
                runCatching { connection.get() }.onSuccess { player ->
                    controller = player
                    video?.player = player
                    music?.connect(player)
                    player.addListener(listener)
                    val extras = Bundle().apply {
                        putString("mime", mime)
                        putBundle("headers", Bundle().apply { headers.forEach(::putString) })
                    }
                    player.setMediaItem(MediaItem.Builder()
                        .setMediaMetadata(MediaMetadata.Builder().setTitle(title).build())
                        .setRequestMetadata(MediaItem.RequestMetadata.Builder()
                            .setMediaUri(Uri.parse(url)).setExtras(extras).build()).build())
                    player.repeatMode = Player.REPEAT_MODE_OFF
                    player.prepare()
                    player.playWhenReady = autoplay
                }.onFailure {
                    Toast.makeText(activity, "Could not open the player.", Toast.LENGTH_LONG).show()
                }
            }
        }, MoreExecutors.directExecutor())
    }

    fun pause() {
        autoplay = false
        controller?.pause()
    }

    fun pictureInPicture(enabled: Boolean) {
        video?.useController = !enabled
    }

    fun close(stop: Boolean = true) {
        closed = true
        controller?.removeListener(listener)
        if (stop) controller?.clearMediaItems()
        music?.close()
        video?.player = null
        MediaController.releaseFuture(connection)
    }
}
