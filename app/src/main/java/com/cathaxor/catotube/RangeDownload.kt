package com.cathaxor.catotube

import android.os.SystemClock
import okhttp3.Response
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.Callable
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong

private const val minimumParallelSize = 1024L * 1024
private const val fourSegmentSize = 4L * 1024 * 1024
private val contentRange = Regex("""bytes (\d+)-(\d+)/(\d+)""")
private class RangeRejected : IOException()

internal fun rangeDirectory(file: File) = File(file.parentFile, "${file.name}.ranges")

internal fun DownloadTask.fetchInRanges(
    url: String,
    headers: Map<String, String>,
    file: File,
    update: (Int) -> Unit,
): Boolean {
    val probe = mediaRequest(url, headers).header("Accept-Encoding", "identity").header("Range", "bytes=0-0")
    val entity = execute(probe.build()) { response ->
        val range = response.byteRange()
        val validator = response.rangeValidator()
        if (response.code == 206 && range?.first == 0L && range.last == 0L &&
            range.total >= minimumParallelSize && validator != null &&
            response.header("Content-Encoding", "identity") == "identity"
        ) Entity(range.total, validator) else null
    }
    val parts = rangeDirectory(file)
    if (entity == null) {
        parts.deleteRecursively()
        return false
    }
    val marker = File(parts, "entity")
    val version = "${entity.size}\n${entity.validator.value}"
    if (!marker.isFile || marker.readText() != version) {
        check(parts.deleteRecursively()) { "Could not clear old download segments." }
        parts.mkdirs()
        marker.writeText(version)
    }
    val segmentCount = if (entity.size >= fourSegmentSize) 4 else 2
    val size = entity.size / segmentCount
    val segments = (0 until segmentCount).map { index ->
        val start = index * size
        val end = if (index == segmentCount - 1) entity.size - 1 else start + size - 1
        Segment(File(parts, "part-$index"), start, end)
    }
    val received = AtomicLong(segments.sumOf { segment ->
        if (segment.file.length() > segment.length) segment.file.delete()
        segment.file.length()
    })
    val lastUpdate = AtomicLong(0)
    val pool = Executors.newFixedThreadPool(segmentCount)
    try {
        val work = segments.map { segment ->
            Callable {
                downloadSegment(url, headers, entity, segment) { count ->
                    val total = received.addAndGet(count.toLong())
                    val now = SystemClock.elapsedRealtime()
                    val previous = lastUpdate.get()
                    if (now - previous >= 500 && lastUpdate.compareAndSet(previous, now)) {
                        update((total.toDouble() / entity.size * 100).toInt().coerceIn(0, 100))
                    }
                }
            }
        }
        val results = pool.invokeAll(work).mapNotNull { future ->
            try {
                future.get()
                null
            } catch (failure: ExecutionException) {
                failure.cause ?: failure
            }
        }
        checkRunning()
        if (results.any { it is RangeRejected }) {
            check(parts.deleteRecursively()) { "Could not clear rejected download segments." }
            return false
        }
        results.firstOrNull()?.let { throw it }
        val joined = File(parts, "joined")
        joined.outputStream().use { output ->
            val buffer = ByteArray(128 * 1024)
            for (segment in segments) segment.file.inputStream().use { input ->
                while (true) {
                    checkRunning()
                    val count = input.read(buffer)
                    if (count < 0) break
                    output.write(buffer, 0, count)
                }
            }
        }
        check(joined.length() == entity.size && joined.renameTo(file)) { "Could not join the download segments." }
        parts.deleteRecursively()
        return true
    } finally {
        pool.shutdownNow()
    }
}

private fun DownloadTask.downloadSegment(
    url: String, headers: Map<String, String>, entity: Entity, segment: Segment, update: (Int) -> Unit,
) {
    val offset = segment.file.length()
    if (offset == segment.length) return
    val start = segment.first + offset
    val request = mediaRequest(url, headers).header("Accept-Encoding", "identity")
        .header("Range", "bytes=$start-${segment.last}").header("If-Range", entity.validator.value)
    execute(request.build()) { response ->
        val range = response.byteRange()
        if (response.code == 200 || response.code == 416) throw RangeRejected()
        check(response.isSuccessful) { "Download server returned HTTP ${response.code}." }
        val returnedValidator = response.header(entity.validator.header)
        val sameEntity = returnedValidator == entity.validator.value ||
            (entity.validator.header == "ETag" && returnedValidator == null)
        if (response.code != 206 || range != ByteRange(start, segment.last, entity.size) ||
            !sameEntity || response.header("Content-Encoding", "identity") != "identity"
        ) throw RangeRejected()
        checkMediaResponse(response)
        val body = requireNotNull(response.body)
        var remaining = segment.length - offset
        body.byteStream().use { input ->
            FileOutputStream(segment.file, true).use { output ->
                val buffer = ByteArray(128 * 1024)
                while (true) {
                    checkRunning()
                    val count = input.read(buffer)
                    if (count < 0) break
                    if (count > remaining) throw RangeRejected()
                    output.write(buffer, 0, count)
                    remaining -= count
                    update(count)
                }
            }
        }
        check(remaining == 0L) { "The server ended a download segment early." }
    }
}

private fun Response.byteRange(): ByteRange? {
    val groups = contentRange.matchEntire(header("Content-Range").orEmpty())?.groupValues ?: return null
    return ByteRange(groups[1].toLongOrNull() ?: return null, groups[2].toLongOrNull() ?: return null,
        groups[3].toLongOrNull() ?: return null)
}

private fun Response.rangeValidator(): Validator? {
    val tag = header("ETag")
    if (tag != null) return tag.takeIf { it.startsWith('"') && it.endsWith('"') }?.let { Validator("ETag", it) }
    val modified = header("Last-Modified") ?: return null
    val date = header("Date") ?: return null
    // HTTP permits a date validator when the server response is at least 60 seconds newer.
    val age = runCatching {
        ZonedDateTime.parse(date, DateTimeFormatter.RFC_1123_DATE_TIME).toEpochSecond() -
            ZonedDateTime.parse(modified, DateTimeFormatter.RFC_1123_DATE_TIME).toEpochSecond()
    }.getOrNull() ?: return null
    return modified.takeIf { age >= 60 }?.let { Validator("Last-Modified", it) }
}

private data class Validator(val header: String, val value: String)
private data class Entity(val size: Long, val validator: Validator)
private data class ByteRange(val first: Long, val last: Long, val total: Long)
private data class Segment(val file: File, val first: Long, val last: Long) {
    val length = last - first + 1
}
