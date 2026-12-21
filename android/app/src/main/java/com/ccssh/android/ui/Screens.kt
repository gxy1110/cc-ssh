package com.ccssh.android.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.ccssh.android.R
import com.ccssh.android.core.AuditDto
import com.ccssh.android.core.AuthStatusDto
import com.ccssh.android.core.CoreClient
import com.ccssh.android.core.HostDto
import com.ccssh.android.core.HostOptions
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import com.ccssh.android.core.SessionDto
import com.ccssh.android.core.TokenDto
import com.ccssh.android.data.AppSettings
import com.ccssh.android.data.BrightnessMode
import com.ccssh.android.data.CoreMode
import dev.daji.designkit.core.theme.DkUiMode
import dev.daji.designkit.ui.DkArrowRow
import dev.daji.designkit.ui.DkBottomSheet
import dev.daji.designkit.ui.DkButton
import dev.daji.designkit.ui.DkButtonVariant
import dev.daji.designkit.ui.DkCard
import dev.daji.designkit.ui.DkCardPress
import dev.daji.designkit.ui.DkChromeState
import dev.daji.designkit.ui.DkCodeBlock
import dev.daji.designkit.ui.DkDialog
import dev.daji.designkit.ui.DkEmptyState
import dev.daji.designkit.ui.DkGroupItem
import dev.daji.designkit.ui.DkIconButton
import dev.daji.designkit.ui.DkPasswordField
import dev.daji.designkit.ui.DkRow
import dev.daji.designkit.ui.DkScreen
import dev.daji.designkit.ui.DkSearchBar
import dev.daji.designkit.ui.DkSection
import dev.daji.designkit.ui.DkSegmented
import dev.daji.designkit.ui.DkSpacing
import dev.daji.designkit.ui.DkStatusTag
import dev.daji.designkit.ui.DkSwitchRow
import dev.daji.designkit.ui.DkText
import dev.daji.designkit.ui.DkTextArea
import dev.daji.designkit.ui.DkTextField
import dev.daji.designkit.ui.DkTextStyle
import dev.daji.designkit.ui.DkWarningCard
import dev.daji.designkit.ui.dkColors
import kotlinx.coroutines.launch

