package com.ccssh.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ccssh.android.core.HostDto
import com.ccssh.android.core.ServerMetricsDto
import dev.daji.designkit.ui.*
import java.util.Locale

sealed interface HostTelemetry {
    data object Loading : HostTelemetry
    data class Online(val metrics: ServerMetricsDto) : HostTelemetry
    data class Offline(val error: String) : HostTelemetry
}

private fun formatUptime(sec: Double): String {
    val total = sec.toLong().coerceAtLeast(0)
    val days = total / 86400
    val hours = (total % 86400) / 3600
    val mins = (total % 3600) / 60
    return when {
        days > 0 -> "${days}天 ${hours}时"
        hours > 0 -> "${hours}时 ${mins}分"
        else -> "${mins}分"
    }
}

private fun formatKb(kb: Long): String {
    val mb = kb / 1024.0
    val gb = mb / 1024.0
    return when {
        gb >= 100.0 -> String.format(Locale.US, "%.0fG", gb)
        gb >= 1.0 -> String.format(Locale.US, "%.1fG", gb)
        mb >= 1.0 -> String.format(Locale.US, "%.0fM", mb)
        else -> "${kb}K"
    }
}

private fun formatRate(bps: Double): String {
    val v = bps.coerceAtLeast(0.0)
    return when {
        v >= 1024.0 * 1024.0 -> String.format(Locale.US, "%.1f MB/s", v / (1024.0 * 1024.0))
        v >= 1024.0 -> String.format(Locale.US, "%.1f KB/s", v / 1024.0)
        else -> String.format(Locale.US, "%.0f B/s", v)
    }
}

@Composable
private fun metricBarColor(percent: Double, colors: DkColors): Color = when {
    percent >= 85.0 -> colors.error
    percent >= 65.0 -> Color(0xFFF59E0B)
    else -> colors.primary
}

