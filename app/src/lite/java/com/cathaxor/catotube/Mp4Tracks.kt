package com.cathaxor.catotube

import java.io.File

internal fun mergeMp4Tracks(video: File, audio: File, output: File, checkRunning: () -> Unit) =
    mergePlatformTracks(video, audio, output, "mp4", checkRunning)
