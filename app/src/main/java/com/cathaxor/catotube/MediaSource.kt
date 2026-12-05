package com.cathaxor.catotube

import android.content.Context
import android.text.Html
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit

data class Variant(
    val label: String,
    val url: String,
    val extension: String,
    val mime: String,
    val headers: Map<String, String> = emptyMap(),
    val audioUrl: String? = null,
    val audioHeaders: Map<String, String> = emptyMap(),
    val stream: Boolean = false,
    val quality: Int = 0,
    val dimensions: String = "",
    val codec: String = "",
) {
    val playable get() = audioUrl == null
}

internal val videoFormatOrder = compareBy<Variant> { it.stream }
    .thenByDescending { it.quality }
    .thenBy { if (it.codec == "H.264") 0 else 1 }

internal fun videoCodecName(value: String): String = when {
    value.startsWith("avc") || value == "h264" -> "H.264"
    value.startsWith("av01") || value == "av1" -> "AV1"
    value.startsWith("vp9") || value.startsWith("vp09") -> "VP9"
    value.startsWith("vp8") || value.startsWith("vp08") -> "VP8"
    value.startsWith("hvc") || value.startsWith("hev") || value == "h265" -> "HEVC"
    else -> ""
}

internal data class MediaLink(val title: String, val url: String, val detail: String = "")

internal data class MediaResult(
    val title: String,
    val variants: List<Variant> = emptyList(),
    val links: List<MediaLink> = emptyList(),
    val description: String = "",
    val commentsUrl: String? = null,
    val suggestions: List<String> = emptyList(),
)

internal val http = OkHttpClient.Builder()
    .connectTimeout(15, TimeUnit.SECONDS)
    .readTimeout(25, TimeUnit.SECONDS)
    .build()

private val mediaTypes = mapOf(
    "mp4" to "video/mp4", "webm" to "video/webm", "mov" to "video/quicktime",
    "mkv" to "video/x-matroska", "m4v" to "video/mp4", "ts" to "video/mp2t",
    "m2ts" to "video/mp2t", "avi" to "video/x-msvideo", "flv" to "video/x-flv", "3gp" to "video/3gpp",
    "mp3" to "audio/mpeg", "m4a" to "audio/mp4", "aac" to "audio/aac",
    "ogg" to "audio/ogg", "opus" to "audio/ogg", "wav" to "audio/wav", "flac" to "audio/flac",
    "oga" to "audio/ogg", "weba" to "audio/webm", "amr" to "audio/amr",
    "m3u8" to "application/x-mpegURL", "mpd" to "application/dash+xml",
)

internal fun chooseLocalMime(providerType: String?, name: String, audio: Boolean): String? {
    val extensionType = mediaTypes[name.substringAfterLast('.', "").lowercase()]
    val prefix = if (audio) "audio/" else "video/"
    return sequenceOf(providerType?.substringBefore(';')?.lowercase(), extensionType)
        .filterNotNull().firstOrNull {
            it.startsWith(prefix) || (!audio && it in setOf("application/x-mpegurl",
                "application/vnd.apple.mpegurl", "application/x-mpegURL", "application/dash+xml"))
        }
}

internal fun mediaExtension(url: String): String? =
    url.toHttpUrlOrNull()?.pathSegments?.lastOrNull()?.substringAfterLast('.', "")?.lowercase()
        ?.takeIf { it in mediaTypes }