@Composable
private fun CompactMetricBlock(
    label: String,
    valueText: String,
    subText: String,
    percent: Double,
    modifier: Modifier = Modifier,
) {
    val colors = dkColors()
    val barColor = metricBarColor(percent, colors)
    val fraction = (percent / 100.0).toFloat().coerceIn(0f, 1f)
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(DkRadius.sm))
            .background(colors.surfaceContainerHigh.copy(alpha = 0.55f))
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            DkText(
                text = label,
                style = DkTextStyle.Caption,
                color = colors.onSurfaceVariant,
                modifier = Modifier.weight(1f),
                maxLines = 1,
            )
            DkText(
                text = valueText,
                style = DkTextStyle.Label,
                color = colors.onSurface,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
            )
        }
        Box(
            Modifier
                .fillMaxWidth()
                .height(5.dp)
                .clip(CircleShape)
                .background(colors.outline.copy(alpha = 0.18f)),
        ) {
            Box(
                Modifier
                    .fillMaxWidth(fraction)
                    .fillMaxHeight()
                    .clip(CircleShape)
                    .background(barColor),
            )
        }
        DkText(
            text = subText,
            style = DkTextStyle.Caption,
            color = colors.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun CompactNetBlock(
    rxBps: Double,
    txBps: Double,
    modifier: Modifier = Modifier,
) {
    val colors = dkColors()
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(DkRadius.sm))
            .background(colors.surfaceContainerHigh.copy(alpha = 0.55f))
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        DkText(
            text = "网络吞吐",
            style = DkTextStyle.Caption,
            color = colors.onSurfaceVariant,
            maxLines = 1,
        )
        DkText(
            text = "↓ ${formatRate(rxBps)}",
            style = DkTextStyle.Label,
            color = colors.positive,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        DkText(
            text = "↑ ${formatRate(txBps)}",
            style = DkTextStyle.Caption,
            color = colors.primary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun CardActionChip(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    highlighted: Boolean = false,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = dkColors()
    val bg = if (highlighted) colors.primaryContainer else colors.surfaceContainerHigh
    val fg = if (highlighted) colors.onPrimaryContainer else colors.onSurface
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(DkRadius.sm))
            .background(bg)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        DkIcon(imageVector = icon, modifier = Modifier.size(16.dp), tint = fg)
        DkText(text = label, style = DkTextStyle.Label, color = fg, maxLines = 1)
    }
}

@Composable
fun HostStatusCard(
    host: HostDto,
    telemetry: HostTelemetry?,
    activeSessionCount: Int,
    isFavorite: Boolean,
    isConnecting: Boolean,
    onToggleFavorite: () -> Unit,
    onEdit: () -> Unit,
    onOpenTerminal: () -> Unit,
    onOpenFiles: () -> Unit,
    onOpenMonitorDetail: () -> Unit,
    onRetryTelemetry: () -> Unit,
) {
    val colors = dkColors()
    val dotColor = when (telemetry) {
        is HostTelemetry.Online -> colors.positive
        is HostTelemetry.Offline -> colors.error
        HostTelemetry.Loading, null -> Color(0xFFF59E0B)
    }

    DkCard(
        press = DkCardPress.Sink,
        onClick = onOpenTerminal,
        contentPadding = PaddingValues(DkSpacing.lg),
    ) {
        // Header row: status dot + alias + uptime + fav/edit
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier
                    .size(9.dp)
                    .clip(CircleShape)
                    .background(dotColor),
            )
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    DkText(
                        text = if (isConnecting) "正在连接 ${host.alias}…" else host.alias,
                        style = DkTextStyle.Subtitle,
                        color = colors.onSurface,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (activeSessionCount > 0) {
                        DkStatusTag(text = "${activeSessionCount}会话", color = colors.positive)
                    }
                }
                val osHint = (telemetry as? HostTelemetry.Online)?.metrics?.let { m ->
                    val up = if (m.uptimeSec > 0) "运行 ${formatUptime(m.uptimeSec)}" else ""
                    val osShort = m.os.take(24)
                    listOf(up, osShort).filter { it.isNotBlank() }.joinToString(" · ")
                }.orEmpty()
                DkText(
                    text = if (osHint.isNotBlank()) osHint else "${host.username}@${host.address}:${host.port}",
                    style = DkTextStyle.Caption,
                    color = colors.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            DkIconButton(
                imageVector = CcSshIcons.star,
                contentDescription = if (isFavorite) "取消收藏" else "收藏",
                tint = if (isFavorite) colors.primary else colors.onSurfaceVariant,
                onClick = onToggleFavorite,
            )
            DkIconButton(
                imageVector = CcSshIcons.edit,
                contentDescription = "编辑 ${host.alias}",
                tint = colors.onSurfaceVariant,
                onClick = onEdit,
            )
        }

        Spacer(Modifier.height(DkSpacing.md))

        // Live ServerBox Telemetry Body
        when (telemetry) {
            is HostTelemetry.Online -> {
                val m = telemetry.metrics
                val rootDisk = m.disks.firstOrNull { it.mount == "/" }
                    ?: m.disks.maxByOrNull { it.totalKb }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(DkSpacing.sm),
                ) {
                    CompactMetricBlock(
                        label = "CPU" + if (m.cpuCores > 0) " (${m.cpuCores}核)" else "",
                        valueText = String.format(Locale.US, "%.1f%%", m.cpuPercent),
                        subText = String.format(Locale.US, "Load %.2f", m.load1),
                        percent = m.cpuPercent,
                        modifier = Modifier.weight(1f),
                    )
                    CompactMetricBlock(
                        label = "内存",
                        valueText = String.format(Locale.US, "%.1f%%", m.memPercent),
                        subText = "${formatKb(m.memUsedKb)} / ${formatKb(m.memTotalKb)}",
                        percent = m.memPercent,
                        modifier = Modifier.weight(1f),
                    )
                }
                Spacer(Modifier.height(DkSpacing.sm))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(DkSpacing.sm),
                ) {
                    CompactMetricBlock(
                        label = "磁盘" + (rootDisk?.let { " (${it.mount})" } ?: ""),
                        valueText = rootDisk?.let { String.format(Locale.US, "%.0f%%", it.percent) } ?: "-",
                        subText = rootDisk?.let { "${formatKb(it.usedKb)} / ${formatKb(it.totalKb)}" } ?: "无挂载信息",
                        percent = rootDisk?.percent ?: 0.0,
                        modifier = Modifier.weight(1f),
                    )
                    CompactNetBlock(
                        rxBps = m.netRxBps,
                        txBps = m.netTxBps,
                        modifier = Modifier.weight(1f),
                    )
                }
            }

            is HostTelemetry.Offline -> {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(DkRadius.sm))
                        .background(colors.error.copy(alpha = 0.08f))
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    DkText(
                        text = "离线 · ${telemetry.error.take(64)}",
                        style = DkTextStyle.Caption,
                        color = colors.error,
                        modifier = Modifier.weight(1f),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.width(8.dp))
                    DkButton(
                        text = "重试",
                        variant = DkButtonVariant.Text,
                        onClick = onRetryTelemetry,
                    )
                }
            }

            HostTelemetry.Loading, null -> {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    DkText(
                        text = "正在获取服务器状态 · ${host.username}@${host.address}:${host.port}",
                        style = DkTextStyle.Caption,
                        color = colors.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    DkProgressBar(progress = null)
                }
            }
        }

        Spacer(Modifier.height(DkSpacing.md))

        // Quick Actions Strip
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(DkSpacing.sm),
        ) {
            CardActionChip(
                label = "终端",
                icon = CcSshIcons.terminal,
                highlighted = true,
                onClick = onOpenTerminal,
                modifier = Modifier.weight(1f),
            )
            CardActionChip(
                label = "文件",
                icon = CcSshIcons.files,
                onClick = onOpenFiles,
                modifier = Modifier.weight(1f),
            )
            CardActionChip(
                label = "详情",
                icon = CcSshIcons.monitor,
                onClick = onOpenMonitorDetail,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
fun HostMonitorDetailSheet(
    host: HostDto?,
    telemetry: HostTelemetry?,
    onRefresh: () -> Unit,
    onOpenTerminal: (HostDto) -> Unit,
    onOpenFiles: (HostDto) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = dkColors()
    DkBottomSheet(
        visible = host != null,
        onDismiss = onDismiss,
        title = host?.let { "${it.alias} · 服务器详情" }.orEmpty(),
    ) {
        val h = host ?: return@DkBottomSheet
        Column(verticalArrangement = Arrangement.spacedBy(DkSpacing.md)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(DkSpacing.sm),
            ) {
                DkButton(
                    text = "打开终端",
                    leadingIcon = CcSshIcons.terminal,
                    onClick = { onDismiss(); onOpenTerminal(h) },
                    modifier = Modifier.weight(1f),
                )
                DkButton(
                    text = "管理文件",
                    variant = DkButtonVariant.Tonal,
                    leadingIcon = CcSshIcons.files,
                    onClick = { onDismiss(); onOpenFiles(h) },
                    modifier = Modifier.weight(1f),
                )
            }

            when (telemetry) {
                is HostTelemetry.Online -> {
                    val m = telemetry.metrics
                    DkCard(containerColor = colors.surfaceContainer) {
                        DkText("系统信息", style = DkTextStyle.Subtitle, color = colors.onSurface)
                        Spacer(Modifier.height(6.dp))
                        DetailLine("系统", m.os.ifBlank { "-" })
                        DetailLine("内核 / 架构", listOf(m.kernel, m.arch).filter { it.isNotBlank() }.joinToString(" · ").ifBlank { "-" })
                        DetailLine("地址", "${h.username}@${h.address}:${h.port}")
                        DetailLine("运行时间", formatUptime(m.uptimeSec))
                        DetailLine("平均负载", String.format(Locale.US, "%.2f / %.2f / %.2f", m.load1, m.load5, m.load15))
                        DetailLine("CPU", String.format(Locale.US, "%.1f%% (%d 核)", m.cpuPercent, m.cpuCores))
                        DetailLine("内存", "${formatKb(m.memUsedKb)} / ${formatKb(m.memTotalKb)} (${String.format(Locale.US, "%.1f%%", m.memPercent)})")
                        if (m.swapTotalKb > 0) {
                            DetailLine("Swap", "${formatKb(m.swapUsedKb)} / ${formatKb(m.swapTotalKb)}")
                        }
                    }

                    if (m.disks.isNotEmpty()) {
                        DkCard(containerColor = colors.surfaceContainer) {
                            DkText("磁盘挂载 (${m.disks.size})", style = DkTextStyle.Subtitle, color = colors.onSurface)
                            Spacer(Modifier.height(6.dp))
                            m.disks.take(8).forEach { d ->
                                DetailLine(
                                    d.mount,
                                    "${formatKb(d.usedKb)} / ${formatKb(d.totalKb)} (${String.format(Locale.US, "%.0f%%", d.percent)})",
                                )
                            }
                        }
                    }

                    if (m.netInterfaces.isNotEmpty()) {
                        DkCard(containerColor = colors.surfaceContainer) {
                            DkText("网络接口", style = DkTextStyle.Subtitle, color = colors.onSurface)
                            Spacer(Modifier.height(6.dp))
                            m.netInterfaces.take(6).forEach { n ->
                                DetailLine(n.iface, "↓ ${formatRate(n.rxBps)}  ↑ ${formatRate(n.txBps)}")
                            }
                        }
                    }

                    if (m.topProcesses.isNotEmpty()) {
                        DkCard(containerColor = colors.surfaceContainer) {
                            DkText("热门进程", style = DkTextStyle.Subtitle, color = colors.onSurface)
                            Spacer(Modifier.height(6.dp))
                            m.topProcesses.take(6).forEach { p ->
                                DetailLine(
                                    "PID ${p.pid} · ${p.command.take(28)}",
                                    "CPU ${p.cpu}% · MEM ${p.mem}%",
                                )
                            }
                        }
                    }
                }

                is HostTelemetry.Offline -> {
                    DkWarningCard(message = "连接失败：${telemetry.error}")
                }

                HostTelemetry.Loading, null -> {
                    DkLoadingIndicator(label = "正在采集服务器实时状态…")
                }
            }

            DkButton(
                text = "刷新实时状态",
                variant = DkButtonVariant.Tonal,
                leadingIcon = CcSshIcons.refresh,
                onClick = onRefresh,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun DetailLine(label: String, value: String) {
    val colors = dkColors()
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        DkText(
            text = label,
            style = DkTextStyle.Caption,
            color = colors.onSurfaceVariant,
            modifier = Modifier.weight(0.9f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        DkText(
            text = value,
            style = DkTextStyle.Caption,
            color = colors.onSurface,
            modifier = Modifier.weight(1.1f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
