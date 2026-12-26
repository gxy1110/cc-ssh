package com.ccssh.android.ui

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.ccssh.android.R
import com.ccssh.android.core.*
import com.ccssh.android.data.AppSettings
import com.ccssh.android.data.BrightnessMode
import com.ccssh.android.data.CoreMode
import com.ccssh.android.data.REFRESH_INTERVAL_OPTIONS
import dev.daji.designkit.core.theme.DkKeyColors
import dev.daji.designkit.core.theme.DkPaletteStyle
import dev.daji.designkit.core.theme.DkUiMode
import dev.daji.designkit.ui.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import top.yukonga.miuix.kmp.material.isRuntimeShaderSupported

@Composable
fun VaultLockScreen(
    status: AuthStatusDto?,
    errorMessage: String?,
    settings: AppSettings,
    onChangeSettings: ((AppSettings) -> AppSettings) -> Unit,
    onUnlock: suspend (username: String, password: String, isSetup: Boolean, rememberDevice: Boolean) -> Unit,
    onRetryConnect: () -> Unit,
) {
    val colors = dkColors()
    val scope = rememberCoroutineScope()
    var username by remember(settings.lastUsername) { mutableStateOf(settings.lastUsername.ifBlank { "admin" }) }
    var password by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var localErr by remember { mutableStateOf<String?>(null) }

    var auto by remember(settings.rememberDevice) { mutableStateOf(settings.rememberDevice) }
    val isSetup = status != null && !status.initialized

    DkScreen(
        title = "cc-ssh",
        subtitle = "SSH 终端与文件管理",
        captureBackdrop = false,
    ) {
        DkCard {
            DkText(
                text = if (status == null) {
                    "正在打开 SSH 主机库"
                } else if (isSetup) {
                    "初始化管理员账户"
                } else {
                    "登录加密主机库"
                },
                style = DkTextStyle.Title,
                color = colors.onSurface,
            )
            Spacer(Modifier.height(DkSpacing.xs))
            DkText(
                text = if (isSetup) {
                    "首次使用，请设置管理员账号与至少 6 位密码保护 SSH 凭据。支持后续添加多用户隔离账户。"
                } else {
                    "当前连接目标：${if (settings.coreMode == CoreMode.Local) "本机 SSH 主机库" else settings.remoteUrl}"
                },
                style = DkTextStyle.Caption,
                color = colors.onSurfaceVariant,
            )
            Spacer(Modifier.height(DkSpacing.md))

            if (status != null) {
                DkTextField(
                    value = username,
                    onValueChange = { username = it; localErr = null },
                    placeholder = if (isSetup) "管理员用户名（默认 admin）" else "用户名（默认 admin）",
                    leadingIcon = CcSshIcons.person,
                )
                Spacer(Modifier.height(DkSpacing.sm))
                DkPasswordField(
                    value = password,
                    onValueChange = { password = it; localErr = null },
                    label = if (isSetup) "设置密码（至少 6 位）" else "输入密码",
                )
                if (isSetup) {
                    Spacer(Modifier.height(DkSpacing.sm))
                    DkPasswordField(
                        value = confirm,
                        onValueChange = { confirm = it; localErr = null },
                        label = "确认密码",
                    )
                }
                if (settings.coreMode == CoreMode.Local) {
                    DkSwitchRow(
                        title = "下次自动进入主机列表",
                        checked = auto,
                        summary = "使用 Android Keystore，设备解锁后免输密码。手动锁定后需再次验证。",
                        onCheckedChange = { auto = it },
                    )
                }
                val err = localErr ?: errorMessage
                if (!err.isNullOrBlank()) {
                    Spacer(Modifier.height(DkSpacing.sm))
                    DkWarningCard(message = err)
                }
                Spacer(Modifier.height(DkSpacing.md))
                DkButton(
                    text = if (busy) "处理中…" else if (isSetup) "初始化并进入" else "登录进入",
                    enabled = !busy && password.isNotEmpty(),
                    modifier = Modifier.fillMaxWidth(),
                    onClick = {
                        val user = username.trim().ifBlank { "admin" }
                        if (isSetup && password.length < 6) {
                            localErr = "密码至少需要 6 位字符"
                            return@DkButton
                        }
                        if (isSetup && password != confirm) {
                            localErr = "两次输入的密码不一致"
                            return@DkButton
                        }
                        busy = true
                        localErr = null
                        scope.launch {
                            try {
                                onUnlock(user, password, isSetup, auto)
                            } catch (e: Exception) {
                                localErr = e.message ?: "验证失败"
                            } finally {
                                busy = false
                            }
                        }
                    },
                )
            } else {
                if (!errorMessage.isNullOrBlank()) {
                    DkWarningCard(message = errorMessage)
                    Spacer(Modifier.height(DkSpacing.sm))
                }
                DkButton(
                    text = "重试",
                    modifier = Modifier.fillMaxWidth(),
                    onClick = onRetryConnect,
                )
            }
        }

        if (errorMessage != null || settings.coreMode == CoreMode.Remote) {
            GatewayPicker(settings, onChangeSettings)
        } else if (status != null) {
            GatewayPicker(settings, onChangeSettings, collapsed = true)
        }
    }
}

@Composable
private fun GatewayPicker(settings: AppSettings, update: ((AppSettings) -> AppSettings) -> Unit, collapsed: Boolean = false) {
    var expanded by remember { mutableStateOf(!collapsed) }
    var address by remember(settings.remoteUrl) { mutableStateOf(settings.remoteUrl) }
    var pending by remember { mutableStateOf<AppSettings?>(null) }
    var result by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    fun normalized(): String? {
        val url = address.trim().toHttpUrlOrNull()
        if (url == null || url.username.isNotEmpty() || url.password.isNotEmpty() || url.query != null ||
            url.fragment != null || url.encodedPath != "/"
        ) {
            result = "请输入 http 或 https 网关根地址，不包含账号、路径或参数"
            return null
        }
        return url.toString().trimEnd('/')
    }
    DkCard {
        DkArrowRow(
            title = "主机数据源",
            summary = if (settings.coreMode == CoreMode.Local) "本机" else settings.remoteUrl,
            onClick = { expanded = !expanded },
        )
        if (expanded) {
            if (settings.coreMode == CoreMode.Remote) DkButton(
                text = "切换到本机",
                onClick = { pending = settings.copy(coreMode = CoreMode.Local) },
            )
            settings.gateways.sorted().forEach { url ->
                DkRow(
                    title = url,
                    onClick = { address = url; result = "" },
                    trailing = {
                        DkIconButton(
                            imageVector = CcSshIcons.delete,
                            contentDescription = "移除收藏地址",
                            onClick = { update { it.copy(gateways = it.gateways - url) } },
                        )
                    },
                )
            }
            DkTextField(value = address, onValueChange = { address = it; result = "" }, placeholder = "http://192.168.31.62:2280")
            if (address.trim().startsWith("http://")) DkWarningCard(message = "HTTP 无传输加密，建议仅在可信局域网使用。")
            if (result.isNotEmpty()) DkText(text = result, style = DkTextStyle.Caption, color = dkColors().onSurface)
            Row(horizontalArrangement = Arrangement.spacedBy(DkSpacing.sm)) {
                DkButton(
                    text = "测试连接",
                    variant = DkButtonVariant.Tonal,
                    onClick = {
                        val target = normalized() ?: return@DkButton
                        result = "测试中…"
                        scope.launch {
                            val message = runCatching { "已连接 · " + CoreClient(target).authStatus().version }.getOrElse { it.message ?: "连接失败" }
                            if (target == address.trim().trimEnd('/')) result = message
                        }
                    },
                )
                DkButton(
                    text = "保存并切换",
                    onClick = {
                        val target = normalized() ?: return@DkButton
                        pending = settings.copy(coreMode = CoreMode.Remote, remoteUrl = target, gateways = settings.gateways + target)
                    },
                )
            }
        }
    }
    DkDialog(
        visible = pending != null,
        title = "切换主机库",
        message = "本机与远程网关的主机列表相互独立。切换将关闭当前工作区，请先保存文件。",
        confirmLabel = "切换",
        dismissLabel = "取消",
        onConfirm = { pending?.let { next -> update { next } }; pending = null },
        onDismiss = { pending = null },
    )
}

