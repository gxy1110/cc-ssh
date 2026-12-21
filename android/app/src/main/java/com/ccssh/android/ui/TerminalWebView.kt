package com.ccssh.android.ui

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.widget.Toast
import androidx.compose.ui.platform.LocalContext
import com.ccssh.android.core.CoreClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import androidx.compose.foundation.background
import androidx.compose.ui.Alignment
import kotlinx.coroutines.delay
import android.view.View
import android.webkit.*
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.unit.dp
import dev.daji.designkit.ui.*
import org.json.JSONObject

data class WorkspaceRequest(val view: String, val session: String?, val sequence: Int, val host: String? = null)

private data class Download(val host: String, val paths: List<String>, val archive: Boolean)

private class WorkspaceView(context: Context, val origin: Uri) : WebView(context) {
    var ready = false
    var lastRequest: WorkspaceRequest? = null
    var lastDark: Boolean? = null
    var lastMaterial: Boolean? = null

    fun sameOrigin(target: Uri) = origin.scheme == target.scheme && origin.authority == target.authority

    fun sync(request: WorkspaceRequest, dark: Boolean, material: Boolean) {
        if (!ready || (lastRequest == request && lastDark == dark && lastMaterial == material)) return
        val command = JSONObject().put("dark", dark).put("material", material)
        if (lastRequest != request) {
            command.put("view", request.view).put("session", request.session).put("host", request.host)
        }
        lastRequest = request
        lastDark = dark
        lastMaterial = material
        evaluateJavascript("window.sshCommand=$command;window.dispatchEvent(new Event('ssh-command'));", null)
    }
}

