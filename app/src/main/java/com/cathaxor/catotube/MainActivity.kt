package com.cathaxor.catotube

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.NotificationManager
import android.app.PictureInPictureParams
import android.app.RecoverableSecurityException
import android.content.res.Configuration
import android.content.BroadcastReceiver
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.text.TextUtils
import android.util.Rational
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.util.concurrent.Executors

private val webLink = Regex("""https?://[^\s<>]+""", RegexOption.IGNORE_CASE)
private const val PICK_FOLDER = 32
private const val CONFIRM_STORAGE_DELETE = 33
private const val PICK_MUSIC = 34
private const val PICK_VIDEO = 35

private enum class DownloadFilter(val label: String) {
    ALL("All"), ACTIVE("In progress"), SAVED("Saved");

    fun matches(item: Transfer) = when (this) {
        ALL -> true
        ACTIVE -> item.status != "Saved"
        SAVED -> item.status == "Saved"
    }
}

class MainActivity : Activity() {
    private val worker = Executors.newSingleThreadExecutor()
    private val downloads by lazy { DownloadStore(this) }
    private val storage by lazy { MediaStorage(this) }
    private val storageWorker = Executors.newSingleThreadExecutor()
    private val preferences by lazy { getSharedPreferences("settings", MODE_PRIVATE) }
    private val appearance get() = Appearance.entries.firstOrNull { it.name == preferences.getString("appearance", null) }
        ?: Appearance.DARK
    private val useDarkPalette get() = appearance.useDarkPalette(resources.configuration)
    internal val palette get() = if (useDarkPalette) darkPalette else lightPalette
    internal val backdrop get() = palette.backdrop
    internal val panel get() = palette.panel
    internal val outline get() = palette.border
    internal val ink get() = palette.ink
    internal val muted get() = palette.muted
    internal val accent get() = palette.accent
    private var screen = "Home"
    private var query = ""
    private var browserStart: String? = null
    private var browser: BrowserPane? = null
    private var player: PlayerPane? = null
    private var playerReturn = "Home"
    private var playingAudio = false
    private var pendingDelete: String? = null
    private var fileRemovalInProgress = false
    private var playerHeader: View? = null
    private var mastheadView: View? = null
    private var torrents: TorrentPane? = null
    private var activeSelection: MediaResult? = null
    private var loading = false
    private var message: String? = null
    private lateinit var content: FrameLayout
    private var transferList: LinearLayout? = null
    private var renderedTransfers = emptyList<Transfer>()
    private var activeCount: TextView? = null
    private var savedCount: TextView? = null
    private var downloadFilter = DownloadFilter.ALL
    private val changes = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = updateTransfers()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(if (useDarkPalette) R.style.AppTheme else R.style.AppThemeLight)
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 31) {
            splashScreen.setOnExitAnimationListener { splash ->
                if (android.animation.ValueAnimator.areAnimatorsEnabled()) {
                    splash.animate().alpha(0f).setDuration(160).withEndAction { splash.remove() }.start()
                } else splash.remove()
            }
        }
        window.statusBarColor = backdrop
        window.navigationBarColor = backdrop
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(changes, IntentFilter(TRANSFER_CHANGED), RECEIVER_NOT_EXPORTED)
        else @Suppress("UnspecifiedRegisterReceiverFlag") registerReceiver(changes, IntentFilter(TRANSFER_CHANGED))
        val destination = savedInstanceState?.getString("destination")
        pendingDelete = savedInstanceState?.getString("pendingDelete")
        if (destination in listOf("Home", "Downloads", "Settings", "Me", "Music", "Videos")) {
            query = savedInstanceState?.getString("query").orEmpty()
            show(requireNotNull(destination))
        } else acceptIntent(intent)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("destination", screen)
        outState.putString("query", query)
        outState.putString("pendingDelete", pendingDelete)
    }
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.action == Intent.ACTION_SEND || intent.getBooleanExtra("openDownloads", false)) {
            acceptIntent(intent)
        }
    }

    private fun acceptIntent(intent: Intent) {
        if (intent.getBooleanExtra("openDownloads", false)) {
            show("Downloads")
        } else {
            show("Home")
            if (intent.action == Intent.ACTION_SEND) {
                val link = intent.getStringExtra(Intent.EXTRA_TEXT)?.let { webLink.find(it)?.value }
                if (link != null) {
                    query = link
                    inspectLink(link)
                }
            }
        }
    }

    private fun show(destination: String) {
        if (!::content.isInitialized || screen != destination) {
            browser?.close()
            browser = null
            player?.close()
            player = null
            torrents?.close()
            torrents = null
        }
        screen = destination
        transferList = null
        renderedTransfers = emptyList()
        activeCount = null
        savedCount = null
        val layout = column().apply {
            setBackgroundColor(backdrop)
            isFocusableInTouchMode = true
            setOnApplyWindowInsetsListener { view, insets ->
                val bars = if (Build.VERSION.SDK_INT >= 30) insets.getInsets(WindowInsets.Type.systemBars())
                    else android.graphics.Insets.of(insets.systemWindowInsetLeft, insets.systemWindowInsetTop,
                        insets.systemWindowInsetRight, insets.systemWindowInsetBottom)
                view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
                insets
            }
        }
        val lightBars = if (useDarkPalette) 0 else View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or
            View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
            View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or lightBars
        val masthead = row().apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(19), dp(7), dp(17), dp(7))
            val tone = screenTone(destination)
            val icon = when (destination) {
                "Home" -> brandMark(13)
                "Player" -> iconTile(if (playingAudio) "Audio" else "Video", tone)
                "Music" -> iconTile("Audio", tone)
                "Videos" -> iconTile("Video", tone)
                else -> iconTile(destination, tone)
            }
            addView(icon, dp(40), dp(40))
            val title = when (destination) {
                "Home" -> "CATO-TUBE"
                "Player" -> if (playingAudio) "Music player" else "Video player"
                else -> destination
            }
            addView(text(title, 22, ink, true).apply {
                setPadding(dp(12), 0, 0, 0)
                letterSpacing = if (destination == "Home") 0.04f else 0f
            }, weight())
            when (destination) {
                "Player" -> {
                    if (!playingAudio && adaptivePlayback &&
                        packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)) {
                        addView(button("PiP") {
                            enterPictureInPictureMode(PictureInPictureParams.Builder()
                                .setAspectRatio(Rational(16, 9)).build())
                        })
                    }
                    addView(toneButton("Close", tone) { show(playerReturn) })
                }
                "Browse", "Torrents", "Music", "Videos" -> addView(toneButton("Close", tone) { show("Home") })
            }
        }
        mastheadView = masthead
        layout.addView(masthead)
        content = FrameLayout(this)
        layout.addView(content, LinearLayout.LayoutParams(-1, 0, 1f))
        if (destination in listOf("Home", "Downloads", "Settings", "Me")) {
            val nav = row().apply {
                setPadding(dp(5), dp(4), dp(5), dp(4))
                background = shape(palette.nav, 24, outline)
            }
            for (tab in listOf("Home", "Downloads", "Settings", "Me")) {
                nav.addView(navigationItem(tab, destination == tab), weight())
            }
            layout.addView(nav, LinearLayout.LayoutParams(-1, -2).apply {
                setMargins(dp(13), dp(5), dp(13), dp(6))
            })
        }
        setContentView(layout)
        layout.requestFocus()
        when (destination) {
            "Home" -> home()
            "Browse" -> browse()
            "Downloads" -> downloadsPage()
            "Settings" -> settings()
            "Me" -> about()
            "Music", "Videos" -> mediaLibrary(destination == "Music")
            "Torrents" -> {
                torrents = TorrentPane(this)
                content.addView(torrents!!.view)
            }
        }
    }

    private fun home() {
        val body = scrollingColumn()
        body.addView(row().apply {
            gravity = Gravity.CENTER_VERTICAL
            background = banner(0xFF16355F.toInt(), 0xFF4644AF.toInt(), 0xFF862F67.toInt())
            setPadding(dp(16), dp(12), dp(10), dp(12))
            addView(column().apply {
                addView(text("Download\nvideo & audio", 28, Color.WHITE, true).apply {
                    letterSpacing = -0.035f
                    breakStrategy = android.graphics.text.LineBreaker.BREAK_STRATEGY_SIMPLE
                })
            }, weight())
            if (resources.configuration.screenWidthDp >= 345 && resources.configuration.fontScale <= 1.25f) {
                val artSize = if (resources.configuration.screenWidthDp < 390) 88 else 104
                addView(SpectrumArt(this@MainActivity), dp(artSize), dp(artSize))
            }
        })
        val composer = card().apply {
            background = shape(panel, 23, outline)
            setPadding(dp(13), dp(13), dp(13), dp(13))
        }
        val field = input("Paste a link or search").apply {
            setText(query)
            setOnFocusChangeListener { _, _ -> query = text.toString() }
            setOnEditorActionListener { _, _, _ ->
                submit(text.toString())
                true
            }
        }
        composer.addView(row().apply {
            gravity = Gravity.CENTER_VERTICAL
            background = shape(backdrop, 16, outline)
            addView(field.apply { background = null }, weight())
            addView(toneButton("Paste", UiTone.BLUE) {
                val clipboard = getSystemService(ClipboardManager::class.java)
                val clipboardText = clipboard.primaryClip
                    ?.takeIf { it.description.hasMimeType(ClipDescription.MIMETYPE_TEXT_PLAIN) }
                    ?.getItemAt(0)?.text
                if (clipboardText != null) {
                    field.setText(clipboardText)
                    field.setSelection(field.length())
                } else field.error = "The clipboard has no link or text."
            }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(3) })
        })
        composer.addView(toneButton(if (loading) "Finding media…" else "Find media", UiTone.VIOLET, true) {
            if (field.text.isNullOrBlank()) field.error = "Enter a link or search term."
            else submit(field.text.toString())
        }.apply {
            isEnabled = !loading
            if (loading) alpha = 0.65f
        }.withTop(11))
        if (loading) composer.addView(progressBar().apply { isIndeterminate = true }.withTop(10))
        body.addView(composer.withTop(10))
        message?.let {
            body.addView(card().apply {
                addView(text(it, 14, muted))
                if (webLink.matches(query)) addView(button("Open in browser") {
                    browserStart = query
                    show("Browse")
                })
            }.withTop(12))
        }
        activeSelection?.let { result ->
            if (result.variants.isNotEmpty()) {
                body.addView(card().apply {
                    background = shape(toneBackground(UiTone.VIOLET), 23)
                    addView(mediaSummary(result.title, result.description, result.variants.first()))
                    addView(toneButton("Choose format", UiTone.VIOLET, true) { openFormats(result) }.withTop(10))
                }.withTop(13))
            } else {
                body.addView(text(result.title, 22, ink, true).withTop(20))
                if (result.description.isNotBlank()) body.addView(text(result.description, 14, muted).withTop(4))
            }
            result.commentsUrl?.let { url -> body.addView(button("Comments") { showComments(url) }.withTop(4)) }
            for (suggestion in result.suggestions.filter(String::isNotBlank).distinct()) {
                body.addView(button("Search “$suggestion”") { submit(suggestion) }.withTop(4))
            }
            if (result.variants.isEmpty() && result.links.isEmpty()) {
                body.addView(text("No results found.", 15, muted).withTop(6))
            }
            for (link in result.links) {
                body.addView(card().apply {
                    background = surface(panel, 19, outline)
                    isFocusable = true
                    setOnClickListener { inspectLink(link.url) }
                    addView(text(link.title, 16, ink, true))
                    if (link.detail.isNotBlank()) addView(text(link.detail, 14, muted).withTop(4))
                }.withTop(10))
            }
        }
        body.addView(text("Tools", 20, ink, true).withTop(20))
        val shortcuts = row()
        shortcuts.addView(shortcut("Browse", "Find media on a site", "Browse", UiTone.BLUE) {
            browserStart = null
            show("Browse")
        }, weight())
        if (adaptivePlayback) {
            shortcuts.addView(View(this), dp(10), 0)
            shortcuts.addView(shortcut("Torrents", "Magnet links and files", "Torrents", UiTone.CORAL) { show("Torrents") }, weight())
        }
        body.addView(shortcuts.withTop(10))
        body.addView(row().apply {
            addView(shortcut("Music", "Listen offline", "Audio", UiTone.GOLD) { show("Music") }, weight())
            addView(shortcut("Videos", "Watch offline", "Video", UiTone.VIOLET) { show("Videos") },
                weight().apply { marginStart = dp(10) })
        }.withTop(10))
        if (activeSelection == null && !loading) recentDownloads(body)
    }

    private fun openFormats(result: MediaResult) {
        FormatSheet(this, result, { format -> queue(result.title, format) }, { format ->
            play(result.title, format.url, format.mime, format.headers)
        }).show()
    }

    private fun recentDownloads(body: LinearLayout) {
        val recent = downloads.all().take(2)
        if (recent.isEmpty()) return
        body.addView(row().apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(text("Recent downloads", 20, ink, true), weight())
            addView(button("See all") {
                downloadFilter = DownloadFilter.ALL
                show("Downloads")
            })
        }.withTop(15))
        for (item in recent) {
            body.addView(mediaSummary(item.title, "${item.format.label}  ·  ${item.status}", item.format)
                .apply {
                    setPadding(dp(12), dp(11), dp(12), dp(11))
                    background = surface(panel, 18, outline)
                    isFocusable = true
                    setOnClickListener {
                        if (item.status == "Saved" && item.uri != null) playSaved(item)
                        else {
                            downloadFilter = DownloadFilter.ACTIVE
                            show("Downloads")
                        }
                    }
                }.withTop(8))
        }
    }

    private fun submit(input: String) {
        val text = input.trim()
        if (text.isEmpty() || loading) return
        getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(content.windowToken, 0)
        val url = webLink.find(text)?.value
        if (url != null) inspectLink(url)
        else if (adaptivePlayback) {
            loadSelection(text, search = true) { searchMedia(applicationContext, text) }
        } else {
            openSearchInBrowser(text)
        }
    }

    private fun openSearchInBrowser(text: String) {
        query = text
        browserStart = "https://www.youtube.com/results?search_query=" + Uri.encode(text)
        show("Browse")
    }

    private fun inspectLink(url: String) = loadSelection(url) { inspect(applicationContext, url) }

    private fun showComments(url: String) {
        val entries = column().apply { setPadding(dp(20), dp(12), dp(20), dp(16)) }
        entries.addView(ProgressBar(this))
        val dialog = AlertDialog.Builder(this).setTitle("Comments").setView(ScrollView(this).apply {
            addView(entries)
        }).setPositiveButton("Close", null).show()
        worker.execute {
            val result = runCatching { loadComments(url) }
            runOnUiThread {
                if (isDestroyed || !dialog.isShowing) return@runOnUiThread
                entries.removeAllViews()
                result.onSuccess { comments ->
                    if (comments.isEmpty()) entries.addView(text("No comments available.", 15))
                    for ((author, comment) in comments) {
                        entries.addView(text(author, 16, bold = true).withTop(12))
                        entries.addView(text(comment, 15, muted).withTop(4))
                    }
                }.onFailure { entries.addView(text("Could not load comments.", 15)) }
            }
        }
    }

    private fun loadSelection(input: String, search: Boolean = false, fetch: () -> MediaResult?) {
        if (loading) return
        query = input
        activeSelection = null
        message = null
        loading = true
        show("Home")
        worker.execute {
            val result = runCatching(fetch)
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                loading = false
                activeSelection = result.getOrNull()
                if (search && activeSelection == null && screen == "Home") {
                    openSearchInBrowser(input)
                    return@runOnUiThread
                }
                message = result.exceptionOrNull()?.message?.take(200)
                if (screen == "Home") {
                    show("Home")
                    activeSelection?.takeIf { it.variants.isNotEmpty() }?.let(::openFormats)
                }
            }
        }
    }

    private fun browse() {
        val address = browserStart ?: "https://www.youtube.com/"
        browser = BrowserPane(this, address, preferences.getBoolean("filter", true), ::inspectLink)
        content.addView(browser!!.view)
    }

    private fun queue(title: String, variant: Variant) {
        val record = downloads.new(title, variant, storage.folderUri)
        startTransfer(record)
        downloadFilter = DownloadFilter.ALL
        show("Downloads")
        if (Build.VERSION.SDK_INT >= 33 && !preferences.contains(DOWNLOAD_ALERTS)) {
            preferences.edit().putBoolean(DOWNLOAD_ALERTS, true).apply()
            askForNotifications()
        }
    }

    private fun startTransfer(item: Transfer) {
        try {
            if (item.status == "Failed" && item.targetFolder != storage.folderUri) {
                downloads.put(item.copy(targetFolder = storage.folderUri))
            }
            startForegroundService(Intent(this, TransferService::class.java).putExtra("id", item.id))
        } catch (error: RuntimeException) {
            downloads.put(item.copy(status = "Failed", detail = error.message))
        }
    }

    private fun downloadsPage() {
        val body = scrollingColumn()
        val activeMetric = text("0", 22, UiTone.GOLD.foreground(false), true)
        val savedMetric = text("0", 22, UiTone.MINT.foreground(false), true)
        activeCount = activeMetric
        savedCount = savedMetric
        body.addView(column().apply {
            background = banner(0xFF17336D.toInt(), 0xFF254C9F.toInt(), 0xFF4035A2.toInt())
            setPadding(dp(14), dp(10), dp(14), dp(12))
            addView(text(storage.folderLabel, 15, Color.WHITE, true).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
            addView(row().apply {
                addView(downloadMetric("Active transfers", UiTone.GOLD, activeMetric), weight())
                addView(downloadMetric("Saved files", UiTone.MINT, savedMetric), weight().apply { marginStart = dp(8) })
            }.withTop(8))
        })
        val filters = row()
        fun renderFilters() {
            filters.removeAllViews()
            for (filter in DownloadFilter.entries) {
                val tone = when (filter) {
                    DownloadFilter.ALL -> UiTone.BLUE
                    DownloadFilter.ACTIVE -> UiTone.GOLD
                    DownloadFilter.SAVED -> UiTone.MINT
                }
                filters.addView(chip(filter.label, downloadFilter == filter, tone) {
                    downloadFilter = filter
                    renderFilters()
                    updateTransfers()
                }, weight().apply { if (filter != DownloadFilter.ALL) marginStart = dp(6) })
            }
        }
        renderFilters()
        body.addView(filters.withTop(14))
        transferList = column().also { body.addView(it.withTop(6)) }
        updateTransfers()
    }

    private fun downloadMetric(label: String, tone: UiTone, number: TextView) = column().apply {
        background = shape(tone.bright, 17)
        setPadding(dp(10), dp(6), dp(10), dp(6))
        gravity = Gravity.CENTER_VERTICAL
        orientation = LinearLayout.HORIZONTAL
        addView(number)
        addView(text(label, 12, 0xFF30263E.toInt(), true), weight().apply { marginStart = dp(7) })
    }

    private fun updateTransfers() {
        val body = transferList ?: return
        val records = downloads.all()
        activeCount?.text = records.count { TransferService.isActive(it.id) }.toString()
        savedCount?.text = records.count { it.status == "Saved" }.toString()
        val items = records.filter(downloadFilter::matches)
        val previous = renderedTransfers
        renderedTransfers = items
        if (items.isNotEmpty() && previous.map(Transfer::id) == items.map(Transfer::id)) {
            items.forEachIndexed { index, item ->
                if (item != previous[index]) {
                    body.removeViewAt(index)
                    body.addView(transferCard(item).withTop(10), index)
                }
            }
            return
        }
        body.removeAllViews()
        if (items.isEmpty()) {
            val title = when (downloadFilter) {
                DownloadFilter.ALL -> "No downloads yet"
                DownloadFilter.ACTIVE -> "No downloads in progress"
                DownloadFilter.SAVED -> "No saved files yet"
            }
            body.addView(card().apply {
                gravity = Gravity.CENTER_HORIZONTAL
                setPadding(dp(17), dp(24), dp(17), dp(15))
                addView(iconTile("Downloads", UiTone.BLUE), dp(46), dp(46))
                addView(text(title, 18, ink, true).apply { gravity = Gravity.CENTER }.withTop(12))
                if (downloadFilter == DownloadFilter.ALL) addView(toneButton("Find media", UiTone.BLUE, true) {
                    show("Home")
                }.withTop(14))
            }.withTop(12))
        }
        for (item in items) body.addView(transferCard(item).withTop(10))
    }

    private fun transferCard(item: Transfer) = card().apply {
        tag = item.id
        val saved = item.status == "Saved"
        val active = TransferService.isActive(item.id)
        val statusTone = when {
            item.status == "Failed" -> UiTone.CORAL
            saved -> UiTone.MINT
            active -> UiTone.BLUE
            else -> UiTone.GOLD
        }
        addView(mediaSummary(item.title, item.format.label, item.format))
        addView(row().apply {
            gravity = Gravity.CENTER_VERTICAL
            val status = if (item.status == "Downloading" && item.format.audioUrl != null)
                "Downloading video + audio" else item.status
            addView(text(status, 12, toneColor(statusTone), true).apply {
                background = shape(toneBackground(statusTone), 10)
                setPadding(dp(9), dp(4), dp(9), dp(4))
            })
            addView(View(this@MainActivity), weight())
            if (!saved && item.progress >= 0) addView(text("${item.progress}%", 13, toneColor(statusTone), true))
        }.withTop(12))
        if (!saved && (active || item.progress >= 0)) addView(progressBar(statusTone).apply {
            isIndeterminate = item.progress < 0
            progress = item.progress.coerceAtLeast(0)
        }.withTop(6))
        item.detail?.let { addView(text(it, 13, muted).withTop(6)) }
        addView(row().apply {
            gravity = Gravity.CENTER_VERTICAL
            if (saved && item.uri != null) {
                addView(toneButton("Play", UiTone.MINT, true) { playSaved(item) }, weight())
                addView(toneButton("Share", UiTone.BLUE) { shareSaved(item) }, weight().apply { marginStart = dp(7) })
            } else if (!saved) {
                if (active || item.status == "Queued") addView(button("Pause") {
                    startService(Intent(this@MainActivity, TransferService::class.java)
                        .setAction("pause").putExtra("id", item.id))
                }, weight())
                if (!active) addView(toneButton(if (item.status == "Failed") "Retry" else "Resume", statusTone, true) {
                    startTransfer(item)
                }, weight())
            }
            if (!active) {
                val more = button("⋯") { }.apply { contentDescription = "More actions for ${item.title}" }
                more.setOnClickListener {
                    PopupMenu(this@MainActivity, more).apply {
                        menu.add(if (saved) "Remove from storage" else "Clear partial download").setOnMenuItemClickListener {
                            confirmRemove(item)
                            true
                        }
                        show()
                    }
                }
                addView(more, dp(48), -2)
            }
        }.withTop(8))
    }

    private fun playSaved(item: Transfer) {
        item.uri?.let { play(item.title, it, item.format.mime, emptyMap()) }
    }

    private fun shareSaved(item: Transfer) {
        val uri = Uri.parse(item.uri ?: return)
        val share = Intent(Intent.ACTION_SEND).setType(item.format.mime)
            .putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        startActivity(Intent.createChooser(share, "Share media"))
    }

    private fun confirmRemove(item: Transfer) {
        val saved = item.status == "Saved"
        AlertDialog.Builder(this).setTitle(if (saved) "Remove from storage?" else "Clear partial download?")
            .setMessage(if (saved) "Delete “${item.title}” from its saved folder?" else "The partial file will be deleted.")
            .setNegativeButton("Keep", null).setPositiveButton("Remove") { _, _ ->
                if (TransferService.isActive(item.id)) return@setPositiveButton
                if (saved && item.uri != null) removeFile(item)
                else finishRemoval(item)
            }.show()
    }

    private fun removeFile(item: Transfer, canAsk: Boolean = true) {
        if (pendingDelete != null || fileRemovalInProgress) return
        val uri = Uri.parse(requireNotNull(item.uri))
        fileRemovalInProgress = true
        storageWorker.execute {
            val result = runCatching { storage.delete(uri) }
            if (result.getOrNull() == true) downloads.remove(item)
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                fileRemovalInProgress = false
                if (result.getOrNull() == true) {
                    animateRemoval(item.id)
                    return@runOnUiThread
                }
                val failure = result.exceptionOrNull()
                if (canAsk && failure is SecurityException && uri.authority == MediaStore.AUTHORITY) {
                    val confirmation = runCatching {
                        if (Build.VERSION.SDK_INT >= 30) MediaStore.createDeleteRequest(contentResolver, listOf(uri))
                        else (failure as? RecoverableSecurityException)?.userAction?.actionIntent
                    }.getOrNull()
                    if (confirmation != null) {
                        pendingDelete = item.id
                        val launched = runCatching {
                            startIntentSenderForResult(confirmation.intentSender, CONFIRM_STORAGE_DELETE, null, 0, 0, 0)
                        }
                        if (launched.isSuccess) return@runOnUiThread
                        pendingDelete = null
                    }
                }
                notifyUser("Could not remove the file. Check access to its saved folder.")
            }
        }
    }

    private fun finishRemoval(item: Transfer) {
        downloads.remove(item)
        animateRemoval(item.id)
    }

    private fun animateRemoval(id: String) {
        val card = transferList?.findViewWithTag<View>(id)
        if (card != null && android.animation.ValueAnimator.areAnimatorsEnabled()) {
            card.isEnabled = false
            card.animate().alpha(0f).translationX(dp(26).toFloat()).setDuration(190).withEndAction {
                updateTransfers()
            }.start()
        } else updateTransfers()
    }

    private fun notifyUser(message: String) = Toast.makeText(this, message, Toast.LENGTH_LONG).show()

    private fun mediaLibrary(audio: Boolean) {
        val body = scrollingColumn()
        val tone = if (audio) UiTone.GOLD else UiTone.CORAL
        body.addView(toneButton(if (audio) "Open audio file" else "Open video file", tone, true) {
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType("*/*"), if (audio) PICK_MUSIC else PICK_VIDEO)
        })
        body.addView(sectionTitle("Saved on this device", tone).withTop(18))
        val saved = downloads.all().filter {
            it.status == "Saved" && it.uri != null && it.format.mime.startsWith("audio/") == audio
        }
        if (saved.isEmpty()) body.addView(text("Download a file or open one from your device.", 14, muted).withTop(10))
        for (item in saved) {
            body.addView(mediaSummary(item.title, item.format.label, item.format).apply {
                background = surface(toneBackground(tone), 19)
                setPadding(dp(12), dp(11), dp(12), dp(11))
                isFocusable = true
                setOnClickListener { playSaved(item) }
            }.withTop(9))
        }
    }

    private fun play(title: String, url: String, mime: String, headers: Map<String, String>) {
        playerReturn = screen
        playingAudio = mime.startsWith("audio/")
        show("Player")
        val wrapping = column()
        val tone = if (playingAudio) UiTone.GOLD else UiTone.CORAL
        playerHeader = row().apply {
            gravity = Gravity.CENTER_VERTICAL
            background = shape(toneBackground(tone), 14)
            setPadding(dp(8), dp(5), dp(10), dp(5))
            addView(iconTile(if (playingAudio) "Audio" else "Video", tone), dp(30), dp(30))
            addView(text(title, 15, ink, true).apply {
                setSingleLine()
                ellipsize = TextUtils.TruncateAt.MARQUEE
                marqueeRepeatLimit = -1
                isSelected = true
            }, weight().apply { marginStart = dp(8) })
            setOnClickListener {
                AlertDialog.Builder(this@MainActivity).setMessage(title).setPositiveButton("Close", null).show()
            }
        }
        wrapping.addView(playerHeader, LinearLayout.LayoutParams(-1, -2).apply {
            setMargins(dp(14), dp(3), dp(14), dp(6))
        })
        val pane = PlayerPane(this, title, url, mime, headers)
        player = pane
        wrapping.addView(pane.view, LinearLayout.LayoutParams(-1, 0, 1f))
        content.addView(wrapping)
    }

    private fun settings() {
        val body = scrollingColumn()
        body.addView(sectionTitle("Appearance", UiTone.VIOLET))
        body.addView(card().apply {
            background = shape(toneBackground(UiTone.VIOLET), 20)
            addView(text("Theme", 16, ink, true))
            addView(row().apply {
                for (mode in Appearance.entries) {
                    val tone = when (mode) {
                        Appearance.SYSTEM -> UiTone.VIOLET
                        Appearance.LIGHT -> UiTone.GOLD
                        Appearance.DARK -> UiTone.BLUE
                    }
                    addView(chip(mode.label, appearance == mode, tone) {
                        if (mode != appearance) {
                            preferences.edit().putString("appearance", mode.name).apply()
                            recreate()
                        }
                    }, weight().apply { if (mode != Appearance.SYSTEM) marginStart = dp(6) })
                }
            }.withTop(10))
        }.withTop(8))
        body.addView(sectionTitle("Media", UiTone.MINT).withTop(21))
        body.addView(preferenceCard("Browser Shields", "Block known ads, trackers and third-party cookies.",
            "Browse", "filter", UiTone.BLUE).withTop(8))
        if (adaptivePlayback) body.addView(preferenceCard("Background playback",
            "Keep playing after you leave the app.", "Audio", "backgroundPlayback", UiTone.MINT).withTop(10))
        body.addView(sectionTitle("Storage", UiTone.BLUE).withTop(21))
        body.addView(card().apply {
            background = shape(toneBackground(UiTone.BLUE), 20)
            addView(text(storage.folderLabel, 16, ink, true))
            val custom = storage.folderUri != null
            addView(text(if (custom) "New downloads go to your selected folder."
                else "The default folder is created when a file is saved.", 13, muted).withTop(4))
            addView(toneButton("Choose download folder", UiTone.BLUE, true) {
                val access = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                    Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or Intent.FLAG_GRANT_PREFIX_URI_PERMISSION
                startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).addFlags(access), PICK_FOLDER)
            }.withTop(10))
            if (custom) addView(toneButton("Use default folder", UiTone.BLUE) {
                storage.useDefault()
                show("Settings")
            }.withTop(5))
        }.withTop(8))
        body.addView(sectionTitle("Notifications", UiTone.GOLD).withTop(21))
        body.addView(preferenceCard("Download alerts", "Notify when a download finishes or fails.",
            "Downloads", DOWNLOAD_ALERTS, UiTone.GOLD, false) { enabled ->
            if (enabled) askForNotifications()
            else {
                getSystemService(NotificationManager::class.java).cancel(DOWNLOAD_ALERT_ID)
            }
        }.withTop(8))
        body.addView(toneButton("Android notification settings", UiTone.GOLD) {
            startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
        }.withTop(5))
    }

    private fun askForNotifications() {
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 10)
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 10 && grantResults.firstOrNull() != PackageManager.PERMISSION_GRANTED) {
            preferences.edit().putBoolean(DOWNLOAD_ALERTS, false).apply()
            if (screen == "Settings") show("Settings")
        }
    }

    private fun preferenceCard(
        title: String, description: String, icon: String, key: String, tone: UiTone, default: Boolean = true,
        onChanged: (Boolean) -> Unit = {},
    ) = card().apply {
        background = shape(toneBackground(tone), 20)
        addView(row().apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(iconTile(icon, tone, solid = true), dp(38), dp(38))
            addView(column().apply {
                addView(text(title, 16, ink, true))
                addView(text(description, 13, muted).withTop(3))
            }, weight().apply { marginStart = dp(10) })
            addView(android.widget.Switch(this@MainActivity).apply {
                contentDescription = title
                isChecked = preferences.getBoolean(key, default)
                minimumHeight = dp(48)
                thumbTintList = ColorStateList(
                    arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                    intArrayOf(toneColor(tone), muted)
                )
                setOnCheckedChangeListener { _, enabled ->
                    preferences.edit().putBoolean(key, enabled).apply()
                    onChanged(enabled)
                }
            }, -2, -2)
        })
    }

    private fun about() {
        val body = scrollingColumn()
        body.addView(card().apply {
            background = banner(0xFF542385.toInt(), 0xFF942E74.toInt(), 0xFFAA424B.toInt())
            setPadding(dp(19), dp(19), dp(19), dp(25))
            addView(brandMark(15), dp(52), dp(52))
            addView(text("Developer", 13, 0xFFFFD9E5.toInt(), true).withTop(15))
            addView(text("Abdur Rahaman Abdulla", 28, Color.WHITE, true).withTop(4))
            addView(text("CatHaxor", 16, 0xFFFFD785.toInt(), true).withTop(6))
        })
        body.addView(profileLink("GitHub", "@cathaxor", "GitHub", UiTone.BLUE,
            "https://github.com/cathaxor").withTop(12))
        body.addView(profileLink("Instagram", "@abdulla_trzz", "Instagram", UiTone.CORAL,
            "https://www.instagram.com/abdulla_trzz/").withTop(9))
        val version = packageManager.getPackageInfo(packageName, 0).versionName
        body.addView(card().apply {
            background = shape(toneBackground(UiTone.MINT), 20)
            addView(text("CATO-TUBE", 16, ink, true))
            addView(text("Version $version  ·  $edition", 13, toneColor(UiTone.MINT)).withTop(4))
        }.withTop(17))
    }

    private fun profileLink(title: String, handle: String, icon: String, tone: UiTone, url: String) =
        row().apply {
            gravity = Gravity.CENTER_VERTICAL
            background = surface(toneBackground(tone), 20)
            setPadding(dp(12), dp(10), dp(14), dp(10))
            addView(iconTile(icon, tone, solid = true), dp(43), dp(43))
            addView(column().apply {
                addView(text(title, 16, ink, true))
                addView(text(handle, 13, toneColor(tone)).withTop(3))
            }, weight().apply { marginStart = dp(11) })
            addView(text("↗", 20, toneColor(tone)))
            isFocusable = true
            setOnClickListener { openProfile(url) }
        }

    private fun openProfile(url: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (_: android.content.ActivityNotFoundException) {
            browserStart = url
            show("Browse")
        }
    }

    @Deprecated("Android activity result compatibility")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == CONFIRM_STORAGE_DELETE) {
            val item = pendingDelete?.let(downloads::get)
            pendingDelete = null
            if (item != null && resultCode == RESULT_OK) {
                if (Build.VERSION.SDK_INT >= 30) finishRemoval(item) else removeFile(item, canAsk = false)
            }
            return
        }
        if (resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        when (requestCode) {
            31 -> torrents?.addFile(uri)
            PICK_FOLDER -> storageWorker.execute {
                val result = runCatching { storage.chooseFolder(uri, data.flags) }
                runOnUiThread {
                    if (isDestroyed) return@runOnUiThread
                    result.onSuccess { if (screen == "Settings") show("Settings") }
                        .onFailure { notifyUser(it.message ?: "Could not use the selected folder.") }
                }
            }
            PICK_MUSIC, PICK_VIDEO -> openMediaDocument(uri, requestCode == PICK_MUSIC)
        }
    }

    private fun openMediaDocument(uri: Uri, audio: Boolean) {
        val name = runCatching {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { if (it.moveToFirst()) it.getString(0) else null }
        }.getOrNull() ?: "Local media"
        val mime = chooseLocalMime(contentResolver.getType(uri), name, audio)
        if (mime == null) {
            notifyUser(if (audio) "Choose an audio file." else "Choose a video file.")
            return
        }
        play(name, uri.toString(), mime, emptyMap())
    }

    override fun onPictureInPictureModeChanged(inPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(inPictureInPictureMode, newConfig)
        val visibility = if (inPictureInPictureMode) View.GONE else View.VISIBLE
        mastheadView?.visibility = visibility
        playerHeader?.visibility = visibility
        player?.pictureInPicture(inPictureInPictureMode)
    }

    @Deprecated("Android back dispatch compatibility")
    override fun onBackPressed() {
        if (browser?.goBack() == true) return
        if (screen == "Player") {
            show(playerReturn)
            return
        }
        if (screen != "Home") show("Home") else super.onBackPressed()
    }

    override fun onStop() {
        if (!isInPictureInPictureMode && (!adaptivePlayback || !preferences.getBoolean("backgroundPlayback", true))) {
            player?.pause()
        }
        super.onStop()
    }

    override fun onDestroy() {
        unregisterReceiver(changes)
        browser?.close()
        torrents?.close()
        player?.close(stop = isFinishing || !preferences.getBoolean("backgroundPlayback", true))
        worker.shutdownNow()
        storageWorker.shutdown()
        super.onDestroy()
    }

    private fun scrollingColumn(): LinearLayout {
        val view = column().apply { setPadding(dp(18), dp(13), dp(18), dp(24)) }
        val scroll = ScrollView(this).apply {
            clipToPadding = false
            isVerticalScrollBarEnabled = false
            addView(view)
        }
        val width = if (resources.configuration.screenWidthDp >= 600) dp(570) else -1
        content.addView(scroll, FrameLayout.LayoutParams(width, -1, Gravity.TOP or Gravity.CENTER_HORIZONTAL))
        return view
    }

    internal fun card() = column().apply {
        background = shape(panel, 19, outline)
        setPadding(dp(14), dp(13), dp(14), dp(12))
    }

    private fun brandMark(radius: Int) = ImageView(this).apply {
        background = shape(panel, radius)
        clipToOutline = true
        scaleType = ImageView.ScaleType.CENTER_CROP
        setImageResource(R.drawable.cato_tube_logo)
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    private fun shortcut(title: String, description: String, icon: String, tone: UiTone, open: () -> Unit) = card().apply {
        val labelColor = tone.foreground(false)
        background = surface(tone.bright, 23)
        setPadding(dp(13), dp(13), dp(11), dp(13))
        setOnClickListener { open() }
        isFocusable = true
        addView(row().apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(NavIcon(this@MainActivity, icon, labelColor).apply {
                background = shape(0x60FFFFFF, 12)
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, dp(37), dp(37))
            addView(text("↗", 19, labelColor).apply { gravity = Gravity.END }, weight())
        })
        addView(text(title, 17, 0xFF281938.toInt(), true).withTop(8))
        addView(text(description, 12, 0xFF443550.toInt()).withTop(3))
    }

    internal fun toneColor(tone: UiTone) = tone.foreground(useDarkPalette)
    internal fun toneBackground(tone: UiTone) = tone.background(useDarkPalette)

    private fun screenTone(tab: String) = when (tab) {
        "Downloads", "Browse", "GitHub" -> UiTone.BLUE
        "Settings" -> UiTone.MINT
        "Me", "Video", "Videos", "Player", "Instagram", "Torrents" -> UiTone.CORAL
        "Audio", "Music" -> UiTone.GOLD
        else -> UiTone.VIOLET
    }

    internal fun iconTile(icon: String, tone: UiTone = screenTone(icon), solid: Boolean = false) =
        NavIcon(this, icon, if (solid) tone.onFilled(useDarkPalette) else toneColor(tone)).apply {
        background = shape(if (solid) tone.filled(useDarkPalette) else toneBackground(tone), 12)
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    private fun sectionTitle(title: String, tone: UiTone) = row().apply {
        gravity = Gravity.CENTER_VERTICAL
        addView(View(this@MainActivity).apply {
            background = shape(toneColor(tone), 4)
        }, dp(6), dp(19))
        addView(text(title, 20, ink, true), weight().apply { marginStart = dp(9) })
    }

    private fun mediaSummary(title: String, detail: String, format: Variant) = row().apply {
        gravity = Gravity.CENTER_VERTICAL
        addView(iconTile(if (format.mime.startsWith("audio/")) "Audio" else "Video"), dp(42), dp(42))
        addView(column().apply {
            addView(text(title, 16, ink, true).apply {
                maxLines = 2
                ellipsize = android.text.TextUtils.TruncateAt.END
            })
            if (detail.isNotBlank()) addView(text(detail, 12, muted).apply {
                maxLines = 2
                ellipsize = android.text.TextUtils.TruncateAt.END
            }.withTop(3))
        }, weight().apply { marginStart = dp(10) })
    }

    internal fun chip(label: String, selected: Boolean, tone: UiTone = UiTone.VIOLET, action: () -> Unit) =
        button(label, click = action).apply {
        background = surface(if (selected) tone.filled(useDarkPalette) else panel, 15, if (selected) null else outline)
        setTextColor(if (selected) tone.onFilled(useDarkPalette) else muted)
        stateListAnimator = null
        isSelected = selected
    }

    private fun navigationItem(tab: String, selected: Boolean) = column().apply {
        gravity = Gravity.CENTER
        minimumHeight = dp(56)
        setPadding(0, dp(3), 0, dp(3))
        val tone = screenTone(tab)
        background = surface(if (selected) toneBackground(tone) else Color.TRANSPARENT, 17)
        isSelected = selected
        isFocusable = true
        contentDescription = tab
        val icon = NavIcon(this@MainActivity, tab, toneColor(tone)).apply {
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        addView(icon, dp(48), dp(29))
        addView(text(tab, 11, if (selected) toneColor(tone) else muted, selected).apply {
            gravity = Gravity.CENTER
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        })
        setOnClickListener { if (screen != tab) show(tab) }
    }

    internal fun input(hint: String) = EditText(this).apply {
        this.hint = hint
        setSingleLine()
        inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_URI
        imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_GO
        setTextColor(ink)
        setHintTextColor(muted)
        setPadding(dp(12), dp(10), dp(12), dp(10))
        background = shape(backdrop, 14, outline)
        minHeight = dp(48)
    }

    internal fun text(value: String, size: Int, color: Int = ink, bold: Boolean = false) = TextView(this).apply {
        text = value
        textSize = size.toFloat()
        setTextColor(color)
        if (bold) typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }

    internal fun button(label: String, primary: Boolean = false, click: () -> Unit) = Button(this).apply {
        text = label
        textSize = 14f
        setAllCaps(false)
        setTextColor(if (primary) palette.onAction else accent)
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        setPadding(dp(12), dp(5), dp(12), dp(5))
        minimumWidth = 0
        minWidth = 0
        minimumHeight = dp(48)
        minHeight = dp(48)
        background = surface(if (primary) palette.action else Color.TRANSPARENT, 15)
        stateListAnimator = null
        setOnClickListener { click() }
    }

    internal fun toneButton(label: String, tone: UiTone, primary: Boolean = false, click: () -> Unit) =
        button(label, click = click).apply {
            setTextColor(if (primary) tone.onFilled(useDarkPalette) else toneColor(tone))
            background = surface(if (primary) tone.filled(useDarkPalette) else toneBackground(tone), 15)
        }

    internal fun progressBar(tone: UiTone = UiTone.VIOLET) = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
        max = 100
        progressTintList = ColorStateList.valueOf(toneColor(tone))
        progressBackgroundTintList = ColorStateList.valueOf(outline)
        indeterminateTintList = ColorStateList.valueOf(toneColor(tone))
    }

    internal fun surface(color: Int, radius: Int, border: Int? = null) =
        RippleDrawable(ColorStateList.valueOf(0x337957CB), shape(color, radius, border), shape(Color.WHITE, radius))

    internal fun banner(vararg colors: Int) = GradientDrawable(GradientDrawable.Orientation.TL_BR, colors).apply {
        cornerRadius = dp(25).toFloat()
    }

    internal fun shape(color: Int, radius: Int, stroke: Int? = null) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radius).toFloat()
        if (stroke != null) setStroke(dp(1), stroke)
    }

    internal fun dp(size: Int) = (size * resources.displayMetrics.density + 0.5f).toInt()
    internal fun column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    internal fun row() = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
    internal fun weight() = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
    internal fun <T : View> T.withTop(size: Int): T = apply {
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(size) }
    }
}

