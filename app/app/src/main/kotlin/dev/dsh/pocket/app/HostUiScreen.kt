package dev.dsh.pocket.app

import android.annotation.SuppressLint
import android.net.Uri
import android.webkit.*
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import dev.dsh.pocket.protocol.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.ByteArrayInputStream
import kotlin.coroutines.resume

internal data class HostUiRequest(
    val hostId: String,
    val connection: PocketClient.HostUiConnection,
    val section: String? = null,
)

private fun ht(zh: String, en: String) = if (Pocket.prefs.language == AppLanguage.En) en else zh

@Composable
internal fun HostUiEntry(online: Boolean, ops: Set<String>, onOpen: (() -> Unit)?, enabled: Boolean = true) {
    val supported = "ui.open" in ops && "ui.close" in ops
    TextButton({ onOpen?.invoke() }, enabled = online && supported && enabled && onOpen != null) {
        Text(ht("打开插件自定义界面", "Open plugin Web interfaces"))
    }
    if (!online) Text(ht("连接主机后可用", "Available while connected to the Host"), color = T.Text3)
    else if (!supported) Text(ht("此 Host 未提供完整的插件界面会话接口，请更新桌面端手机连接插件。", "This Host lacks the complete plugin UI session API. Update its phone-connection plugin."), color = T.Text3)
}

private class HostUiPageState {
    var session by mutableStateOf<HostUiSession?>(null)
    var loaded by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)
    var notice by mutableStateOf<String?>(null)
    val failed = CompletableDeferred<Unit>()
    fun fail(message: String) {
        if (error == null) error = message
        failed.complete(Unit)
    }
}

/** CookieManager is process-global; an old page may only erase its own cookie. */
private object HostUiCookies {
    private val mutex = Mutex()

    suspend fun install(session: HostUiSession) = mutex.withLock {
        check(set(session.origin.toString(), session.cookieHeader)) { "Host UI cookie installation failed" }
    }

    suspend fun remove(session: HostUiSession) = mutex.withLock {
        val manager = CookieManager.getInstance()
        val expected = "${session.cookie.name}=${session.cookie.value}"
        if (manager.getCookie(session.origin.toString()).orEmpty().split(';').any { it.trim() == expected }) {
            set(session.origin.toString(), "${session.cookie.name}=; Path=/; Max-Age=0; HttpOnly; SameSite=Strict" + if (session.cookie.secure) "; Secure" else "")
        }
    }

    private suspend fun set(origin: String, cookie: String): Boolean = suspendCancellableCoroutine { continuation ->
        CookieManager.getInstance().setCookie(origin, cookie) { accepted ->
            if (continuation.isActive) continuation.resume(accepted)
        }
    }
}

