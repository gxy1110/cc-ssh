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
    onUnlock: suspend (password: String, isSetup: Boolean) -> Unit,
    onRetryConnect: () -> Unit,
) {
    val colors = dkColors()
    val scope = rememberCoroutineScope()
    var password by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    var remoteDraft by remember(settings.remoteUrl) { mutableStateOf(settings.remoteUrl) }
    var busy by remember { mutableStateOf(false) }
    var localErr by remember { mutableStateOf<String?>(null) }

    val isSetup = status != null && !status.initialized

    DkScreen(
        title = "cc-ssh",
        subtitle = "加密 SSH 终端 & 零凭证暴露 MCP 网关",
        captureBackdrop = false,
    ) {
        DkCard {
            DkText(
                text = if (status == null) {
                    "正在连接核心引擎"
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
                    "设置至少 6 位主密码以初始化 AES-256-GCM 加密库。所有主机 IP、账号、密码和私钥均以密文落盘，绝不暴露给 AI。"
                } else {
                    "当前连接目标：${if (settings.coreMode == CoreMode.Local) "本机嵌入式 Go 核心" else settings.remoteUrl}"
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
                                onUnlock(password, isSetup)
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
                    text = "重新连接核心",
                    modifier = Modifier.fillMaxWidth(),
                    onClick = onRetryConnect,
                )
            }
        }

        DkSection(title = "运行引擎模式") {
            DkCard {
                DkSegmented(
                    options = CoreMode.entries,
                    selected = settings.coreMode,
                    onSelect = { mode -> onChangeSettings { it.copy(coreMode = mode) } },
                    label = { if (it == CoreMode.Local) "本机 Go 核心" else "局域网网关" },
                )
                if (settings.coreMode == CoreMode.Remote) {
                    Spacer(Modifier.height(DkSpacing.md))
                    DkTextField(
                        value = remoteDraft,
                        onValueChange = { remoteDraft = it },
                        placeholder = "http://192.168.31.62:2280",
                    )
                    Spacer(Modifier.height(DkSpacing.sm))
                    DkButton(
                        text = "应用网关地址并连接",
                        variant = DkButtonVariant.Tonal,
                        modifier = Modifier.fillMaxWidth(),
                        onClick = {
                            onChangeSettings { it.copy(remoteUrl = remoteDraft.trim()) }
                        },
                    )
                }
            }
        }
    }
}

