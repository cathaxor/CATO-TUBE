package com.cathaxor.catotube

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.webkit.MimeTypeMap
import android.widget.LinearLayout
import android.widget.ScrollView
import org.json.JSONObject
import org.libtorrent4j.AddTorrentParams
import org.libtorrent4j.SessionManager
import org.libtorrent4j.Sha1Hash
import org.libtorrent4j.TorrentFlags
import org.libtorrent4j.TorrentInfo
import java.io.File
import java.util.concurrent.Executors

internal class TorrentPane(private val activity: MainActivity) {
    val view = activity.column().apply { setPadding(activity.dp(18), activity.dp(12), activity.dp(18), activity.dp(16)) }
    private val manager = LibtorrentManager(activity.applicationContext)
    private val list = activity.column()
    private val status = activity.text("", 14)
    private var closed = false
    private var busy = false
    private var previous: List<TorrentEntry>? = null
    private val refresh = object : Runnable {
        override fun run() {
            if (closed) return
            if (!busy) execute { }
            view.postDelayed(this, 1_500)
        }
    }

    init {
        val magnet = activity.input("Paste a magnet link")
        view.addView(activity.card().apply {
            background = activity.shape(activity.toneBackground(UiTone.CORAL), 23)
            addView(activity.row().apply {
                gravity = android.view.Gravity.CENTER_VERTICAL
                addView(activity.iconTile("Torrents", UiTone.CORAL, solid = true), activity.dp(40), activity.dp(40))
                addView(activity.text("Add a torrent", 19, bold = true), activity.weight().apply {
                    marginStart = activity.dp(11)
                })
            }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = activity.dp(10) })
            addView(magnet, LinearLayout.LayoutParams(-1, -2).apply { topMargin = activity.dp(10) })
            addView(activity.row().apply {
                addView(activity.toneButton("Add magnet", UiTone.CORAL, true) {
                    val link = magnet.text.toString().trim()
                    if (link.isEmpty()) magnet.error = "Enter a magnet link."
                    else execute { manager.addMagnet(link) }
                }, activity.weight())
                addView(activity.toneButton("Open .torrent", UiTone.BLUE) {
                    activity.startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT)
                        .addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), 31)
                }, activity.weight().apply { marginStart = activity.dp(8) })
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = activity.dp(8) })
        })
        view.addView(status)
        view.addView(ScrollView(activity).apply { addView(list) }, LinearLayout.LayoutParams(-1, 0, 1f))
        view.post(refresh)
    }

    fun addFile(uri: Uri) = execute { manager.addFile(uri) }

    fun close() {
        closed = true
        view.removeCallbacks(refresh)
    }

    private fun execute(showError: Boolean = true, action: () -> Unit) {
        if (closed || (busy && !showError)) return
        busy = true
        LibtorrentManager.worker.execute {
            val result = runCatching {
                action()
                manager.entries()
            }
            activity.runOnUiThread {
                if (closed) return@runOnUiThread
                busy = false
                result.onSuccess { entries ->
                    if (showError) status.text = ""
                    if (entries != previous) {
                        previous = entries
                        render(entries)
                    }
                }.onFailure { status.text = it.message?.take(150) ?: "Torrent unavailable on this device." }
            }
        }
    }

    private fun render(entries: List<TorrentEntry>) {
        list.removeAllViews()
        if (entries.isEmpty()) list.addView(activity.card().apply {
            gravity = android.view.Gravity.CENTER_HORIZONTAL
            addView(activity.iconTile("Torrents"), activity.dp(40), activity.dp(40))
            addView(activity.text("No torrent transfers", 15, activity.muted).apply {
                setPadding(0, activity.dp(9), 0, 0)
            })
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = activity.dp(12) })
        for (entry in entries) {
            list.addView(activity.card().apply {
                addView(activity.text(entry.title, 17, bold = true))
                addView(activity.text(entry.status, 14))
                addView(activity.row().apply {
                    if (entry.active) addView(activity.button("Pause") { execute { manager.pause(entry.id) } })
                    else if (!entry.finished) addView(activity.button("Resume", true) { execute { manager.resume(entry.id) } })
                    if (entry.finished && !entry.saved) addView(activity.button("Save files", true) {
                        status.text = "Saving files…"
                        execute { manager.save(entry.id) }
                    })
                })
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = activity.dp(12) })
        }
    }
}

private data class TorrentEntry(
    val id: String, val title: String, val status: String, val active: Boolean,
    val finished: Boolean, val saved: Boolean,
)

private class LibtorrentManager(private val context: Context) {
    companion object {
        val worker = Executors.newSingleThreadExecutor()
        private val session by lazy { SessionManager().apply { start() } }
        private val starting = mutableMapOf<String, Long>()
    }

    private val catalog = context.getSharedPreferences("torrents", Context.MODE_PRIVATE)
    private val root = File(context.filesDir, "torrents")

