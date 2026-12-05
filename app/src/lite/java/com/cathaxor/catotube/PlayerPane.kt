package com.cathaxor.catotube

import android.net.Uri
import android.view.Gravity
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.MediaController
import android.widget.Toast
import android.widget.VideoView

internal class PlayerPane(activity: MainActivity, title: String, url: String, mime: String, headers: Map<String, String>) {
    val view = FrameLayout(activity)
    private val video = VideoView(activity)
    private val controller = MediaController(activity)

    init {
        view.addView(video, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        video.setMediaController(controller)
        controller.setAnchorView(video)
        video.setOnPreparedListener {
            controller.show()
        }
        video.setOnErrorListener { _, _, _ ->
            Toast.makeText(activity, "This media could not be played.", Toast.LENGTH_LONG).show()
            true
        }
        video.setVideoURI(Uri.parse(url), headers)
        video.start()
        val controls = activity.row().apply {
            addView(activity.button("Play") { video.start(); controller.show() }, activity.weight())
            addView(activity.button("Pause") { video.pause(); controller.show() }, activity.weight())
        }
        view.addView(controls, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
    }

    fun pause() { video.pause(); controller.hide() }
    fun pictureInPicture(enabled: Boolean) = Unit
    fun close(stop: Boolean = true) { controller.hide(); video.stopPlayback() }
}

