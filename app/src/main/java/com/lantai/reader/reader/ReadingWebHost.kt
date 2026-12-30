package com.lantai.reader.reader

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import kotlin.math.roundToInt
import androidx.webkit.WebViewAssetLoader
import com.lantai.reader.common.Lang
import com.lantai.reader.common.ProgressMarks
import com.lantai.reader.common.Tm
import com.lantai.reader.common.t
import com.lantai.reader.model.BookItem
import com.lantai.reader.model.Store
import com.lantai.reader.net.NativeBridge
import com.lantai.reader.net.ResourceProxy
import com.lantai.reader.net.TtsService
import java.net.URLEncoder

const val VIRTUAL_ORIGIN = "https://appassets.androidplatform.net"
const val ENTRY_FILE = "ebook.html"

class EbookAssetHandler(private val ctx: Context) : WebViewAssetLoader.PathHandler {
    override fun handle(path: String): WebResourceResponse? {
        val name = path.trimStart('/')
        if (name.isEmpty() || name.contains("..")) return null
        return try {
            val stream = ctx.assets.open("ebook/$name")
            val mime = when {
                name.endsWith(".html") -> "text/html"
                name.endsWith(".css") -> "text/css"
                name.endsWith(".js") -> "text/javascript"
                else -> "application/octet-stream"
            }
            WebResourceResponse(mime, if (mime.startsWith("text/")) "utf-8" else null, stream)
        } catch (e: Throwable) {
            null
        }
    }
}

class ReaderWebView(ctx: Context) : WebView(ctx) {
    override fun dispatchTouchEvent(ev: MotionEvent?): Boolean =
        if (ReaderHost.visible) super.dispatchTouchEvent(ev) else false

    override fun onTouchEvent(ev: MotionEvent?): Boolean =
        if (ReaderHost.visible) super.onTouchEvent(ev) else false

    override fun onCreateContextMenu(menu: android.view.ContextMenu?) {
    }
}

object ReaderHost {
    var web: WebView? = null
    var loadedBookId: String = ""
    var wantedId: String = ""
    var loadedLang: String = ""
    var visible by mutableStateOf(false)
    var safeTop: Int = 0
    var safeBottom: Int = 0
    var busy by mutableStateOf(false)
    var stalled by mutableStateOf(false)
    var ready by mutableStateOf(false)
    private val watchdogHandler = Handler(Looper.getMainLooper())
    private var watchdog: Runnable? = null

    fun open(bookId: String) {
        wantedId = bookId
        val view = web ?: return
        attach(view)
    }

    fun attach(view: WebView) {
        val id = wantedId
        if (id.isEmpty()) return
        val lang = Lang.code
        if (loadedBookId == id && loadedLang == lang) return
        loadedBookId = id
        loadedLang = lang
        val token = try {
            URLEncoder.encode(id, "UTF-8")
        } catch (e: Throwable) {
            id
        }
        val url = "$VIRTUAL_ORIGIN/$ENTRY_FILE?book=$token&st=$safeTop&sb=$safeBottom&lang=$lang&r=${System.currentTimeMillis()}"
        stalled = false
        ready = false
        arm()
        try {
            view.post {
                try {
                    view.loadUrl(url)
                } catch (e: Throwable) {
                }
            }
        } catch (e: Throwable) {
        }
    }

    fun arm() {
        disarm()
        val task = Runnable {
            watchdog = null
            probe()
        }
        watchdog = task
        watchdogHandler.postDelayed(task, 20000)
    }

    fun disarm() {
        watchdog?.let { watchdogHandler.removeCallbacks(it) }
        watchdog = null
    }

    private fun probe() {
        val view = web ?: return
        val js =
            "(function(){try{var e=window.EbookReader;if(!e||!e.isOpen()||!e.current)return '0';var c=e.current();return c&&c.bootDone?'1':'0'}catch(x){return '0'}})()"
        try {
            view.evaluateJavascript(js) { value ->
                stalled = value == null || !value.contains("1")
            }
        } catch (e: Throwable) {
            stalled = true
        }
    }

    fun retry() {
        reload()
    }

    fun reload() {
        if (wantedId.isEmpty()) return
        loadedBookId = ""
        loadedLang = ""
        val view = web ?: return
        attach(view)
    }

    fun invalidateLang() {
        loadedLang = ""
    }

    fun push(json: String) {
        val view = web ?: return
        if (loadedBookId.isEmpty()) return
        try {
            val escaped = org.json.JSONObject.quote(json)
            view.post {
                try {
                    view.evaluateJavascript(
                        "(function(){var e=window.EbookReader;if(e&&e.ttsSync){e.ttsSync($escaped);}})()",
                        null
                    )
                } catch (e: Throwable) {
                }
            }
        } catch (e: Throwable) {
        }
    }

    fun exec(js: String) {
        val view = web ?: return
        try {
            view.post {
                try {
                    view.evaluateJavascript(js, null)
                } catch (e: Throwable) {
                }
            }
        } catch (e: Throwable) {
        }
    }

    fun noteProgress(path: String) {
        if (!path.contains("/read-progress")) return
        try {
            val book = param(path, "book")
            if (book.isEmpty()) return
            val tp = param(path, "tp").toDoubleOrNull() ?: return
            if (tp <= 0) return
            val id = try {
                java.net.URLDecoder.decode(book, "UTF-8")
            } catch (e: Throwable) {
                book
            }
            val selected: BookItem? = Store.selected
            val hit = selected != null && selected.id == id
            val pages = if (hit) selected?.pages ?: 0 else 0
            if (pages <= 0) return
            val done = if (hit) selected?.readCompleted ?: false else false
            val page = Math.max(1, Math.min(pages, Math.round(tp * pages).toInt()))
            ProgressMarks.put(id, page, pages, done)
        } catch (e: Throwable) {
        }
    }