@Composable
fun HostsTabScreen(
    hosts: List<HostDto>,
    sessions: List<SessionDto>,
    telemetry: Map<String, HostTelemetry>,
    currentUser: UserInfoDto?,
    settings: AppSettings,
    keepAliveActive: Boolean,
    listState: LazyListState = rememberLazyListState(),
    chromeState: DkChromeState?,
    onRefresh: () -> Unit,
    onRetryHostTelemetry: (String) -> Unit,
    onOpenDetail: (HostDto) -> Unit,
    onOpenTerminal: (HostDto) -> Unit,
    onOpenFiles: (HostDto) -> Unit,
    onOpenSnippets: (HostDto) -> Unit,
    onCreateHost: () -> Unit,
    onEditHost: (HostDto) -> Unit,
    onJumpTerminal: () -> Unit,
    opening: String?,
    onChangeSettings: ((AppSettings) -> AppSettings) -> Unit,
) {
    val colors = dkColors()
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf("") }
    var selectedGroup by remember { mutableStateOf("全部") }
    var pulling by remember { mutableStateOf(false) }

    val availableGroups = remember(hosts, settings.favorites) {
        buildList {
            add("全部")
            if (hosts.any { settings.hostKey(it.id) in settings.favorites }) add("收藏")
            hosts.map { it.group.ifBlank { "Default" } }.distinct().sorted().forEach { add(it) }
        }
    }
    LaunchedEffect(availableGroups) {
        if (selectedGroup !in availableGroups) selectedGroup = "全部"
    }

    val filtered = remember(hosts, query, selectedGroup, settings.favorites, settings.recent) {
        val q = query.trim().lowercase()
        sortHostsForDisplay(hosts, settings).filter { h ->
            val groupMatch = when (selectedGroup) {
                "全部" -> true
                "收藏" -> settings.hostKey(h.id) in settings.favorites
                else -> h.group.ifBlank { "Default" } == selectedGroup
            }
            val queryMatch = q.isEmpty() ||
                h.alias.lowercase().contains(q) ||
                h.group.lowercase().contains(q) ||
                h.address.lowercase().contains(q) ||
                h.tags.any { t -> t.lowercase().contains(q) }
            groupMatch && queryMatch
        }
    }

    val onlineMetrics = hosts.mapNotNull { (telemetry[it.id] as? HostTelemetry.Online)?.metrics }
    val avgCpu = onlineMetrics.takeIf { it.isNotEmpty() }?.map { it.cpuPercent }?.average()
    val avgMem = onlineMetrics.takeIf { it.isNotEmpty() }?.map { it.memPercent }?.average()
    val userTag = currentUser?.username?.takeIf { it.isNotBlank() }?.let { " · $it" }.orEmpty()

    PullToRefreshBox(
        isRefreshing = pulling,
        onRefresh = {
            pulling = true
            onRefresh()
            scope.launch {
                delay(650)
                pulling = false
            }
        },
        modifier = Modifier.fillMaxSize(),
    ) {
        DkScreen(
            title = "SSH 主机",
            subtitle = (if (settings.coreMode == CoreMode.Local) "本机" else "远程网关") +
                userTag + " · ${hosts.size} 台主机 · ${onlineMetrics.size} 在线",
            listState = listState,
            chromeState = chromeState,
            actions = {
                DkIconButton(
                    imageVector = CcSshIcons.refresh,
                    contentDescription = "刷新主机与状态",
                    onClick = onRefresh,
                    tint = colors.onBackground,
                )
                DkIconButton(
                    imageVector = CcSshIcons.add,
                    contentDescription = "新建主机",
                    onClick = onCreateHost,
                    tint = colors.primary,
                )
            },
            lazyContent = {
                if (hosts.isNotEmpty()) {
                    item(key = "overview") {
                        HostsOverviewCard(
                            totalCount = hosts.size,
                            onlineCount = onlineMetrics.size,
                            avgCpu = avgCpu,
                            avgMem = avgMem,
                            activeSessionCount = sessions.size,
                            refreshSec = settings.refreshIntervalSec,
                            keepAliveActive = keepAliveActive,
                            onJumpTerminal = onJumpTerminal,
                        )
                    }
                    item(key = "search") {
                        Spacer(Modifier.height(DkSpacing.md))
                        DkSearchBar(
                            value = query,
                            onValueChange = { query = it },
                            placeholder = "搜索主机别名、分组、标签或地址",
                            clearContentDescription = stringResource(R.string.clear),
                        )
                    }
                    if (availableGroups.size > 2) {
                        item(key = "groups") {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = DkSpacing.sm)
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(DkSpacing.xs),
                            ) {
                                availableGroups.forEach { g ->
                                    DkFilterChip(
                                        text = g,
                                        selected = selectedGroup == g,
                                        onClick = { selectedGroup = g },
                                        singleChoice = true,
                                    )
                                }
                            }
                        }
                    }
                    item(key = "spacer_cards") { Spacer(Modifier.height(DkSpacing.md)) }
                }

                if (filtered.isEmpty()) {
                    item(key = "empty") {
                        Spacer(Modifier.height(DkSpacing.lg))
                        DkCard {
                            DkEmptyState(
                                title = if (query.isBlank() && selectedGroup == "全部") "添加第一台主机" else "未找到匹配的主机",
                                description = if (query.isBlank() && selectedGroup == "全部") {
                                    "添加服务器后会自动高频获取 CPU/内存/磁盘/网络趋势；点击卡片进入全屏实时详情页。"
                                } else {
                                    "试试切换分组筛选或清空搜索关键词。"
                                },
                                icon = CcSshIcons.terminal,
                            )
                            if (query.isBlank() && selectedGroup == "全部") {
                                DkButton(
                                    text = "添加主机",
                                    modifier = Modifier.fillMaxWidth(),
                                    onClick = onCreateHost,
                                )
                            }
                        }
                    }
                } else {
                    items(filtered, key = { it.id }) { host ->
                        val hostKey = settings.hostKey(host.id)
                        Box(Modifier.padding(bottom = DkSpacing.md)) {
                            HostStatusCard(
                                host = host,
                                telemetry = telemetry[host.id],
                                activeSessionCount = sessions.count { it.hostId == host.id },
                                isFavorite = hostKey in settings.favorites,
                                isConnecting = opening == host.id,
                                onToggleFavorite = {
                                    onChangeSettings {
                                        it.copy(
                                            favorites = if (hostKey in it.favorites) it.favorites - hostKey else it.favorites + hostKey,
                                        )
                                    }
                                },
                                onEdit = { onEditHost(host) },
                                onOpenDetail = { onOpenDetail(host) },
                                onOpenTerminal = { onOpenTerminal(host) },
                                onOpenFiles = { onOpenFiles(host) },
                                onOpenSnippets = { onOpenSnippets(host) },
                                onRetryTelemetry = { onRetryHostTelemetry(host.id) },
                            )
                        }
                    }
                }
            },
        )
    }
}

