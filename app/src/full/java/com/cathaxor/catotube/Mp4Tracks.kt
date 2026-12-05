package com.cathaxor.catotube

import android.media.MediaExtractor
import androidx.annotation.OptIn
import androidx.media3.common.util.MediaFormatUtil
import androidx.media3.common.util.UnstableApi
import androidx.media3.muxer.BufferInfo
import androidx.media3.muxer.Mp4Muxer
import java.io.File

@OptIn(UnstableApi::class)
internal fun mergeMp4Tracks(video: File, audio: File, output: File, checkRunning: () -> Unit) {
    val picture = MediaExtractor()
    val sound = MediaExtractor()
    try {
        picture.setDataSource(video.absolutePath)
        sound.setDataSource(audio.absolutePath)
        val pictureFormat = picture.selectFirstTrack(Mp4Muxer.SUPPORTED_VIDEO_SAMPLE_MIME_TYPES)
        val soundFormat = sound.selectFirstTrack(Mp4Muxer.SUPPORTED_AUDIO_SAMPLE_MIME_TYPES)
        output.outputStream().use { stream ->
            Mp4Muxer.Builder(stream).build().use { muxer ->
                val pictureTrack = muxer.addTrack(MediaFormatUtil.createFormatFromMediaFormat(pictureFormat))
                val soundTrack = muxer.addTrack(MediaFormatUtil.createFormatFromMediaFormat(soundFormat))
                copyTrackSamples(picture, sound, checkRunning) { isVideo, buffer, size, time, flags ->
                    muxer.writeSampleData(if (isVideo) pictureTrack else soundTrack, buffer, BufferInfo(time, size, flags))
                }
            }
        }
    } finally {
        picture.release()
        sound.release()
    }
}

private fun MediaExtractor.selectFirstTrack(types: Collection<String>): android.media.MediaFormat {
    val index = (0 until trackCount).firstOrNull {
        getTrackFormat(it).getString(android.media.MediaFormat.KEY_MIME) in types
    } ?: error("This stream uses an unsupported track format.")
    selectTrack(index)
    return getTrackFormat(index)
}
