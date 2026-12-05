package com.cathaxor.catotube

import android.content.Context
import android.util.AtomicFile
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import org.json.JSONObject
import java.io.File

internal const val edition = "Full"
internal const val adaptivePlayback = true
private const val bundledYtDlp = "2026.11.23"

internal fun inspectSite(context: Context, url: String): MediaResult? {
    runCatching { inspectTikTokPage(url) }.getOrNull()?.let { return it }
    val newPipe = runCatching { inspectYouTube(url) }.getOrNull()
    if (newPipe?.links?.isNotEmpty() == true) return newPipe
    val extracted = runCatching { ytDlpJson(context, url) { addOption("--no-playlist") } }
        .getOrElse { return newPipe ?: throw it }
    val result = formatsFrom(extracted) ?: return newPipe
    if (newPipe == null) return result
    val variants = (newPipe.variants + result.variants).distinctBy { Triple(it.label, it.codec, it.stream) }
    return newPipe.copy(variants = variants.sortedWith(videoFormatOrder))
}

private fun formatsFrom(result: JSONObject): MediaResult? {
    val formats = result.optJSONArray("formats")
    val candidates = if (formats == null) listOf(result) else
        (0 until formats.length()).mapNotNull(formats::optJSONObject)
    val aac = candidates.lastOrNull {
        it.direct() && it.optString("ext") == "m4a" &&
            !it.hasVideo() && (it.optString("acodec").startsWith("mp4a") || it.optString("acodec") == "aac")
    }
    val webmAudio = candidates.lastOrNull {
        it.direct() && it.optString("ext") == "webm" && !it.hasVideo() &&
            it.optString("acodec") in setOf("opus", "vorbis")
    }
    val variants = candidates.asReversed().mapNotNull { format ->
        val extension = format.optString("ext")
        val kind = when {
            format.hasVideo() -> "Video"
            else -> "Audio"
        }
        val width = format.optInt("width")
        val height = format.optInt("height")
        val resolution = if (width > 0 && height > 0) minOf(width, height) else height
        val quality = if (kind == "Video") resolution.takeIf { it > 0 }?.let { "${it}p" }
            ?: when (format.optString("format_id")) {
                "hd" -> "HD"
                "sd" -> "SD"
                else -> null
            } else format.optInt("abr").takeIf { it > 0 }?.let { "${it} kbps" }
        val protocol = format.optString("protocol")
        val source = format.optString("url")
        val codec = videoCodecName(format.optString("vcodec"))
        val dimensions = if (width > 0 && height > 0) "$width × $height" else ""
        val label = listOfNotNull(kind, quality, extension.uppercase()).joinToString(" · ")
        if (format.optBoolean("has_drm")) return@mapNotNull null
        if (protocol.startsWith("m3u8")) {
            return@mapNotNull variant(source, "application/x-mpegURL", "$label · Stream")?.copy(
                headers = headers(result.optJSONObject("http_headers")) + headers(format.optJSONObject("http_headers")),
                quality = resolution,
                codec = codec,
                dimensions = dimensions,
            )
        }
        if (!format.direct()) return@mapNotNull null
        val mime = when (extension) {
            "mp4" -> if (kind == "Video") "video/mp4" else "audio/mp4"
            "webm" -> if (kind == "Video") "video/webm" else "audio/webm"
            "m4a" -> "audio/mp4"
            "mp3" -> "audio/mpeg"
            "aac" -> "audio/aac"
            "opus" -> "audio/ogg"
            "wav" -> "audio/wav"
            "flac" -> "audio/flac"
            "ogg" -> "audio/ogg"
            else -> return@mapNotNull null
        }
        val separate = format.hasVideo() && format.optString("acodec") == "none"
        val audio = if (separate) {
            when {
                extension == "mp4" && codec.isNotEmpty() -> aac
                extension == "webm" && codec in setOf("VP8", "VP9") -> webmAudio
                else -> null
            } ?: return@mapNotNull null
        } else null
        val common = headers(result.optJSONObject("http_headers"))
        Variant(label, source, extension, mime, common + headers(format.optJSONObject("http_headers")),
            audio?.optString("url"),
            if (separate) common + headers(audio?.optJSONObject("http_headers")) else emptyMap(),
            quality = resolution, dimensions = dimensions, codec = codec)
    }.distinctBy { Triple(it.label, it.codec, it.stream) }.sortedWith(videoFormatOrder)
    if (variants.isEmpty()) return null
    return MediaResult(result.optString("title", "Media"), variants)
}

internal fun searchWithYtDlp(context: Context, query: String): MediaResult? {
    val entries = ytDlpJson(context, "ytsearch12:$query") {
        addOption("--flat-playlist")
    }.optJSONArray("entries") ?: return null
    val links = (0 until entries.length()).mapNotNull { index ->
        val item = entries.optJSONObject(index) ?: return@mapNotNull null
        val url = item.optString("url")
        if (!url.startsWith("https://")) return@mapNotNull null
        MediaLink(item.optString("title", "Video"), url, item.optString("channel"))
    }
    return if (links.isEmpty()) null else MediaResult("Search results", links = links)
}

private fun ytDlpJson(context: Context, input: String, options: YoutubeDLRequest.() -> Unit): JSONObject {
    val extractor = YoutubeDL.getInstance()
    synchronized(extractor) {
        installBundledExtractor(context.applicationContext)
        extractor.init(context.applicationContext)
    }
    val request = YoutubeDLRequest(input).apply {
        addOption("--dump-single-json")
        addOption("--skip-download")
        addOption("--ignore-config")
        addOption("--no-warnings")
        addOption("--socket-timeout", "10")
        addOption("--extractor-retries", "1")
        addOption("--retries", "1")
        options()
    }
    return JSONObject(extractor.execute(request).out)
}

private fun installBundledExtractor(context: Context) {
    val version = context.getSharedPreferences("extractor", Context.MODE_PRIVATE)
    val directory = File(context.noBackupFilesDir, "youtubedl-android/yt-dlp")
    val target = File(directory, "yt-dlp")
    if (target.length() > 0 && version.getString("bundled", null) == bundledYtDlp) return
    directory.mkdirs()
    val destination = AtomicFile(target)
    val output = destination.startWrite()
    try {
        context.resources.openRawResource(R.raw.cato_ytdlp).use { it.copyTo(output) }
        destination.finishWrite(output)
    } catch (failure: Exception) {
        destination.failWrite(output)
        throw failure
    }
    version.edit().putString("bundled", bundledYtDlp).apply()
}

private fun JSONObject.hasVideo(): Boolean {
    val codec = optString("vcodec")
    if (codec.isNotBlank() && codec != "null") return codec != "none"
    return optString("ext") in setOf("mp4", "webm")
}

private fun JSONObject.direct(): Boolean =
    !optBoolean("has_drm") && optString("protocol") in setOf("https", "http") &&
        optString("url").let { it.startsWith("https://") || it.startsWith("http://") }
