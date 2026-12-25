package app.perigee.reader

import android.annotation.SuppressLint
import android.app.ActivityManager
import android.content.Context
import android.graphics.Color
import android.graphics.Rect
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.ActionMode
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.WebViewAssetLoader
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import androidx.webkit.WebViewStartUpConfig
import app.perigee.App
import app.perigee.BuildConfig
import app.perigee.core.J
import app.perigee.core.parseObj
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.resume

/** What a sheet of paper needs from the book that is printed on it. */
interface Print {
    fun file(): java.io.InputStream?
    fun font(path: String): java.io.InputStream?
    fun heard(type: String, data: J)
    /** Android's web engine stopped. It runs in a process of its own, so the app lives on. */
    fun torn()
}

/**
 * The page an ebook is drawn on: a WebView with the page engine loaded in it. Laying one out takes longer than reading the book into it, so
 * when a book is likely to be opened soon, one lies ready.
 */
@SuppressLint("SetJavaScriptEnabled")
class Paper(context: Context) {
    var print: Print? = null
    /** Done when the page engine can take a book. */
    val ready = CompletableDeferred<Unit>()

    private val loader = WebViewAssetLoader.Builder().addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(App.it))
        .addPathHandler("/book/") { print?.file()?.let { WebResourceResponse("application/octet-stream", null, it) } }
        .addPathHandler("/font/") { path -> print?.font(path)?.let { WebResourceResponse("font/ttf", null, 200, "OK", mapOf("Access-Control-Allow-Origin" to "*"), it) } }.build()

    val web: WebView = object : WebView(context.applicationContext) {
        // The app draws its own bar for selected text. The phone's handles stay.
        override fun startActionMode(callback: ActionMode.Callback, type: Int): ActionMode? = super.startActionMode(Quiet(callback), type)
        override fun startActionMode(callback: ActionMode.Callback): ActionMode? = super.startActionMode(Quiet(callback))
    }

    init {
        web.layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        web.setBackgroundColor(Color.TRANSPARENT)
        web.isVerticalScrollBarEnabled = false; web.isHorizontalScrollBarEnabled = false; web.overScrollMode = View.OVER_SCROLL_NEVER
        web.settings.apply { javaScriptEnabled = true; domStorageEnabled = false; allowFileAccess = false; allowContentAccess = false; cacheMode = WebSettings.LOAD_NO_CACHE; textZoom = 100; setSupportZoom(false); setGeolocationEnabled(false); mediaPlaybackRequiresUserGesture = true }
        web.addJavascriptInterface(Host(), "Host")
        web.webViewClient = object : WebViewClient() {
            // Everything comes from the app itself. A book that asks for something on the internet gets nothing.
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? = engine(request.url) ?: loader.shouldInterceptRequest(request.url) ?: if (request.url.scheme == "blob" || request.url.scheme == "data") null else WebResourceResponse("text/plain", null, 404, "Not found", emptyMap(), "".byteInputStream())
            // The page itself never goes anywhere. Only the frame inside it does, to the chapters the engine has unpacked. Refusing that costs a second for
            // every chapter, because the engine then waits before it takes another way.
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = request.isForMainFrame || request.url.scheme != "blob"
            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean { val p = print; if (p != null) p.torn() else if (spare === this@Paper) { spare = null; web.destroy() }; return true }
        }
        WebView.setWebContentsDebuggingEnabled(BuildConfig.DEBUG)
        web.loadUrl("https://appassets.androidplatform.net/assets/reader/index.html")
    }

    /**
     * Gives the page back. All pages of the app share one process of Android's web engine, so one that is still busy with an endless chapter would keep
     * the next book waiting. If it doesn't answer, that process is ended. The next page gets a new one.
     */
    fun away() {
        print = null; (web.parent as? ViewGroup)?.removeView(web); var there = true
        fun end() { if (there) { there = false; web.loadUrl("about:blank"); web.destroy() } }
        web.evaluateJavascript("1") { end() }
        Handler(Looper.getMainLooper()).postDelayed({ if (there) { stop(); end() } }, 2500)
    }
    /** Ends the web engine under all pages. Each of them hears of it in [Print.torn]. */
    fun stop() { runCatching { if (WebViewFeature.isFeatureSupported(WebViewFeature.GET_WEB_VIEW_RENDERER) && WebViewFeature.isFeatureSupported(WebViewFeature.WEB_VIEW_RENDERER_TERMINATE)) WebViewCompat.getWebViewRenderProcess(web)?.terminate() } }

    private inner class Host {
        private val main = Handler(Looper.getMainLooper())
        @JavascriptInterface fun post(type: String, data: String) { main.post { if (type == "ready") ready.complete(Unit) else print?.heard(type, parseObj(data)) } }
    }

    private class Quiet(private val real: ActionMode.Callback) : ActionMode.Callback2() {
        override fun onCreateActionMode(mode: ActionMode, menu: Menu): Boolean { real.onCreateActionMode(mode, menu); menu.clear(); return true }
        override fun onPrepareActionMode(mode: ActionMode, menu: Menu): Boolean { menu.clear(); return true }
        override fun onActionItemClicked(mode: ActionMode, item: MenuItem) = false
        override fun onDestroyActionMode(mode: ActionMode) = real.onDestroyActionMode(mode)
        override fun onGetContentRect(mode: ActionMode, view: View, out: Rect) = if (real is ActionMode.Callback2) real.onGetContentRect(mode, view, out) else super.onGetContentRect(mode, view, out)
    }

    companion object {
        private var spare: Paper? = null
        private val fixed = ConcurrentHashMap<String, ByteArray>()

        /** The page engine with its corrections. When they no longer fit, the page gets the original. */
        private fun engine(url: Uri): WebResourceResponse? {
            val path = url.path?.takeIf(Engine::fixes) ?: return null
            val text = fixed[path] ?: runCatching { Engine.fix(App.it.assets.open(path.removePrefix("/assets/")).use { it.readBytes().decodeToString() })?.toByteArray() }.getOrNull()?.also { fixed[path] = it } ?: return null
            return WebResourceResponse("text/javascript", "utf-8", text.inputStream())
        }

        fun take(context: Context): Paper = spare?.also { spare = null } ?: Paper(context)
        /**
         * Puts one ready. Not on phones with little memory, where it would push other apps out. Android's web engine starts beside the screen as far
         * as it can. The rest has to happen where the screen is drawn, so that waits for a quiet moment.
         */
        suspend fun lay(quiet: suspend () -> Unit = { }) {
            if (spare != null || App.it.getSystemService(ActivityManager::class.java).isLowRamDevice) return
            started ?: withTimeoutOrNull(5000) { suspendCancellableCoroutine { next -> WebViewCompat.startUpWebView(App.it, WebViewStartUpConfig.Builder(Dispatchers.IO.asExecutor()).setShouldRunUiThreadStartUpTasks(false).build(), WebViewCompat.WebViewStartUpCallback { if (next.isActive) next.resume(Unit) }) } }.also { started = true }
            quiet()
            withContext(Dispatchers.Main) { suspendCancellableCoroutine { next -> Looper.myQueue().addIdleHandler { if (next.isActive) next.resume(Unit); false } }; if (spare == null) runCatching { spare = Paper(App.it) } }
        }
        private var started: Boolean? = null
        fun drop() { spare?.let { spare = null; it.away() } }
    }
}