@Composable
fun HostsTabScreen(
    client: CoreClient,
    hosts: List<HostDto>,
    aiSessions: List<SessionDto>,
    settings: AppSettings,
    listState: LazyListState = rememberLazyListState(),
    chromeState: DkChromeState?,
    onRefresh: () -> Unit,
    onOpenTerminal: () -> Unit,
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
    val grouped = remember(filtered) { filtered.groupBy { it.group.ifBlank { "Default" } } }

    DkScreen(
        title = "服务器资产",
        subtitle = if (settings.coreMode == CoreMode.Local) "本机嵌入式加密库" else "已连接 ${settings.remoteUrl}",
        listState = listState,
        chromeState = chromeState,
        actions = {
            DkIconButton(
                imageVector = CcSshIcons.refresh,
                contentDescription = "刷新主机列表",
                onClick = onRefresh,
                tint = colors.onBackground,
            )
            DkIconButton(
                imageVector = CcSshIcons.add,
                contentDescription = "新建主机",
                onClick = { editingHost = null; showCreateSheet = true },
                tint = colors.primary,
            )
        },
    ) {
        // Summary Hero Card
        DkCard(press = DkCardPress.Sink) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column {
                    DkText(text = "${hosts.size} 台受管服务器", style = DkTextStyle.Title, color = colors.onSurface)
                    DkText(
                        text = "AI 开放 ${hosts.count { it.aiEnabled }} 台 · 活跃 AI 会话 ${aiSessions.size}",
                        style = DkTextStyle.Caption,
                        color = colors.onSurfaceVariant,
                    )
                }
                DkButton(
                    text = "新建",
                    variant = DkButtonVariant.Tonal,
                    leadingIcon = CcSshIcons.add,
                    onClick = { editingHost = null; showCreateSheet = true },
                )
            }
        }

        Spacer(Modifier.height(DkSpacing.md))

        DkSearchBar(
            value = query,
            onValueChange = { query = it },
            placeholder = "搜索主机别名、分组、标签或地址",
            clearContentDescription = stringResource(R.string.clear),
        )

        if (grouped.isEmpty()) {
            Spacer(Modifier.height(DkSpacing.lg))
            DkCard {
                DkEmptyState(
                    title = "暂无 SSH 主机",
                    description = "点击右上角 + 添加你的服务器，或前往设置页导入 .ccssh 加密备份。",
                    icon = CcSshIcons.terminal,
                )
            }
        } else {
            grouped.forEach { (groupName, items) ->
                DkSection(title = groupName) {
                    Column {
                        items.forEachIndexed { idx, host ->
                            DkGroupItem(index = idx, count = items.size) {
                                DkRow(
                                    title = host.alias,
                                    summary = "${host.username}@${host.address}:${host.port}" +
                                        if (host.description.isNotBlank()) " · ${host.description}" else "",
                                    leadingIcon = CcSshIcons.terminal,
                                    trailing = {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            if (host.aiEnabled) {
                                                DkStatusTag(text = "AI", color = colors.primary)
                                            }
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
                                    onClick = onOpenTerminal,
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
        onSave = { alias, group, tags, desc, ai, addr, port, user, authType, pwd, key ->
            scope.launch {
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
                )
                showCreateSheet = false
                onRefresh()
            }
        },
        onDelete = editingHost?.let { target ->
            {
                scope.launch {
                    client.deleteHost(target.id)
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
    onSave: (String, String, List<String>, String, Boolean, String, Int, String, String, String, String) -> Unit,
    onDelete: (() -> Unit)?,
) {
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
            DkTextField(value = alias, onValueChange = { alias = it }, placeholder = "主机别名（MCP 唯一标识，如 istore-os）")
            DkTextField(value = group, onValueChange = { group = it }, placeholder = "分组（如 Home / Prod）")
            DkTextField(value = tags, onValueChange = { tags = it }, placeholder = "标签（逗号分隔）")
            DkTextField(value = desc, onValueChange = { desc = it }, placeholder = "备注说明（对 AI 可见）")
            DkSwitchRow(
                title = "允许 AI 通过 MCP 访问",
                summary = "仅暴露别名、标签与备注，绝不暴露 IP 与凭据",
                checked = aiEnabled,
                onCheckedChange = { aiEnabled = it },
            )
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
            Spacer(Modifier.height(DkSpacing.xs))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(DkSpacing.sm),
            ) {
                if (onDelete != null) {
                    DkButton(
                        text = "删除",
                        variant = DkButtonVariant.Text,
                        onClick = onDelete,
                    )
                }
                Spacer(Modifier.weight(1f))
                DkButton(
                    text = "保存",
                    enabled = alias.isNotBlank() && address.isNotBlank() && username.isNotBlank(),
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
    onWatchInTerminal: () -> Unit,
) {
    val colors = dkColors()
    val scope = rememberCoroutineScope()
    var showMintSheet by remember { mutableStateOf(false) }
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
                                            onClick = onWatchInTerminal,
                                        )
                                        DkIconButton(
                                            imageVector = CcSshIcons.delete,
                                            contentDescription = "终止 AI 会话",
                                            onClick = {
                                                scope.launch {
                                                    client.closeSession(s.id)
                                                    onRefresh()
                                                }
                                            },
                                            tint = colors.error,
                                        )
                                    }
                                },
                                onClick = onWatchInTerminal,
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
                                                    client.deleteToken(tok.id)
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
            DkButton(
                text = "生成 Token",
                enabled = newTokenName.isNotBlank(),
                modifier = Modifier.fillMaxWidth(),
                onClick = {
                    scope.launch {
                        val raw = client.createToken(newTokenName.trim())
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
) {
    val colors = dkColors()
    var remoteDraft by remember(settings.remoteUrl) { mutableStateOf(settings.remoteUrl) }
    var showExportDialog by remember { mutableStateOf(false) }
    var showImportDialog by remember { mutableStateOf(false) }
    var backupPwd by remember { mutableStateOf("") }
    var showLockConfirm by remember { mutableStateOf(false) }

    DkScreen(
        title = "设置",
        subtitle = "DesignKit 双主题 · 安全与加密备份",
        listState = listState,
        chromeState = chromeState,
    ) {
        DkSection(title = "连接与引擎") {
            DkCard {
                DkSegmented(
                    options = CoreMode.entries,
                    selected = settings.coreMode,
                    onSelect = { m -> onChangeSettings { it.copy(coreMode = m) } },
                    label = { if (it == CoreMode.Local) "本机 Go 核心" else "局域网网关" },
                )
                Spacer(Modifier.height(DkSpacing.md))
                if (settings.coreMode == CoreMode.Local) {
                    DkSwitchRow(
                        title = "允许局域网设备调用本机 MCP",
                        summary = "绑定 0.0.0.0:2280（关闭则仅本机 127.0.0.1 可用）",
                        checked = settings.lanMcpEnabled,
                        onCheckedChange = { v -> onChangeSettings { it.copy(lanMcpEnabled = v) } },
                    )
                } else {
                    DkTextField(
                        value = remoteDraft,
                        onValueChange = { remoteDraft = it },
                        placeholder = "http://192.168.31.62:2280",
                    )
                    Spacer(Modifier.height(DkSpacing.sm))
                    DkButton(
                        text = "保存并重连网关",
                        variant = DkButtonVariant.Tonal,
                        modifier = Modifier.fillMaxWidth(),
                        onClick = { onChangeSettings { it.copy(remoteUrl = remoteDraft.trim()) } },
                    )
                }
            }
        }

        DkSection(title = "外观风格 (DesignKit)") {
            DkCard {
                DkText(text = "界面语言", style = DkTextStyle.Caption, color = colors.onSurfaceVariant)
                Spacer(Modifier.height(DkSpacing.xs))
                DkSegmented(
                    options = listOf(DkUiMode.Miuix, DkUiMode.Material),
                    selected = settings.style,
                    onSelect = { s -> onChangeSettings { it.copy(style = s) } },
                    label = { if (it == DkUiMode.Miuix) "Miuix" else "Material 3 Expressive" },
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
                    title = "液态玻璃底栏",
                    summary = "API 33+ 开启实时采样玻璃折射，低版本自动降级实色",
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
                DkGroupItem(index = 0, count = 4) {
                    DkSwitchRow(
                        title = "Android Keystore 自动解锁",
                        summary = "使用硬件级密钥托管自动解锁，重启 App 免重复输主密码",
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
        visible = showLockConfirm,
        title = "锁定加密库",
        message = "确认立即锁定加密库并断开当前所有 SSH 连接？",
        confirmLabel = "锁定",
        dismissLabel = "取消",
        onConfirm = {
            showLockConfirm = false
            onLockVault()
        },
        onDismiss = { showLockConfirm = false },
    )
}
