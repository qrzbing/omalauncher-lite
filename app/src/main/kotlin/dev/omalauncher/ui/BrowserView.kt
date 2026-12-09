package dev.omalauncher.ui

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import android.view.MotionEvent
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.annotation.MainThread
import androidx.annotation.WorkerThread
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.viewinterop.AndroidView
import dev.omalauncher.BuildConfig
import dev.omalauncher.system.openUrl
import dev.omalauncher.widgets.render.LocalHomeCovered
import kotlinx.coroutines.flow.distinctUntilChanged
import java.io.ByteArrayInputStream
import kotlin.math.roundToInt
import dev.omalauncher.ui.home.HomeInput
@MainThread
class EmbeddedBrowser internal constructor(
    internal val tiles: HomeInput?,
    val url: String?,
    val js: Boolean,
    val zoom: Double,
) {
    var title by mutableStateOf<String?>(null)
        private set

    var progress by mutableFloatStateOf(0f)
        private set

    var currentUrl by mutableStateOf(url.orEmpty())
        private set

    var canGoBack by mutableStateOf(false)
        private set

    var onTitle: ((String) -> Unit)? = null

    var onNavigate: ((String) -> Unit)? = null

    var onProgress: ((Double) -> Unit)? = null

    private var view: TileWebView? = null
    private var holder: Any? = null

    private var closed = false

    private var seen = true

    internal var bounds = Rect.Zero

    internal fun attach(
        host: ViewGroup,
        holder: Any,
    ): TileWebView? {
        if (closed) return null
        val v =
            view ?: create(host.context)?.also {
                view = it
                BrowserPages.live += this
                load()
            } ?: return null
        if (this.holder === holder && v.parent === host) return v
        (v.parent as? ViewGroup)?.removeView(v)
        this.holder = holder
        host.post {
            if (this.holder !== holder || v.parent === host) return@post
            host.addView(v, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            if (seen && BrowserPages.started) v.onResume()
        }
        return v
    }
    private fun create(context: Context): TileWebView? =
        try {
            TileWebView(context).also {
                configure(it)
                if (BrowserPages.started) it.resumeTimers() else it.pauseTimers()
                it.webViewClient = Client()
                it.webChromeClient = Chrome()
            }
        } catch (e: RuntimeException) {
            Log.w(TAG, "no WebView for a Browser tile", e)
            null
        }
    fun detach(holder: Any) {
        if (this.holder !== holder) return
        this.holder = null
        val v = view ?: return
        (v.parent as? ViewGroup)?.removeView(v)
        v.onPause()
    }

    internal fun shown(seen: Boolean) {
        this.seen = seen
        refresh()
    }
    internal fun refresh() {
        val v = view ?: return
        if (BrowserPages.started) v.resumeTimers() else v.pauseTimers()
        if (seen && BrowserPages.started && holder != null) v.onResume() else v.onPause()
    }

    fun focus() {
        view?.requestFocus()
    }

    fun clearFocus() {
        val v = view ?: return
        v.clearFocus()
        v.context.getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(v.windowToken, 0)
    }
    internal fun leaving() {
        val v = view ?: return
        if (!v.hasFocus()) return
        val root = v.rootView as? ViewGroup
        val was = root?.descendantFocusability
        root?.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
        try {
            v.clearFocus()
        } finally {
            if (root != null && was != null) root.descendantFocusability = was
        }
    }

    fun load(link: String = url.orEmpty()) {
        if (link.startsWith("https://")) view?.loadUrl(link)
    }

    fun back() {
        view?.let { if (it.canGoBack()) it.goBack() }
    }

    fun forward() {
        view?.let { if (it.canGoForward()) it.goForward() }
    }

    fun reload() {
        view?.reload()
    }

    fun stop() {
        view?.stopLoading()
    }

    fun close() {
        closed = true
        BrowserPages.live -= this
        tiles?.unfocused(this)
        holder = null
        view?.let {
            (it.parent as? ViewGroup)?.removeView(it)
            it.stopLoading()
            it.destroy()
        }
        view = null
    }

    private fun configure(v: WebView) {
        if (!debuggingSet) {
            WebView.setWebContentsDebuggingEnabled(BuildConfig.DEBUG)
            debuggingSet = true
        }
        v.setBackgroundColor(Palette.background.toArgb())
        val s = v.settings
        s.setJavaScriptEnabled(js)
        s.setDomStorageEnabled(js)
        s.setAllowFileAccess(false)
        s.setAllowContentAccess(false)
        s.setGeolocationEnabled(false)
        s.setSupportMultipleWindows(false)
        s.setMediaPlaybackRequiresUserGesture(true)
        s.setSupportZoom(true)
        s.setBuiltInZoomControls(true)
        s.setDisplayZoomControls(false)
        s.setTextZoom((zoom * 100).roundToInt().coerceIn(MIN_ZOOM_PERCENT, MAX_ZOOM_PERCENT))
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW)
        CookieManager.getInstance().setAcceptThirdPartyCookies(v, false)
    }

    private inner class Client : WebViewClient() {
        override fun shouldOverrideUrlLoading(
            view: WebView,
            request: WebResourceRequest,
        ): Boolean {
            val link = request.url
            return when (linkGoes(link.scheme, request.hasGesture(), request.isForMainFrame)) {
                LinkGoes.PAGE -> false
                LinkGoes.NOWHERE -> true
                LinkGoes.OTHER_APP -> {
                    view.context.openUrl(link.toString())
                    true
                }
            }
        }
        @WorkerThread
        override fun shouldInterceptRequest(
            view: WebView,
            request: WebResourceRequest,
        ): WebResourceResponse? =
            if (request.url.scheme.equals("http", ignoreCase = true)) {
                WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
            } else {
                null
            }
        override fun onRenderProcessGone(
            view: WebView,
            detail: RenderProcessGoneDetail,
        ): Boolean {
            if (view !== this@EmbeddedBrowser.view) return true
            BrowserPages.live -= this@EmbeddedBrowser
            tiles?.unfocused(this@EmbeddedBrowser)
            holder = null
            this@EmbeddedBrowser.view = null
            canGoBack = false
            (view.parent as? ViewGroup)?.removeView(view)
            view.destroy()
            return true
        }

        override fun onPageStarted(
            view: WebView,
            url: String?,
            favicon: Bitmap?,
        ) {
            show(url.orEmpty())
        }

        override fun doUpdateVisitedHistory(
            view: WebView,
            url: String?,
            isReload: Boolean,
        ) {
            show(url.orEmpty())
            canGoBack = view.canGoBack()
        }
    }

    private inner class Chrome : WebChromeClient() {
        override fun onReceivedTitle(
            view: WebView,
            title: String?,
        ) {
            val t = title?.takeIf { it.isNotBlank() } ?: return
            this@EmbeddedBrowser.title = t
            onTitle?.invoke(t)
        }

        override fun onProgressChanged(
            view: WebView,
            newProgress: Int,
        ) {
            val p = (newProgress / 100f).coerceIn(0f, 1f)
            progress = p
            onProgress?.invoke(p.toDouble())
        }
    }

    private fun show(url: String) {
        if (url.isEmpty() || url == currentUrl) return
        currentUrl = url
        onNavigate?.invoke(url)
    }

    enum class LinkGoes { PAGE, NOWHERE, OTHER_APP }

    companion object {
        private var debuggingSet = false

        private val BLOCKED = setOf("http", "file", "content", "javascript", "data")

        fun linkGoes(
            scheme: String?,
            tapped: Boolean,
            mainFrame: Boolean,
        ): LinkGoes =
            when (scheme.orEmpty().lowercase()) {
                "https" -> LinkGoes.PAGE
                in BLOCKED -> LinkGoes.NOWHERE
                else -> if (tapped && mainFrame) LinkGoes.OTHER_APP else LinkGoes.NOWHERE
            }

        private const val MIN_ZOOM_PERCENT = 50
        private const val MAX_ZOOM_PERCENT = 300

        private const val TAG = "browser"
    }
}
@MainThread
internal object BrowserPages {
    val live = HashSet<EmbeddedBrowser>()
    private var startedHomes = 0
    val started get() = startedHomes > 0

