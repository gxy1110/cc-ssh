package com.ccssh.android

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerDefaults.flingBehavior
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import com.ccssh.android.core.AuditDto
import com.ccssh.android.core.AuthStatusDto
import com.ccssh.android.core.CoreClient
import com.ccssh.android.core.HostDto
import com.ccssh.android.core.SessionDto
import com.ccssh.android.core.TokenDto
import com.ccssh.android.data.AppSettings
import com.ccssh.android.ui.CcSshIcons
import com.ccssh.android.ui.HostsTabScreen
import com.ccssh.android.ui.McpTabScreen
import com.ccssh.android.ui.SettingsTabScreen
import com.ccssh.android.ui.TerminalWorkspacePane
import com.ccssh.android.ui.VaultLockScreen
import dev.daji.designkit.core.theme.DkTheme
import dev.daji.designkit.ui.DkBottomBar
import dev.daji.designkit.ui.DkChromeState
import dev.daji.designkit.ui.DkLayout
import dev.daji.designkit.ui.DkNavItem
import dev.daji.designkit.ui.DkNavigationRail
import dev.daji.designkit.ui.LocalDkBackdrop
import dev.daji.designkit.ui.LocalDkBottomBarVisible
import dev.daji.designkit.ui.dkColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.material.isRuntimeShaderSupported
import top.yukonga.miuix.kmp.utils.PagerNavigationSpringSpec

private enum class RootTab(val labelRes: Int) {
    Hosts(R.string.nav_hosts),
    Terminal(R.string.nav_terminal),
    Mcp(R.string.nav_mcp),
    Settings(R.string.nav_settings);

    val icon
        get() = when (this) {
            Hosts -> CcSshIcons.hosts
            Terminal -> CcSshIcons.terminal
            Mcp -> CcSshIcons.mcp
            Settings -> CcSshIcons.settings
        }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CcSshApp(
    settings: AppSettings,
    client: CoreClient,
    mcpUrl: String,
    engineError: String?,
    onChangeSettings: ((AppSettings) -> AppSettings) -> Unit,
    onExportBackup: (password: String) -> Unit,
    onImportBackup: (password: String) -> Unit,
    onShowMessage: (String) -> Unit,
) {
    val systemDark = isSystemInDarkTheme()
    val dark = settings.isDark(systemDark)
    val themeConfig = settings.themeConfig(systemDark)
    val widthDp = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.width.toDp() }
    val useRail = widthDp >= DkLayout.railBreakpoint

    val scope = rememberCoroutineScope()
    var authStatus by remember(client) { mutableStateOf<AuthStatusDto?>(null) }
    var connectError by remember(client, engineError) { mutableStateOf(engineError) }
    var hosts by remember(client) { mutableStateOf<List<HostDto>>(emptyList()) }
    var sessions by remember(client) { mutableStateOf<List<SessionDto>>(emptyList()) }
    var tokens by remember(client) { mutableStateOf<List<TokenDto>>(emptyList()) }
    var audits by remember(client) { mutableStateOf<List<AuditDto>>(emptyList()) }
    var terminalReloadKey by remember { mutableIntStateOf(0) }

    suspend fun refreshStatus() {
        try {
            val st = client.authStatus()
            authStatus = st
            connectError = null
        } catch (e: Exception) {
            authStatus = null
            connectError = e.message ?: "无法连接到 cc-ssh 核心服务"
        }
    }

    suspend fun refreshAllData() {
        try {
            hosts = client.listHosts()
            sessions = client.listSessions()
            tokens = client.listTokens()
            audits = client.listAudit(50)
        } catch (e: Exception) {
            onShowMessage(e.message ?: "刷新失败")
        }
    }

    LaunchedEffect(client) {
        refreshStatus()
        if (authStatus?.authenticated == true) {
            refreshAllData()
        }
    }

    LaunchedEffect(authStatus?.authenticated, client) {
        if (authStatus?.authenticated != true) return@LaunchedEffect
        refreshAllData()
        while (true) {
            delay(5000)
            runCatching { sessions = client.listSessions() }
        }
    }