@Composable
fun HostEditorSheet(
    visible: Boolean,
    initial: HostDto?,
    onDismiss: () -> Unit,
    hosts: List<HostDto>,
    onTest: (String) -> Unit,
    onSave: (String, String, List<String>, String, Boolean, String, Int, String, String, String, String, HostOptions) -> Unit,
    onDelete: (() -> Unit)?,
) {
    var options by remember(initial, visible) { mutableStateOf(initial?.advanced ?: HostOptions()) }
    var advanced by remember(initial, visible) { mutableStateOf(false) }
    var delete by remember(initial, visible) { mutableStateOf(false) }
    DkDialog(
        visible = delete,
        title = "删除主机",
        message = "确认删除 " + initial?.alias.orEmpty() + " 和已保存的凭据？",
        confirmLabel = "删除",
        dismissLabel = "取消",
        onConfirm = { delete = false; onDelete?.invoke() },
        onDismiss = { delete = false },
    )
    var alias by remember(initial, visible) { mutableStateOf(initial?.alias ?: "") }
    var group by remember(initial, visible) { mutableStateOf(initial?.group ?: "Default") }
    var tags by remember(initial, visible) { mutableStateOf(initial?.tags?.joinToString(", ") ?: "") }
    var desc by remember(initial, visible) { mutableStateOf(initial?.description ?: "") }
    var aiEnabled by remember(initial, visible) { mutableStateOf(initial?.aiEnabled ?: false) }
    var address by remember(initial, visible) { mutableStateOf(initial?.address ?: "") }
    var port by remember(initial, visible) { mutableStateOf((initial?.port ?: 22).toString()) }
    var username by remember(initial, visible) { mutableStateOf(initial?.username ?: "root") }
    var authType by remember(initial, visible) { mutableStateOf(initial?.authType ?: "password") }
    var password by remember(initial, visible) { mutableStateOf("") }
    var privateKey by remember(initial, visible) { mutableStateOf("") }

    DkBottomSheet(
        visible = visible,
        onDismiss = onDismiss,
        title = if (initial == null) "新建 SSH 主机" else "编辑 ${initial.alias}",
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(DkSpacing.sm)) {
            DkTextField(value = alias, onValueChange = { alias = it }, placeholder = "主机名称，例如 lab-server")
            DkTextField(value = address, onValueChange = { address = it }, placeholder = "IP 或域名（如 192.168.31.62）")
            Row(horizontalArrangement = Arrangement.spacedBy(DkSpacing.sm)) {
                DkTextField(
                    value = username,
                    onValueChange = { username = it },
                    placeholder = "用户名",
                    modifier = Modifier.weight(1.4f),
                )
                DkTextField(
                    value = port,
                    onValueChange = { port = it.filter(Char::isDigit) },
                    placeholder = "端口",
                    modifier = Modifier.weight(0.6f),
                )
            }
            DkSegmented(
                options = listOf("password", "key"),
                selected = authType,
                onSelect = { authType = it },
                label = { if (it == "password") "密码认证" else "私钥认证" },
            )
            if (authType == "password") {
                DkPasswordField(
                    value = password,
                    onValueChange = { password = it },
                    label = if (initial?.hasPassword == true) "SSH 密码（留空保持不变）" else "SSH 密码",
                )
            } else {
                DkTextArea(
                    value = privateKey,
                    onValueChange = { privateKey = it },
                    placeholder = if (initial?.hasPrivateKey == true) "PEM 私钥（留空保持不变）" else "粘贴 OpenSSH / PEM 私钥",
                )
            }
            if (authType == "key") DkPasswordField(
                value = options.passphrase,
                onValueChange = { options = options.copy(passphrase = it) },
                label = "私钥口令（留空保持不变）",
            )
            DkTextField(value = group, onValueChange = { group = it }, placeholder = "分组（如 Home / Prod）")
            DkTextField(value = tags, onValueChange = { tags = it }, placeholder = "标签（逗号分隔）")
            DkTextField(value = desc, onValueChange = { desc = it }, placeholder = "备注")
            DkSwitchRow(
                title = "允许 AI 通过 MCP 访问",
                summary = "开启后，已授权的 AI 可以使用这台主机",
                checked = aiEnabled,
                onCheckedChange = { aiEnabled = it },
            )
            DkArrowRow(title = "高级连接选项", summary = "跳板机、代理、心跳", onClick = { advanced = !advanced })
            if (advanced) {
                val jumps = listOf("") + hosts.filter { it.id != initial?.id }.map { it.id }
                DkArrowRow(
                    title = "跳板机",
                    summary = hosts.find { it.id == options.jump }?.alias ?: "无",
                    onClick = { options = options.copy(jump = jumps[(jumps.indexOf(options.jump) + 1) % jumps.size]) },
                )
                DkSegmented(
                    options = listOf("", "socks5", "http"),
                    selected = options.proxy,
                    onSelect = { options = options.copy(proxy = it) },
                    label = { it.ifEmpty { "无代理" } },
                )
                if (options.proxy.isNotEmpty()) {
                    DkTextField(value = options.proxyAddr, onValueChange = { options = options.copy(proxyAddr = it) }, placeholder = "代理地址 host:port")
                    DkTextField(value = options.proxyUser, onValueChange = { options = options.copy(proxyUser = it) }, placeholder = "代理用户")
                    DkPasswordField(value = options.proxyPassword, onValueChange = { options = options.copy(proxyPassword = it) }, label = "代理密码（留空保持不变）")
                }
                DkText(text = "心跳间隔（秒）", style = DkTextStyle.Caption, color = dkColors().onSurface)
                DkTextField(
                    value = options.keepAlive.takeIf { it > 0 }?.toString().orEmpty(),
                    onValueChange = { options = options.copy(keepAlive = it.filter(Char::isDigit).take(5).toIntOrNull() ?: 0) },
                    placeholder = "30",
                )
            }
            if (initial != null) DkButton(text = "测试已保存的连接", variant = DkButtonVariant.Tonal, onClick = { onTest(initial.id) })
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(DkSpacing.sm),
            ) {
                if (onDelete != null) {
                    DkButton(
                        text = "删除",
                        variant = DkButtonVariant.Text,
                        onClick = { delete = true },
                    )
                }
                Spacer(Modifier.weight(1f))
                DkButton(
                    text = "保存",
                    enabled = alias.isNotBlank() && address.isNotBlank() && username.isNotBlank() && (port.toIntOrNull() ?: 0) in 1..65535,
                    onClick = {
                        onSave(
                            alias.trim(),
                            group.trim(),
                            tags.split(",", "，").map { it.trim() }.filter { it.isNotEmpty() },
                            desc.trim(),
                            aiEnabled,
                            address.trim(),
                            port.toIntOrNull() ?: 22,
                            username.trim(),
                            authType,
                            password,
                            privateKey,
                            options,
                        )
                    },
                )
            }
        }
    }
}