    fun addMagnet(link: String) {
        require(link.startsWith("magnet:?", ignoreCase = true)) { "Enter a magnet link." }
        val params = AddTorrentParams.parseMagnetUri(link)
        val id = params.infoHashes.best.toHex()
        add(id, params.name.ifBlank { id }, link, null)
    }

    fun addFile(uri: Uri) {
        val bytes = context.contentResolver.openInputStream(uri)?.use { input ->
            val data = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                require(data.size() + count <= 8 * 1024 * 1024) { "Torrent metadata exceeds 8 MB." }
                data.write(buffer, 0, count)
            }
            data.toByteArray()
        } ?: error("Could not open the torrent file.")
        val info = TorrentInfo(bytes)
        require(info.isValid) { "Invalid torrent file." }
        add(info.infoHashes().best.toHex(), info.name(), null, bytes)
    }

    private fun add(id: String, title: String, magnet: String?, metadata: ByteArray?) {
        if (!catalog.contains(id)) {
            val directory = File(root, id).apply { mkdirs() }
            if (metadata != null) File(directory, "source.torrent").writeBytes(metadata)
            write(id, JSONObject().put("title", title).put("magnet", magnet))
        }
        if (!record(id).optBoolean("saved")) resume(id)
    }

    fun entries() = catalog.all.keys.sorted().map { id ->
        val data = record(id)
        val handle = handle(id)
        val current = handle?.status()
        val saved = data.optBoolean("saved")
        val finished = saved || current?.isFinished == true
        val pending = starting[id]?.let { android.os.SystemClock.elapsedRealtime() - it < 8_000 } == true
        if (handle != null || !pending) starting.remove(id)
        if (finished && handle != null && !handle.flagsPaused()) pause(id)
        val active = !finished && (handle?.flagsPaused() == false || (handle == null && pending))
        val label = when {
            saved -> "Saved to storage"
            finished -> "Complete · ready to save"
            current?.errorCode()?.isError == true -> current.errorCode().message
            current == null && pending -> "Starting…"
            !active -> "Paused"
            current?.hasMetadata() != true -> "Looking for peers…"
            else -> "${(current.progress() * 100).toInt()}% · ${current.numPeers()} peers"
        }
        TorrentEntry(id, current?.name()?.takeIf(String::isNotBlank) ?: data.getString("title"),
            label, active && handle != null, finished, saved)
    }

    fun pause(id: String) {
        handle(id)?.apply {
            unsetFlags(TorrentFlags.AUTO_MANAGED)
            pause()
        }
    }

    fun resume(id: String) {
        handle(id)?.let {
            it.resume()
            return
        }
        if (starting[id]?.let { android.os.SystemClock.elapsedRealtime() - it < 8_000 } == true) return
        val data = record(id)
        val directory = File(root, id)
        val payload = File(directory, "payload").apply { mkdirs() }
        val magnet = data.optString("magnet")
        if (magnet.isNotBlank()) session.download(magnet, payload, TorrentFlags.UPDATE_SUBSCRIBE)
        else session.download(TorrentInfo(File(directory, "source.torrent")), payload)
        starting[id] = android.os.SystemClock.elapsedRealtime()
    }

    fun save(id: String) {
        val handle = handle(id) ?: error("Resume this torrent before saving.")
        check(handle.status().isFinished) { "This torrent is still downloading." }
        val files = handle.torrentFile()?.files() ?: error("Torrent metadata is unavailable.")
        val directory = File(File(root, id), "payload").canonicalFile
        val record = record(id)
        val published = record.optJSONObject("published") ?: JSONObject()
        val storage = MediaStorage(context)
        val target = storage.folderUri
        for (index in 0 until files.numFiles()) {
            if (files.padFileAt(index) || published.has(index.toString())) continue
            val path = files.filePath(index)
            val source = File(directory, path).canonicalFile
            check(source.toPath().startsWith(directory.toPath()) && source.isFile &&
                source.length() == files.fileSize(index)) { "A completed file could not be read." }
            val folders = path.replace('\\', '/').split('/').dropLast(1)
                .map { it.replace(Regex("[^\\p{L}\\p{N} ._()-]"), "_").take(70).trim('.') }
                .filter { it.isNotBlank() }
            val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(source.extension.lowercase())
                ?: "application/octet-stream"
            val uri = storage.publish(source, source.name, mime, target, listOf("Torrents") + folders)
            published.put(index.toString(), uri.toString())
            write(id, record.put("published", published))
        }
        write(id, record.put("saved", true))
    }

    private fun handle(id: String) = session.find(Sha1Hash.parseHex(id))?.takeIf { it.isValid }
    private fun org.libtorrent4j.TorrentHandle.flagsPaused() = flags.and_(TorrentFlags.PAUSED).non_zero()
    private fun record(id: String) = JSONObject(requireNotNull(catalog.getString(id, null)))
    private fun write(id: String, value: JSONObject) {
        check(catalog.edit().putString(id, value.toString()).commit()) { "Could not save the torrent record." }
    }
}
