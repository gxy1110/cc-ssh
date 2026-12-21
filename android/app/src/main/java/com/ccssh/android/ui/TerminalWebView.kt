package com.ccssh.android.ui

import android.annotation.SuppressLint
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import dev.daji.designkit.ui.DkIconButton
import dev.daji.designkit.ui.DkRadius
import dev.daji.designkit.ui.DkSpacing
import dev.daji.designkit.ui.DkText
import dev.daji.designkit.ui.DkTextStyle
import dev.daji.designkit.ui.dkColors

private data class QuickKey(val label: String, val jsInput: String)

private val ANDROID_QUICK_KEYS = listOf(
    QuickKey("ESC", "\\u001b"),
    QuickKey("TAB", "\\t"),
    QuickKey("Ctrl+C", "\\u0003"),
    QuickKey("Ctrl+D", "\\u0004"),
    QuickKey("Ctrl+Z", "\\u001a"),
    QuickKey("Ctrl+L", "\\u000c"),
    QuickKey("↑", "\\u001b[A"),
    QuickKey("↓", "\\u001b[B"),
    QuickKey("←", "\\u001b[D"),
    QuickKey("→", "\\u001b[C"),
    QuickKey("|", "|"),
    QuickKey("/", "/"),
    QuickKey("-", "-"),
)

/**
 * Full-featured SSH/SFTP/Monitor/CodeMirror terminal viewport backed by the embedded Go Core
 * (or LAN iStoreOS gateway), enhanced with an Android-native DesignKit tactile quick-key bar.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun TerminalWorkspacePane(
    baseUrl: String,
    darkTheme: Boolean,
    reloadKey: Int,
    bottomPaddingActive: Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = dkColors()
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var showQuickKeys by remember { mutableStateOf(true) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.background)
            .statusBarsPadding()
            .imePadding(),
    ) {
        // Compact native top strip
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(colors.surfaceContainer)
                .padding(horizontal = DkSpacing.md, vertical = DkSpacing.xs),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                DkText(text = "SSH 终端工作台", style = DkTextStyle.Subtitle, color = colors.onSurface)
                DkText(text = baseUrl, style = DkTextStyle.Caption, color = colors.onSurfaceVariant, maxLines = 1)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(DkRadius.sm))
                        .background(if (showQuickKeys) colors.primary.copy(alpha = 0.16f) else colors.surface)
                        .clickable { showQuickKeys = !showQuickKeys }
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                ) {
                    DkText(
                        text = if (showQuickKeys) "快捷键开" else "快捷键关",
                        style = DkTextStyle.Caption,
                        color = if (showQuickKeys) colors.primary else colors.onSurfaceVariant,
                    )
                }
                DkIconButton(
                    imageVector = CcSshIcons.refresh,
                    contentDescription = "刷新终端工作台",
                    onClick = { webViewRef?.reload() },
                    tint = colors.onSurface,
                )
            }
        }

        // Embedded WebView hosting xterm.js + SFTP + CodeMirror 6 + Image Lightbox + Monitor
        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    WebView(ctx).apply {
                        layoutParams = ViewGroup.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT,
                        )
                        CookieManager.getInstance().setAcceptCookie(true)
                        CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                        settings.apply {
                            javaScriptEnabled = true
                            domStorageEnabled = true
                            databaseEnabled = true
                            cacheMode = WebSettings.LOAD_DEFAULT
                            mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
                            useWideViewPort = true
                            loadWithOverviewMode = true
                        }
                        webChromeClient = WebChromeClient()
                        webViewClient = object : WebViewClient() {
                            override fun onPageFinished(view: WebView?, url: String?) {
                                super.onPageFinished(view, url)
                                val themeVal = if (darkTheme) "dark" else "light"
                                view?.evaluateJavascript(
                                    "try{localStorage.setItem('cc-ssh-theme','$themeVal');document.documentElement.classList.toggle('dark',${darkTheme});}catch(e){}",
                                    null,
                                )
                            }
                        }
                        loadUrl(baseUrl)
                        webViewRef = this
                    }
                },
                update = { view ->
                    webViewRef = view
                    val themeVal = if (darkTheme) "dark" else "light"
                    view.evaluateJavascript(
                        "try{localStorage.setItem('cc-ssh-theme','$themeVal');document.documentElement.classList.toggle('dark',${darkTheme});}catch(e){}",
                        null,
                    )
                    if (view.tag != "$baseUrl#$reloadKey") {
                        view.tag = "$baseUrl#$reloadKey"
                        view.loadUrl(baseUrl)
                    }
                },
            )
        }

        // Tactile Android Quick Keys Bar (sends ANSI sequences to active xterm textarea)
        if (showQuickKeys) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(colors.surfaceContainer)
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = DkSpacing.sm, vertical = DkSpacing.xs)
                    .then(if (bottomPaddingActive) Modifier.padding(bottom = 78.dp) else Modifier.navigationBarsPadding()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ANDROID_QUICK_KEYS.forEach { key ->
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(colors.surface)
                            .clickable {
                                val js = """
                                    (function(){
                                      var ta = document.querySelector('.xterm-helper-textarea');
                                      if (ta) {
                                        ta.focus();
                                        var ev = new InputEvent('input', {data: '${key.jsInput}', inputType: 'insertText', bubbles: true});
                                        ta.value = '${key.jsInput}';
                                        ta.dispatchEvent(ev);
                                      }
                                    })();
                                """.trimIndent()
                                webViewRef?.evaluateJavascript(js, null)
                            }
                            .padding(horizontal = 10.dp, vertical = 7.dp),
                    ) {
                        DkText(
                            text = key.label,
                            style = DkTextStyle.Caption,
                            color = colors.onSurface,
                            fontFamily = FontFamily.Monospace,
                        )
                    }
                }
            }
        }
    }
}