@Composable
fun McpTabScreen(
    client: CoreClient,
    mcpUrl: String,
    tokens: List<TokenDto>,
    aiSessions: List<SessionDto>,
    audits: List<AuditDto>,
    listState: LazyListState = rememberLazyListState(),
    chromeState: DkChromeState?,
    onRefresh: () -> Unit,
    onWatchInTerminal: (String) -> Unit,
    onBack: () -> Unit,
    onMessage: (String) -> Unit,
) {
    val colors = dkColors()
    val scope = rememberCoroutineScope()
    var showMintSheet by remember { mutableStateOf(false) }
    var aliases by remember { mutableStateOf("") }
    var tags by remember { mutableStateOf("") }
    var tools by remember { mutableStateOf("") }
    var days by remember { mutableStateOf("30") }
    var newTokenName by remember { mutableStateOf("") }
    var mintedRawToken by remember { mutableStateOf("") }

    val tokenPlaceholder = mintedRawToken.ifBlank { "ccssh_YOUR_TOKEN_HERE" }
    val mcpConfigJson = """
        {
          "mcpServers": {
            "cc-ssh": {
              "url": "$mcpUrl",
              "headers": {
                "Authorization": "Bearer $tokenPlaceholder"
              }
            }
          }
        }
    """.trimIndent()

    DkScreen(
        title = "MCP 网关",
        onBack = onBack,
        subtitle = "零凭证暴露 · 严格别名与用户隔离",
        listState = listState,
        chromeState = chromeState,
        actions = {
            DkIconButton(
                imageVector = CcSshIcons.refresh,
                contentDescription = "刷新 MCP 状态",
                onClick = onRefresh,
                tint = colors.onBackground,
            )
            DkIconButton(
                imageVector = CcSshIcons.add,
                contentDescription = "签发 Token",
                onClick = { showMintSheet = true },
                tint = colors.primary,
            )
        },
    ) {
        DkCard {
            DkText(text = "Streamable HTTP 端点", style = DkTextStyle.Subtitle, color = colors.onSurface)
            Spacer(Modifier.height(DkSpacing.xs))
            DkText(text = mcpUrl, style = DkTextStyle.Caption, color = colors.primary)
            Spacer(Modifier.height(DkSpacing.sm))
            DkCodeBlock(
                code = mcpConfigJson,
                codeLabel = stringResource(R.string.code),
                copyLabel = stringResource(R.string.copy),
            )
        }

        if (mintedRawToken.isNotBlank()) {
            Spacer(Modifier.height(DkSpacing.md))
            DkCard {
                DkText(text = "新签发 Token（仅展示一次，已填入上方配置）", style = DkTextStyle.Subtitle, color = colors.primary)
                Spacer(Modifier.height(DkSpacing.xs))
                DkCodeBlock(
                    code = mintedRawToken,
                    codeLabel = "Bearer Token",
                    copyLabel = stringResource(R.string.copy),
                )
            }
        }

        if (aiSessions.isNotEmpty()) {
            DkSection(title = "实时 AI 终端会话 (${aiSessions.size})") {
                Column {
                    aiSessions.forEachIndexed { idx, s ->
                        DkGroupItem(index = idx, count = aiSessions.size) {
                            DkRow(
                                title = "${s.hostAlias} · ${s.ownerName}",
                                summary = if (s.takenOverBy.isNotBlank()) "已由人工接管" else "AI 控制中 · 点击围观",
                                leadingIcon = CcSshIcons.mcp,
                                trailing = {
                                    Row(horizontalArrangement = Arrangement.spacedBy(DkSpacing.xs)) {
                                        DkButton(
                                            text = "围观",
                                            variant = DkButtonVariant.Tonal,
                                            onClick = { onWatchInTerminal(s.id) },
                                        )
                                        DkIconButton(
                                            imageVector = CcSshIcons.delete,
                                            contentDescription = "终止 AI 会话",
                                            onClick = {
                                                scope.launch {
                                                    runCatching { client.closeSession(s.id) }.onFailure { onMessage(it.message ?: "终止失败") }
                                                    onRefresh()
                                                }
                                            },
                                            tint = colors.error,
                                        )
                                    }
                                },
                                onClick = { onWatchInTerminal(s.id) },
                                showArrow = false,
                            )
                        }
                    }
                }
            }
        }

        DkSection(title = "Agent Token (${tokens.size})") {
            if (tokens.isEmpty()) {
                DkCard {
                    DkEmptyState(
                        title = "尚未签发 Agent Token",
                        description = "点击右上角 + 创建一个独立的 Bearer Token 供智能体调用（仅访问当前账号主机）。",
                        icon = CcSshIcons.mcp,
                    )
                }
            } else {
                Column {
                    tokens.forEachIndexed { idx, tok ->
                        DkGroupItem(index = idx, count = tokens.size) {
                            DkRow(
                                title = tok.name,
                                summary = "${tok.tokenPrefix} · ${if (tok.revoked) "已吊销" else "有效"}",
                                leadingIcon = CcSshIcons.lock,
                                trailing = {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        DkStatusTag(
                                            text = if (tok.revoked) "已吊销" else "有效",
                                            color = if (tok.revoked) colors.error else colors.primary,
                                        )
                                        DkIconButton(
                                            imageVector = CcSshIcons.delete,
                                            contentDescription = "删除 Token",
                                            onClick = {
                                                scope.launch {
                                                    runCatching { client.deleteToken(tok.id) }.onFailure { onMessage(it.message ?: "删除失败") }
                                                    onRefresh()
                                                }
                                            },
                                            tint = colors.error,
                                        )
                                    }
                                },
                                showArrow = false,
                            )
                        }
                    }
                }
            }
        }

        DkSection(title = "近期审计日志 (${audits.size})") {
            if (audits.isEmpty()) {
                DkCard {
                    DkText(text = "暂无调用审计记录", style = DkTextStyle.Caption, color = colors.onSurfaceVariant)
                }
            } else {
                Column {
                    val shown = audits.take(15)
                    shown.forEachIndexed { idx, a ->
                        DkGroupItem(index = idx, count = shown.size) {
                            DkRow(
                                title = "${a.action} ${if (a.hostAlias.isNotBlank()) "@${a.hostAlias}" else ""}",
                                summary = "${a.actorName} · ${a.detail.take(64)} · ${a.durationMs}ms",
                                trailing = {
                                    DkStatusTag(
                                        text = a.status,
                                        color = if (a.status == "ok") colors.primary else colors.error,
                                    )
                                },
                                showArrow = false,
                            )
                        }
                    }
                }
            }
        }
    }

    DkBottomSheet(
        visible = showMintSheet,
        onDismiss = { showMintSheet = false },
        title = "签发 Agent Token",
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(DkSpacing.md)) {
            DkTextField(
                value = newTokenName,
                onValueChange = { newTokenName = it },
                placeholder = "Token 名称（如 Antigravity-Phone）",
            )
            DkTextField(value = aliases, onValueChange = { aliases = it }, placeholder = "允许的主机别名，逗号分隔")
            DkTextField(value = tags, onValueChange = { tags = it }, placeholder = "允许的标签，逗号分隔")
            DkTextField(value = tools, onValueChange = { tools = it }, placeholder = "允许的工具，逗号分隔")
            DkText(text = "有效天数（0 表示长期）", style = DkTextStyle.Caption, color = colors.onSurface)
            DkTextField(value = days, onValueChange = { days = it.filter(Char::isDigit).take(4) }, placeholder = "30")
            DkWarningCard(message = "别名与标签均为空时包含当前账号下全部已授权主机。工具留空将允许所有工具。")
            DkButton(
                text = "生成 Token",
                enabled = newTokenName.isNotBlank() && days.isNotBlank(),
                modifier = Modifier.fillMaxWidth(),
                onClick = {
                    scope.launch {
                        val raw = runCatching { client.createToken(newTokenName.trim(), aliases, tags, tools, days.toInt()) }
                            .getOrElse { onMessage(it.message ?: "签发失败"); return@launch }
                        mintedRawToken = raw
                        newTokenName = ""
                        showMintSheet = false
                        onRefresh()
                    }
                },
            )
        }
    }
}

