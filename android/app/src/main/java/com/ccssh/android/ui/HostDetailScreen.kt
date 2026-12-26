package com.ccssh.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ccssh.android.core.*
import dev.daji.designkit.ui.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * Full-screen ServerBox-style Host Detail Screen backed by WebSocket real-time streaming
 * (/api/ws/monitor/{host_id}?interval_ms=1500) with live curves, disks, NICs, processes,
 * active sessions, and 1-tap snippet execution.
 */
@Composable
fun HostDetailScreen(
    client: CoreClient,
    host: HostDto,
    initialTelemetry: HostTelemetry?,
    hostSessions: List<SessionDto>,
    snippets: List<SnippetDto>,
    isFavorite: Boolean,
    onToggleFavorite: () -> Unit,
    onOpenTerminal: (HostDto) -> Unit,
    onOpenFiles: (HostDto) -> Unit,
    onResumeSession: (String) -> Unit,
    onCloseSession: (String) -> Unit,
    onRunSnippetInTerminal: (HostDto, SnippetDto) -> Unit,
    onOpenSnippetsSheet: () -> Unit,
    onEditHost: () -> Unit,
    onTelemetrySample: (ServerMetricsDto) -> Unit,
    onBack: () -> Unit,
    onMessage: (String) -> Unit,
) {
    val colors = dkColors()
    val scope = rememberCoroutineScope()

    var liveMetrics by remember(host.id) {
        mutableStateOf((initialTelemetry as? HostTelemetry.Online)?.metrics)
    }
    var history by remember(host.id) {
        mutableStateOf((initialTelemetry as? HostTelemetry.Online)?.history.orEmpty())
    }
    var streamError by remember(host.id) {
        mutableStateOf((initialTelemetry as? HostTelemetry.Offline)?.error)
    }
    var streaming by remember(host.id) { mutableStateOf(false) }
    var testResult by remember(host.id) { mutableStateOf<String?>(null) }
    var testing by remember(host.id) { mutableStateOf(false) }
    var streamRestart by remember(host.id) { mutableIntStateOf(0) }

    var execTarget by remember { mutableStateOf<SnippetDto?>(null) }
    var execRunning by remember { mutableStateOf(false) }
    var execResult by remember { mutableStateOf<ExecResultDto?>(null) }
    var execErr by remember { mutableStateOf<String?>(null) }

    // High-frequency WebSocket live stream (1.5s) with clean auto-reconnect
    LaunchedEffect(host.id, streamRestart) {
        while (true) {
            streaming = true
            try {
                client.monitorStream(host.id, intervalMs = 1500).collect { res ->
                    res.onSuccess { m ->
                        liveMetrics = m
                        streamError = null
                        history = (history + TelemetryPoint(
                            cpu = m.cpuPercent.toFloat(),
                            mem = m.memPercent.toFloat(),
                            rxBps = m.netRxBps.toFloat(),
                            txBps = m.netTxBps.toFloat(),
                        )).takeLast(40)
                        onTelemetrySample(m)
                    }.onFailure { err ->
                        streamError = err.message ?: "实时流中断"
                    }
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                streamError = e.message ?: "实时连接失败"
            }
            streaming = false
            delay(2500)
        }
    }

    fun runExecSnippet(s: SnippetDto) {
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

    DkScreen(
        title = host.alias,
        subtitle = "${host.username}@${host.address}:${host.port} · ${host.group.ifBlank { "Default" }}",
        onBack = onBack,
        actions = {
            DkIconButton(
                imageVector = CcSshIcons.star,
                contentDescription = if (isFavorite) "取消收藏" else "收藏",
                tint = if (isFavorite) colors.primary else colors.onBackground,
                onClick = onToggleFavorite,
            )
            DkIconButton(
                imageVector = CcSshIcons.edit,
                contentDescription = "编辑主机",
                tint = colors.onBackground,
                onClick = onEditHost,
            )
            DkIconButton(
                imageVector = CcSshIcons.refresh,
                contentDescription = "重连监控流",
                tint = colors.onBackground,
                onClick = { streamRestart++ },
            )
        },
    ) {
        // 1. Hero Status & Quick Actions Card
        DkCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    val isOnline = liveMetrics != null && streamError == null
                    Box(
                        Modifier
                            .size(10.dp)
                            .clip(CircleShape)
                            .background(if (isOnline) colors.positive else if (streamError != null) colors.error else Color(0xFFF59E0B)),
                    )
                    DkText(
                        text = if (isOnline) "实时在线" else if (streamError != null) "连接异常" else "正在建立实时监控…",
                        style = DkTextStyle.Subtitle,
                        color = colors.onSurface,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (streaming && liveMetrics != null) {
                        DkStatusTag("WS 1.5s", color = colors.positive)
                    }
                    if (host.aiEnabled) {
                        DkStatusTag("MCP", color = colors.primary)
                    }
                }
            }

            if (host.description.isNotBlank() || host.tags.isNotEmpty()) {
                Spacer(Modifier.height(DkSpacing.xs))
                if (host.description.isNotBlank()) {
                    DkText(host.description, style = DkTextStyle.Caption, color = colors.onSurfaceVariant)
                }
                if (host.tags.isNotEmpty()) {
                    Spacer(Modifier.height(4.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        host.tags.take(6).forEach { tag ->
                            DkStatusTag(text = "#$tag", color = colors.primary)
                        }
                    }
                }
            }

            Spacer(Modifier.height(DkSpacing.md))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(DkSpacing.sm),
            ) {
                DkButton(
                    text = "打开终端",
                    leadingIcon = CcSshIcons.terminal,
                    onClick = { onOpenTerminal(host) },
                    modifier = Modifier.weight(1f),
                )
                DkButton(
                    text = "管理文件",
                    variant = DkButtonVariant.Tonal,
                    leadingIcon = CcSshIcons.files,
                    onClick = { onOpenFiles(host) },
                    modifier = Modifier.weight(1f),
                )
            }

            Spacer(Modifier.height(DkSpacing.sm))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(DkSpacing.sm),
            ) {
                DkButton(
                    text = if (testing) "测速中…" else (testResult ?: "测试连接延迟"),
                    variant = DkButtonVariant.Tonal,
                    leadingIcon = CcSshIcons.bolt,
                    enabled = !testing,
                    onClick = {
                        testing = true
                        scope.launch {
                            testResult = runCatching { client.testHost(host.id) }
                                .getOrElse { "失败：" + (it.message ?: "连接超时") }
                            testing = false
                        }
                    },
                    modifier = Modifier.weight(1f),
                )
                DkButton(
                    text = "命令片段",
                    variant = DkButtonVariant.Tonal,
                    leadingIcon = CcSshIcons.snippet,
                    onClick = onOpenSnippetsSheet,
                    modifier = Modifier.weight(1f),
                )
            }
        }

        if (!streamError.isNullOrBlank()) {
            Spacer(Modifier.height(DkSpacing.sm))
            DkWarningCard(message = "实时监控告警：$streamError")
        }

        val m = liveMetrics
        if (m == null) {
            Spacer(Modifier.height(DkSpacing.md))
            DkCard { DkLoadingIndicator(label = "正在采集服务器实时遥测数据…") }
        } else {
            // 2. Real-time Charts Section (CPU / Memory / Network)
            DkSection(title = "实时负载趋势") {
                DkCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column {
                            DkText("CPU 使用率", style = DkTextStyle.Caption, color = colors.onSurfaceVariant)
                            DkText(
                                text = String.format(Locale.US, "%.1f%%", m.cpuPercent),
                                style = DkTextStyle.Title,
                                color = metricBarColor(m.cpuPercent, colors),
                                fontWeight = FontWeight.Bold,
                            )
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            DkText("${m.cpuCores} 核 · 平均负载", style = DkTextStyle.Caption, color = colors.onSurfaceVariant)
                            DkText(
                                text = String.format(Locale.US, "%.2f / %.2f / %.2f", m.load1, m.load5, m.load15),
                                style = DkTextStyle.Label,
                                color = colors.onSurface,
                            )
                        }
                    }
                    Spacer(Modifier.height(DkSpacing.sm))
                    SparklineChart(
                        values = history.map { it.cpu }.ifEmpty { listOf(m.cpuPercent.toFloat()) },
                        lineColor = metricBarColor(m.cpuPercent, colors),
                        maxValue = 100f,
                        strokeWidth = 2.2.dp,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(68.dp)
                            .clip(RoundedCornerShape(DkRadius.sm))
                            .background(colors.surfaceContainerHigh.copy(alpha = 0.45f))
                            .padding(vertical = 4.dp),
                    )

                    Spacer(Modifier.height(DkSpacing.lg))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column {
                            DkText("内存使用", style = DkTextStyle.Caption, color = colors.onSurfaceVariant)
                            DkText(
                                text = String.format(Locale.US, "%.1f%%", m.memPercent),
                                style = DkTextStyle.Title,
                                color = metricBarColor(m.memPercent, colors),
                                fontWeight = FontWeight.Bold,
                            )
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            DkText("${formatKb(m.memUsedKb)} / ${formatKb(m.memTotalKb)}", style = DkTextStyle.Label, color = colors.onSurface)
                            if (m.swapTotalKb > 0) {
                                DkText(
                                    text = "Swap ${formatKb(m.swapUsedKb)} / ${formatKb(m.swapTotalKb)}",
                                    style = DkTextStyle.Caption,
                                    color = colors.onSurfaceVariant,
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(DkSpacing.sm))
                    SparklineChart(
                        values = history.map { it.mem }.ifEmpty { listOf(m.memPercent.toFloat()) },
                        lineColor = metricBarColor(m.memPercent, colors),
                        maxValue = 100f,
                        strokeWidth = 2.2.dp,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(64.dp)
                            .clip(RoundedCornerShape(DkRadius.sm))
                            .background(colors.surfaceContainerHigh.copy(alpha = 0.45f))
                            .padding(vertical = 4.dp),
                    )

                    Spacer(Modifier.height(DkSpacing.lg))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        DkText("实时网络吞吐", style = DkTextStyle.Caption, color = colors.onSurfaceVariant)
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            DkText("↓ ${formatRate(m.netRxBps)}", style = DkTextStyle.Label, color = colors.positive)
                            DkText("↑ ${formatRate(m.netTxBps)}", style = DkTextStyle.Label, color = colors.primary)
                        }
                    }
                    Spacer(Modifier.height(DkSpacing.sm))
                    SparklineChart(
                        values = history.map { it.rxBps }.ifEmpty { listOf(m.netRxBps.toFloat()) },
                        lineColor = colors.positive,
                        secondaryValues = history.map { it.txBps }.ifEmpty { listOf(m.netTxBps.toFloat()) },
                        secondaryColor = colors.primary,
                        strokeWidth = 2.0.dp,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(60.dp)
                            .clip(RoundedCornerShape(DkRadius.sm))
                            .background(colors.surfaceContainerHigh.copy(alpha = 0.45f))
                            .padding(vertical = 4.dp),
                    )
                }
            }

            // 3. System Specification
            DkSection(title = "系统概况") {
                DkCard {
                    DetailKV("操作系统", m.os.ifBlank { "-" })
                    DetailKV("内核 / 架构", listOf(m.kernel, m.arch).filter { it.isNotBlank() }.joinToString(" · ").ifBlank { "-" })
                    DetailKV("持续运行", formatUptime(m.uptimeSec))
                    DetailKV("SSH 地址", "${host.username}@${host.address}:${host.port}")
                    DetailKV("认证方式", if (host.authType == "key") "SSH 私钥" else "密码认证")
                    if (host.advanced.proxy.isNotBlank()) {
                        DetailKV("网络代理", "${host.advanced.proxy.uppercase(Locale.US)} · ${host.advanced.proxyAddr}")
                    }
                }
            }

            // 4. Disk Mounts with Progress Bars
            if (m.disks.isNotEmpty()) {
                DkSection(title = "磁盘存储 (${m.disks.size})") {
                    DkCard {
                        Column(verticalArrangement = Arrangement.spacedBy(DkSpacing.md)) {
                            m.disks.forEach { d ->
                                val barColor = metricBarColor(d.percent, colors)
                                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                        DkText(
                                            text = d.mount,
                                            style = DkTextStyle.Body,
                                            color = colors.onSurface,
                                            fontWeight = FontWeight.Medium,
                                            modifier = Modifier.weight(1f),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        DkText(
                                            text = "${formatKb(d.usedKb)} / ${formatKb(d.totalKb)} (${String.format(Locale.US, "%.0f%%", d.percent)})",
                                            style = DkTextStyle.Caption,
                                            color = barColor,
                                        )
                                    }
                                    Box(
                                        Modifier
                                            .fillMaxWidth()
                                            .height(6.dp)
                                            .clip(CircleShape)
                                            .background(colors.outline.copy(alpha = 0.16f)),
                                    ) {
                                        Box(
                                            Modifier
                                                .fillMaxWidth((d.percent / 100.0).toFloat().coerceIn(0f, 1f))
                                                .fillMaxHeight()
                                                .clip(CircleShape)
                                                .background(barColor),
                                        )
                                    }
                                    DkText(
                                        text = "${d.filesystem} · 可用 ${formatKb(d.availKb)}",
                                        style = DkTextStyle.Caption,
                                        color = colors.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // 5. Network Interfaces
            if (m.netInterfaces.isNotEmpty()) {
                DkSection(title = "网络接口 (${m.netInterfaces.size})") {
                    Column {
                        m.netInterfaces.forEachIndexed { idx, nic ->
                            DkGroupItem(index = idx, count = m.netInterfaces.size) {
                                DkRow(
                                    title = nic.iface,
                                    summary = "累计 ↓ ${formatBytes(nic.rxBytes)} · ↑ ${formatBytes(nic.txBytes)}",
                                    trailing = {
                                        Column(horizontalAlignment = Alignment.End) {
                                            DkText("↓ ${formatRate(nic.rxBps)}", style = DkTextStyle.Caption, color = colors.positive)
                                            DkText("↑ ${formatRate(nic.txBps)}", style = DkTextStyle.Caption, color = colors.primary)
                                        }
                                    },
                                    showArrow = false,
                                )
                            }
                        }
                    }
                }
            }

            // 6. Top Processes
            if (m.topProcesses.isNotEmpty()) {
                DkSection(title = "热门进程 (${m.topProcesses.size})") {
                    Column {
                        m.topProcesses.forEachIndexed { idx, p ->
                            DkGroupItem(index = idx, count = m.topProcesses.size) {
                                DkRow(
                                    title = p.command,
                                    summary = "PID ${p.pid} · ${p.user}",
                                    trailing = {
                                        Column(horizontalAlignment = Alignment.End) {
                                            DkText("CPU ${p.cpu}", style = DkTextStyle.Caption, color = colors.primary)
                                            DkText("MEM ${p.mem}", style = DkTextStyle.Caption, color = colors.onSurfaceVariant)
                                        }
                                    },
                                    showArrow = false,
                                )
                            }
                        }
                    }
                }
            }
        }

        // 7. Quick Snippets Section
        DkSection(title = "快捷命令片段 (${snippets.size})") {
            if (snippets.isEmpty()) {
                DkCard {
                    DkText(
                        text = "尚未添加命令片段。可保存常用运维脚本（如重启 Docker、查看日志），在此一键执行或发送到终端。",
                        style = DkTextStyle.Caption,
                        color = colors.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(DkSpacing.sm))
                    DkButton(
                        text = "创建命令片段",
                        variant = DkButtonVariant.Tonal,
                        leadingIcon = CcSshIcons.add,
                        onClick = onOpenSnippetsSheet,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            } else {
                Column {
                    val shown = snippets.take(6)
                    shown.forEachIndexed { idx, s ->
                        DkGroupItem(index = idx, count = shown.size) {
                            DkRow(
                                title = s.name,
                                summary = s.command,
                                leadingIcon = CcSshIcons.snippet,
                                trailing = {
                                    Row(horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) {
                                        DkButton(
                                            text = "执行",
                                            variant = DkButtonVariant.Text,
                                            onClick = { runExecSnippet(s) },
                                        )
                                        DkIconButton(
                                            imageVector = CcSshIcons.terminal,
                                            contentDescription = "在终端运行",
                                            tint = colors.primary,
                                            onClick = { onRunSnippetInTerminal(host, s) },
                                        )
                                    }
                                },
                                onClick = { runExecSnippet(s) },
                                showArrow = false,
                            )
                        }
                    }
                }
                if (snippets.size > 6) {
                    DkButton(
                        text = "查看全部 ${snippets.size} 条片段",
                        variant = DkButtonVariant.Tonal,
                        onClick = onOpenSnippetsSheet,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }

        // 8. Active Sessions on this Host
        if (hostSessions.isNotEmpty()) {
            DkSection(title = "当前活跃终端 (${hostSessions.size})") {
                Column {
                    hostSessions.forEachIndexed { idx, s ->
                        DkGroupItem(index = idx, count = hostSessions.size) {
                            DkRow(
                                title = if (s.ownerType == "ai") "AI 会话 · ${s.ownerName}" else "终端 · ${s.id.takeLast(6)}",
                                summary = "点击立即恢复终端",
                                leadingIcon = if (s.ownerType == "ai") CcSshIcons.mcp else CcSshIcons.terminal,
                                trailing = {
                                    DkIconButton(
                                        imageVector = CcSshIcons.close,
                                        contentDescription = "断开会话",
                                        tint = colors.error,
                                        onClick = { onCloseSession(s.id) },
                                    )
                                },
                                onClick = { onResumeSession(s.id) },
                                showArrow = false,
                            )
                        }
                    }
                }
            }
        }
    }

    // Exec Output Sheet for inline snippet execution
    SnippetExecOutputSheet(
        hostAlias = host.alias,
        snippet = execTarget,
        running = execRunning,
        result = execResult,
        error = execErr,
        onRerun = { execTarget?.let(::runExecSnippet) },
        onRunInTerminal = { s ->
            execTarget = null
            onRunSnippetInTerminal(host, s)
        },
        onDismiss = { execTarget = null },
        onMessage = onMessage,
    )
}

@Composable
private fun DetailKV(label: String, value: String) {
    val colors = dkColors()
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        DkText(
            text = label,
            style = DkTextStyle.Caption,
            color = colors.onSurfaceVariant,
            modifier = Modifier.width(84.dp),
            maxLines = 1,
        )
        DkText(
            text = value,
            style = DkTextStyle.Body,
            color = colors.onSurface,
            modifier = Modifier.weight(1f),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
