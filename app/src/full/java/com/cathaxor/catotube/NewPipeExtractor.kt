package com.cathaxor.catotube

import android.content.Context
import android.text.Html
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.StreamingService.LinkType
import org.schabi.newpipe.extractor.channel.ChannelInfo
import org.schabi.newpipe.extractor.channel.tabs.ChannelTabInfo
import org.schabi.newpipe.extractor.comments.CommentsInfo
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request
import org.schabi.newpipe.extractor.downloader.Response
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException
import org.schabi.newpipe.extractor.playlist.PlaylistInfo
import org.schabi.newpipe.extractor.search.SearchInfo
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import org.schabi.newpipe.extractor.stream.Description
import org.schabi.newpipe.extractor.stream.Stream
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem

private object NewPipeDownloader : Downloader() {
    init { NewPipe.init(this) }

    override fun execute(request: Request): Response {
        val builder = mediaRequest(request.url())
        for ((name, values) in request.headers()) {
            builder.removeHeader(name)
            values.forEach { builder.addHeader(name, it) }
        }
        val body = request.dataToSend()?.toRequestBody()
        val call = http.newCall(builder.method(request.httpMethod(), body).build())
        return call.execute().use { response ->
            if (response.code == 429) throw ReCaptchaException("The site limited requests.", request.url())
            Response(response.code, response.message, response.headers.toMultimap(),
                response.body?.string().orEmpty(), response.request.url.toString())
        }
    }
}

internal fun searchMedia(context: Context, query: String): MediaResult? {
    NewPipeDownloader
    val result = runCatching { SearchInfo.getInfo(ServiceList.YouTube.getSearchExtractor(query)) }.getOrNull()
    val links = result?.relatedItems.orEmpty().map { item ->
        MediaLink(item.name, item.url, (item as? StreamInfoItem)?.uploaderName.orEmpty())
    }
    if (links.isNotEmpty()) {
        return MediaResult("Search results", links = links,
            suggestions = listOfNotNull(result?.searchSuggestion?.takeIf { result.isCorrectedSearch }))
    }
    return runCatching { searchWithYtDlp(context, query) }.getOrNull()
}

internal fun loadComments(url: String): List<Pair<String, String>> {
    NewPipeDownloader
    return CommentsInfo.getInfo(ServiceList.YouTube, url)?.relatedItems.orEmpty().take(20).map { comment ->
        val text = comment.commentText
        val content = if (text.type() == Description.Type.HTML)
            Html.fromHtml(text.content(), Html.FROM_HTML_MODE_LEGACY).toString() else text.content()
        comment.uploaderName.orEmpty() to content.trim()
    }
}

internal fun inspectYouTube(url: String): MediaResult? {
    val host = url.toHttpUrlOrNull()?.host ?: return null
    if (host != "youtu.be" && host != "youtube.com" && !host.endsWith(".youtube.com")) return null
    NewPipeDownloader
    val service = ServiceList.YouTube
    return when (service.getLinkTypeByUrl(url)) {
        LinkType.PLAYLIST -> {
            val info = PlaylistInfo.getInfo(service, url)
            MediaResult(info.name, links = info.relatedItems.map { MediaLink(it.name, it.url, it.uploaderName) })
        }
        LinkType.CHANNEL -> {
            val info = ChannelInfo.getInfo(service, url)
            val items = info.tabs.firstOrNull()?.let { ChannelTabInfo.getInfo(service, it).relatedItems }.orEmpty()
            MediaResult(info.name, links = items.map { MediaLink(it.name, it.url) })
        }
        LinkType.STREAM -> streamInfo(StreamInfo.getInfo(service, url))
        else -> null
    }
}

private fun streamInfo(info: StreamInfo): MediaResult? {
    val audio = info.audioStreams.sortedByDescending { it.averageBitrate }
    val aac = audio.firstNotNullOfOrNull { stream ->
        if (stream.codec.orEmpty().startsWith("mp4a")) stream.directVariant("Audio") else null
    }
    val webm = audio.firstNotNullOfOrNull { stream ->
        if (stream.codec in setOf("opus", "vorbis")) stream.directVariant("Audio") else null
    }
    val choices = buildList {
        info.videoStreams.asReversed().mapNotNullTo(this) { it.videoVariant() }
        info.videoOnlyStreams.asReversed().mapNotNullTo(this) { stream ->
            val choice = stream.videoVariant() ?: return@mapNotNullTo null
            val sound = when {
                choice.extension == "mp4" && choice.codec.isNotEmpty() -> aac
                choice.extension == "webm" && choice.codec in setOf("VP8", "VP9") -> webm
                else -> null
            }
            sound?.let { choice.copy(audioUrl = it.url) }
        }
        audio.mapNotNullTo(this) { it.directVariant("Audio · ${it.averageBitrate} kbps") }
        info.hlsUrl?.let { variant(it, "application/x-mpegURL", "HLS stream") }?.let(::add)
        info.dashMpdUrl?.let { variant(it, "application/dash+xml", "DASH stream") }?.let(::add)
    }.distinctBy { Triple(it.label, it.codec, it.stream) }.sortedWith(videoFormatOrder)
    if (choices.isEmpty()) return null
    return MediaResult(info.name, choices, description = info.uploaderName.orEmpty(), commentsUrl = info.url)
}

private fun org.schabi.newpipe.extractor.stream.VideoStream.videoVariant(): Variant? {
    val dimensions = if (width > 0 && height > 0) "$width × $height" else ""
    return directVariant("Video · ${getResolution()}")?.copy(
        quality = if (dimensions.isEmpty()) getResolution().substringBefore('p').toIntOrNull() ?: 0
            else minOf(width, height),
        dimensions = dimensions,
        codec = videoCodecName(codec.orEmpty()),
    )
}

private fun Stream.directVariant(label: String): Variant? {
    if (!isUrl || deliveryMethod != DeliveryMethod.PROGRESSIVE_HTTP) return null
    val format = format ?: return null
    return variant(content, format.mimeType, "$label · ${format.suffix.uppercase()}")
}