    DkTheme(uiMode = settings.style, config = themeConfig) {
        val colors = dkColors()

        if (authStatus?.authenticated != true) {
            VaultLockScreen(
                status = authStatus,
                errorMessage = connectError,
                settings = settings,
                onChangeSettings = onChangeSettings,
                onUnlock = { pwd, isSetup ->
                    if (isSetup) client.setup(pwd) else client.login(pwd)
                    refreshStatus()
                    if (authStatus?.authenticated == true) {
                        terminalReloadKey++
                        refreshAllData()
                    }
                },
                onRetryConnect = { scope.launch { refreshStatus() } },
            )
            return@DkTheme
        }

        val pagerState = rememberPagerState(pageCount = { RootTab.entries.size })
        var requestedTab by remember { mutableStateOf<Int?>(null) }
        val tabChrome = remember { RootTab.entries.map { DkChromeState() } }
        val activeChrome = tabChrome[pagerState.currentPage]
        val backdrop = if (!useRail && settings.glass && isRuntimeShaderSupported()) rememberLayerBackdrop() else null
        val navItems = RootTab.entries.map { DkNavItem(stringResource(it.labelRes), it.icon) }

        val hostsListState = rememberLazyListState()
        val mcpListState = rememberLazyListState()
        val settingsListState = rememberLazyListState()

        LaunchedEffect(pagerState) {
            snapshotFlow { pagerState.settledPage }.collect { page ->
                tabChrome[page].bottomBarVisible = true
            }
        }

        fun goToTab(index: Int) {
            if (requestedTab == index || (pagerState.settledPage == index && !pagerState.isScrollInProgress)) return
            requestedTab = index
            tabChrome[index].bottomBarVisible = true
            activeChrome.bottomBarVisible = true
            scope.launch {
                try {
                    pagerState.animateScrollToPage(index, animationSpec = PagerNavigationSpringSpec)
                } finally {
                    if (requestedTab == index) requestedTab = null
                }
            }
        }

        BackHandler(enabled = pagerState.currentPage != 0) {
            goToTab(0)
        }

        val activeAiSessions = remember(sessions) { sessions.filter { it.ownerType == "ai" && !it.closed } }

        Row(Modifier.fillMaxSize().background(colors.background)) {
            if (useRail) {
                DkNavigationRail(
                    items = navItems,
                    selectedIndex = requestedTab ?: pagerState.currentPage,
                    onSelect = ::goToTab,
                )
            }
            Box(Modifier.weight(1f).fillMaxSize()) {
                HorizontalPager(
                    state = pagerState,
                    // Disable pager swipe inside active terminal so horizontal gestures stay with xterm.
                    userScrollEnabled = pagerState.currentPage != RootTab.Terminal.ordinal,
                    flingBehavior = flingBehavior(
                        state = pagerState,
                        snapAnimationSpec = PagerNavigationSpringSpec,
                    ),
                    modifier = Modifier
                        .fillMaxSize()
                        .then(if (backdrop != null) Modifier.layerBackdrop(backdrop) else Modifier)
                        .background(colors.background),
                ) { page ->
                    when (RootTab.entries[page]) {
                        RootTab.Hosts -> HostsTabScreen(
                            client = client,
                            hosts = hosts,
                            aiSessions = activeAiSessions,
                            settings = settings,
                            listState = hostsListState,
                            chromeState = tabChrome[page].takeUnless { useRail },
                            onRefresh = { scope.launch { refreshAllData() } },
                            onOpenTerminal = { goToTab(RootTab.Terminal.ordinal) },
                        )

                        RootTab.Terminal -> TerminalWorkspacePane(
                            baseUrl = client.baseUrl,
                            darkTheme = dark,
                            reloadKey = terminalReloadKey,
                            bottomPaddingActive = !useRail && !WindowInsets.isImeVisible,
                        )

                        RootTab.Mcp -> McpTabScreen(
                            client = client,
                            mcpUrl = mcpUrl,
                            tokens = tokens,
                            aiSessions = activeAiSessions,
                            audits = audits,
                            listState = mcpListState,
                            chromeState = tabChrome[page].takeUnless { useRail },
                            onRefresh = { scope.launch { refreshAllData() } },
                            onWatchInTerminal = { goToTab(RootTab.Terminal.ordinal) },
                        )

                        RootTab.Settings -> SettingsTabScreen(
                            settings = settings,
                            status = authStatus,
                            listState = settingsListState,
                            chromeState = tabChrome[page].takeUnless { useRail },
                            onChangeSettings = onChangeSettings,
                            onToggleAutoUnlock = { enable ->
                                scope.launch {
                                    runCatching {
                                        client.setAutoUnlock(enable)
                                        refreshStatus()
                                        onShowMessage(if (enable) "已启用 Android Keystore 自动解锁" else "已关闭自动解锁")
                                    }.onFailure { onShowMessage(it.message ?: "设置失败") }
                                }
                            },
                            onExportBackup = onExportBackup,
                            onImportBackup = onImportBackup,
                            onLockVault = {
                                scope.launch {
                                    runCatching { client.lock() }
                                    refreshStatus()
                                }
                            },
                        )
                    }
                }

                if (!useRail) {
                    CompositionLocalProvider(
                        LocalDkBackdrop provides backdrop,
                        LocalDkBottomBarVisible provides (activeChrome.bottomBarVisible && !WindowInsets.isImeVisible),
                    ) {
                        DkBottomBar(
                            items = navItems,
                            selectedIndex = requestedTab ?: pagerState.currentPage,
                            pageOffset = requestedTab?.toFloat() ?: (pagerState.currentPage + pagerState.currentPageOffsetFraction),
                            onSelect = ::goToTab,
                            glass = settings.glass,
                            modifier = Modifier.align(Alignment.BottomCenter),
                        )
                    }
                }
            }
        }
    }
}
