package com.cathaxor.catotube

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.File
import java.nio.ByteBuffer

internal fun mergeTracks(video: File, audio: File, output: File, extension: String, checkRunning: () -> Unit) {
    if (extension == "mp4") mergeMp4Tracks(video, audio, output, checkRunning)
    else mergePlatformTracks(video, audio, output, extension, checkRunning)
}

internal fun mergePlatformTracks(video: File, audio: File, output: File, extension: String, checkRunning: () -> Unit) {
    val webm = extension == "webm"
    val videoTypes = if (webm) setOf("video/x-vnd.on2.vp8", "video/x-vnd.on2.vp9") else setOf("video/avc")
    val audioTypes = if (webm) setOf("audio/opus", "audio/vorbis") else setOf("audio/mp4a-latm")
    val container = if (webm) MediaMuxer.OutputFormat.MUXER_OUTPUT_WEBM else MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4
    val picture = MediaExtractor()
    val sound = MediaExtractor()
    try {
        picture.setDataSource(video.absolutePath)
        sound.setDataSource(audio.absolutePath)
        val videoIndex = (0 until picture.trackCount).first {
            picture.getTrackFormat(it).getString(MediaFormat.KEY_MIME) in videoTypes
        }
        val audioIndex = (0 until sound.trackCount).first {
            sound.getTrackFormat(it).getString(MediaFormat.KEY_MIME) in audioTypes
        }
        picture.selectTrack(videoIndex)
        sound.selectTrack(audioIndex)
        val muxer = MediaMuxer(output.absolutePath, container)
        try {
            val videoFormat = picture.getTrackFormat(videoIndex)
            if (!webm && videoFormat.containsKey(MediaFormat.KEY_ROTATION)) {
                muxer.setOrientationHint(videoFormat.getInteger(MediaFormat.KEY_ROTATION))
            }
            val videoTrack = muxer.addTrack(videoFormat)
            val audioTrack = muxer.addTrack(sound.getTrackFormat(audioIndex))
            muxer.start()
            val info = MediaCodec.BufferInfo()
            copyTrackSamples(picture, sound, checkRunning) { isVideo, buffer, size, time, flags ->
                info.set(0, size, time, flags)
                muxer.writeSampleData(if (isVideo) videoTrack else audioTrack, buffer, info)
            }
            muxer.stop()
        } finally {
            muxer.release()
        }
    } finally {
        picture.release()
        sound.release()
    }
}

internal fun copyTrackSamples(
    video: MediaExtractor,
    audio: MediaExtractor,
    checkRunning: () -> Unit,
    write: (Boolean, ByteBuffer, Int, Long, Int) -> Unit,
) {
    var buffer = ByteBuffer.allocateDirect(256 * 1024)
    var wroteVideo = false
    var wroteAudio = false
    while (video.sampleTrackIndex >= 0 || audio.sampleTrackIndex >= 0) {
        checkRunning()
        val isVideo = audio.sampleTrackIndex < 0 ||
            (video.sampleTrackIndex >= 0 && video.sampleTime <= audio.sampleTime)
        val track = if (isVideo) video else audio
        val size = track.sampleSize
        require(size in 0..(32L * 1024 * 1024)) { "A media sample exceeded the supported size." }
        if (size > buffer.capacity()) buffer = ByteBuffer.allocateDirect(size.toInt())
        buffer.clear()
        val count = track.readSampleData(buffer, 0)
        check(count >= 0) { "A media track ended unexpectedly." }
        buffer.position(0)
        buffer.limit(count)
        val flags = if (track.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0)
            MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
        write(isVideo, buffer, count, track.sampleTime.coerceAtLeast(0), flags)
        if (isVideo) wroteVideo = true else wroteAudio = true
        track.advance()
    }
    check(wroteVideo && wroteAudio) { "The source did not provide both video and audio samples." }
}