@Composable
fun UsersManageScreen(
    client: CoreClient,
    currentUser: UserInfoDto?,
    users: List<UserInfoDto>,
    onRefresh: () -> Unit,
    onBack: () -> Unit,
    onMessage: (String) -> Unit,
) {
    val colors = dkColors()
    val scope = rememberCoroutineScope()
    var showCreate by remember { mutableStateOf(false) }
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var role by remember { mutableStateOf("user") }
    var resetTarget by remember { mutableStateOf<UserInfoDto?>(null) }
    var resetPwd by remember { mutableStateOf("") }
    var deleteTarget by remember { mutableStateOf<UserInfoDto?>(null) }

    DkScreen(
        title = "多用户管理",
        subtitle = "每个账号的主机、片段、Token、会话与审计日志完全隔离",
        onBack = onBack,
        actions = {
            DkIconButton(imageVector = CcSshIcons.refresh, contentDescription = "刷新用户列表", onClick = onRefresh, tint = colors.onBackground)
            DkIconButton(imageVector = CcSshIcons.add, contentDescription = "新建用户", onClick = { username = ""; password = ""; role = "user"; showCreate = true }, tint = colors.primary)
        },
    ) {
        if (users.isEmpty()) {
            DkCard { DkLoadingIndicator(label = "正在加载用户列表…") }
        } else {
            Column {
                users.forEachIndexed { idx, u ->
                    val isSelf = currentUser?.id == u.id
                    DkGroupItem(index = idx, count = users.size) {
                        DkRow(
                            title = u.username + if (isSelf) " (当前)" else "",
                            summary = "${if (u.isAdmin) "管理员" else "普通用户"} · ${u.hostCount} 台主机 · ${u.tokenCount} 个 Token",
                            leadingIcon = CcSshIcons.person,
                            trailing = {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    DkButton(
                                        text = "重置密码",
                                        variant = DkButtonVariant.Text,
                                        onClick = { resetPwd = ""; resetTarget = u },
                                    )
                                    if (!isSelf) {
                                        DkIconButton(
                                            imageVector = CcSshIcons.delete,
                                            contentDescription = "删除 ${u.username}",
                                            tint = colors.error,
                                            onClick = { deleteTarget = u },
                                        )
                                    }
                                }
                            },
                            showArrow = false,
                        )
                    }
                }
            }
        }
    }

    DkBottomSheet(visible = showCreate, onDismiss = { showCreate = false }, title = "新建隔离用户") {
        Column(verticalArrangement = Arrangement.spacedBy(DkSpacing.md)) {
            DkTextField(value = username, onValueChange = { username = it }, placeholder = "用户名（字母/数字/._-，2-32位）")
            DkPasswordField(value = password, onValueChange = { password = it }, label = "初始密码（至少 6 位）")
            DkSegmented(
                options = listOf("user", "admin"),
                selected = role,
                onSelect = { role = it },
                label = { if (it == "admin") "管理员" else "普通用户" },
            )
            DkButton(
                text = "创建用户",
                enabled = username.trim().length >= 2 && password.length >= 6,
                modifier = Modifier.fillMaxWidth(),
                onClick = {
                    scope.launch {
                        runCatching { client.createUser(username.trim(), password, role) }
                            .onSuccess {
                                showCreate = false
                                onMessage("已创建用户 ${username.trim()}")
                                onRefresh()
                            }
                            .onFailure { onMessage(it.message ?: "创建失败") }
                    }
                },
            )
        }
    }

    DkBottomSheet(visible = resetTarget != null, onDismiss = { resetTarget = null }, title = "重置 ${resetTarget?.username.orEmpty()} 密码") {
        val target = resetTarget ?: return@DkBottomSheet
        Column(verticalArrangement = Arrangement.spacedBy(DkSpacing.md)) {
            DkPasswordField(value = resetPwd, onValueChange = { resetPwd = it }, label = "新密码（至少 6 位）")
            DkButton(
                text = "确认重置",
                enabled = resetPwd.length >= 6,
                modifier = Modifier.fillMaxWidth(),
                onClick = {
                    scope.launch {
                        runCatching { client.resetUserPassword(target.id, resetPwd) }
                            .onSuccess {
                                resetTarget = null
                                onMessage("已重置 ${target.username} 的密码")
                            }
                            .onFailure { onMessage(it.message ?: "重置失败") }
                    }
                },
            )
        }
    }

    DkDialog(
        visible = deleteTarget != null,
        title = "删除用户",
        message = "确认删除 ${deleteTarget?.username.orEmpty()} 及其名下全部主机、片段、MCP Token 和审计日志？此操作不可恢复。",
        confirmLabel = "删除",
        dismissLabel = "取消",
        onConfirm = {
            val t = deleteTarget
            deleteTarget = null
            if (t != null) scope.launch {
                runCatching { client.deleteUser(t.id) }
                    .onSuccess { onMessage("已删除用户 ${t.username}"); onRefresh() }
                    .onFailure { onMessage(it.message ?: "删除失败") }
            }
        },
        onDismiss = { deleteTarget = null },
    )
}

