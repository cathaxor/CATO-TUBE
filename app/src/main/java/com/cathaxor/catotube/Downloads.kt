package com.cathaxor.catotube

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import okhttp3.Call
import org.json.JSONObject
import java.io.File
import java.io.InterruptedIOException
import java.util.UUID
import java.util.concurrent.ExecutionException
import java.util.concurrent.ExecutorCompletionService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

internal data class Transfer(
    val id: String, val title: String, val format: Variant, val status: String = "Queued",
    val progress: Int = -1, val uri: String? = null, val detail: String? = null,
    val targetFolder: String? = null,
)

internal class DownloadStore(context: Context) {
    private val prefs = context.getSharedPreferences("downloads", Context.MODE_PRIVATE)
    private val directory = File(context.filesDir, "partials")

    fun all(): List<Transfer> = prefs.all.keys.mapNotNull(::get).sortedByDescending { it.id }
    fun get(id: String): Transfer? = prefs.getString(id, null)?.let { raw ->
        runCatching {
            val data = JSONObject(raw)
            Transfer(id, data.getString("title"), Variant(
                data.getString("label"), data.getString("url"), data.getString("extension"),
                data.getString("mime"), headers(data.optJSONObject("headers")),
                data.optString("audioUrl").takeIf(String::isNotEmpty), headers(data.optJSONObject("audioHeaders")),
            ), data.getString("status"), data.optInt("progress", -1),
                data.optString("uri").takeIf(String::isNotEmpty), data.optString("detail").takeIf(String::isNotEmpty),
                data.optString("targetFolder").takeIf(String::isNotEmpty))
        }.getOrNull()
    }
    fun put(item: Transfer) {
        val format = item.format
        prefs.edit().putString(item.id, JSONObject().apply {
            put("title", item.title)
            put("label", format.label)
            put("url", format.url)
            put("extension", format.extension)
            put("mime", format.mime)
            put("headers", JSONObject(format.headers))
            put("audioUrl", format.audioUrl)
            put("audioHeaders", JSONObject(format.audioHeaders))
            put("status", item.status)
            put("progress", item.progress)
            put("uri", item.uri)
            put("detail", item.detail)
            put("targetFolder", item.targetFolder)
        }.toString()).apply()
    }

    fun new(title: String, variant: Variant, targetFolder: String?): Transfer =
        Transfer("${System.currentTimeMillis()}-${UUID.randomUUID()}", title, variant,
            targetFolder = targetFolder).also(::put)

    fun file(id: String, part: String): File {
        directory.mkdirs()
        return File(directory, "$id.$part")
    }

    fun clearParts(id: String) {
        for (part in listOf("video", "video.validator", "video.complete", "audio", "audio.validator", "audio.complete", "merged")) {
            file(id, part).delete()
        }
        rangeDirectory(file(id, "video")).deleteRecursively()
        rangeDirectory(file(id, "audio")).deleteRecursively()
    }

    fun remove(item: Transfer) {
        clearParts(item.id)
        prefs.edit().remove(item.id).apply()
    }
}

internal const val TRANSFER_CHANGED = "com.cathaxor.catotube.TRANSFER_CHANGED"
internal const val DOWNLOAD_ALERTS = "downloadAlerts"
internal const val DOWNLOAD_ALERT_ID = 19
private const val ALERT_CHANNEL = "download_results"

class TransferService : Service() {
    private val executor = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private val jobs = linkedMapOf<String, DownloadTask>()
    private val store by lazy { DownloadStore(this) }
    private val notifications by lazy { getSystemService(NotificationManager::class.java) }

    internal companion object {
        private val active = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
        fun isActive(id: String): Boolean = id in active
    }