internal fun variant(url: String, mime: String? = null, label: String? = null): Variant? {
    val parsed = url.toHttpUrlOrNull() ?: return null
    if (parsed.username.isNotEmpty() || parsed.password.isNotEmpty()) return null
    val type = mime?.substringBefore(';')?.trim()?.lowercase()
    val extension = mediaExtension(url) ?: when (type) {
        "application/vnd.apple.mpegurl", "application/x-mpegurl" -> "m3u8"
        "application/dash+xml" -> "mpd"
        "audio/mp4" -> "m4a"
        "audio/webm" -> "webm"
        else -> mediaTypes.entries.firstOrNull { it.value == type }?.key
    } ?: return null
    val stream = extension == "m3u8" || extension == "mpd"
    val resolvedMime = type?.takeIf { it.startsWith("audio/") && extension in setOf("webm", "mp4", "m4v") }
        ?: mediaTypes.getValue(extension)
    return Variant(label ?: extension.uppercase(), parsed.toString(), extension, resolvedMime, stream = stream)
}

internal fun mediaRequest(url: String, headers: Map<String, String> = emptyMap()): Request.Builder {
    val request = Request.Builder().url(url).header("User-Agent", "Mozilla/5.0 (Android) CATO-TUBE/0.1")
    for ((key, value) in headers) {
        if (key.lowercase() !in setOf("range", "if-range", "host", "content-length", "accept-encoding")) {
            request.header(key, value)
        }
    }
    return request
}

private val titleTag = Regex("""<title\b[^>]*>(.*?)</title\s*>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
private val mediaTag = Regex("""<(?:video|audio|source|meta)\b[^>]*>""", RegexOption.IGNORE_CASE)
private val attribute = Regex("""([\w:-]+)\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s>]+))""")

private fun unescape(value: String): String = Html.fromHtml(value, Html.FROM_HTML_MODE_LEGACY).toString()

internal fun inspect(context: Context, input: String): MediaResult {
    val url = input.toHttpUrlOrNull() ?: error("Enter a valid HTTP or HTTPS link.")
    require(url.username.isEmpty() && url.password.isEmpty()) { "Enter a link without embedded credentials." }
    variant(url.toString())?.let { return MediaResult(url.pathSegments.last(), listOf(it)) }
    val site = runCatching { inspectSite(context, url.toString()) }
    site.getOrNull()?.let { return it }
    val page = runCatching { inspectPage(url.toString()) }
    return page.getOrElse { throw site.exceptionOrNull() ?: it }
}

private fun inspectPage(url: String): MediaResult {
    http.newCall(mediaRequest(url).get().build()).execute().use { response ->
        check(response.isSuccessful) { "The server returned HTTP ${response.code}." }
        val finalUrl = response.request.url
        val type = response.header("Content-Type")
        variant(finalUrl.toString(), type)?.let {
            return MediaResult(finalUrl.pathSegments.last().ifBlank { finalUrl.host }, listOf(it))
        }
        check(type.isNullOrBlank() || type.contains("html", ignoreCase = true)) {
            "This link did not return supported media."
        }
        val html = response.peekBody(512L * 1024).string()
        val title = titleTag.find(html)?.groupValues?.get(1)?.let(::unescape)?.trim()
        val formats = mediaTag.findAll(html).mapNotNull { tag ->
            val attrs = attribute.findAll(tag.value).associate { match ->
                match.groupValues[1].lowercase() to match.groupValues.drop(2).firstOrNull { it.isNotEmpty() }.orEmpty()
            }
            val source = if (tag.value.startsWith("<meta", true)) {
                val key = attrs["property"] ?: attrs["name"]
                attrs["content"].takeIf {
                    key in setOf("og:video", "og:video:url", "og:video:secure_url", "og:audio", "og:audio:url")
                }
            } else attrs["src"]
            val resolved = source?.let(::unescape)?.let(finalUrl::resolve) ?: return@mapNotNull null
            variant(resolved.toString(), attrs["type"])
        }.distinctBy { it.url }.take(32).toList()
        check(formats.isNotEmpty()) { "No direct media was found. Try opening the page in Browse and playing the media." }
        return MediaResult(title?.takeIf(String::isNotBlank) ?: finalUrl.host, formats)
    }
}

internal fun headers(json: JSONObject?): Map<String, String> =
    json?.let { it.keys().asSequence().associateWith(it::getString) }.orEmpty()