@Composable
fun SettingsTabScreen(
    client: CoreClient,
    settings: AppSettings,
    status: AuthStatusDto?,
    keepAliveActive: Boolean,
    permissionRefreshSignal: Int,
    listState: LazyListState = rememberLazyListState(),
    chromeState: DkChromeState?,
    onChangeSettings: ((AppSettings) -> AppSettings) -> Unit,
    onRequestNotificationPermission: () -> Unit,
    onToggleAutoUnlock: (Boolean) -> Unit,
    onExportBackup: (password: String) -> Unit,
    onImportBackup: (password: String) -> Unit,
    onLogout: () -> Unit,
    onLockVault: () -> Unit,
    onOpenMcp: () -> Unit,
    onOpenUsers: () -> Unit,
    onOpenSnippets: () -> Unit,
    onMessage: (String) -> Unit,
) {
    val colors = dkColors()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val isAdmin = status?.user?.isAdmin != false
    val wallpaperSupported = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    val glassSupported = isRuntimeShaderSupported()
    val supportsPromoted = KeepAliveHelper.supportsPromotedNotifications()

    val hasNotifPerm = remember(permissionRefreshSignal) { KeepAliveHelper.hasNotificationPermission(context) }
    val ignoringBattery = remember(permissionRefreshSignal) { KeepAliveHelper.isIgnoringBatteryOptimizations(context) }
    val canPromoted = remember(permissionRefreshSignal) { KeepAliveHelper.canPostPromotedNotifications(context) }

    var showExportDialog by remember { mutableStateOf(false) }
    var showImportDialog by remember { mutableStateOf(false) }
    var showChangePwd by remember { mutableStateOf(false) }
    var oldPwd by remember { mutableStateOf("") }
    var newPwd by remember { mutableStateOf("") }
    var backupPwd by remember { mutableStateOf("") }
    var confirmLan by remember { mutableStateOf(false) }
    var showLockConfirm by remember { mutableStateOf(false) }

    val paletteStyles = remember {
        listOf(
            DkPaletteStyle.TonalSpot to "柔和色调 (TonalSpot)",
            DkPaletteStyle.Neutral to "中性素雅 (Neutral)",
            DkPaletteStyle.Vibrant to "鲜明活力 (Vibrant)",
            DkPaletteStyle.Expressive to "表现力 (Expressive)",
            DkPaletteStyle.Fidelity to "高保真 (Fidelity)",
            DkPaletteStyle.Content to "内容均衡 (Content)",
            DkPaletteStyle.Monochrome to "极简单色 (Monochrome)",
        )
    }

    DkScreen(
        title = "设置",
        subtitle = "后台保活、实时刷新、外观配色与多用户隔离",
        listState = listState,
        chromeState = chromeState,
    ) {
        GatewayPicker(settings, onChangeSettings, collapsed = true)

        // Account & Multi-User Section
        status?.user?.let { user ->
            DkSection(title = "当前账号") {
                val accountRows = if (isAdmin) 3 else 2
                Column {
                    DkGroupItem(index = 0, count = accountRows) {
                        DkRow(
                            title = user.username,
                            summary = if (user.isAdmin) "管理员 · 数据与其他账号完全隔离" else "普通用户 · 数据与其他账号完全隔离",
                            leadingIcon = CcSshIcons.person,
                            trailing = {
                                DkButton(
                                    text = "改密",
                                    variant = DkButtonVariant.Text,
                                    onClick = { oldPwd = ""; newPwd = ""; showChangePwd = true },
                                )
                            },
                            showArrow = false,
                        )
                    }
                    if (isAdmin) {
                        DkGroupItem(index = 1, count = accountRows) {
                            DkArrowRow(
                                title = "多用户管理",
                                summary = "添加或管理隔离账号，独立主机库与 MCP Token",
                                leadingIcon = CcSshIcons.person,
                                onClick = onOpenUsers,
                            )
                        }
                    }
                    DkGroupItem(index = accountRows - 1, count = accountRows) {
                        DkArrowRow(
                            title = "退出当前账号",
                            summary = "切换其他用户登录（不影响后台运行中的其他用户）",
                            leadingIcon = CcSshIcons.logout,
                            onClick = onLogout,
                        )
                    }
                }
            }
        }

        // Background Keep-Alive, Fluid Cloud & Monitor Refresh Rate
        DkSection(title = "后台保活与监控刷新") {
            DkCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    DkText(text = "主机卡片独立刷新频率", style = DkTextStyle.Caption, color = colors.onSurfaceVariant)
                    DkStatusTag(
                        text = if (keepAliveActive) "保活服务运行中" else "按需待机",
                        color = if (keepAliveActive) colors.positive else colors.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.height(DkSpacing.xs))
                DkSegmented(
                    options = REFRESH_INTERVAL_OPTIONS,
                    selected = settings.refreshIntervalSec,
                    onSelect = { sec -> onChangeSettings { it.copy(refreshIntervalSec = sec) } },
                    label = { "${it}s" },
                )
                Spacer(Modifier.height(DkSpacing.sm))
                DkSwitchRow(
                    title = "常驻后台保活服务",
                    summary = "关闭时：有活跃 SSH 会话或开启局域网 MCP 自动拉起前台服务；开启后：无会话也持续保活",
                    checked = settings.alwaysKeepAlive,
                    onCheckedChange = { v ->
                        onChangeSettings { it.copy(alwaysKeepAlive = v) }
                        if (v && !hasNotifPerm) onRequestNotificationPermission()
                    },
                )
                DkSwitchRow(
                    title = "防锁屏断网 (WakeLock + Wi-Fi 锁)",
                    summary = "保活期间阻止 CPU 深度休眠和 Wi-Fi 节能断开，适合长时间跑终端任务",
                    checked = settings.keepAliveWakeLock,
                    onCheckedChange = { v -> onChangeSettings { it.copy(keepAliveWakeLock = v) } },
                )
            }

            val permRows = if (supportsPromoted) 4 else 3
            var pIdx = 0
            Column {
                DkGroupItem(index = pIdx++, count = permRows) {
                    DkRow(
                        title = "前台通知权限",
                        summary = if (hasNotifPerm) "已授权 · 通知栏将展示连接数并提供「返回终端 / 全部断开」快捷操作" else "未授权 · 开启后可稳定展示保活状态与快捷操作",
                        leadingIcon = CcSshIcons.notifications,
                        trailing = {
                            DkStatusTag(
                                text = if (hasNotifPerm) "已开启" else "去开启",
                                color = if (hasNotifPerm) colors.positive else colors.error,
                            )
                        },
                        onClick = onRequestNotificationPermission,
                        showArrow = false,
                    )
                }
                if (supportsPromoted) {
                    DkGroupItem(index = pIdx++, count = permRows) {
                        DkRow(
                            title = "实况通知 / 流体云胶囊",
                            summary = if (canPromoted) "已支持 · 后台 SSH 会话将在状态栏实时胶囊展示" else "点击前往系统开启「实况通知 / 流体云」提升权限",
                            leadingIcon = CcSshIcons.bolt,
                            trailing = {
                                DkStatusTag(
                                    text = if (canPromoted) "已启用" else "去配置",
                                    color = if (canPromoted) colors.positive else colors.primary,
                                )
                            },
                            onClick = { KeepAliveHelper.openPromotedOrNotificationSettings(context) },
                            showArrow = false,
                        )
                    }
                }
                DkGroupItem(index = pIdx++, count = permRows) {
                    DkRow(
                        title = "忽略电池优化（防杀后台）",
                        summary = if (ignoringBattery) "已加入电池白名单 · 退出到后台不断开 SSH" else "强烈建议开启，防止系统休眠冻结网络与 SSH 隧道",
                        leadingIcon = CcSshIcons.battery,
                        trailing = {
                            DkStatusTag(
                                text = if (ignoringBattery) "已豁免" else "去豁免",
                                color = if (ignoringBattery) colors.positive else colors.error,
                            )
                        },
                        onClick = { KeepAliveHelper.requestIgnoreBatteryOptimizations(context) },
                        showArrow = false,
                    )
                }
                DkGroupItem(index = pIdx, count = permRows) {
                    DkArrowRow(
                        title = "系统应用详情（自启动 / 后台行为）",
                        summary = "ColorOS / HyperOS 建议在耗电管理中设为「允许完全后台行为」并锁定最近任务",
                        leadingIcon = CcSshIcons.info,
                        onClick = { KeepAliveHelper.openAppDetails(context) },
                    )
                }
            }
        }

        // Appearance & Color Customization (DesignKit Material 3 + Miuix)
        DkSection(title = "外观与动态配色") {
            DkCard {
                DkText(text = "界面风格", style = DkTextStyle.Caption, color = colors.onSurfaceVariant)
                Spacer(Modifier.height(DkSpacing.xs))
                DkSegmented(
                    options = listOf(DkUiMode.Miuix, DkUiMode.Material),
                    selected = settings.style,
                    onSelect = { s -> onChangeSettings { it.copy(style = s) } },
                    label = { if (it == DkUiMode.Miuix) "Miuix" else "Material 3" },
                )
                Spacer(Modifier.height(DkSpacing.md))
                DkText(text = "明暗主题", style = DkTextStyle.Caption, color = colors.onSurfaceVariant)
                Spacer(Modifier.height(DkSpacing.xs))
                DkSegmented(
                    options = BrightnessMode.entries,
                    selected = settings.brightness,
                    onSelect = { b -> onChangeSettings { it.copy(brightness = b) } },
                    label = {
                        when (it) {
                            BrightnessMode.Light -> "亮色"
                            BrightnessMode.Dark -> "暗色"
                            BrightnessMode.System -> "跟随系统"
                        }
                    },
                )
                Spacer(Modifier.height(DkSpacing.sm))
                DkSwitchRow(
                    title = "悬浮液态玻璃底栏",
                    summary = if (glassSupported) "Miuix 与 Material 3 均支持实时玻璃折射与滑动跟手" else "当前系统版本不支持实时着色器，自动使用实色底栏",
                    checked = settings.glass && glassSupported,
                    enabled = glassSupported,
                    onCheckedChange = { g -> onChangeSettings { it.copy(glass = g) } },
                )
                DkSwitchRow(
                    title = "AMOLED 纯黑深色背景",
                    checked = settings.pureBlack,
                    onCheckedChange = { b -> onChangeSettings { it.copy(pureBlack = b) } },
                )
            }

            DkCard {
                DkSwitchRow(
                    title = "跟随系统壁纸取色 (Material You)",
                    summary = if (wallpaperSupported) "从桌面壁纸自动提取动态主题色" else "需要 Android 12 及以上系统",
                    checked = settings.wallpaper && wallpaperSupported,
                    enabled = wallpaperSupported,
                    onCheckedChange = { w -> onChangeSettings { it.copy(wallpaper = w) } },
                )
                if (!settings.wallpaper || !wallpaperSupported) {
                    Spacer(Modifier.height(DkSpacing.sm))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        DkText(text = "自定义主题强调色", style = DkTextStyle.Subtitle, color = colors.onSurface)
                        if (settings.seedColor != 0) {
                            DkButton(
                                text = "恢复默认",
                                variant = DkButtonVariant.Text,
                                onClick = { onChangeSettings { it.copy(seedColor = 0) } },
                            )
                        }
                    }
                    Spacer(Modifier.height(DkSpacing.xs))
                    DkColorPicker(
                        selected = settings.seedColor,
                        onSelect = { c -> onChangeSettings { it.copy(seedColor = c, wallpaper = false) } },
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = DkSpacing.md),
                    horizontalArrangement = Arrangement.spacedBy(DkSpacing.xs),
                ) {
                    listOf(colors.primary, colors.primaryContainer, colors.secondaryContainer, colors.surfaceContainerHigh).forEach {
                        Box(Modifier.weight(1f).height(20.dp).background(it, CircleShape))
                    }
                }
            }

            DkDropdown(
                label = "色板风格",
                selected = paletteStyles.firstOrNull { it.first == settings.paletteStyle }?.second ?: settings.paletteStyle.name,
                options = paletteStyles.map { it.second },
                onSelect = { label ->
                    val chosen = paletteStyles.firstOrNull { it.second == label }?.first ?: DkPaletteStyle.TonalSpot
                    onChangeSettings {
                        it.copy(
                            seedColor = if (!it.wallpaper && it.seedColor == 0 && it.style == DkUiMode.Miuix) DkKeyColors[6] else it.seedColor,
                            paletteStyle = chosen,
                        )
                    }
                },
            )
        }

        // Security & Backup
        DkSection(title = "安全与加密备份") {
            val showAuto = settings.coreMode == CoreMode.Local && isAdmin
            val total = (if (showAuto) 1 else 0) + 2 + (if (isAdmin) 1 else 0)
            var idx = 0
            Column {
                if (showAuto) {
                    DkGroupItem(index = idx++, count = total) {
                        DkSwitchRow(
                            title = "本机自动解锁",
                            summary = "通过 Android Keystore 在下次启动时自动打开本机主机库",
                            checked = status?.autoUnlockEnabled == true,
                            onCheckedChange = onToggleAutoUnlock,
                        )
                    }
                }
                DkGroupItem(index = idx++, count = total) {
                    DkArrowRow(
                        title = "导出加密备份 (.ccssh)",
                        summary = "仅导出当前账号的主机与命令片段，全平台互通",
                        onClick = { backupPwd = ""; showExportDialog = true },
                    )
                }
                DkGroupItem(index = idx++, count = total) {
                    DkArrowRow(
                        title = "从加密备份恢复 (.ccssh)",
                        summary = "按别名合并导入到当前账号（导入后自动刷新主机列表）",
                        onClick = { backupPwd = ""; showImportDialog = true },
                    )
                }
                if (isAdmin) {
                    DkGroupItem(index = idx, count = total) {
                        DkArrowRow(
                            title = "立即锁定加密库",
                            summary = "清除内存密钥并断开全部活跃 SSH 会话",
                            leadingIcon = CcSshIcons.lock,
                            onClick = { showLockConfirm = true },
                        )
                    }
                }
            }
        }

        DkSection(title = "扩展功能") {
            val extRows = if (settings.coreMode == CoreMode.Local && isAdmin) 3 else 2
            var eIdx = 0
            Column {
                DkGroupItem(index = eIdx++, count = extRows) {
                    DkArrowRow(
                        title = "命令片段库",
                        summary = "管理常用 Linux / Docker 命令，支持一键静默执行或发到终端",
                        leadingIcon = CcSshIcons.snippet,
                        onClick = onOpenSnippets,
                    )
                }
                DkGroupItem(index = eIdx++, count = extRows) {
                    DkArrowRow(
                        title = "MCP 网关",
                        summary = "按需配置 AI 访问、会话围观与审计日志",
                        leadingIcon = CcSshIcons.mcp,
                        onClick = onOpenMcp,
                    )
                }
                if (settings.coreMode == CoreMode.Local && isAdmin) {
                    DkGroupItem(index = eIdx, count = extRows) {
                        DkSwitchRow(
                            title = "允许局域网访问 MCP",
                            summary = "切换后会重启本机服务并断开会话",
                            checked = settings.lanMcpEnabled,
                            onCheckedChange = { confirmLan = true },
                        )
                    }
                }
            }
        }
    }

    DkBottomSheet(visible = showChangePwd, onDismiss = { showChangePwd = false }, title = "修改登录密码") {
        Column(verticalArrangement = Arrangement.spacedBy(DkSpacing.md)) {
            DkPasswordField(value = oldPwd, onValueChange = { oldPwd = it }, label = "当前密码")
            DkPasswordField(value = newPwd, onValueChange = { newPwd = it }, label = "新密码（至少 6 位）")
            DkButton(
                text = "保存新密码",
                enabled = oldPwd.isNotEmpty() && newPwd.length >= 6,
                modifier = Modifier.fillMaxWidth(),
                onClick = {
                    scope.launch {
                        runCatching { client.changePassword(oldPwd, newPwd) }
                            .onSuccess {
                                showChangePwd = false
                                onMessage("密码修改成功")
                            }
                            .onFailure { onMessage(it.message ?: "修改失败") }
                    }
                },
            )
        }
    }

    DkBottomSheet(
        visible = showExportDialog,
        onDismiss = { showExportDialog = false },
        title = "导出加密备份 (.ccssh)",
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(DkSpacing.md)) {
            DkPasswordField(value = backupPwd, onValueChange = { backupPwd = it }, label = "设置备份文件加密密码（≥6位）")
            DkButton(
                text = "选择保存位置并导出",
                enabled = backupPwd.length >= 6,
                modifier = Modifier.fillMaxWidth(),
                onClick = {
                    val p = backupPwd
                    showExportDialog = false
                    onExportBackup(p)
                },
            )
        }
    }

    DkBottomSheet(
        visible = showImportDialog,
        onDismiss = { showImportDialog = false },
        title = "从 .ccssh 备份恢复",
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(DkSpacing.md)) {
            DkPasswordField(value = backupPwd, onValueChange = { backupPwd = it }, label = "输入备份文件解密密码")
            DkButton(
                text = "选择 .ccssh 文件导入",
                enabled = backupPwd.isNotEmpty(),
                modifier = Modifier.fillMaxWidth(),
                onClick = {
                    val p = backupPwd
                    showImportDialog = false
                    onImportBackup(p)
                },
            )
        }
    }

    DkDialog(
        visible = confirmLan,
        title = if (settings.lanMcpEnabled) "停止局域网 MCP" else "启用局域网 MCP",
        message = "这会重启本机服务并断开当前 SSH 会话。请先保存编辑中的文件。局域网 MCP 仅限可信网络使用。",
        confirmLabel = "继续",
        dismissLabel = "取消",
        onConfirm = { confirmLan = false; onChangeSettings { it.copy(lanMcpEnabled = !it.lanMcpEnabled) } },
        onDismiss = { confirmLan = false },
    )
    DkDialog(
        visible = showLockConfirm,
        title = "锁定加密库",
        message = "将断开所有 SSH 连接。本机下次打开时需要输入密码，确定锁定？",
        confirmLabel = "锁定",
        dismissLabel = "取消",
        onConfirm = {
            showLockConfirm = false
            onLockVault()
        },
        onDismiss = { showLockConfirm = false },
    )
}