    override fun onBind(intent: Intent?) = null
    override fun onCreate() {
        super.onCreate()
        notifications.createNotificationChannel(NotificationChannel("transfers", "Downloads", NotificationManager.IMPORTANCE_LOW))
        notifications.createNotificationChannel(NotificationChannel(
            ALERT_CHANNEL, "Download results", NotificationManager.IMPORTANCE_DEFAULT
        ))
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val id = intent?.getStringExtra("id")
        if (intent?.action == "pause") {
            if (id != null) jobs[id]?.pause()
            if (jobs.isEmpty()) stopSelf(startId)
            return START_NOT_STICKY
        }
        val item = id?.let(store::get)
        if (jobs.isEmpty()) startForeground(18, notification("Preparing download", -1, null))
        if (item == null || item.status == "Saved") {
            if (jobs.isEmpty()) stopSelf(startId)
            return START_NOT_STICKY
        }
        if (item.id in jobs) return START_NOT_STICKY
        val task = DownloadTask()
        jobs[item.id] = task
        active.add(item.id)
        report(item.copy(status = "Queued", detail = null))
        executor.execute {
            val finalState = try {
                task.checkRunning()
                report(item.copy(status = "Downloading", detail = null))
                val file = store.file(item.id, "video")
                val format = item.format
                val update = { progress: Int ->
                    report(item.copy(status = "Downloading", progress = progress, detail = null))
                }
                val exported = format.audioUrl?.let { audioUrl ->
                    val audio = store.file(item.id, "audio")
                    task.fetchPair(format, file, audioUrl, audio, update)
                    report(item.copy(status = "Combining tracks", progress = -1, detail = null))
                    store.file(item.id, "merged").also { mergeTracks(file, audio, it, format.extension, task::checkRunning) }
                } ?: file.also { task.fetch(format.url, format.headers, it, update) }
                report(item.copy(status = "Saving file", detail = null))
                val uri = publish(item, exported, task)
                item.copy(status = "Saved", progress = 100, uri = uri.toString(), detail = null)
                    .also { store.put(it); store.clearParts(item.id) }
            } catch (failure: Exception) {
                if (task.paused) item.copy(status = "Paused", progress = -1, detail = null)
                else item.copy(status = "Failed", progress = -1, detail = failure.message?.take(200) ?: "Download failed.")
            }
            main.post {
                jobs.remove(item.id)
                active.remove(item.id)
                report(finalState)
                showResultAlert(finalState)
                if (jobs.isEmpty()) {
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                }
            }
        }
        return START_NOT_STICKY
    }

    @android.annotation.SuppressLint("MissingPermission")
    private fun showResultAlert(item: Transfer) {
        if (item.status !in setOf("Saved", "Failed") ||
            !getSharedPreferences("settings", MODE_PRIVATE).getBoolean(DOWNLOAD_ALERTS, false) ||
            !notifications.areNotificationsEnabled()
        ) return
        val open = PendingIntent.getActivity(this, 1,
            Intent(this, MainActivity::class.java).putExtra("openDownloads", true),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val alert = Notification.Builder(this, ALERT_CHANNEL)
            .setSmallIcon(R.drawable.ic_cato_status)
            .setContentTitle(if (item.status == "Saved") "Download complete" else "Download failed")
            .setContentText(item.title).setContentIntent(open).setAutoCancel(true).build()
        notifications.notify(DOWNLOAD_ALERT_ID, alert)
    }

    private fun report(item: Transfer) {
        store.put(item)
        onMain {
            sendBroadcast(Intent(TRANSFER_CHANGED).setPackage(packageName))
            if (item.status in setOf("Downloading", "Combining tracks", "Saving file")) {
                notifications.notify(18, notification(item.title, item.progress, item.id))
            }
        }
    }

    private fun onMain(action: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) action() else main.post(action)
    }

