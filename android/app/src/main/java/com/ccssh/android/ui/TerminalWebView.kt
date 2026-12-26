package com.ccssh.android.ui

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import android.view.View
import android.webkit.*
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.ccssh.android.core.CoreClient
import dev.daji.designkit.ui.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject

data class WorkspaceRequest(
    val view: String,
    val session: String?,
    val sequence: Int,
    val host: String? = null,
    val closeSessionId: String? = null,
    val closeAllSessions: Boolean = false,
    val sendText: String? = null,
)

private data class Download(val host: String, val paths: List<String>, val archive: Boolean)

private fun Color.toCssHex(): String = "#%06X".format(toArgb() and 0xFFFFFF)

private fun DkColors.toPaletteJson(): JSONObject = JSONObject()
    .put("bg", background.toCssHex())
    .put("surface", surface.toCssHex())
    .put("surfaceContainer", surfaceContainer.toCssHex())
    .put("surfaceHigh", surfaceContainerHigh.toCssHex())
    .put("onSurface", onSurface.toCssHex())
    .put("onSurfaceVariant", onSurfaceVariant.toCssHex())
    .put("primary", primary.toCssHex())
    .put("onPrimary", onPrimary.toCssHex())
    .put("primaryContainer", primaryContainer.toCssHex())
    .put("onPrimaryContainer", onPrimaryContainer.toCssHex())
    .put("secondaryContainer", secondaryContainer.toCssHex())
    .put("onSecondaryContainer", onSecondaryContainer.toCssHex())
    .put("outline", outline.toCssHex())
    .put("error", error.toCssHex())

private class WorkspaceView(context: Context, val origin: Uri) : WebView(context) {
    var ready = false
    var lastRequest: WorkspaceRequest? = null
    var lastDark: Boolean? = null
    var lastMaterial: Boolean? = null
    var lastPaletteSig: String? = null

    fun sameOrigin(target: Uri) = origin.scheme == target.scheme && origin.authority == target.authority

    fun sync(request: WorkspaceRequest, dark: Boolean, material: Boolean, palette: JSONObject) {
        val sig = palette.toString()
        if (!ready || (lastRequest == request && lastDark == dark && lastMaterial == material && lastPaletteSig == sig)) return
        val command = JSONObject()
            .put("dark", dark)
            .put("material", material)
            .put("palette", palette)
        if (lastRequest != request) {
            if (request.closeAllSessions) {
                command.put("closeAllSessions", true)
            } else if (!request.closeSessionId.isNullOrBlank()) {
                command.put("closeSessionId", request.closeSessionId)
            } else {
                command.put("view", request.view).put("session", request.session).put("host", request.host)
                if (!request.sendText.isNullOrEmpty()) {
                    command.put("sendText", request.sendText)
                }
            }
        }
        lastRequest = request
        lastDark = dark
        lastMaterial = material
        lastPaletteSig = sig
        evaluateJavascript("window.sshCommand=$command;window.dispatchEvent(new Event('ssh-command'));", null)
    }
}

private class AndroidClipboardBridge(private val context: Context) {
    @JavascriptInterface
    fun copyText(text: String?): Boolean {
        if (text.isNullOrEmpty()) return false
        return try {
            val cm = context.getSystemService(ClipboardManager::class.java)
            cm.setPrimaryClip(ClipData.newPlainText("cc-ssh", text))
            true
        } catch (_: Exception) {
            false
        }
    }

