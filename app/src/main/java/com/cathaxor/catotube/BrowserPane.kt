package com.cathaxor.catotube

import android.app.AlertDialog
import android.graphics.Color
import android.net.Uri
import android.os.Message
import android.view.Gravity
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.webkit.CookieManager
import android.widget.LinearLayout
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.ByteArrayInputStream
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

internal class BrowserPane(
    private val activity: MainActivity,
    start: String,
    private val filterAds: Boolean,
    private val inspect: (String) -> Unit,
) {
    val view = activity.column()
    private val web = WebView(activity)
    private val address = activity.input("Enter a website or search")
    private val shieldSettings = activity.getSharedPreferences("browserShields", android.content.Context.MODE_PRIVATE)
    private val shieldControl = activity.toneButton("Shields", UiTone.MINT) { configureShields() }
    @Volatile private var shieldPage = ShieldPage(null, filterAds)
    private val shieldRefreshQueued = AtomicBoolean()
    private val discovered = linkedSetOf<String>()
    private var generation = 0
    private var closed = false

    init {
        val toolbar = activity.row().apply {
            gravity = Gravity.CENTER_VERTICAL
            background = activity.shape(activity.toneBackground(UiTone.BLUE), 18)
            setPadding(activity.dp(8), activity.dp(5), activity.dp(8), activity.dp(5))
        }
        toolbar.addView(address, activity.weight())
        toolbar.addView(activity.toneButton("Go", UiTone.BLUE, true) { go() }, LinearLayout.LayoutParams(-2, -2).apply {
            marginStart = activity.dp(5)
        })
        address.setOnEditorActionListener { _, _, _ -> go(); true }
        view.addView(toolbar, LinearLayout.LayoutParams(-1, -2).apply {
            setMargins(activity.dp(12), activity.dp(5), activity.dp(12), activity.dp(8))
        })
        web.setBackgroundColor(Color.BLACK)
        web.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            javaScriptCanOpenWindowsAutomatically = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        }
        web.webChromeClient = object : WebChromeClient() {
            override fun onCreateWindow(view: WebView?, isDialog: Boolean, isUserGesture: Boolean, resultMsg: Message?) = false
        }
        web.webViewClient = object : WebViewClient() {
            override fun onPageStarted(view: WebView, url: String, favicon: android.graphics.Bitmap?) {
                synchronized(discovered) { generation++; discovered.clear() }
                address.setText(url)
                setShieldPage(url)
            }

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val url = request.url.toString()
                if (request.url.scheme !in setOf("http", "https")) return true
                if (request.isForMainFrame && mediaExtension(url) != null) {
                    inspect(url)
                    return true
                }
                return false
            }

            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                val url = request.url
                val page = shieldPage
                val target = url.toString().toHttpUrlOrNull()
                if (page.enabled && !request.isForMainFrame && target != null &&
                    BrowserShields.blocks(target, page.site)) {
                    page.blocked.incrementAndGet()
                    if (shieldRefreshQueued.compareAndSet(false, true)) this@BrowserPane.view.post {
                        shieldRefreshQueued.set(false)
                        if (!closed) refreshShieldLabel()
                    }
                    return WebResourceResponse("text/plain", "utf-8", 204, "No Content",
                        emptyMap(), ByteArrayInputStream(ByteArray(0)))
                }
                if (mediaExtension(url.toString()) != null) {
                    val page = synchronized(discovered) { generation }
                    view.post {
                        synchronized(discovered) {
                            if (!closed && page == generation && discovered.size < 24) discovered.add(url.toString())
                        }
                    }
                }
                return null
            }
        }
        val protection = activity.row().apply {
            gravity = Gravity.END
            setPadding(activity.dp(12), 0, activity.dp(12), activity.dp(5))
            addView(shieldControl)
        }
        view.addView(protection)
        web.setDownloadListener { url, _, _, _, _ ->
            if (url.toHttpUrlOrNull() != null) inspect(url)
        }
        view.addView(web, LinearLayout.LayoutParams(-1, 0, 1f))
        val controls = activity.row().apply {
            setPadding(activity.dp(12), activity.dp(8), activity.dp(12), activity.dp(8))
        }
        controls.addView(activity.toneButton("Back", UiTone.BLUE) { goBack() }, activity.weight())
        controls.addView(activity.toneButton("Find media", UiTone.VIOLET, true) { selectMedia() },
            activity.weight().apply { marginStart = activity.dp(8) })
        view.addView(controls)
        setShieldPage(start)
        web.loadUrl(start)
    }

    private fun setShieldPage(url: String) {
        val site = url.toHttpUrlOrNull()?.let(BrowserShields::site)
        val enabled = if (site == null) filterAds else shieldSettings.getBoolean(site, filterAds)
        shieldPage = ShieldPage(site, enabled)
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, !enabled)
        refreshShieldLabel()
    }

    private fun refreshShieldLabel() {
        val page = shieldPage
        shieldControl.text = if (page.enabled) "Shields · ${page.blocked.get()} blocked" else "Shields off"
    }

    private fun configureShields() {
        val page = shieldPage
        val site = page.site ?: return
        val toggle = if (page.enabled) "Turn off for this site" else "Turn on for this site"
        AlertDialog.Builder(activity).setTitle("Shields · $site")
            .setMessage(if (page.enabled) "${page.blocked.get()} ad or tracker requests blocked. Third-party cookies are off."
                else "Ad and tracker blocking is off for this site.")
            .setNegativeButton("Close", null)
            .setPositiveButton(toggle) { _, _ ->
                shieldSettings.edit().putBoolean(site, !page.enabled).apply()
                web.url?.let(::setShieldPage)
                web.reload()
            }.show()
    }

    private fun go() {
        val input = address.text.toString().trim()
        if (input.isEmpty()) return
        val url = input.toHttpUrlOrNull() ?: if (input.contains('.') && input.none(Char::isWhitespace))
            "https://$input".toHttpUrlOrNull() else null
        val target = url?.takeIf { it.username.isEmpty() && it.password.isEmpty() }?.toString()
            ?: ("https://www.youtube.com/results?search_query=" + Uri.encode(input))
        if (mediaExtension(target) != null) inspect(target) else web.loadUrl(target)
        val keyboard = activity.getSystemService(android.view.inputmethod.InputMethodManager::class.java)
        keyboard.hideSoftInputFromWindow(address.windowToken, 0)
        address.clearFocus()
    }

    private fun selectMedia() {
        val page = web.url?.takeIf { it.toHttpUrlOrNull() != null } ?: return
        val urls = synchronized(discovered) { discovered.toList() }
        if (urls.isEmpty()) {
            inspect(page)
            return
        }
        val labels = listOf("Inspect current page") + urls.map { url ->
            val parsed = url.toHttpUrlOrNull()
            "${mediaExtension(url)?.uppercase()} · ${parsed?.host}/${parsed?.pathSegments?.lastOrNull().orEmpty()}"
        }
        AlertDialog.Builder(activity).setTitle("Media on this page").setItems(labels.toTypedArray()) { _, choice ->
            inspect(if (choice == 0) page else urls[choice - 1])
        }.setNegativeButton("Close", null).show()
    }

    fun goBack(): Boolean {
        if (!web.canGoBack()) return false
        web.goBack()
        return true
    }

    fun close() {
        closed = true
        web.stopLoading()
        view.removeView(web)
        web.destroy()
    }

    private data class ShieldPage(val site: String?, val enabled: Boolean, val blocked: AtomicInteger = AtomicInteger())
}