// Only one WebView per authenticated workspace. xterm owns the input shortcuts
// so that hidden tabs can never receive a shortcut intended for the visible one.
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun TerminalWorkspacePane(
    client: CoreClient,
    darkTheme: Boolean,
    material: Boolean,
    request: WorkspaceRequest,
    visible: Boolean,
    bottomPaddingActive: Boolean,
    onReturn: () -> Unit,
    onMode: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val baseUrl = client.baseUrl
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var pending by remember(client) { mutableStateOf<Download?>(null) }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val task = pending
        pending = null
        if (task != null && uri != null) scope.launch {
            try {
                client.saveDownload(task.host, task.paths, task.archive) {
                    context.contentResolver.openOutputStream(uri) ?: error("无法打开目标文件")
                }
                Toast.makeText(context, "已保存文件", Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                Toast.makeText(context, "下载失败，目标文件可能不完整：" + e.message, Toast.LENGTH_LONG).show()
            }
        }
    }
    val mode by rememberUpdatedState(onMode)
    val dark by rememberUpdatedState(darkTheme)
    val latestMaterial by rememberUpdatedState(material)
    val latest by rememberUpdatedState(request)
    val background = dkColors().background.toArgb()
    var failure by remember { mutableStateOf<String?>(null) }
    var painted by remember { mutableStateOf(false) }
    var retry by remember { mutableIntStateOf(0) }
    var picker by remember { mutableStateOf<ValueCallback<Array<Uri>>?>(null) }
    val choose = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        picker?.onReceiveValue(uris.takeIf { it.isNotEmpty() }?.toTypedArray())
        picker = null
    }
    val nav = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val gap = if (bottomPaddingActive && material) nav + 80.dp else if (bottomPaddingActive) DkSize.bottomBar +
        (if (nav.value > 0) nav + DkSpacing.sm else DkGlass.edge) + DkSpacing.sm else nav
    Box(modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Top))
        .imePadding().padding(bottom = if (WindowInsets.ime.getBottom(androidx.compose.ui.platform.LocalDensity.current) > 0) 0.dp else gap)) {
        if (failure != null) {
            if (visible) Column(Modifier.align(Alignment.Center).padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                DkText("无法打开工作区", style = DkTextStyle.Title)
                DkText(failure.orEmpty(), style = DkTextStyle.Caption)
                DkButton(text = "重新加载", onClick = { painted = false; failure = null; retry++ })
                DkButton(text = "返回主机", variant = DkButtonVariant.Tonal, onClick = onReturn)
            }
            return@Box
        }
        LaunchedEffect(visible, painted, retry) {
            if (visible && !painted) {
                delay(15000)
                failure = "加载超时，请检查网关连接和系统 WebView。"
            }
        }
        key(retry) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { context ->
                    val web = WorkspaceView(context, Uri.parse(baseUrl))
                    web.apply {
                        setBackgroundColor(background)
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.allowFileAccess = false
                        settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                        CookieManager.getInstance().setAcceptThirdPartyCookies(this, false)
                        webChromeClient = object : WebChromeClient() {
                            override fun onReceivedTitle(view: WebView, title: String?) {
                                if (title?.startsWith("cc-ssh:") == true && sameOrigin(Uri.parse(view.url.orEmpty()))) {
                                    val state = title.removePrefix("cc-ssh:")
                                    if (state == "error") {
                                        if (!painted) failure = "未能加载终端组件，请重试或更新系统 WebView。"
                                    } else if (state != "loading") {
                                        painted = true
                                        mode(state)
                                    }
                                }
                            }
                            override fun onShowFileChooser(view: WebView, result: ValueCallback<Array<Uri>>, params: FileChooserParams): Boolean {
                                picker?.onReceiveValue(null)
                                picker = result
                                try {
                                    choose.launch(arrayOf("*/*"))
                                } catch (_: android.content.ActivityNotFoundException) {
                                    picker = null
                                    result.onReceiveValue(null)
                                    Toast.makeText(context, "找不到系统文件选择器", Toast.LENGTH_LONG).show()
                                }
                                return true
                            }
                        }
                        webViewClient = object : WebViewClient() {
                            // Keep the gateway origin for authenticated API and WebSocket traffic.
                            // Only the packaged index and hashed assets are served from the APK.
                            override fun shouldInterceptRequest(view: WebView, req: WebResourceRequest): WebResourceResponse? {
                                val uri = req.url
                                if (req.method != "GET" || !sameOrigin(uri)) return null
                                val path = uri.path.orEmpty()
                                val file = when {
                                    path == "/" -> "index.html"
                                    !path.contains("..") && path.matches(Regex("/assets/[A-Za-z0-9._-]+[.](js|css)")) -> path.drop(1)
                                    else -> return null
                                }
                                val mime = when {
                                    file.endsWith(".js") -> "text/javascript"
                                    file.endsWith(".css") -> "text/css"
                                    else -> "text/html"
                                }
                                return try {
                                    WebResourceResponse(mime, "UTF-8", context.assets.open(file))
                                } catch (_: java.io.IOException) {
                                    null
                                }
                            }
                            override fun shouldOverrideUrlLoading(view: WebView, req: WebResourceRequest): Boolean {
                                if (!sameOrigin(req.url)) return true
                                val parts = req.url.pathSegments
                                if (!req.isForMainFrame || parts.size != 4 || parts[0] != "api" || parts[1] != "sftp" ||
                                    parts[3] !in setOf("download", "download-zip")) return false
                                val paths = req.url.getQueryParameters("path")
                                if (paths.isEmpty() || pending != null) return true
                                val zip = parts[3] == "download-zip"
                                pending = Download(parts[2], paths, zip)
                                val name = if (zip) "cc-ssh-files.zip" else paths.first().substringAfterLast('/').ifBlank { "file" }
                                try {
                                    save.launch(name)
                                } catch (_: android.content.ActivityNotFoundException) {
                                    pending = null
                                    Toast.makeText(context, "找不到系统文件选择器", Toast.LENGTH_LONG).show()
                                }
                                return true
                            }
                            override fun onReceivedError(view: WebView, req: WebResourceRequest, error: WebResourceError) {
                                if (req.isForMainFrame) failure = "加载失败（" + error.errorCode + "），请检查网关地址。"
                            }
                            override fun onPageFinished(view: WebView, url: String) {
                                if (sameOrigin(Uri.parse(url))) {
                                    ready = true
                                    sync(latest, dark, latestMaterial)
                                }
                            }
                        }
                        val theme = if (dark) "dark" else "light"
                        val style = if (material) "material" else "miuix"
                        loadUrl("$baseUrl/?embedded=android&theme=$theme&style=$style")
                    }
                },
                onRelease = { view ->
                    picker?.onReceiveValue(null)
                    picker = null
                    view.stopLoading()
                    view.destroy()
                },
                update = { view ->
                    view.setBackgroundColor(background)
                    if (!visible && view.visibility == View.VISIBLE) view.clearFocus()
                    view.visibility = if (visible) View.VISIBLE else View.INVISIBLE
                    view.sync(request, darkTheme, material)
                },
            )
        }
        if (visible && !painted) {
            Column(Modifier.fillMaxSize().background(dkColors().background),
                verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                androidx.compose.material3.CircularProgressIndicator(color = dkColors().primary)
                Spacer(Modifier.height(16.dp))
                DkText(if (request.view == "files") "正在打开远程文件…" else "正在打开终端…")
            }
        }
    }
}