    @JavascriptInterface
    fun readClipboard(): String {
        return try {
            val cm = context.getSystemService(ClipboardManager::class.java)
            cm.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
        } catch (_: Exception) {
            ""
        }
    }
}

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
    val colors = dkColors()
    val paletteJson = remember(colors) { colors.toPaletteJson() }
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
    val latestPalette by rememberUpdatedState(paletteJson)
    val latest by rememberUpdatedState(request)
    val background = colors.background.toArgb()
    var failure by remember { mutableStateOf<String?>(null) }
    var painted by remember { mutableStateOf(false) }
    var retry by remember { mutableIntStateOf(0) }
    var picker by remember { mutableStateOf<ValueCallback<Array<Uri>>?>(null) }
    val choose = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        picker?.onReceiveValue(uris.takeIf { it.isNotEmpty() }?.toTypedArray())
        picker = null
    }
    val nav = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val gap = if (bottomPaddingActive) {
        DkSize.bottomBar + (if (nav.value > 0) nav + DkSpacing.sm else DkGlass.edge) + DkSpacing.sm
    } else {
        nav
    }
    val imeVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    val boxModifier = if (visible) {
        modifier
            .fillMaxSize()
            .background(colors.background)
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Top))
            .imePadding()
            .padding(bottom = if (imeVisible) 0.dp else gap)
    } else {
        Modifier.size(0.dp)
    }
    Box(boxModifier) {
        if (failure != null) {
            if (visible) Column(
                Modifier.align(Alignment.Center).padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                DkText("无法打开终端工作区", style = DkTextStyle.Title)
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
                factory = { ctx ->
                    val web = WorkspaceView(ctx, Uri.parse(baseUrl))
                    web.apply {
                        setBackgroundColor(background)
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.allowFileAccess = false
                        settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                        CookieManager.getInstance().setAcceptThirdPartyCookies(this, false)
                        addJavascriptInterface(AndroidClipboardBridge(ctx.applicationContext), "AndroidBridge")
                        webChromeClient = object : WebChromeClient() {
                            override fun onReceivedTitle(view: WebView, title: String?) {
                                if (title?.startsWith("cc-ssh:") == true && sameOrigin(Uri.parse(view.url.orEmpty()))) {
                                    val state = title.removePrefix("cc-ssh:").substringBefore(':')
                                    if (state == "error") {
                                        if (!painted) failure = "未能加载终端组件，请重试或更新系统 WebView。"
                                    } else if (state != "loading") {
                                        painted = true
                                        mode(state)
                                    }
                                }
                            }

                            override fun onShowFileChooser(
                                view: WebView,
                                result: ValueCallback<Array<Uri>>,
                                params: FileChooserParams,
                            ): Boolean {
                                picker?.onReceiveValue(null)
                                picker = result
                                try {
                                    choose.launch(arrayOf("*/*"))
                                } catch (_: android.content.ActivityNotFoundException) {
                                    picker = null
                                    result.onReceiveValue(null)
                                    Toast.makeText(ctx, "找不到系统文件选择器", Toast.LENGTH_LONG).show()
                                }
                                return true
                            }
                        }
                        webViewClient = object : WebViewClient() {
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
                                    WebResourceResponse(mime, "UTF-8", ctx.assets.open(file))
                                } catch (_: java.io.IOException) {
                                    null
                                }
                            }

                            override fun shouldOverrideUrlLoading(view: WebView, req: WebResourceRequest): Boolean {
                                if (!sameOrigin(req.url)) return true
                                val parts = req.url.pathSegments
                                if (!req.isForMainFrame || parts.size != 4 || parts[0] != "api" || parts[1] != "sftp" ||
                                    parts[3] !in setOf("download", "download-zip")
                                ) return false
                                val paths = req.url.getQueryParameters("path")
                                if (paths.isEmpty() || pending != null) return true
                                val zip = parts[3] == "download-zip"
                                pending = Download(parts[2], paths, zip)
                                val name = if (zip) "cc-ssh-files.zip" else paths.first().substringAfterLast('/').ifBlank { "file" }
                                try {
                                    save.launch(name)
                                } catch (_: android.content.ActivityNotFoundException) {
                                    pending = null
                                    Toast.makeText(ctx, "找不到系统文件选择器", Toast.LENGTH_LONG).show()
                                }
                                return true
                            }

                            override fun onReceivedError(view: WebView, req: WebResourceRequest, error: WebResourceError) {
                                if (req.isForMainFrame) failure = "加载失败（" + error.errorCode + "），请检查网关地址。"
                            }

                            override fun onPageFinished(view: WebView, url: String) {
                                if (sameOrigin(Uri.parse(url))) {
                                    ready = true
                                    sync(latest, dark, latestMaterial, latestPalette)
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
                    view.sync(request, darkTheme, material, paletteJson)
                },
            )
        }
        if (visible && !painted) {
            Box(Modifier.fillMaxSize().background(colors.background), contentAlignment = Alignment.Center) {
                DkLoadingIndicator(label = "正在打开终端…")
            }
        }
    }
}
