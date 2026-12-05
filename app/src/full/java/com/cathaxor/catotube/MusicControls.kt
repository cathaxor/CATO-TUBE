package com.cathaxor.catotube

import android.content.res.ColorStateList
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import androidx.media3.common.Player
import java.util.Locale

internal class MusicControls(private val activity: MainActivity) {
    private val progressSteps = 1000
    private var player: Player? = null
    private var scrubbing = false
    private val handler = Handler(Looper.getMainLooper())
    private val elapsed = activity.text("0:00", 13, activity.muted)
    private val duration = activity.text("–:–", 13, activity.muted)
    private val play = activity.toneButton("Play", UiTone.GOLD, true) {
        player?.let {
            if (it.isPlaying) it.pause()
            else {
                if (it.playbackState == Player.STATE_ENDED) it.seekToDefaultPosition()
                it.play()
            }
        }
    }
    private val repeat = activity.toneButton("Repeat off", UiTone.VIOLET) {
        player?.let { it.repeatMode = if (it.repeatMode == Player.REPEAT_MODE_ONE) Player.REPEAT_MODE_OFF
            else Player.REPEAT_MODE_ONE }
        update()
    }
    private val seek = SeekBar(activity).apply {
        max = progressSteps
        contentDescription = "Audio position"
        progressTintList = ColorStateList.valueOf(activity.toneColor(UiTone.GOLD))
        progressBackgroundTintList = ColorStateList.valueOf(activity.outline)
        thumbTintList = progressTintList
        setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onStartTrackingTouch(seekBar: SeekBar) { scrubbing = true }
            override fun onProgressChanged(seekBar: SeekBar, value: Int, fromUser: Boolean) {
                if (!fromUser) return
                val active = player ?: return
                val target = positionFor(active.duration, value)
                elapsed.text = timeLabel(target)
                if (!scrubbing && active.isCurrentMediaItemSeekable) active.seekTo(target)
            }
            override fun onStopTrackingTouch(seekBar: SeekBar) {
                player?.takeIf { it.isCurrentMediaItemSeekable }?.let {
                    it.seekTo(positionFor(it.duration, seekBar.progress))
                }
                scrubbing = false
            }
        })
    }

    val view = ScrollView(activity).apply {
        isFillViewport = true
        addView(activity.column().apply {
            setPadding(activity.dp(16), activity.dp(8), activity.dp(16), activity.dp(20))
            addView(activity.card().apply {
                gravity = Gravity.CENTER_HORIZONTAL
                background = activity.banner(0xFF633184.toInt(), 0xFF8B405B.toInt(), 0xFF9A582B.toInt())
                setPadding(0, activity.dp(34), 0, activity.dp(34))
                val art = activity.iconTile("Audio", UiTone.GOLD, solid = true)
                addView(art, activity.dp(90), activity.dp(90))
            })
            addView(activity.card().apply {
                addView(seek, -1, activity.dp(48))
                addView(activity.row().apply {
                    addView(elapsed, activity.weight())
                    addView(duration)
                })
                addView(activity.row().apply {
                    addView(activity.toneButton("−10s", UiTone.BLUE) { player?.seekBack() }, activity.weight())
                    addView(play, activity.weight().apply { marginStart = activity.dp(7) })
                    addView(activity.toneButton("+30s", UiTone.BLUE) { player?.seekForward() },
                        activity.weight().apply { marginStart = activity.dp(7) })
                }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = activity.dp(14) })
                addView(repeat, LinearLayout.LayoutParams(-1, -2).apply { topMargin = activity.dp(8) })
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = activity.dp(12) })
        })
    }

    private val tick = object : Runnable {
        override fun run() {
            update()
            handler.postDelayed(this, 500)
        }
    }

    fun connect(player: Player) {
        this.player = player
        handler.post(tick)
    }

    fun close() {
        handler.removeCallbacks(tick)
        player = null
    }

    private fun update() {
        val active = player ?: return
        val total = active.duration.takeIf { it > 0 }
        if (!scrubbing) {
            seek.progress = if (total == null) 0
                else ((active.currentPosition.toDouble() / total) * progressSteps).toInt().coerceIn(0, progressSteps)
            elapsed.text = timeLabel(active.currentPosition)
        }
        seek.isEnabled = total != null && active.isCurrentMediaItemSeekable
        duration.text = if (total == null) "–:–" else timeLabel(total)
        play.text = if (active.isPlaying || (active.playWhenReady && active.playbackState == Player.STATE_BUFFERING))
            "Pause" else "Play"
        repeat.text = if (active.repeatMode == Player.REPEAT_MODE_ONE) "Repeat on" else "Repeat off"
    }

    private fun positionFor(total: Long, progress: Int): Long =
        (total.coerceAtLeast(0).toDouble() * progress / progressSteps).toLong()

    private fun timeLabel(ms: Long): String {
        val seconds = ms.coerceAtLeast(0) / 1000
        return if (seconds >= 3600) String.format(Locale.ROOT, "%d:%02d:%02d",
            seconds / 3600, seconds / 60 % 60, seconds % 60)
        else String.format(Locale.ROOT, "%d:%02d", seconds / 60, seconds % 60)
    }
}