@Composable
fun VaultLockScreen(
    status: AuthStatusDto?,
    errorMessage: String?,
    settings: AppSettings,
    onChangeSettings: ((AppSettings) -> AppSettings) -> Unit,
    onUnlock: suspend (password: String, isSetup: Boolean, rememberDevice: Boolean) -> Unit,
    onRetryConnect: () -> Unit,
) {
    val colors = dkColors()
    val scope = rememberCoroutineScope()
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
                    "初始化加密凭证库"
                } else {
                    "解锁加密凭证库"
                },
                style = DkTextStyle.Title,
                color = colors.onSurface,
            )
            Spacer(Modifier.height(DkSpacing.xs))
            DkText(
                text = if (isSetup) {
                    "首次使用，请设置至少 6 位主密码保护 SSH 凭据。请妥善保管此密码。"
                } else {
                    "当前连接目标：${if (settings.coreMode == CoreMode.Local) "本机 SSH 主机库" else settings.remoteUrl}"
                },
                style = DkTextStyle.Caption,
                color = colors.onSurfaceVariant,
            )
            Spacer(Modifier.height(DkSpacing.md))

            if (status != null) {
                DkPasswordField(
                    value = password,
                    onValueChange = { password = it; localErr = null },
                    label = if (isSetup) "设置主密码（至少 6 位）" else "输入主密码",
                )
                if (isSetup) {
                    Spacer(Modifier.height(DkSpacing.sm))
                    DkPasswordField(
                        value = confirm,
                        onValueChange = { confirm = it; localErr = null },
                        label = "确认主密码",
                    )
                }
                if (settings.coreMode == CoreMode.Local) {
                    DkSwitchRow(title = "下次自动进入主机列表", checked = auto,
                        summary = "使用 Android Keystore，设备解锁后无需再输入主密码。手动锁定后需再次验证。",
                        onCheckedChange = { auto = it })
                }
                val err = localErr ?: errorMessage
                if (!err.isNullOrBlank()) {
                    Spacer(Modifier.height(DkSpacing.sm))
                    DkWarningCard(message = err)
                }
                Spacer(Modifier.height(DkSpacing.md))
                DkButton(
                    text = if (busy) "处理中..." else if (isSetup) "初始化并进入" else "解锁进入",
                    enabled = !busy && password.isNotEmpty(),
                    modifier = Modifier.fillMaxWidth(),
                    onClick = {
                        if (isSetup && password.length < 6) {
                            localErr = "主密码至少需要 6 位字符"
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
                                onUnlock(password, isSetup, auto)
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
            url.fragment != null || url.encodedPath != "/") {
            result = "请输入 http 或 https 网关根地址，不包含账号、路径或参数"
            return null
        }
        return url.toString().trimEnd('/')
    }
    DkCard {
        DkArrowRow(title = "主机数据源", summary = if (settings.coreMode == CoreMode.Local) "本机" else settings.remoteUrl,
            onClick = { expanded = !expanded })
        if (expanded) {
            if (settings.coreMode == CoreMode.Remote) DkButton(text = "切换到本机", onClick = {
                pending = settings.copy(coreMode = CoreMode.Local)
            })
            settings.gateways.sorted().forEach { url ->
                DkRow(title = url, onClick = { address = url; result = "" }, trailing = {
                    DkIconButton(imageVector = CcSshIcons.delete, contentDescription = "移除收藏地址",
                        onClick = { update { it.copy(gateways = it.gateways - url) } })
                })
            }
            DkTextField(value = address, onValueChange = { address = it; result = "" }, placeholder = "https://ssh.example.com")
            if (address.trim().startsWith("http://")) DkWarningCard(message = "HTTP 无传输加密，建议使用 HTTPS 网关。")
            if (result.isNotEmpty()) DkText(text = result, style = DkTextStyle.Caption, color = dkColors().onSurface)
            Row(horizontalArrangement = Arrangement.spacedBy(DkSpacing.sm)) {
                DkButton(text = "测试连接", variant = DkButtonVariant.Tonal, onClick = {
                    val target = normalized() ?: return@DkButton
                    result = "测试中…"
                    scope.launch {
                        val message = runCatching { "已连接 · " + CoreClient(target).authStatus().version }.getOrElse { it.message ?: "连接失败" }
                        if (target == address.trim().trimEnd('/')) result = message
                    }
                })
                DkButton(text = "保存并切换", onClick = {
                    val target = normalized() ?: return@DkButton
                    pending = settings.copy(coreMode = CoreMode.Remote, remoteUrl = target, gateways = settings.gateways + target)
                })
            }
        }
    }
    DkDialog(visible = pending != null, title = "切换主机库", message = "本机与远程网关的主机列表相互独立。切换将关闭当前工作区，请先保存文件。",
        confirmLabel = "切换", dismissLabel = "取消", onConfirm = { pending?.let { next -> update { next } }; pending = null },
        onDismiss = { pending = null })
}

@Composable
fun HostsTabScreen(
    client: CoreClient,
    hosts: List<HostDto>,
    sessions: List<SessionDto>,
    settings: AppSettings,
    listState: LazyListState = rememberLazyListState(),
    chromeState: DkChromeState?,
    onRefresh: () -> Unit,
    onOpenTerminal: (HostDto) -> Unit,
    opening: String?,
    onResume: (String) -> Unit,
    onChangeSettings: ((AppSettings) -> AppSettings) -> Unit,
    onMessage: (String) -> Unit,
) {
    val colors = dkColors()
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf("") }
    var editingHost by remember { mutableStateOf<HostDto?>(null) }
    var showCreateSheet by remember { mutableStateOf(false) }

    val filtered = remember(hosts, query) {
        val q = query.trim().lowercase()
        if (q.isEmpty()) hosts
        else hosts.filter {
            it.alias.lowercase().contains(q) ||
                it.group.lowercase().contains(q) ||
                it.address.lowercase().contains(q) ||
                it.tags.any { t -> t.lowercase().contains(q) }
        }
    }
    val grouped = filtered.sortedBy { settings.recent.indexOf(settings.hostKey(it.id)).let { i -> if (i < 0) Int.MAX_VALUE else i } }
        .groupBy { when (settings.hostKey(it.id)) {
            in settings.favorites -> "收藏"
            in settings.recent -> "最近连接"
            else -> it.group.ifBlank { "Default" }
        } }.toList().sortedBy { when (it.first) { "收藏" -> 0; "最近连接" -> 1; else -> 2 } }

    DkScreen(
        title = "SSH 主机",
        subtitle = (if (settings.coreMode == CoreMode.Local) "本机" else "远程网关") +
            if (settings.style == DkUiMode.Miuix) "  ·  " + hosts.size + " 台主机  ·  " + sessions.size + " 个会话" else "主机库",
        listState = listState,
        chromeState = chromeState,
        actions = {
            DkIconButton(
                imageVector = CcSshIcons.refresh,
                contentDescription = "刷新主机列表",
                onClick = onRefresh,
                tint = colors.onBackground,
            )
            if (settings.style == DkUiMode.Miuix) DkIconButton(
                imageVector = CcSshIcons.add,
                contentDescription = "新建主机",
                onClick = { editingHost = null; showCreateSheet = true },
                tint = colors.primary,
            )
        },
    ) {
        if (settings.style == DkUiMode.Material) {
            DkCard(containerColor = colors.secondaryContainer, cornerRadius = 28.dp) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        DkText("${hosts.size} 台主机", style = DkTextStyle.Title, color = colors.onSecondaryContainer)
                        DkText("${sessions.size} 个活跃会话", style = DkTextStyle.Caption, color = colors.onSecondaryContainer)
                    }
                    DkButton(text = "添加", leadingIcon = CcSshIcons.add,
                        onClick = { editingHost = null; showCreateSheet = true })
                }
            }
            Spacer(Modifier.height(DkSpacing.md))
        }
        if (sessions.isNotEmpty()) DkSection(title = "继续会话") {
            sessions.forEach { session ->
                DkRow(title = session.hostAlias, summary = "SSH · " + session.id.takeLast(6),
                    leadingIcon = CcSshIcons.terminal, onClick = { onResume(session.id) })
            }
        }

        if (hosts.isNotEmpty()) DkSearchBar(
            value = query,
            onValueChange = { query = it },
            placeholder = "搜索主机别名、分组、标签或地址",
            clearContentDescription = stringResource(R.string.clear),
        )

        if (grouped.isEmpty()) {
            Spacer(Modifier.height(DkSpacing.lg))
            DkCard {
                DkEmptyState(
                    title = if (query.isBlank()) "添加第一台主机" else "未找到匹配的主机",
                    description = if (query.isBlank()) "保存连接后就能使用终端和远程文件。也可以从设置中导入备份。" else "试试主机名、分组或地址。",
                    icon = CcSshIcons.terminal,
                )
                if (query.isBlank() && settings.style == DkUiMode.Miuix) DkButton(
                    text = "添加主机", modifier = Modifier.fillMaxWidth(), onClick = { editingHost = null; showCreateSheet = true })
            }
        } else {
            grouped.forEach { (groupName, items) ->
                DkSection(title = groupName) {
                    Column {
                        items.forEachIndexed { idx, host ->
                            DkGroupItem(index = idx, count = items.size) {
                                DkRow(
                                    title = if (opening == host.id) "正在连接 " + host.alias else host.alias,
                                    summary = (if (sessions.any { it.hostId == host.id }) "在线 · " else "") + "${host.username}@${host.address}:${host.port}" +
                                        if (host.description.isNotBlank()) " · ${host.description}" else "",
                                    leadingIcon = CcSshIcons.terminal,
                                    trailing = {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            val id = settings.hostKey(host.id)
                                            DkIconButton(imageVector = CcSshIcons.star,
                                                contentDescription = if (id in settings.favorites) "取消收藏" else "收藏",
                                                tint = if (id in settings.favorites) colors.primary else colors.onSurfaceVariant,
                                                onClick = { onChangeSettings { it.copy(favorites =
                                                    if (id in it.favorites) it.favorites - id else it.favorites + id) } })
                                            DkIconButton(
                                                imageVector = CcSshIcons.edit,
                                                contentDescription = "编辑 ${host.alias}",
                                                onClick = {
                                                    editingHost = host
                                                    showCreateSheet = true
                                                },
                                                tint = colors.onSurfaceVariant,
                                            )
                                        }
                                    },
                                    onClick = { onOpenTerminal(host) },
                                    showArrow = false,
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    HostEditorSheet(
        visible = showCreateSheet,
        initial = editingHost,
        onDismiss = { showCreateSheet = false },
        hosts = hosts,
        onTest = { id -> scope.launch {
            onMessage(runCatching { client.testHost(id) }.getOrElse { it.message ?: "连接失败" })
        } },
        onSave = { alias, group, tags, desc, ai, addr, port, user, authType, pwd, key, options ->
            scope.launch {
                try { client.saveHost(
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
                    privateKey = key, options = options,
                ) } catch (e: Exception) {
                    onMessage(e.message ?: "保存失败")
                    return@launch
                }
                showCreateSheet = false
                onRefresh()
            }
        },
        onDelete = editingHost?.let { target ->
            {
                scope.launch {
                    try { client.deleteHost(target.id) } catch (e: Exception) {
                        onMessage(e.message ?: "删除失败")
                        return@launch
                    }
                    showCreateSheet = false
                    onRefresh()
                }
            }
        },
    )
}

@Composable
private fun HostEditorSheet(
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
    DkDialog(visible = delete, title = "删除主机", message = "确认删除 " + initial?.alias.orEmpty() + " 和已保存的凭据？",
        confirmLabel = "删除", dismissLabel = "取消", onConfirm = { delete = false; onDelete?.invoke() }, onDismiss = { delete = false })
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
            if (authType == "key") DkPasswordField(value = options.passphrase,
                onValueChange = { options = options.copy(passphrase = it) }, label = "私钥口令（留空保持不变）")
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
                DkArrowRow(title = "跳板机", summary = hosts.find { it.id == options.jump }?.alias ?: "无",
                    onClick = { options = options.copy(jump = jumps[(jumps.indexOf(options.jump)+1) % jumps.size]) })
                DkSegmented(options = listOf("", "socks5", "http"), selected = options.proxy,
                    onSelect = { options = options.copy(proxy = it) }, label = { it.ifEmpty { "无代理" } })
                if (options.proxy.isNotEmpty()) {
                    DkTextField(value = options.proxyAddr, onValueChange = { options = options.copy(proxyAddr = it) }, placeholder = "代理地址 host:port")
                    DkTextField(value = options.proxyUser, onValueChange = { options = options.copy(proxyUser = it) }, placeholder = "代理用户")
                    DkPasswordField(value = options.proxyPassword, onValueChange = { options = options.copy(proxyPassword = it) }, label = "代理密码（留空保持不变）")
                }
                DkText(text = "心跳间隔（秒）", style = DkTextStyle.Caption, color = dkColors().onSurface)
                DkTextField(value = options.keepAlive.takeIf { it > 0 }?.toString().orEmpty(),
                    onValueChange = { options = options.copy(keepAlive = it.filter(Char::isDigit).take(5).toIntOrNull() ?: 0) }, placeholder = "30")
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
        subtitle = "零凭证暴露 · 严格别名隔离",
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
                        description = "点击右上角 + 创建一个独立的 Bearer Token 供智能体调用。",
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
            DkWarningCard(message = "别名与标签均为空时包含全部已授权主机。工具留空将允许所有工具。")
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
fun SettingsTabScreen(
    settings: AppSettings,
    status: AuthStatusDto?,
    listState: LazyListState = rememberLazyListState(),
    chromeState: DkChromeState?,
    onChangeSettings: ((AppSettings) -> AppSettings) -> Unit,
    onToggleAutoUnlock: (Boolean) -> Unit,
    onExportBackup: (password: String) -> Unit,
    onImportBackup: (password: String) -> Unit,
    onLockVault: () -> Unit,
    onOpenMcp: () -> Unit,
) {
    val colors = dkColors()
    var showExportDialog by remember { mutableStateOf(false) }
    var showImportDialog by remember { mutableStateOf(false) }
    var backupPwd by remember { mutableStateOf("") }
    var confirmLan by remember { mutableStateOf(false) }
    var showLockConfirm by remember { mutableStateOf(false) }

    DkScreen(
        title = "设置",
        subtitle = "SSH 主机库、外观与加密备份",
        listState = listState,
        chromeState = chromeState,
    ) {
        GatewayPicker(settings, onChangeSettings, collapsed = true)
        DkSection(title = "外观") {
            DkCard {
                val material = settings.style == DkUiMode.Material
                DkCard(containerColor = if (material) colors.primaryContainer else colors.surfaceContainerHigh,
                    cornerRadius = if (material) 26.dp else 12.dp) {
                    DkText(if (material) "Material 3" else "Miuix", style = DkTextStyle.Title, color = colors.primary)
                    DkText(if (material) "青绿色调  ·  大圆角  ·  固定导航" else "中性灰蓝  ·  紧凑列表  ·  悬浮导航",
                        style = DkTextStyle.Caption, color = if (material) colors.onPrimaryContainer else colors.onSurface)
                }
                Spacer(Modifier.height(DkSpacing.md))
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
                if (settings.style == DkUiMode.Miuix) DkSwitchRow(
                    title = "悬浮玻璃底栏",
                    summary = "主机和设置页使用玻璃效果，终端和文件页使用实色",
                    checked = settings.glass,
                    onCheckedChange = { g -> onChangeSettings { it.copy(glass = g) } },
                )
                DkSwitchRow(
                    title = "AMOLED 纯黑深色背景",
                    checked = settings.pureBlack,
                    onCheckedChange = { b -> onChangeSettings { it.copy(pureBlack = b) } },
                )
            }
        }

        DkSection(title = "安全与加密备份") {
            Column {
                if (settings.coreMode == CoreMode.Local) DkGroupItem(index = 0, count = 4) {
                    DkSwitchRow(
                        title = "本机自动解锁",
                        summary = "通过 Android Keystore 在下次启动时打开 SSH 主机库",
                        checked = status?.autoUnlockEnabled == true,
                        onCheckedChange = onToggleAutoUnlock,
                    )
                }
                DkGroupItem(index = 1, count = 4) {
                    DkArrowRow(
                        title = "导出加密备份 (.ccssh)",
                        summary = "与 Windows、Linux / iStoreOS 完全互通",
                        onClick = { backupPwd = ""; showExportDialog = true },
                    )
                }
                DkGroupItem(index = 2, count = 4) {
                    DkArrowRow(
                        title = "从加密备份恢复 (.ccssh)",
                        summary = "按别名合并导入主机配置与命令片段",
                        onClick = { backupPwd = ""; showImportDialog = true },
                    )
                }
                DkGroupItem(index = 3, count = 4) {
                    DkArrowRow(
                        title = "立即锁定加密库",
                        summary = "清除内存密钥并断开全部活跃 SSH 会话",
                        leadingIcon = CcSshIcons.lock,
                        onClick = { showLockConfirm = true },
                    )
                }
            }
        }

        DkSection(title = "扩展功能") {
            DkCard {
                DkArrowRow(title = "MCP 网关", summary = "按需配置 AI 访问、会话和审计", onClick = onOpenMcp)
                if (settings.coreMode == CoreMode.Local) {
                    DkSwitchRow(title = "允许局域网访问 MCP", summary = "切换后会重启本机服务并断开会话",
                        checked = settings.lanMcpEnabled,
                        onCheckedChange = { confirmLan = true })
                }
            }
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

    DkDialog(visible = confirmLan, title = if (settings.lanMcpEnabled) "停止局域网 MCP" else "启用局域网 MCP",
        message = "这会重启本机服务并断开当前 SSH 会话。请先保存编辑中的文件。局域网 MCP 仅限可信网络使用。",
        confirmLabel = "继续", dismissLabel = "取消",
        onConfirm = { confirmLan = false; onChangeSettings { it.copy(lanMcpEnabled = !it.lanMcpEnabled) } },
        onDismiss = { confirmLan = false })
    DkDialog(
        visible = showLockConfirm,
        title = "锁定加密库",
        message = "将断开所有 SSH 连接。本机下次打开时需要输入主密码，确定锁定？",
        confirmLabel = "锁定",
        dismissLabel = "取消",
        onConfirm = {
            showLockConfirm = false
            onLockVault()
        },
        onDismiss = { showLockConfirm = false },
    )
}
