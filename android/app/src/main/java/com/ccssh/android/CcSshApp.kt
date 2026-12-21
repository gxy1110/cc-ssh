package com.ccssh.android

import androidx.activity.compose.BackHandler
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import dev.daji.designkit.core.theme.DkUiMode
import dev.daji.designkit.ui.DkIcon
import dev.daji.designkit.ui.DkText
import dev.daji.designkit.ui.DkTextStyle
import com.ccssh.android.ui.WorkspaceHome
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.lazy.rememberLazyListState
import com.ccssh.android.ui.WorkspaceRequest
import com.ccssh.android.data.CoreMode
import kotlinx.coroutines.CancellationException
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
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
    var tab by remember { mutableStateOf(RootTab.Hosts) }
    var mcp by remember { mutableStateOf(false) }
    var workspace by remember { mutableStateOf<WorkspaceRequest?>(null) }
    var hasTerminal by remember(client) { mutableStateOf(false) }
    var fileHost by remember(client) { mutableStateOf<String?>(null) }
    var chooseHost by remember(client) { mutableStateOf(false) }
    var immersive by remember { mutableStateOf(false) }
    var opening by remember { mutableStateOf<String?>(null) }
    var refresh by remember { mutableIntStateOf(0) }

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
            tab = RootTab.Hosts
            immersive = false
            mcp = false
            workspace = null
            hasTerminal = false
            fileHost = null
            chooseHost = false
            hosts = emptyList()
            sessions = emptyList()
            tokens = emptyList()
            audits = emptyList()
        }
    }

    LaunchedEffect(client) { refreshStatus() }
    LaunchedEffect(authStatus?.authenticated, refresh, tab, mcp) {
        if (authStatus?.authenticated != true) return@LaunchedEffect
        try {
            if (tab == RootTab.Hosts) hosts = client.listHosts()
            if (mcp) {
                tokens = client.listTokens()
                audits = client.listAudit(50)
            }
            while (true) {
                val listing = mcp || tab == RootTab.Hosts
                if (listing) sessions = client.listSessions()
                delay(if (listing) 6000 else 30000)
                if (!listing && !client.authStatus().authenticated) {
                    refreshStatus()
                    break
                }
            }
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            onShowMessage(e.message ?: "刷新失败")
            // Do not discard a live WebView or unsaved editor on a temporary outage.
            delay(3000)
            try {
                if (!client.authStatus().authenticated) refreshStatus() else refresh++
            } catch (_: java.io.IOException) { refresh++ }
        }
    }

    // Move the existing WebView between the two theme trees, retaining all PTYs and edits.
    val workspaceSlot = remember(client) {
        androidx.compose.runtime.movableContentOf<@Composable () -> Unit> { content -> content() }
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
                onUnlock = { pwd, isSetup, rememberDevice ->
                    if (isSetup) client.setup(pwd) else client.login(pwd)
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
        val active = chrome[tab.ordinal]
        val inWorkspace = tab == RootTab.Terminal || tab == RootTab.Files
        // Keep the platform WebView out of the backdrop capture entirely.
        val picking = inWorkspace && chooseHost
        val material = settings.style == DkUiMode.Material
        val glass = !material && !inWorkspace && !useRail && settings.glass && isRuntimeShaderSupported()
        val backdrop = if (glass) rememberLayerBackdrop() else null
        val navItems = RootTab.entries.map { DkNavItem(stringResource(it.labelRes), it.icon) }
        val hostsList = rememberLazyListState()
        val mcpList = rememberLazyListState()
        val settingsList = rememberLazyListState()

        fun navigate(target: RootTab, session: String? = null, host: String? = null) {
            if (session != null) {
                hasTerminal = true
                fileHost = null
            }
            if (host != null) fileHost = host
            chooseHost = when (target) {
                RootTab.Terminal -> !hasTerminal
                RootTab.Files -> fileHost == null && !hasTerminal
                else -> false
            }
            mcp = false
            immersive = false
            tab = target
            chrome[target.ordinal].bottomBarVisible = true
            if (!chooseHost && (target == RootTab.Terminal || target == RootTab.Files)) {
                workspace = WorkspaceRequest(if (target == RootTab.Files) "files" else "terminal",
                    session, (workspace?.sequence ?: 0) + 1, if (target == RootTab.Files) fileHost else null)
            }
        }
        fun connect(host: HostDto) {
            if (opening != null) return
            opening = host.id
            scope.launch {
                try {
                    val session = client.connect(host.id)
                    val id = settings.hostKey(host.id)
                    onChangeSettings { it.copy(recent = (listOf(id) + it.recent).distinct().take(20)) }
                    if (authStatus?.authenticated == true) navigate(RootTab.Terminal, session)
                } catch (e: Exception) {
                    if (e !is CancellationException) onShowMessage("连接失败：" + e.message)
                } finally { opening = null }
            }
        }

        BackHandler(enabled = tab != RootTab.Hosts) {
            when {
                picking && (if (tab == RootTab.Files) fileHost != null || hasTerminal else hasTerminal) -> navigate(tab)
                immersive -> navigate(RootTab.Terminal)
                mcp -> mcp = false
                tab == RootTab.Files && hasTerminal -> navigate(RootTab.Terminal)
                else -> navigate(RootTab.Hosts)
            }
        }
        val ime = WindowInsets.isImeVisible
        Row(Modifier.fillMaxSize().background(colors.background)) {
            if (useRail && !immersive) DkNavigationRail(items = navItems, selectedIndex = tab.ordinal,
                onSelect = { navigate(RootTab.entries[it]) })
            Box(Modifier.weight(1f).fillMaxSize()) {
                workspace?.let { request -> workspaceSlot {
                    TerminalWorkspacePane(client, dark, material, request, inWorkspace && !picking, !useRail && !ime && !immersive,
                        onReturn = { navigate(RootTab.Hosts) },
                        onMode = { mode ->
                            if (mode == "empty") hasTerminal = false
                            if (mode == "active") hasTerminal = true
                            if ((tab == RootTab.Terminal || tab == RootTab.Files) && !chooseHost) {
                                if (mode == "pick") chooseHost = true
                                if (mode == "active") tab = RootTab.Terminal
                                immersive = mode == "focus"
                                if (mode == "files") tab = RootTab.Files
                                if (mode == "terminal") tab = RootTab.Terminal
                                if (mode == "empty") {
                                    tab = RootTab.Terminal
                                    chooseHost = true
                                }
                            }
                        })
                } }
                if (picking) WorkspaceHome(
                    tab == RootTab.Files, hosts, sessions, settings, opening,
                    onHosts = { navigate(RootTab.Hosts) },
                    onHost = { if (tab == RootTab.Files) navigate(RootTab.Files, host = it.id) else connect(it) },
                    onResume = { navigate(RootTab.Terminal, it) })
                if (!inWorkspace) Box(Modifier.fillMaxSize()
                    .then(if (backdrop != null) Modifier.layerBackdrop(backdrop) else Modifier)
                    .background(colors.background)) {
                    val chromeState = active.takeUnless { useRail }
                    when {
                        tab == RootTab.Hosts -> HostsTabScreen(
                            client, hosts, sessions.filter { it.ownerType == "human" && !it.closed },
                            settings, hostsList, chromeState, onRefresh = { refresh++ },
                            onOpenTerminal = ::connect, opening = opening,
                            onResume = { navigate(RootTab.Terminal, it) },
                            onChangeSettings = onChangeSettings, onMessage = onShowMessage,
                        )
                        mcp -> McpTabScreen(client, mcpUrl, tokens, sessions.filter { it.ownerType == "ai" && !it.closed },
                            audits, mcpList, chromeState, onRefresh = { refresh++ },
                            onWatchInTerminal = { navigate(RootTab.Terminal, it) },
                            onBack = { mcp = false }, onMessage = onShowMessage)
                        else -> SettingsTabScreen(
                            settings, authStatus, settingsList, chromeState,
                            onChangeSettings = onChangeSettings,
                            onOpenMcp = { mcp = true; active.bottomBarVisible = true },
                            onToggleAutoUnlock = { enable ->
                                scope.launch {
                                    runCatching {
                                        client.setAutoUnlock(enable)
                                        onChangeSettings { it.copy(rememberDevice = enable) }
                                        refreshStatus()
                                    }.onFailure { onShowMessage(it.message ?: "设置失败") }
                                }
                            },
                            onExportBackup = onExportBackup, onImportBackup = onImportBackup,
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
                        )
                    }
                }
                if (!useRail && material && !ime && !immersive) {
                    NavigationBar(modifier = Modifier.align(Alignment.BottomCenter), containerColor = colors.surfaceContainerHigh) {
                        navItems.forEachIndexed { i, item ->
                            val selected = i == tab.ordinal
                            NavigationBarItem(selected = selected, onClick = { navigate(RootTab.entries[i]) },
                                icon = { DkIcon(item.icon, tint = if (selected) colors.onSecondaryContainer else colors.onSurfaceVariant) },
                                label = { DkText(item.label, style = DkTextStyle.Caption,
                                    color = if (selected) colors.primary else colors.onSurfaceVariant) })
                        }
                    }
                }
                if (!useRail && !material) CompositionLocalProvider(
                    LocalDkBackdrop provides backdrop,
                    LocalDkBottomBarVisible provides (active.bottomBarVisible && !ime && !immersive),
                ) {
                    DkBottomBar(
                        items = navItems, selectedIndex = tab.ordinal,
                        onSelect = { navigate(RootTab.entries[it]) }, glass = glass,
                        modifier = Modifier.align(Alignment.BottomCenter),
                    )
                }
            }
        }
    }
}