    private fun param(path: String, key: String): String {
        val at = path.indexOf("$key=")
        if (at < 0) return ""
        var rest = path.substring(at + key.length + 1)
        val amp = rest.indexOf('&')
        if (amp >= 0) rest = rest.substring(0, amp)
        return rest
    }

    fun noteUi(json: String) {
        try {
            val open = json.contains("\"open\":true")
            val idle = json.contains("\"idle\":true")
            val panel = json.contains("\"panel\":\"") && !json.contains("\"panel\":\"\"")
            busy = open && (
                panel || json.contains("\"sel\":true") || json.contains("\"lb\":true") ||
                    json.contains("\"ask\":true") || json.contains("\"guide\":true") || !idle
                )
        } catch (e: Throwable) {
        }
    }

    fun clear() {
        disarm()
        web = null
        loadedBookId = ""
        wantedId = ""
        visible = false
        stalled = false
        ready = false
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun ReadingWebHost() {
    val shown = ReaderHost.visible
    val density = LocalDensity.current
    val st = with(density) { WindowInsets.statusBars.getTop(density).toDp().value }.roundToInt()
    val sb = with(density) { WindowInsets.navigationBars.getBottom(density).toDp().value }.roundToInt()

    LaunchedEffect(st, sb) {
        if (st > 0) ReaderHost.safeTop = st
        if (sb > 0) {
            ReaderHost.safeBottom = sb
        } else if (ReaderHost.safeBottom == 0) {
            ReaderHost.safeBottom = 16
        }
    }

    Box(
        Modifier
            .fillMaxSize()
            .then(if (shown) Modifier else Modifier.offset(x = 10000.dp))
    ) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { c ->
                ReaderWebView(c).apply {
                    layoutParams = ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )
                    setBackgroundColor(0xFF121313.toInt())
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.allowFileAccess = false
                    settings.allowContentAccess = false
                    settings.cacheMode = WebSettings.LOAD_NO_CACHE
                    settings.mediaPlaybackRequiresUserGesture = false
                    settings.textZoom = 100
                    settings.setSupportZoom(false)
                    settings.builtInZoomControls = false
                    isLongClickable = false
                    setOnLongClickListener { true }
                    WebView.setWebContentsDebuggingEnabled(true)
                    visibility = View.INVISIBLE

                    val loader = WebViewAssetLoader.Builder()
                        .setDomain("appassets.androidplatform.net")
                        .addPathHandler("/", EbookAssetHandler(c.applicationContext))
                        .build()
                    val proxy = ResourceProxy(Store.session) { path -> ReaderHost.noteProgress(path) }
                    val bridge = NativeBridge(
                        onReport = { json -> ReaderHost.noteUi(json) },
                        onProgress = { path -> ReaderHost.noteProgress(path) },
                        onExit = { Store.readerExitHook?.invoke() },
                        onUi = { json -> ReaderHost.noteUi(json) }
                    )
                    addJavascriptInterface(bridge, "lantaiBridge")
                    webViewClient = object : WebViewClient() {
                        override fun shouldInterceptRequest(
                            view: WebView,
                            request: WebResourceRequest
                        ): WebResourceResponse? {
                            return try {
                                val path = request.url.path ?: return null
                                val headers = request.requestHeaders ?: emptyMap()
                                proxy.handle(path, request.method, headers)
                                    ?: loader.shouldInterceptRequest(request.url)
                            } catch (e: Throwable) {
                                null
                            }
                        }

                        override fun onPageFinished(view: WebView, url: String) {
                            ReaderHost.disarm()
                            ReaderHost.stalled = false
                            ReaderHost.ready = true
                        }
                    }
                    TtsService.notify = { json -> ReaderHost.push(json) }
                    ReaderHost.web = this
                    ReaderHost.attach(this)
                }
            },
            update = { view ->
                view.visibility = if (shown) View.VISIBLE else View.INVISIBLE
                if (shown) ReaderHost.attach(view)
            }
        )

        if (shown && !ReaderHost.ready && !ReaderHost.stalled) {
            val C = Tm.pal
            Row(
                Modifier
                    .padding(start = 12.dp, top = 54.dp)
                    .clip(RoundedCornerShape(99.dp))
                    .background(C.glassDeep)
                    .clickable(enabled = false) {}
                    .padding(horizontal = 13.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(t("载入中"), fontSize = 10.5.sp, color = C.tx3)
            }
        }

        if (shown && ReaderHost.stalled) {
            val C = Tm.pal
            Column(
                Modifier
                    .fillMaxSize()
                    .background(C.bg)
                    .clickable(enabled = false) {},
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(t("服务端没有响应"), fontSize = 12.sp, color = C.bad, textAlign = TextAlign.Center)
                Text(t("内容加载超时，可重试一次"), fontSize = 11.sp, color = C.tx3, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 6.dp))
                Row(
                    Modifier.padding(top = 14.dp),
                    horizontalArrangement = Arrangement.spacedBy(20.dp)
                ) {
                    Text(t("重试"), fontSize = 12.sp, color = C.acc, modifier = Modifier.clickable { ReaderHost.retry() })
                    Text(
                        t("返回"),
                        fontSize = 12.sp,
                        color = C.tx3,
                        modifier = Modifier.clickable { Store.readerExitHook?.invoke() }
                    )
                }
            }
        }
    }
}