    fun started(on: Boolean) {
        val wasStarted = started
        startedHomes = if (on) startedHomes + 1 else (startedHomes - 1).coerceAtLeast(0)
        if (started != wasStarted) live.forEach { it.refresh() }
    }
}
internal class TileWebView(
    context: Context,
) : WebView(context) {
    var inert = true

    override fun dispatchTouchEvent(event: MotionEvent): Boolean = !inert && super.dispatchTouchEvent(event)
}
private class LeavingElement(
    private val browser: EmbeddedBrowser,
) : ModifierNodeElement<LeavingNode>() {
    override fun create() = LeavingNode(browser)

    override fun update(node: LeavingNode) {
        node.browser = browser
    }

    override fun equals(other: Any?) = other is LeavingElement && other.browser === browser

    override fun hashCode() = System.identityHashCode(browser)
}

private class LeavingNode(
    var browser: EmbeddedBrowser,
) : Modifier.Node() {
    override fun onDetach() {
        browser.leaving()
    }
}

@Composable
fun BrowserView(
    browser: EmbeddedBrowser,
    modifier: Modifier,
    onTitle: ((String) -> Unit)? = null,
    onNavigate: ((String) -> Unit)? = null,
    onProgress: ((Double) -> Unit)? = null,
) {
    SideEffect {
        browser.onTitle = onTitle
        browser.onNavigate = onNavigate
        browser.onProgress = onProgress
    }
    val tiles = browser.tiles
    val active = tiles != null && tiles.browser === browser
    val covered = LocalHomeCovered.current
    LaunchedEffect(browser, covered) {
        snapshotFlow { !covered() }.distinctUntilChanged().collect(browser::shown)
    }
    DisposableEffect(tiles, browser) { onDispose { if (tiles != null && tiles.browser === browser) tiles.deactivate() } }
    val background = Palette.background
    Box(
        modifier
            .onGloballyPositioned { browser.bounds = it.boundsInWindow().translate(0f, tiles?.lift ?: 0f) }
            .then(LeavingElement(browser)),
    ) {
        key(browser) {
            val holder = remember { Any() }
            AndroidView(
                factory = { FrameLayout(it) },
                update = { host ->
                    browser.attach(host, holder)?.also {
                        it.setBackgroundColor(background.toArgb())
                        it.inert = tiles != null && !active
                    }
                },
                onRelease = { browser.detach(holder) },
                modifier = Modifier.fillMaxSize(),
            )
        }
        if (tiles != null && !active) {
            Box(
                Modifier.fillMaxSize().pointerInput(browser) {
                    detectTapGestures {
                        tiles.focused(browser)
                        browser.focus()
                    }
                },
            )
        }
    }
}