    private fun notification(title: String, progress: Int, id: String?): Notification {
        val open = PendingIntent.getActivity(this, 1,
            Intent(this, MainActivity::class.java).putExtra("openDownloads", true),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val builder = Notification.Builder(this, "transfers")
            .setSmallIcon(R.drawable.ic_cato_status).setContentTitle(title)
            .setContentText("CATO-TUBE downloads").setContentIntent(open)
            .setProgress(100, progress.coerceAtLeast(0), progress < 0).setOnlyAlertOnce(true).setOngoing(true)
        if (id != null) {
            val pause = PendingIntent.getService(this, 2, Intent(this, TransferService::class.java)
                .setAction("pause").putExtra("id", id), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            builder.addAction(Notification.Action.Builder(null, "Pause", pause).build())
        }
        return builder.build()
    }

    private fun publish(item: Transfer, file: File, task: DownloadTask): Uri {
        val stem = item.title.replace(Regex("""[\\/:*?"<>|\p{Cntrl}]"""), "_").trim()
            .take(90).ifBlank { "CATO-TUBE media" }
        val extension = item.format.extension
        val name = if (stem.endsWith(".$extension", true)) stem else "$stem.$extension"
        return MediaStorage(this).publish(file, name, item.format.mime, item.targetFolder, checkRunning = task::checkRunning)
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        jobs.values.forEach(DownloadTask::pause)
        stopSelf()
    }

    override fun onDestroy() {
        jobs.values.forEach(DownloadTask::pause)
        executor.shutdown()
        super.onDestroy()
    }
}

internal class DownloadTask {
    @Volatile var paused = false
        private set
    @Volatile private var stopped = false
    private val calls = java.util.concurrent.ConcurrentHashMap.newKeySet<Call>()

    fun pause() {
        paused = true
        stopCalls()
    }

    private fun stopCalls() {
        stopped = true
        calls.forEach(Call::cancel)
    }

    fun checkRunning() {
        if (stopped) throw InterruptedIOException(if (paused) "Paused" else "Track download stopped")
    }

    fun fetch(url: String, headers: Map<String, String>, file: File, update: (Int) -> Unit) {
        checkRunning()
        val complete = File(file.parentFile, "${file.name}.complete")
        val length = file.length()
        if (length > 0 && complete.isFile && complete.readText().toLongOrNull() == length) return
        complete.delete()
        if (length > 0L || !fetchInRanges(url, headers, file, update)) fetchSequentially(url, headers, file, update)
        complete.writeText(file.length().toString())
    }

    fun fetchPair(format: Variant, video: File, audioUrl: String, audio: File, update: (Int) -> Unit) {
        val pool = Executors.newFixedThreadPool(2)
        val completion = ExecutorCompletionService<Unit>(pool)
        val progress = IntArray(2)
        val lock = Any()
        var reported = 0
        fun fetchTrack(index: Int, url: String, headers: Map<String, String>, output: File) {
            fun progressChanged(value: Int) = synchronized(lock) {
                progress[index] = value.coerceAtLeast(0)
                val next = progress.sum() / progress.size
                if (next > reported) {
                    reported = next
                    update(next)
                }
            }
            fetch(url, headers, output, ::progressChanged)
            progressChanged(100)
        }
        try {
            completion.submit { fetchTrack(0, format.url, format.headers, video) }
            completion.submit { fetchTrack(1, audioUrl, format.audioHeaders, audio) }
            repeat(2) { completion.take().get() }
        } catch (failure: Exception) {
            stopCalls()
            throw if (failure is ExecutionException) failure.cause ?: failure else failure
        } finally {
            pool.shutdown()
            pool.awaitTermination(Long.MAX_VALUE, TimeUnit.NANOSECONDS)
        }
    }

    fun <T> execute(request: okhttp3.Request, receive: (okhttp3.Response) -> T): T {
        val call = http.newCall(request)
        calls.add(call)
        try {
            checkRunning()
            return call.execute().use(receive)
        } finally {
            calls.remove(call)
        }
    }

    private fun fetchSequentially(url: String, headers: Map<String, String>, file: File, update: (Int) -> Unit) {
        val validatorFile = File(file.parentFile, "${file.name}.validator")
        val validator = if (validatorFile.isFile) validatorFile.readText().takeIf(String::isNotBlank) else null
        val offset = if (validator != null) file.length() else 0
        val request = mediaRequest(url, headers).header("Accept-Encoding", "identity")
        if (offset > 0) request.header("Range", "bytes=$offset-").header("If-Range", requireNotNull(validator))
        val reset = execute(request.build()) { response ->
                if (response.code == 416 && offset > 0) {
                    validatorFile.delete()
                    file.delete()
                    return@execute true
                }
                check(response.isSuccessful) { "Download server returned HTTP ${response.code}." }
                val resumed = response.code == 206
                val range = Regex("""bytes (\d+)-(\d+)/(\d+)""").matchEntire(response.header("Content-Range").orEmpty())
                val total = if (resumed) {
                    check(offset > 0 && range != null && range.groupValues[1].toLongOrNull() == offset &&
                        range.groupValues[2].toLongOrNull() == range.groupValues[3].toLong() - 1L &&
                        response.header("Content-Encoding", "identity") == "identity") {
                        "The server returned an unexpected byte range."
                    }
                    range.groupValues[3].toLong()
                } else response.body?.contentLength() ?: -1
                checkMediaResponse(response)
                if (!resumed) {
                    file.outputStream().close()
                    validatorFile.delete()
                    val tag = response.header("ETag")?.takeUnless { it.startsWith("W/") }
                        ?: response.header("Last-Modified")
                    if (tag != null) validatorFile.writeText(tag)
                }
                var copied = if (resumed) offset else 0
                var lastUpdate = 0L
                requireNotNull(response.body).byteStream().use { input ->
                    file.outputStream(append = true).use { output ->
                        val buffer = ByteArray(128 * 1024)
                        while (true) {
                            checkRunning()
                            val count = input.read(buffer)
                            if (count < 0) break
                            output.write(buffer, 0, count)
                            copied += count
                            val now = SystemClock.elapsedRealtime()
                            if (now - lastUpdate >= 500) {
                                lastUpdate = now
                                update(if (total > 0) (copied.toDouble() / total * 100).toInt().coerceIn(0, 100) else -1)
                            }
                        }
                    }
                }
                check(copied > 0 && (total < 0 || copied == total)) { "The server ended the transfer early." }
                false
        }
        if (reset) fetchSequentially(url, headers, file, update)
    }
}

internal fun checkMediaResponse(response: okhttp3.Response) {
    val mime = response.header("Content-Type").orEmpty().substringBefore(';').lowercase()
    check(mime !in setOf("text/html", "application/json", "application/xhtml+xml")) {
        "The server returned a web page instead of the media file."
    }
}

private fun File.outputStream(append: Boolean) = java.io.FileOutputStream(this, append)

