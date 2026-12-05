package com.cathaxor.catotube

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONObject

private val pageState = Regex(
    """<script\b[^>]*\bid=['"]__UNIVERSAL_DATA_FOR_REHYDRATION__['"][^>]*>(.*?)</script\s*>""",
    setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
)
private const val webAgent = "CATO-TUBE/1.0"

internal fun inspectTikTokPage(url: String): MediaResult? {
    val page = url.toHttpUrlOrNull() ?: return null
    if (page.host != "tiktok.com" && !page.host.endsWith(".tiktok.com")) return null
    val id = page.pathSegments.lastOrNull { it.isNotEmpty() }?.takeIf { it.all(Char::isDigit) } ?: return null
    val canonical = page.newBuilder().query(null).fragment(null).build().toString()
    val request = mediaRequest(canonical).header("User-Agent", webAgent).build()
    val html = http.newCall(request).execute().use { response ->
        if (!response.isSuccessful) return null
        response.peekBody(2L * 1024 * 1024).string()
    }
    val raw = pageState.find(html)?.groupValues?.get(1) ?: return null
    val item = JSONObject(raw).optJSONObject("__DEFAULT_SCOPE__")?.optJSONObject("webapp.video-detail")
        ?.optJSONObject("itemInfo")?.optJSONObject("itemStruct") ?: return null
    if (item.optString("id") != id || item.optBoolean("privateItem")) return null
    val formats = item.optJSONObject("video")?.optJSONArray("bitrateInfo") ?: return null
    val headers = mapOf("Referer" to canonical, "User-Agent" to webAgent)
    val variants = (0 until formats.length()).mapNotNull { index ->
        val format = formats.optJSONObject(index) ?: return@mapNotNull null
        val address = format.optJSONObject("PlayAddr") ?: return@mapNotNull null
        val width = address.optInt("Width")
        val height = address.optInt("Height")
        if (width <= 0 || height <= 0) return@mapNotNull null
        val codec = when {
            format.optString("CodecType").startsWith("h265") -> "HEVC"
            format.optString("CodecType").startsWith("h264") -> "H.264"
            else -> return@mapNotNull null
        }
        val alternatives = address.optJSONArray("UrlList") ?: return@mapNotNull null
        val playback = (0 until alternatives.length()).mapNotNull { alternatives.optString(it).toHttpUrlOrNull() }
            .firstOrNull { it.isHttps && it.host == "www.tiktok.com" } ?: return@mapNotNull null
        val quality = minOf(width, height)
        Variant("Video · ${quality}p · MP4", playback.toString(), "mp4", "video/mp4", headers,
            quality = quality, dimensions = "$width × $height", codec = codec)
    }.distinctBy { it.label to it.codec }.sortedWith(videoFormatOrder)
    if (variants.isEmpty()) return null
    val audioUrl = item.optJSONObject("music")?.optString("playUrl")?.toHttpUrlOrNull()
    val audio = audioUrl?.takeIf { it.isHttps }?.let {
        val extension = if (it.queryParameter("mime_type") == "audio_mpeg" || it.encodedPath.endsWith(".mp3"))
            "mp3" else "m4a"
        variant(it.toString(), if (extension == "mp3") "audio/mpeg" else "audio/mp4", "Audio · ${extension.uppercase()}")
            ?.copy(headers = headers)
    }
    return MediaResult(item.optString("desc").trim().ifBlank { "TikTok video" }, variants + listOfNotNull(audio))
}
