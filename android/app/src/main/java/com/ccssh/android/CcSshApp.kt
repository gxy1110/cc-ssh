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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ccssh.android.core.*
import com.ccssh.android.data.AppSettings
import com.ccssh.android.data.CoreMode
import com.ccssh.android.ui.*
import dev.daji.designkit.core.theme.DkTheme
import dev.daji.designkit.core.theme.DkUiMode
import dev.daji.designkit.ui.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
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
    openTerminalSignal: Int,
    importRefreshSignal: Int,
    permissionRefreshSignal: Int,
    onRequestNotificationPermission: () -> Unit,
    onChangeSettings: ((AppSettings) -> AppSettings) -> Unit,
    onExportBackup: (password: String) -> Unit,
    onImportBackup: (password: String) -> Unit,
    onShowMessage: (String) -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val systemDark = isSystemInDarkTheme()
    val dark = settings.isDark(systemDark)
    val themeConfig = settings.themeConfig(systemDark)
    val widthDp = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.width.toDp() }
    val useRail = widthDp >= DkLayout.railBreakpoint

    val scope = rememberCoroutineScope()
    val keepAliveRunning by CoreRuntime.serviceRunning.collectAsStateWithLifecycle()

    var authStatus by remember(client) { mutableStateOf<AuthStatusDto?>(null) }
    var connectError by remember(client) { mutableStateOf<String?>(null) }
    var hosts by remember(client) { mutableStateOf<List<HostDto>>(emptyList()) }
    var sessions by remember(client) { mutableStateOf<List<SessionDto>>(emptyList()) }
    var snippets by remember(client) { mutableStateOf<List<SnippetDto>>(emptyList()) }
    var tokens by remember(client) { mutableStateOf<List<TokenDto>>(emptyList()) }
    var audits by remember(client) { mutableStateOf<List<AuditDto>>(emptyList()) }
    var users by remember(client) { mutableStateOf<List<UserInfoDto>>(emptyList()) }
    var telemetry by remember(client) { mutableStateOf<Map<String, HostTelemetry>>(emptyMap()) }

    val pagerState = rememberPagerState(pageCount = { RootTab.entries.size })
    var requestedTab by remember { mutableStateOf<Int?>(null) }
    var detailHostId by remember(client) { mutableStateOf<String?>(null) }
    var mcp by remember { mutableStateOf(false) }
    var usersScreen by remember { mutableStateOf(false) }

    // Shared Host Editor & Snippets Manager sheets
    var editingHost by remember { mutableStateOf<HostDto?>(null) }
    var showHostEditor by remember { mutableStateOf(false) }
    var snippetsHostTarget by remember { mutableStateOf<HostDto?>(null) }
    var showSnippetsSheet by remember { mutableStateOf(false) }

    // Full-screen terminal overlay state (hides bottom bar while preserving live WebView across visits)
    var workspace by remember(client) { mutableStateOf<WorkspaceRequest?>(null) }
    var hasTerminal by remember(client) { mutableStateOf(false) }
    var terminalOpen by remember(client) { mutableStateOf(false) }
    var fileHostId by remember(client) { mutableStateOf<String?>(null) }
    var opening by remember { mutableStateOf<String?>(null) }
    var refresh by remember { mutableIntStateOf(0) }
    var telemetryRefresh by remember { mutableIntStateOf(0) }
    var isResumed by remember { mutableStateOf(true) }

    val currentTab = RootTab.entries[pagerState.currentPage]
    val secondaryOpen = mcp || usersScreen || detailHostId != null
    val liveSessions = remember(sessions) { sessions.filter { !it.closed } }

    fun nextWorkspaceSeq(): Int = (workspace?.sequence ?: 0) + 1

    fun recordTelemetrySample(hostId: String, m: ServerMetricsDto) {
        val prevHist = (telemetry[hostId] as? HostTelemetry.Online)?.history.orEmpty()
        val nextHist = (prevHist + TelemetryPoint(
            cpu = m.cpuPercent.toFloat(),
            mem = m.memPercent.toFloat(),
            rxBps = m.netRxBps.toFloat(),
            txBps = m.netTxBps.toFloat(),
        )).takeLast(24)
        telemetry = telemetry + (hostId to HostTelemetry.Online(m, nextHist, System.currentTimeMillis()))
    }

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
            detailHostId = null
            workspace = null
            hasTerminal = false
            terminalOpen = false
            fileHostId = null
            hosts = emptyList()
            sessions = emptyList()
            snippets = emptyList()
            tokens = emptyList()
            audits = emptyList()
            users = emptyList()
            telemetry = emptyMap()
        }
    }

    // Track Foreground ON_RESUME / ON_PAUSE so returning from background IMMEDIATELY refreshes telemetry & sessions!
    var hasSeenFirstResume by remember { mutableStateOf(false) }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> {
                    isResumed = true
                    if (hasSeenFirstResume) {
                        refresh++
                        telemetryRefresh++
                    } else {
                        hasSeenFirstResume = true
                    }
                }
                Lifecycle.Event.ON_PAUSE -> {
                    isResumed = false
                }
                else -> {}
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(client) { refreshStatus() }

    // Trigger immediate reload when .ccssh backup import finishes in MainActivity
    LaunchedEffect(importRefreshSignal) {
        if (importRefreshSignal > 0 && authStatus?.authenticated == true) {
            refresh++
            telemetryRefresh++
        }
    }

    // React to notification / Fluid Cloud tap ("返回终端")
    LaunchedEffect(openTerminalSignal) {
        if (openTerminalSignal > 0 && authStatus?.authenticated == true) {
            mcp = false
            usersScreen = false
            detailHostId = null
            val humanLive = sessions.firstOrNull { it.ownerType == "human" && !it.closed }
            if (hasTerminal && workspace != null) {
                terminalOpen = true
            } else if (humanLive != null) {
                hasTerminal = true
                terminalOpen = true
                workspace = WorkspaceRequest("terminal", humanLive.id, nextWorkspaceSeq())
            } else {
                pagerState.scrollToPage(RootTab.Terminal.ordinal)
            }
        }
    }

    // React to notification action buttons ("全部断开" / "停止保活")
    LaunchedEffect(client) {
        CoreRuntime.events.collect { ev ->
            when (ev) {
                CoreRuntime.RuntimeEvent.DisconnectAllRequested -> {
                    if (workspace != null) {
                        workspace = WorkspaceRequest("terminal", null, nextWorkspaceSeq(), closeAllSessions = true)
                    }
                    hasTerminal = false
                    terminalOpen = false
                    sessions = emptyList()
                    refresh++
                    onShowMessage("已断开全部 SSH 会话")
                }

                CoreRuntime.RuntimeEvent.StopKeepAliveRequested -> {
                    onChangeSettings { it.copy(alwaysKeepAlive = false) }
                    onShowMessage("已停止常驻后台保活")
                }
            }
        }
    }

    // Sync Foreground Keep-Alive Service (Android 16 Live Updates / Fluid Cloud / WakeLock)
    LaunchedEffect(
        authStatus?.authenticated,
        liveSessions,
        settings.lanMcpEnabled,
        settings.alwaysKeepAlive,
        settings.keepAliveWakeLock,
        settings.coreMode,
    ) {
        val activeCount = if (authStatus?.authenticated == true) liveSessions.size else 0
        val summary = liveSessions.map { it.hostAlias }.distinct().take(3).joinToString(" · ")
        CcSshCoreService.sync(
            context = context,
            sessionCount = activeCount,
            hostSummary = summary,
            lanMcp = settings.lanMcpEnabled,
            permanent = settings.alwaysKeepAlive,
            wakeLock = settings.keepAliveWakeLock,
            localMode = settings.coreMode == CoreMode.Local,
        )
    }

    // Primary data sync loop (hosts, snippets, sessions, MCP, users)
    LaunchedEffect(authStatus?.authenticated, refresh, currentTab, mcp, usersScreen, detailHostId) {
        if (authStatus?.authenticated != true) return@LaunchedEffect
        try {
            hosts = client.listHosts()
            snippets = runCatching { client.listSnippets() }.getOrDefault(snippets)
            if (mcp) {
                tokens = client.listTokens()
                audits = client.listAudit(50)
            }
            if (usersScreen && authStatus?.user?.isAdmin != false) {
                users = client.listUsers()
            }
            while (true) {
                val listing = mcp || currentTab == RootTab.Hosts || currentTab == RootTab.Terminal || detailHostId != null
                if (listing) {
                    val liveList = client.listSessions()
                    sessions = liveList
                    if (liveList.any { it.ownerType == "human" && !it.closed }) {
                        hasTerminal = true
                    }
                }
                delay(if (listing) 4000 else 25000)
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

    // Independent per-host high-frequency telemetry polling (1 slow/offline host NEVER blocks other cards!)
    val hostIds = remember(hosts) { hosts.map { it.id } }
    val onHostsScreen = isResumed && currentTab == RootTab.Hosts && !terminalOpen && !secondaryOpen
    LaunchedEffect(authStatus?.authenticated, hostIds, onHostsScreen, settings.refreshIntervalSec, telemetryRefresh) {
        if (authStatus?.authenticated != true || hosts.isEmpty() || !onHostsScreen) return@LaunchedEffect
        val intervalMs = settings.refreshIntervalSec.coerceIn(1, 10) * 1000L
        coroutineScope {
            hosts.forEach { h ->
                launch {
                    while (true) {
                        if (telemetry[h.id] == null) {
                            telemetry = telemetry + (h.id to HostTelemetry.Loading)
                        }
                        try {
                            val m = client.monitorSnapshot(h.id)
                            recordTelemetrySample(h.id, m)
                        } catch (e: Exception) {
                            if (e is CancellationException) throw e
                            val prev = (telemetry[h.id] as? HostTelemetry.Online)?.metrics
                            telemetry = telemetry + (h.id to HostTelemetry.Offline(e.message ?: "连接超时", prev))
                        }
                        delay(intervalMs)
                    }
                }
            }
        }
    }

    fun probeSingleHost(hostId: String) {
        scope.launch {
            telemetry = telemetry + (hostId to HostTelemetry.Loading)
            try {
                val m = client.monitorSnapshot(hostId)
                recordTelemetrySample(hostId, m)
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                telemetry = telemetry + (hostId to HostTelemetry.Offline(e.message ?: "连接失败"))
            }
        }
    }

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
            detailHostId = null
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

        fun openTerminalSession(sessionId: String?, sendText: String? = null) {
            mcp = false
            usersScreen = false
            hasTerminal = true
            terminalOpen = true
            workspace = WorkspaceRequest("terminal", sessionId, nextWorkspaceSeq(), sendText = sendText)
        }

        fun connectHost(host: HostDto, sendText: String? = null) {
            if (opening != null) return
            opening = host.id
            scope.launch {
                try {
                    val sessionId = client.connect(host.id)
                    val id = settings.hostKey(host.id)
                    onChangeSettings { it.copy(recent = (listOf(id) + it.recent).distinct().take(20)) }
                    if (authStatus?.authenticated == true) {
                        openTerminalSession(sessionId, sendText = sendText)
                        refresh++
                    }
                } catch (e: Exception) {
                    if (e !is CancellationException) onShowMessage("连接失败：" + e.message)
                } finally {
                    opening = null
                }
            }
        }

        fun runSnippetInTerminal(host: HostDto, snippet: SnippetDto) {
            val cmdText = snippet.command.trimEnd() + "\n"
            val existing = sessions.firstOrNull { it.hostId == host.id && it.ownerType == "human" && !it.closed }
            if (existing != null) {
                openTerminalSession(existing.id, sendText = cmdText)
            } else {
                connectHost(host, sendText = cmdText)
            }
        }

        fun closeSessionAndSync(sessionId: String) {
            scope.launch {
                runCatching { client.closeSession(sessionId) }
                    .onSuccess {
                        sessions = sessions.filterNot { it.id == sessionId }
                        if (workspace != null) {
                            workspace = WorkspaceRequest("terminal", null, nextWorkspaceSeq(), closeSessionId = sessionId)
                        }
                        refresh++
                    }
                    .onFailure { onShowMessage(it.message ?: "关闭失败") }
            }
        }

        fun closeAllHumanSessions() {
            scope.launch {
                val targets = sessions.filter { it.ownerType == "human" && !it.closed }
                targets.forEach { s -> runCatching { client.closeSession(s.id) } }
                sessions = sessions.filterNot { it.ownerType == "human" }
                if (workspace != null) {
                    workspace = WorkspaceRequest("terminal", null, nextWorkspaceSeq(), closeAllSessions = true)
                }
                hasTerminal = false
                terminalOpen = false
                refresh++
                onShowMessage("已断开全部终端会话")
            }
        }

        fun openHostFiles(host: HostDto) {
            fileHostId = host.id
            val id = settings.hostKey(host.id)
            onChangeSettings { it.copy(recent = (listOf(id) + it.recent).distinct().take(20)) }
            goToTab(RootTab.Files)
        }

        BackHandler(enabled = terminalOpen || secondaryOpen || pagerState.currentPage != 0) {
            when {
                terminalOpen -> terminalOpen = false
                detailHostId != null -> detailHostId = null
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
                                hosts = hosts,
                                sessions = sessions.filter { it.ownerType == "human" && !it.closed },
                                telemetry = telemetry,
                                currentUser = authStatus?.user,
                                settings = settings,
                                keepAliveActive = keepAliveRunning,
                                listState = hostsList,
                                chromeState = pageChrome,
                                onRefresh = { refresh++; telemetryRefresh++ },
                                onRetryHostTelemetry = ::probeSingleHost,
                                onOpenDetail = { host -> detailHostId = host.id },
                                onOpenTerminal = { host -> connectHost(host) },
                                onOpenFiles = ::openHostFiles,
                                onOpenSnippets = { host ->
                                    snippetsHostTarget = host
                                    showSnippetsSheet = true
                                },
                                onCreateHost = {
                                    editingHost = null
                                    showHostEditor = true
                                },
                                onEditHost = { host ->
                                    editingHost = host
                                    showHostEditor = true
                                },
                                onJumpTerminal = {
                                    if (hasTerminal && workspace != null) terminalOpen = true
                                    else goToTab(RootTab.Terminal)
                                },
                                opening = opening,
                                onChangeSettings = onChangeSettings,
                            )

                            RootTab.Terminal -> WorkspaceHome(
                                hosts = hosts,
                                sessions = sessions,
                                settings = settings,
                                opening = opening,
                                hasActiveTerminal = hasTerminal,
                                keepAliveActive = keepAliveRunning,
                                listState = terminalList,
                                chromeState = pageChrome,
                                onHosts = { goToTab(RootTab.Hosts) },
                                onOpenSnippets = {
                                    snippetsHostTarget = hosts.firstOrNull()
                                    showSnippetsSheet = true
                                },
                                onHost = { connectHost(it) },
                                onResume = { openTerminalSession(it) },
                                onCloseSession = ::closeSessionAndSync,
                                onCloseAllSessions = ::closeAllHumanSessions,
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
                                onChangeSettings = onChangeSettings,
                                onGoHosts = { goToTab(RootTab.Hosts) },
                                onMessage = onShowMessage,
                            )

                            RootTab.Settings -> SettingsTabScreen(
                                client = client,
                                settings = settings,
                                status = authStatus,
                                keepAliveActive = keepAliveRunning,
                                permissionRefreshSignal = permissionRefreshSignal,
                                listState = settingsList,
                                chromeState = pageChrome,
                                onChangeSettings = onChangeSettings,
                                onRequestNotificationPermission = onRequestNotificationPermission,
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
                                onOpenSnippets = {
                                    snippetsHostTarget = null
                                    showSnippetsSheet = true
                                },
                                onMessage = onShowMessage,
                            )
                        }
                    }
                } else {
                    Box(Modifier.fillMaxSize().background(colors.background)) {
                        val activeDetailHost = detailHostId?.let { id -> hosts.firstOrNull { it.id == id } }
                        if (activeDetailHost != null) {
                            val hostKey = settings.hostKey(activeDetailHost.id)
                            HostDetailScreen(
                                client = client,
                                host = activeDetailHost,
                                initialTelemetry = telemetry[activeDetailHost.id],
                                hostSessions = sessions.filter { it.hostId == activeDetailHost.id && !it.closed },
                                snippets = snippets,
                                isFavorite = hostKey in settings.favorites,
                                onToggleFavorite = {
                                    onChangeSettings {
                                        it.copy(
                                            favorites = if (hostKey in it.favorites) it.favorites - hostKey else it.favorites + hostKey,
                                        )
                                    }
                                },
                                onOpenTerminal = { connectHost(it) },
                                onOpenFiles = ::openHostFiles,
                                onResumeSession = { openTerminalSession(it) },
                                onCloseSession = ::closeSessionAndSync,
                                onRunSnippetInTerminal = ::runSnippetInTerminal,
                                onOpenSnippetsSheet = {
                                    snippetsHostTarget = activeDetailHost
                                    showSnippetsSheet = true
                                },
                                onEditHost = {
                                    editingHost = activeDetailHost
                                    showHostEditor = true
                                },
                                onTelemetrySample = { m -> recordTelemetrySample(activeDetailHost.id, m) },
                                onBack = { detailHostId = null },
                                onMessage = onShowMessage,
                            )
                        } else if (mcp) {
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
                        } else {
                            // Host was deleted while detail screen was open
                            LaunchedEffect(Unit) { detailHostId = null }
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
                                        refresh++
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

        // Shared Host Create/Edit Sheet (accessible from both Hosts tab and Host Detail screen)
        HostEditorSheet(
            visible = showHostEditor,
            initial = editingHost,
            onDismiss = { showHostEditor = false },
            hosts = hosts,
            onTest = { id ->
                scope.launch {
                    onShowMessage(runCatching { client.testHost(id) }.getOrElse { it.message ?: "连接失败" })
                }
            },
            onSave = { alias, group, tags, desc, ai, addr, port, user, authType, pwd, key, options ->
                scope.launch {
                    try {
                        client.saveHost(
                            id = editingHost?.id,
                            alias = alias,
                            group = group,
                            tags = tags,
                            description = desc,
                            aiEnabled = ai,
                            address = addr,
                            port = port,
                            username = user,
                            authType = authType,
                            password = pwd,
                            privateKey = key,
                            options = options,
                        )
                    } catch (e: Exception) {
                        onShowMessage(e.message ?: "保存失败")
                        return@launch
                    }
                    showHostEditor = false
                    refresh++
                    telemetryRefresh++
                }
            },
            onDelete = editingHost?.let { target ->
                {
                    scope.launch {
                        try {
                            client.deleteHost(target.id)
                        } catch (e: Exception) {
                            onShowMessage(e.message ?: "删除失败")
                            return@launch
                        }
                        showHostEditor = false
                        if (detailHostId == target.id) detailHostId = null
                        refresh++
                        telemetryRefresh++
                    }
                }
            },
        )

        // Shared Snippets Manager & Quick Exec Sheet
        SnippetsManagerSheet(
            visible = showSnippetsSheet,
            client = client,
            targetHost = snippetsHostTarget,
            snippets = snippets,
            onRefreshSnippets = {
                scope.launch {
                    snippets = runCatching { client.listSnippets() }.getOrDefault(snippets)
                }
            },
            onRunInTerminal = ::runSnippetInTerminal,
            onDismiss = { showSnippetsSheet = false },
            onMessage = onShowMessage,
        )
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
