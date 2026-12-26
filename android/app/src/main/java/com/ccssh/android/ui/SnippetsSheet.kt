package com.ccssh.android.ui

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ccssh.android.core.CoreClient
import com.ccssh.android.core.ExecResultDto
import com.ccssh.android.core.HostDto
import com.ccssh.android.core.SnippetDto
import dev.daji.designkit.ui.*
import kotlinx.coroutines.launch

@Composable
fun SnippetsManagerSheet(
    visible: Boolean,
    client: CoreClient,
    targetHost: HostDto?,
    snippets: List<SnippetDto>,
    onRefreshSnippets: () -> Unit,
    onRunInTerminal: ((HostDto, SnippetDto) -> Unit)? = null,
    onDismiss: () -> Unit,
    onMessage: (String) -> Unit,
) {
    val colors = dkColors()
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf("") }
    var editing by remember { mutableStateOf<SnippetDto?>(null) }
    var showForm by remember { mutableStateOf(false) }
    var deleteTarget by remember { mutableStateOf<SnippetDto?>(null) }

    var execTarget by remember { mutableStateOf<SnippetDto?>(null) }
    var execRunning by remember { mutableStateOf(false) }
    var execResult by remember { mutableStateOf<ExecResultDto?>(null) }
    var execErr by remember { mutableStateOf<String?>(null) }

    var draftName by remember { mutableStateOf("") }
    var draftGroup by remember { mutableStateOf("Default") }
    var draftCmd by remember { mutableStateOf("") }
    var draftDesc by remember { mutableStateOf("") }

    fun openEditor(s: SnippetDto?) {
        editing = s
        draftName = s?.name.orEmpty()
        draftGroup = s?.group?.ifBlank { "Default" } ?: "Default"
        draftCmd = s?.command.orEmpty()
        draftDesc = s?.description.orEmpty()
        showForm = true
    }

    fun runSilentExec(host: HostDto, s: SnippetDto) {
        execTarget = s
        execResult = null
        execErr = null
        execRunning = true
        scope.launch {
            runCatching { client.execHost(host.id, s.command) }
                .onSuccess { execResult = it }
                .onFailure { execErr = it.message ?: "执行失败" }
            execRunning = false
        }
    }

    val filtered = remember(snippets, query) {
        val q = query.trim().lowercase()
        if (q.isEmpty()) snippets
        else snippets.filter {
            it.name.lowercase().contains(q) ||
                it.command.lowercase().contains(q) ||
                it.group.lowercase().contains(q) ||
                it.description.lowercase().contains(q)
        }
    }

    DkBottomSheet(
        visible = visible,
        onDismiss = onDismiss,
        title = if (targetHost != null) "命令片段 · ${targetHost.alias}" else "命令片段库",
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(DkSpacing.sm)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(DkSpacing.sm),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                DkTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = "搜索片段名称或命令",
                    modifier = Modifier.weight(1f),
                )
                DkButton(
                    text = "新建",
                    leadingIcon = CcSshIcons.add,
                    onClick = { openEditor(null) },
                )
            }

            if (filtered.isEmpty()) {
                DkEmptyState(
                    title = if (snippets.isEmpty()) "暂无命令片段" else "未找到匹配片段",
                    description = "将常用 Linux / Docker / systemd 命令保存为片段，支持一键静默执行或发送到终端。",
                    icon = CcSshIcons.snippet,
                )
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(DkSpacing.sm)) {
                    filtered.forEach { s ->
                        DkCard(containerColor = colors.surfaceContainerHigh.copy(alpha = 0.55f), contentPadding = PaddingValues(DkSpacing.md)) {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        DkText(s.name, style = DkTextStyle.Subtitle, color = colors.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        if (s.group.isNotBlank() && s.group != "Default") {
                                            DkStatusTag(s.group, color = colors.primary)
                                        }
                                    }
                                    DkText(
                                        text = s.command,
                                        style = DkTextStyle.Caption,
                                        fontFamily = FontFamily.Monospace,
                                        color = colors.onSurfaceVariant,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                DkIconButton(
                                    imageVector = CcSshIcons.edit,
                                    contentDescription = "编辑",
                                    tint = colors.onSurfaceVariant,
                                    onClick = { openEditor(s) },
                                )
                                DkIconButton(
                                    imageVector = CcSshIcons.delete,
                                    contentDescription = "删除",
                                    tint = colors.error,
                                    onClick = { deleteTarget = s },
                                )
                            }
                            if (targetHost != null) {
                                Spacer(Modifier.height(DkSpacing.sm))
                                Row(horizontalArrangement = Arrangement.spacedBy(DkSpacing.sm)) {
                                    DkButton(
                                        text = "静默执行",
                                        variant = DkButtonVariant.Tonal,
                                        leadingIcon = CcSshIcons.play,
                                        onClick = { runSilentExec(targetHost, s) },
                                        modifier = Modifier.weight(1f),
                                    )
                                    if (onRunInTerminal != null) {
                                        DkButton(
                                            text = "发到终端",
                                            leadingIcon = CcSshIcons.terminal,
                                            onClick = {
                                                onDismiss()
                                                onRunInTerminal(targetHost, s)
                                            },
                                            modifier = Modifier.weight(1f),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // Create / Edit Snippet Sheet
    DkBottomSheet(
        visible = showForm,
        onDismiss = { showForm = false },
        title = if (editing == null) "新建命令片段" else "编辑命令片段",
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(DkSpacing.sm)) {
            DkTextField(value = draftName, onValueChange = { draftName = it }, placeholder = "名称（如 查看 Docker 状态）")
            DkTextField(value = draftGroup, onValueChange = { draftGroup = it }, placeholder = "分组（如 Docker / System）")
            DkTextArea(value = draftCmd, onValueChange = { draftCmd = it }, placeholder = "命令内容（如 docker ps -a）")
            DkTextField(value = draftDesc, onValueChange = { draftDesc = it }, placeholder = "备注说明（可选）")
            DkButton(
                text = "保存片段",
                enabled = draftName.isNotBlank() && draftCmd.isNotBlank(),
                modifier = Modifier.fillMaxWidth(),
                onClick = {
                    scope.launch {
                        runCatching {
                            client.saveSnippet(editing?.id, draftName.trim(), draftGroup.trim(), draftCmd, draftDesc.trim())
                        }.onSuccess {
                            showForm = false
                            onRefreshSnippets()
                            onMessage("已保存命令片段")
                        }.onFailure { onMessage("保存失败：" + (it.message ?: "未知错误")) }
                    }
                },
            )
        }
    }

    DkDialog(
        visible = deleteTarget != null,
        title = "删除命令片段",
        message = "确认删除片段「${deleteTarget?.name.orEmpty()}」？",
        confirmLabel = "删除",
        dismissLabel = "取消",
        onConfirm = {
            val t = deleteTarget
            deleteTarget = null
            if (t != null) scope.launch {
                runCatching { client.deleteSnippet(t.id) }
                    .onSuccess { onRefreshSnippets(); onMessage("已删除片段") }
                    .onFailure { onMessage("删除失败：" + it.message) }
            }
        },
        onDismiss = { deleteTarget = null },
    )

    if (targetHost != null) {
        SnippetExecOutputSheet(
            hostAlias = targetHost.alias,
            snippet = execTarget,
            running = execRunning,
            result = execResult,
            error = execErr,
            onRerun = { execTarget?.let { runSilentExec(targetHost, it) } },
            onRunInTerminal = onRunInTerminal?.let { cb ->
                { s ->
                    execTarget = null
                    onDismiss()
                    cb(targetHost, s)
                }
            },
            onDismiss = { execTarget = null },
            onMessage = onMessage,
        )
    }
}

@Composable
fun SnippetExecOutputSheet(
    hostAlias: String,
    snippet: SnippetDto?,
    running: Boolean,
    result: ExecResultDto?,
    error: String?,
    onRerun: () -> Unit,
    onRunInTerminal: ((SnippetDto) -> Unit)? = null,
    onDismiss: () -> Unit,
    onMessage: (String) -> Unit,
) {
    val colors = dkColors()
    val context = LocalContext.current
    DkBottomSheet(
        visible = snippet != null,
        onDismiss = onDismiss,
        title = snippet?.let { "${it.name} @ $hostAlias" }.orEmpty(),
    ) {
        val s = snippet ?: return@DkBottomSheet
        Column(verticalArrangement = Arrangement.spacedBy(DkSpacing.sm)) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(DkRadius.sm))
                    .background(colors.surfaceContainerHigh)
                    .padding(10.dp),
            ) {
                DkText(
                    text = "$ ${s.command}",
                    style = DkTextStyle.Caption,
                    fontFamily = FontFamily.Monospace,
                    color = colors.primary,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            when {
                running -> DkLoadingIndicator(label = "正在远程执行…")
                !error.isNullOrBlank() -> DkWarningCard(message = error)
                result != null -> {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        DkStatusTag(
                            text = "Exit ${result.exitCode}",
                            color = if (result.exitCode == 0) colors.positive else colors.error,
                        )
                        DkText(
                            text = "耗时 ${result.durationMs} ms" + if (result.truncated) " · 输出已截断" else "",
                            style = DkTextStyle.Caption,
                            color = colors.onSurfaceVariant,
                        )
                    }
                    val combined = buildString {
                        if (result.stdout.isNotBlank()) append(result.stdout.trimEnd())
                        if (result.stderr.isNotBlank()) {
                            if (isNotEmpty()) append("\n--- stderr ---\n")
                            append(result.stderr.trimEnd())
                        }
                        if (isEmpty()) append("(无输出)")
                    }
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = 80.dp, max = 300.dp)
                            .clip(RoundedCornerShape(DkRadius.sm))
                            .background(colors.surface)
                            .verticalScroll(rememberScrollState())
                            .padding(10.dp),
                    ) {
                        DkText(
                            text = combined,
                            style = DkTextStyle.Caption,
                            fontFamily = FontFamily.Monospace,
                            color = colors.onSurface,
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(DkSpacing.sm)) {
                        DkButton(
                            text = "复制输出",
                            variant = DkButtonVariant.Tonal,
                            leadingIcon = CcSshIcons.copy,
                            onClick = {
                                val cm = context.getSystemService(ClipboardManager::class.java)
                                cm?.setPrimaryClip(ClipData.newPlainText("cc-ssh-output", combined))
                                onMessage("已复制命令输出")
                            },
                            modifier = Modifier.weight(1f),
                        )
                        DkButton(
                            text = "再次执行",
                            variant = DkButtonVariant.Tonal,
                            leadingIcon = CcSshIcons.refresh,
                            onClick = onRerun,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }

            if (onRunInTerminal != null) {
                DkButton(
                    text = "在交互终端中运行",
                    leadingIcon = CcSshIcons.terminal,
                    onClick = { onRunInTerminal(s) },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}