@Composable
internal fun HostUiScreen(request: HostUiRequest, onBack: () -> Unit) {
    var revision by remember(request) { mutableIntStateOf(0) }
    val page = remember(request, revision) { HostUiPageState() }
    val currentBack by rememberUpdatedState(onBack)
    BackHandler(onBack = onBack)
    LaunchedEffect(request) {
        request.connection.state.first { !request.connection.isCurrent }
        currentBack()
    }
    LaunchedEffect(page) {
        var ticket: String? = null
        var session: HostUiSession? = null
        try {
            check(request.connection.isCurrent) { "Host connection changed" }
            // Retain the reply even if the screen closes while ui.open is in flight.
            withContext(NonCancellable) {
                val grant = request.connection.open(request.section)
                ticket = grant["ticket"].str()?.takeIf { it.isNotBlank() }
                    ?: error("Host UI ticket missing")
                check(grant["path"].str() == "/pocket-ui/open") { "Unsafe Host UI exchange path" }
            }
            ensureActive()
            check(request.connection.isCurrent) { "Host connection changed" }
            val exchanged = exchangeHostUiTicket(request.connection.origin, "/pocket-ui/open", checkNotNull(ticket))
            session = exchanged
            ensureActive()
            check(request.connection.isCurrent) { "Host connection changed" }
            // Finish the async cookie callback before either loading or releasing this session.
            withContext(NonCancellable) {
                check(withTimeoutOrNull(5_000) { HostUiCookies.install(exchanged); true } == true) {
                    "Host UI cookie installation timed out"
                }
            }
            ensureActive()
            check(request.connection.isCurrent) { "Host connection changed" }
            page.session = exchanged
            val remaining = exchanged.cookie.expiresAt - System.currentTimeMillis()
            if (remaining <= 0 || withTimeoutOrNull(remaining) { page.failed.await() } == null) {
                page.fail(ht("插件界面会话已过期，请刷新重新连接。", "The plugin UI session expired. Refresh to reconnect."))
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            page.fail(ht("无法加载主机插件界面：", "Unable to load the Host plugin UI: ") + (error.message ?: error.javaClass.simpleName))
        } finally {
            page.session = null
            withContext(NonCancellable) {
                session?.let { runCatching { withTimeout(5_000) { HostUiCookies.remove(it) } } }
                ticket?.let { runCatching { request.connection.close(it) } }
            }
        }
    }
    LaunchedEffect(page, page.session, page.loaded) {
        if (page.session != null && !page.loaded) {
            delay(30_000)
            page.fail(ht("主机页面加载超时，请刷新重试。", "The Host page timed out. Refresh to retry."))
        }
    }
    Surface(Modifier.fillMaxSize(), color = T.Bg) {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onBack) { Text(ht("返回", "Back")) }
                Text(ht("主机插件界面", "Host plugin interfaces"), Modifier.weight(1f), color = T.Ink)
                IconButton({ revision++ }, enabled = request.connection.isCurrent) {
                    Icon(D.refresh, ht("重新连接界面", "Reconnect interface"))
                }
            }
            HorizontalDivider(color = T.Border)
            page.error?.let { message ->
                Text(message, Modifier.padding(16.dp), color = MaterialTheme.colorScheme.error)
                TextButton({ revision++ }, enabled = request.connection.isCurrent) { Text(L.retry()) }
            }
            page.notice?.let { Text(it, Modifier.padding(12.dp), color = MaterialTheme.colorScheme.error) }
            val session = page.session
            if (session != null && page.error == null) {
                if (!page.loaded) LinearProgressIndicator(Modifier.fillMaxWidth())
                key(page) {
                    AndroidView(
                        modifier = Modifier.fillMaxWidth().weight(1f).background(T.Bg),
                        factory = { context -> createHostUiWebView(context, request.connection, session, page) },
                        onRelease = { view -> view.stopLoading(); view.removeAllViews(); view.destroy() },
                    )
                }
            } else if (page.error == null) {
                Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Suppress("DEPRECATION")
private fun createHostUiWebView(
    context: android.content.Context,
    connection: PocketClient.HostUiConnection,
    session: HostUiSession,
    page: HostUiPageState,
): WebView = WebView(context).apply {
    layoutParams = android.view.ViewGroup.LayoutParams(
        android.view.ViewGroup.LayoutParams.MATCH_PARENT,
        android.view.ViewGroup.LayoutParams.MATCH_PARENT,
    )
    val policy = HostUiPolicy(session.origin)
    fun blocked() { page.notice = ht("已阻止离开当前 Host 的导航。", "Navigation outside this Host was blocked.") }
    settings.apply {
        javaScriptEnabled = true
        domStorageEnabled = true
        allowFileAccess = false
        allowContentAccess = false
        allowFileAccessFromFileURLs = false
        allowUniversalAccessFromFileURLs = false
        javaScriptCanOpenWindowsAutomatically = false
        setSupportMultipleWindows(true)
        setGeolocationEnabled(false)
        mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        mediaPlaybackRequiresUserGesture = true
        safeBrowsingEnabled = true
        cacheMode = WebSettings.LOAD_NO_CACHE
    }
    removeJavascriptInterface("searchBoxJavaBridge_")
    removeJavascriptInterface("accessibility")
    removeJavascriptInterface("accessibilityTraversal")
    CookieManager.getInstance().setAcceptThirdPartyCookies(this, false)
    setDownloadListener { _, _, _, _, _ -> page.notice = ht("插件界面不允许下载文件。", "Downloads are disabled in plugin interfaces.") }
    webChromeClient = object : WebChromeClient() {
        override fun onPermissionRequest(request: PermissionRequest) { request.deny() }
        override fun onGeolocationPermissionsShowPrompt(origin: String?, callback: GeolocationPermissions.Callback) {
            callback.invoke(origin, false, false)
        }
        override fun onShowFileChooser(view: WebView?, callback: ValueCallback<Array<Uri>>?, params: FileChooserParams?): Boolean {
            callback?.onReceiveValue(null)
            page.notice = ht("插件界面不允许访问手机文件。", "Plugin interfaces cannot access phone files.")
            return true
        }
        override fun onCreateWindow(view: WebView?, isDialog: Boolean, isUserGesture: Boolean, resultMsg: android.os.Message?): Boolean {
            page.notice = ht("插件界面不允许打开新窗口。", "New windows are disabled in plugin interfaces.")
            return false
        }
    }
    webViewClient = object : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            if (!connection.isCurrent || !policy.allows(request.url.toString())) { blocked(); return true }
            return false
        }
        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
            if (connection.isCurrent && policy.allows(request.url.toString())) return null
            return WebResourceResponse("text/plain", "UTF-8", 403, "Blocked", emptyMap(), ByteArrayInputStream(ByteArray(0)))
        }
        override fun onPageStarted(view: WebView, url: String?, favicon: android.graphics.Bitmap?) {
            if (!connection.isCurrent || url == null || !policy.allows(url)) {
                view.stopLoading()
                page.fail(ht("页面已离开授权的 Host 会话。", "The page left its authorized Host session."))
            } else page.loaded = false
        }
        override fun onPageCommitVisible(view: WebView, url: String?) {
            // The document is visible; the Host owns subsequent plugin bootstrap progress.
            if (url != null && policy.allows(url) && connection.isCurrent) page.loaded = true
        }
        override fun onPageFinished(view: WebView, url: String?) {
            if (url != null && policy.allows(url) && connection.isCurrent) page.loaded = true
        }
        override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
            if (request.isForMainFrame) page.fail(ht("主机页面加载失败，请刷新重试。", "The Host page failed to load. Refresh to retry."))
        }
        override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) {
            // Plugins own subrequest errors; only document/auth failures end the native session.
            when {
                response.statusCode == 401 -> page.fail(ht("主机界面认证已失效，请刷新重新连接。", "Host UI authentication expired. Refresh to reconnect."))
                request.isForMainFrame -> page.fail(ht("主机页面请求失败：HTTP ", "Host page request failed: HTTP ") + response.statusCode)
            }
        }
        override fun onReceivedSslError(view: WebView, handler: android.webkit.SslErrorHandler, error: android.net.http.SslError) {
            handler.cancel()
            page.fail(ht("主机 TLS 证书验证失败。", "The Host TLS certificate could not be verified."))
        }
        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
            page.fail(ht("插件界面进程已退出，请刷新重试。", "The plugin renderer exited. Refresh to retry."))
            return true
        }
    }
    loadUrl(session.startUrl.toString())
}
