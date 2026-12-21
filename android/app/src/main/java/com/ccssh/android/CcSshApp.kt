package com.ccssh.android

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import com.ccssh.android.core.*
import com.ccssh.android.data.AppSettings
import com.ccssh.android.data.CoreMode
import com.ccssh.android.ui.*
import dev.daji.designkit.core.theme.DkTheme
import dev.daji.designkit.core.theme.DkUiMode
import dev.daji.designkit.ui.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.material.isRuntimeShaderSupported
import top.yukonga.miuix.kmp.utils.PagerNavigationSpringSpec

private enum class RootTab(val labelRes: Int) {
    Hosts(R.string.nav_hosts),
    Terminal(R.string.nav_terminal),
    Files(R.string.nav_files),
    Settings(R.string.nav_settings);

    val icon
        get() = when (this) {
            Hosts -> CcSshIcons.hosts
            Terminal -> CcSshIcons.terminal
            Files -> CcSshIcons.files
            Settings -> CcSshIcons.settings
        }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CcSshApp(
    settings: AppSettings,
    client: CoreClient,
    mcpUrl: String,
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
    var connectError by remember(client) { mutableStateOf<String?>(null) }
    var hosts by remember(client) { mutableStateOf<List<HostDto>>(emptyList()) }
    var sessions by remember(client) { mutableStateOf<List<SessionDto>>(emptyList()) }
    var tokens by remember(client) { mutableStateOf<List<TokenDto>>(emptyList()) }
    var audits by remember(client) { mutableStateOf<List<AuditDto>>(emptyList()) }
    var users by remember(client) { mutableStateOf<List<UserInfoDto>>(emptyList()) }
    var telemetry by remember(client) { mutableStateOf<Map<String, HostTelemetry>>(emptyMap()) }

    val pagerState = rememberPagerState(pageCount = { RootTab.entries.size })
    var requestedTab by remember { mutableStateOf<Int?>(null) }
    var mcp by remember { mutableStateOf(false) }
    var usersScreen by remember { mutableStateOf(false) }

    // Full-screen terminal overlay state (hides bottom bar while preserving live WebView across visits)
    var workspace by remember(client) { mutableStateOf<WorkspaceRequest?>(null) }
    var hasTerminal by remember(client) { mutableStateOf(false) }
    var terminalOpen by remember(client) { mutableStateOf(false) }
    var fileHostId by remember(client) { mutableStateOf<String?>(null) }
    var opening by remember { mutableStateOf<String?>(null) }
    var refresh by remember { mutableIntStateOf(0) }
    var telemetryRefresh by remember { mutableIntStateOf(0) }

    val currentTab = RootTab.entries[pagerState.currentPage]

    suspend fun refreshStatus() {
        try {
            val st = client.authStatus()
            if (st.authenticated && authStatus?.authenticated != true) client.syncWebSession()
            authStatus = st
            connectError = null
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            authStatus = null
            connectError = e.message ?: "无法连接到主机库"
        }
        if (authStatus?.authenticated != true) {
            mcp = false
            usersScreen = false
            workspace = null
            hasTerminal = false
            terminalOpen = false
            fileHostId = null
            hosts = emptyList()
            sessions = emptyList()
            tokens = emptyList()
            audits = emptyList()
            users = emptyList()
            telemetry = emptyMap()
        }
    }

    LaunchedEffect(client) { refreshStatus() }

    // Primary data sync loop (hosts, sessions, MCP, users)
    LaunchedEffect(authStatus?.authenticated, refresh, currentTab, mcp, usersScreen) {
        if (authStatus?.authenticated != true) return@LaunchedEffect
        try {
            if (hosts.isEmpty() || currentTab == RootTab.Hosts || currentTab == RootTab.Terminal || currentTab == RootTab.Files) {
                hosts = client.listHosts()
            }
            if (mcp) {
                tokens = client.listTokens()
                audits = client.listAudit(50)
            }
            if (usersScreen && authStatus?.user?.isAdmin != false) {
                users = client.listUsers()
            }
            while (true) {
                val listing = mcp || currentTab == RootTab.Hosts || currentTab == RootTab.Terminal
                if (listing) {
                    val liveList = client.listSessions()
                    sessions = liveList
                    if (liveList.any { it.ownerType == "human" && !it.closed }) {
                        hasTerminal = true
                    }
                }
                delay(if (listing) 6000 else 30000)
                if (!listing && !client.authStatus().authenticated) {
                    refreshStatus()
                    break
                }
            }
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            onShowMessage(e.message ?: "刷新失败")
            delay(3000)
            try {
                if (!client.authStatus().authenticated) refreshStatus() else refresh++
            } catch (_: java.io.IOException) {
                refresh++
            }
        }
    }

    // ServerBox-style auto-connect telemetry polling on app launch & while viewing Hosts tab
    val hostIds = remember(hosts) { hosts.map { it.id } }
    val onHostsScreen = currentTab == RootTab.Hosts && !terminalOpen && !mcp && !usersScreen
    LaunchedEffect(authStatus?.authenticated, hostIds, onHostsScreen, telemetryRefresh) {
        if (authStatus?.authenticated != true || hosts.isEmpty() || !onHostsScreen) return@LaunchedEffect
        val sem = Semaphore(4)
        suspend fun probeAll() = coroutineScope {
            hosts.map { h ->
                async {
                    sem.withPermit {
                        if (telemetry[h.id] == null) {
                            telemetry = telemetry + (h.id to HostTelemetry.Loading)
                        }
                        val next = try {
                            HostTelemetry.Online(client.monitorSnapshot(h.id))
                        } catch (e: Exception) {
                            if (e is CancellationException) throw e
                            HostTelemetry.Offline(e.message ?: "连接超时")
                        }
                        telemetry = telemetry + (h.id to next)
                    }
                }
            }.awaitAll()
        }
        probeAll()
        while (true) {
            delay(10_000)
            probeAll()
        }
    }

    fun probeSingleHost(hostId: String) {
        scope.launch {
            telemetry = telemetry + (hostId to HostTelemetry.Loading)
            val next = try {
                HostTelemetry.Online(client.monitorSnapshot(hostId))
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                HostTelemetry.Offline(e.message ?: "连接失败")
            }
            telemetry = telemetry + (hostId to next)
        }
    }

    // Move the existing WebView across theme changes, retaining all PTYs.
    val workspaceSlot = remember(client) {
        movableContentOf<@Composable () -> Unit> { content -> content() }
    }

    DkTheme(uiMode = settings.style, config = themeConfig) {
        val colors = dkColors()

        if (authStatus?.authenticated != true) {
            if (authStatus == null && connectError == null) {
                Box(Modifier.fillMaxSize().background(colors.background), contentAlignment = Alignment.Center) {
                    androidx.compose.material3.CircularProgressIndicator(color = colors.primary)
                }
                return@DkTheme
            }
            VaultLockScreen(
                status = authStatus,
                errorMessage = connectError,
                settings = settings,
                onChangeSettings = onChangeSettings,
                onUnlock = { username, pwd, isSetup, rememberDevice ->
                    if (isSetup) client.setup(pwd, username) else client.login(pwd, username)
                    onChangeSettings { it.copy(lastUsername = username) }
                    if (settings.coreMode == CoreMode.Local) {
                        onChangeSettings { it.copy(rememberDevice = rememberDevice) }
                        try {
                            client.setAutoUnlock(rememberDevice)
                        } catch (e: Exception) {
                            onShowMessage("无法更新自动解锁：" + e.message)
                        }
                    }
                    refreshStatus()
                },
                onRetryConnect = { scope.launch { refreshStatus() } },
            )
            return@DkTheme
        }

        val chrome = remember { RootTab.entries.map { DkChromeState() } }
        val activeChrome = chrome[pagerState.currentPage]
        val material = settings.style == DkUiMode.Material
        val glass = !useRail && settings.glass && isRuntimeShaderSupported()
        val backdrop = if (glass) rememberLayerBackdrop() else null
        val navItems = RootTab.entries.map { DkNavItem(stringResource(it.labelRes), it.icon) }
        val hostsList = rememberLazyListState()
        val terminalList = rememberLazyListState()
        val filesList = rememberLazyListState()
        val mcpList = rememberLazyListState()
        val settingsList = rememberLazyListState()

        LaunchedEffect(pagerState) {
            snapshotFlow { pagerState.settledPage }.collect { page ->
                chrome[page].bottomBarVisible = true
            }
        }

        fun goToTab(target: RootTab) {
            val index = target.ordinal
            mcp = false
            usersScreen = false
            terminalOpen = false
            chrome[index].bottomBarVisible = true
            activeChrome.bottomBarVisible = true
            if (requestedTab == index || (pagerState.settledPage == index && !pagerState.isScrollInProgress)) return
            requestedTab = index
            scope.launch {
                try {
                    pagerState.animateScrollToPage(index, animationSpec = PagerNavigationSpringSpec)
                } finally {
                    if (requestedTab == index) requestedTab = null
                }
            }
        }

        fun openTerminalSession(sessionId: String?) {
            mcp = false
            usersScreen = false
            hasTerminal = true
            terminalOpen = true
            workspace = WorkspaceRequest("terminal", sessionId, (workspace?.sequence ?: 0) + 1)
        }

        fun connectHost(host: HostDto) {
            if (opening != null) return
            opening = host.id
            scope.launch {
                try {
                    val sessionId = client.connect(host.id)
                    val id = settings.hostKey(host.id)
                    onChangeSettings { it.copy(recent = (listOf(id) + it.recent).distinct().take(20)) }
                    if (authStatus?.authenticated == true) {
                        openTerminalSession(sessionId)
                        refresh++
                    }
                } catch (e: Exception) {
                    if (e !is CancellationException) onShowMessage("连接失败：" + e.message)
                } finally {
                    opening = null
                }
            }
        }

        fun openHostFiles(host: HostDto) {
            fileHostId = host.id
            val id = settings.hostKey(host.id)
            onChangeSettings { it.copy(recent = (listOf(id) + it.recent).distinct().take(20)) }
            goToTab(RootTab.Files)
        }

        val secondaryOpen = mcp || usersScreen
        BackHandler(enabled = terminalOpen || secondaryOpen || pagerState.currentPage != 0) {
            when {
                terminalOpen -> terminalOpen = false
                mcp -> mcp = false
                usersScreen -> usersScreen = false
                else -> goToTab(RootTab.Hosts)
            }
        }

        val ime = WindowInsets.isImeVisible
        Row(Modifier.fillMaxSize().background(colors.background)) {
            if (useRail && !terminalOpen) {
                DkNavigationRail(
                    items = navItems,
                    selectedIndex = requestedTab ?: pagerState.currentPage,
                    onSelect = { goToTab(RootTab.entries[it]) },
                )
            }
            Box(Modifier.weight(1f).fillMaxSize()) {
                // 1. Main swipeable HorizontalPager wrapped in layerBackdrop for real-time liquid glass
                if (!secondaryOpen) {
                    HorizontalPager(
                        state = pagerState,
                        userScrollEnabled = !terminalOpen,
                        flingBehavior = PagerDefaults.flingBehavior(
                            state = pagerState,
                            snapAnimationSpec = PagerNavigationSpringSpec,
                        ),
                        modifier = Modifier
                            .fillMaxSize()
                            .then(if (backdrop != null) Modifier.layerBackdrop(backdrop) else Modifier)
                            .background(colors.background),
                        key = { RootTab.entries[it].name },
                    ) { page ->
                        val pageChrome = chrome[page].takeUnless { useRail }
                        when (RootTab.entries[page]) {
                            RootTab.Hosts -> HostsTabScreen(
                                client = client,
                                hosts = hosts,
                                sessions = sessions.filter { it.ownerType == "human" && !it.closed },
                                telemetry = telemetry,
                                currentUser = authStatus?.user,
                                settings = settings,
                                listState = hostsList,
                                chromeState = pageChrome,
                                onRefresh = { refresh++; telemetryRefresh++ },
                                onRetryHostTelemetry = ::probeSingleHost,
                                onOpenTerminal = ::connectHost,
                                onOpenFiles = ::openHostFiles,
                                opening = opening,
                                onResume = { openTerminalSession(it) },
                                onChangeSettings = onChangeSettings,
                                onMessage = onShowMessage,
                            )

                            RootTab.Terminal -> WorkspaceHome(
                                hosts = hosts,
                                sessions = sessions,
                                settings = settings,
                                opening = opening,
                                hasActiveTerminal = hasTerminal,
                                listState = terminalList,
                                chromeState = pageChrome,
                                onHosts = { goToTab(RootTab.Hosts) },
                                onHost = ::connectHost,
                                onResume = { openTerminalSession(it) },
                                onCloseSession = { sid ->
                                    scope.launch {
                                        runCatching { client.closeSession(sid) }.onFailure { onShowMessage(it.message ?: "关闭失败") }
                                        refresh++
                                    }
                                },
                                onReopenTerminal = { terminalOpen = true },
                            )

                            RootTab.Files -> SftpFilesScreen(
                                client = client,
                                hosts = hosts,
                                selectedHostId = fileHostId,
                                isActiveTab = pagerState.currentPage == RootTab.Files.ordinal && !terminalOpen && !secondaryOpen,
                                settings = settings,
                                listState = filesList,
                                chromeState = pageChrome,
                                onSelectHost = { fileHostId = it },
                                onGoHosts = { goToTab(RootTab.Hosts) },
                                onMessage = onShowMessage,
                            )

                            RootTab.Settings -> SettingsTabScreen(
                                client = client,
                                settings = settings,
                                status = authStatus,
                                listState = settingsList,
                                chromeState = pageChrome,
                                onChangeSettings = onChangeSettings,
                                onToggleAutoUnlock = { enable ->
                                    scope.launch {
                                        runCatching {
                                            client.setAutoUnlock(enable)
                                            onChangeSettings { it.copy(rememberDevice = enable) }
                                            refreshStatus()
                                        }.onFailure { onShowMessage(it.message ?: "设置失败") }
                                    }
                                },
                                onExportBackup = onExportBackup,
                                onImportBackup = onImportBackup,
                                onLogout = {
                                    scope.launch {
                                        runCatching { client.logout() }.onFailure { onShowMessage(it.message ?: "退出失败") }
                                        refreshStatus()
                                    }
                                },
                                onLockVault = {
                                    scope.launch {
                                        runCatching {
                                            try {
                                                if (settings.coreMode == CoreMode.Local) client.setAutoUnlock(false)
                                            } finally {
                                                client.lock()
                                            }
                                        }.onFailure { onShowMessage(it.message ?: "锁定失败") }
                                        refreshStatus()
                                    }
                                },
                                onOpenMcp = { mcp = true; activeChrome.bottomBarVisible = true },
                                onOpenUsers = { usersScreen = true; activeChrome.bottomBarVisible = true },
                                onMessage = onShowMessage,
                            )
                        }
                    }
                } else {
                    Box(Modifier.fillMaxSize().background(colors.background)) {
                        if (mcp) {
                            McpTabScreen(
                                client = client,
                                mcpUrl = mcpUrl,
                                tokens = tokens,
                                aiSessions = sessions.filter { it.ownerType == "ai" && !it.closed },
                                audits = audits,
                                listState = mcpList,
                                chromeState = null,
                                onRefresh = { refresh++ },
                                onWatchInTerminal = { openTerminalSession(it) },
                                onBack = { mcp = false },
                                onMessage = onShowMessage,
                            )
                        } else if (usersScreen) {
                            UsersManageScreen(
                                client = client,
                                currentUser = authStatus?.user,
                                users = users,
                                onRefresh = { refresh++ },
                                onBack = { usersScreen = false },
                                onMessage = onShowMessage,
                            )
                        }
                    }
                }

                // 2. Unified DesignKit Floating Bottom Bar (Material 3 & Miuix, hidden in full-screen terminal & secondary pages)
                if (!useRail && !secondaryOpen && !terminalOpen) {
                    CompositionLocalProvider(
                        LocalDkBackdrop provides backdrop,
                        LocalDkBottomBarVisible provides (activeChrome.bottomBarVisible && !ime),
                    ) {
                        PagerDock(
                            pager = pagerState,
                            requested = requestedTab,
                            items = navItems,
                            onSelect = { index -> goToTab(RootTab.entries[index]) },
                            glass = glass,
                            modifier = Modifier.align(Alignment.BottomCenter),
                        )
                    }
                }

                // 3. Persistent Full-Screen Terminal WebView Overlay (bottom bar completely hidden)
                workspace?.let { request ->
                    workspaceSlot {
                        TerminalWorkspacePane(
                            client = client,
                            darkTheme = dark,
                            material = material,
                            request = request,
                            visible = terminalOpen,
                            bottomPaddingActive = false,
                            onReturn = { terminalOpen = false },
                            onMode = { mode ->
                                when (mode) {
                                    "empty" -> {
                                        hasTerminal = false
                                        terminalOpen = false
                                    }
                                    "exit" -> {
                                        terminalOpen = false
                                    }
                                    "pick" -> {
                                        terminalOpen = false
                                        goToTab(RootTab.Terminal)
                                    }
                                    "active", "terminal" -> {
                                        hasTerminal = true
                                    }
                                }
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PagerDock(
    pager: PagerState,
    requested: Int?,
    items: List<DkNavItem>,
    onSelect: (Int) -> Unit,
    glass: Boolean,
    modifier: Modifier,
) {
    DkBottomBar(
        items = items,
        selectedIndex = requested ?: pager.currentPage,
        pageOffset = requested?.toFloat() ?: (pager.currentPage + pager.currentPageOffsetFraction),
        onSelect = onSelect,
        glass = glass,
        modifier = modifier,
    )
}
