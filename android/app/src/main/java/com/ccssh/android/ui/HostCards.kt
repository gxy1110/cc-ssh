package com.ccssh.android.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.ccssh.android.core.HostDto
import com.ccssh.android.core.ServerMetricsDto
import com.ccssh.android.data.AppSettings
import dev.daji.designkit.ui.*
import java.util.Locale

data class TelemetryPoint(
    val cpu: Float,
    val mem: Float,
    val rxBps: Float,
    val txBps: Float,
)

sealed interface HostTelemetry {
    data object Loading : HostTelemetry
    data class Online(
        val metrics: ServerMetricsDto,
        val history: List<TelemetryPoint> = emptyList(),
        val updatedAtMs: Long = System.currentTimeMillis(),
    ) : HostTelemetry

    data class Offline(
        val error: String,
        val lastMetrics: ServerMetricsDto? = null,
    ) : HostTelemetry
}

fun sortHostsForDisplay(hosts: List<HostDto>, settings: AppSettings): List<HostDto> =
    hosts.sortedWith(
        compareBy<HostDto> { settings.hostKey(it.id) !in settings.favorites }
            .thenBy { settings.recent.indexOf(settings.hostKey(it.id)).let { pos -> if (pos < 0) Int.MAX_VALUE else pos } }
            .thenBy { it.alias.lowercase(Locale.US) },
    )

fun formatUptime(sec: Double): String {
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

fun formatKb(kb: Long): String {
    val mb = kb / 1024.0
    val gb = mb / 1024.0
    val tb = gb / 1024.0
    return when {
        tb >= 1.0 -> String.format(Locale.US, "%.2fT", tb)
        gb >= 100.0 -> String.format(Locale.US, "%.0fG", gb)
        gb >= 1.0 -> String.format(Locale.US, "%.1fG", gb)
        mb >= 1.0 -> String.format(Locale.US, "%.0fM", mb)
        else -> "${kb}K"
    }
}

fun formatBytes(bytes: Long): String {
    val v = bytes.coerceAtLeast(0L).toDouble()
    return when {
        v >= 1024.0 * 1024.0 * 1024.0 * 1024.0 -> String.format(Locale.US, "%.2f TB", v / (1024.0 * 1024.0 * 1024.0 * 1024.0))
        v >= 1024.0 * 1024.0 * 1024.0 -> String.format(Locale.US, "%.2f GB", v / (1024.0 * 1024.0 * 1024.0))
        v >= 1024.0 * 1024.0 -> String.format(Locale.US, "%.1f MB", v / (1024.0 * 1024.0))
        v >= 1024.0 -> String.format(Locale.US, "%.1f KB", v / 1024.0)
        else -> "$bytes B"
    }
}

fun formatRate(bps: Double): String {
    val v = bps.coerceAtLeast(0.0)
    return when {
        v >= 1024.0 * 1024.0 * 1024.0 -> String.format(Locale.US, "%.2f GB/s", v / (1024.0 * 1024.0 * 1024.0))
        v >= 1024.0 * 1024.0 -> String.format(Locale.US, "%.1f MB/s", v / (1024.0 * 1024.0))
        v >= 1024.0 -> String.format(Locale.US, "%.1f KB/s", v / 1024.0)
        else -> String.format(Locale.US, "%.0f B/s", v)
    }
}

@Composable
fun metricBarColor(percent: Double, colors: DkColors): Color = when {
    percent >= 85.0 -> colors.error
    percent >= 65.0 -> Color(0xFFF59E0B)
    else -> colors.primary
}

@Composable
fun SparklineChart(
    values: List<Float>,
    lineColor: Color,
    modifier: Modifier = Modifier,
    maxValue: Float? = null,
    secondaryValues: List<Float>? = null,
    secondaryColor: Color = Color.Unspecified,
    strokeWidth: Dp = 1.8.dp,
    fillArea: Boolean = true,
) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        if (w <= 2f || h <= 2f) return@Canvas

        fun drawSeries(series: List<Float>, color: Color, fill: Boolean, ceiling: Float) {
            if (series.isEmpty()) return
            val pts = if (series.size == 1) listOf(series[0], series[0]) else series
            val stepX = w / (pts.size - 1).coerceAtLeast(1)
            val strokePath = Path()
            val fillPath = Path()
            pts.forEachIndexed { idx, raw ->
                val clamped = (raw / ceiling).coerceIn(0f, 1f)
                val x = idx * stepX
                val y = h - clamped * (h - 4f) - 2f
                if (idx == 0) {
                    strokePath.moveTo(x, y)
                    fillPath.moveTo(x, h)
                    fillPath.lineTo(x, y)
                } else {
                    val prevX = (idx - 1) * stepX
                    val prevY = h - ((pts[idx - 1] / ceiling).coerceIn(0f, 1f)) * (h - 4f) - 2f
                    val midX = (prevX + x) / 2f
                    strokePath.cubicTo(midX, prevY, midX, y, x, y)
                    fillPath.cubicTo(midX, prevY, midX, y, x, y)
                }
            }
            if (fill) {
                fillPath.lineTo(w, h)
                fillPath.close()
                drawPath(
                    path = fillPath,
                    brush = Brush.verticalGradient(
                        colors = listOf(color.copy(alpha = 0.28f), color.copy(alpha = 0.02f)),
                        startY = 0f,
                        endY = h,
                    ),
                )
            }
            drawPath(
                path = strokePath,
                color = color,
                style = Stroke(width = strokeWidth.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
            )
            // Highlight latest sample dot
            val lastY = h - (pts.last() / ceiling).coerceIn(0f, 1f) * (h - 4f) - 2f
            drawCircle(color = color, radius = strokeWidth.toPx() * 1.45f, center = Offset(w, lastY))
        }

        val combinedMax = maxValue ?: run {
            val m1 = values.maxOrNull() ?: 1f
            val m2 = secondaryValues?.maxOrNull() ?: 0f
            maxOf(m1, m2, 1f) * 1.15f
        }
        if (secondaryValues != null && secondaryColor != Color.Unspecified) {
            drawSeries(secondaryValues, secondaryColor, fill = false, ceiling = combinedMax)
        }
        drawSeries(values, lineColor, fill = fillArea, ceiling = combinedMax)
    }
}

@Composable
fun HostsOverviewCard(
    totalCount: Int,
    onlineCount: Int,
    avgCpu: Double?,
    avgMem: Double?,
    activeSessionCount: Int,
    refreshSec: Int,
    keepAliveActive: Boolean,
    onJumpTerminal: () -> Unit,
) {
    val colors = dkColors()
    DkCard(
        containerColor = colors.surfaceContainer,
        contentPadding = PaddingValues(horizontal = DkSpacing.lg, vertical = DkSpacing.md),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(DkSpacing.sm),
        ) {
            OverviewStatPill(
                label = "在线节点",
                value = "$onlineCount/$totalCount",
                accent = if (onlineCount > 0) colors.positive else colors.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            OverviewStatPill(
                label = "平均 CPU",
                value = avgCpu?.let { String.format(Locale.US, "%.0f%%", it) } ?: "--",
                accent = avgCpu?.let { metricBarColor(it, colors) } ?: colors.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            OverviewStatPill(
                label = "平均内存",
                value = avgMem?.let { String.format(Locale.US, "%.0f%%", it) } ?: "--",
                accent = avgMem?.let { metricBarColor(it, colors) } ?: colors.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
        }
        Spacer(Modifier.height(DkSpacing.sm))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Box(
                    Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(if (keepAliveActive) colors.positive else colors.primary),
                )
                DkText(
                    text = if (keepAliveActive) "每 ${refreshSec}s 独立刷新 · 后台保活中" else "每 ${refreshSec}s 独立刷新",
                    style = DkTextStyle.Caption,
                    color = colors.onSurfaceVariant,
                    maxLines = 1,
                )
            }
            if (activeSessionCount > 0) {
                Row(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(colors.primaryContainer)
                        .clickable(onClick = onJumpTerminal)
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    DkIcon(CcSshIcons.terminal, modifier = Modifier.size(13.dp), tint = colors.onPrimaryContainer)
                    DkText(
                        text = "${activeSessionCount} 活跃会话 →",
                        style = DkTextStyle.Caption,
                        color = colors.onPrimaryContainer,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@Composable
private fun OverviewStatPill(
    label: String,
    value: String,
    accent: Color,
    modifier: Modifier = Modifier,
) {
    val colors = dkColors()
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(DkRadius.sm))
            .background(colors.surfaceContainerHigh.copy(alpha = 0.6f))
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        DkText(label, style = DkTextStyle.Caption, color = colors.onSurfaceVariant, maxLines = 1)
        DkText(value, style = DkTextStyle.Subtitle, color = accent, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

@Composable
private fun CompactMetricBlock(
    label: String,
    valueText: String,
    subText: String,
    percent: Double,
    sparkValues: List<Float> = emptyList(),
    modifier: Modifier = Modifier,
) {
    val colors = dkColors()
    val barColor = metricBarColor(percent, colors)
    val fraction = (percent / 100.0).toFloat().coerceIn(0f, 1f)
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(DkRadius.sm))
            .background(colors.surfaceContainerHigh.copy(alpha = 0.58f))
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
                overflow = TextOverflow.Ellipsis,
            )
            DkText(
                text = valueText,
                style = DkTextStyle.Label,
                color = colors.onSurface,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
            )
        }
        if (sparkValues.size >= 2) {
            SparklineChart(
                values = sparkValues,
                lineColor = barColor,
                maxValue = 100f,
                strokeWidth = 1.6.dp,
                modifier = Modifier.fillMaxWidth().height(20.dp),
            )
        } else {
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
    rxHistory: List<Float>,
    txHistory: List<Float>,
    modifier: Modifier = Modifier,
) {
    val colors = dkColors()
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(DkRadius.sm))
            .background(colors.surfaceContainerHigh.copy(alpha = 0.58f))
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            DkText(
                text = "网络吞吐",
                style = DkTextStyle.Caption,
                color = colors.onSurfaceVariant,
                modifier = Modifier.weight(1f),
                maxLines = 1,
            )
            if (rxHistory.size >= 2) {
                SparklineChart(
                    values = rxHistory,
                    lineColor = colors.positive,
                    secondaryValues = txHistory,
                    secondaryColor = colors.primary,
                    strokeWidth = 1.4.dp,
                    fillArea = false,
                    modifier = Modifier.width(42.dp).height(14.dp),
                )
            }
        }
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
    icon: ImageVector,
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
            .padding(horizontal = 10.dp, vertical = 9.dp),
        horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally),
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
    onOpenDetail: () -> Unit,
    onOpenTerminal: () -> Unit,
    onOpenFiles: () -> Unit,
    onOpenSnippets: () -> Unit,
    onRetryTelemetry: () -> Unit,
) {
    val colors = dkColors()
    val dotColor = when (telemetry) {
        is HostTelemetry.Online -> colors.positive
        is HostTelemetry.Offline -> colors.error
        HostTelemetry.Loading, null -> Color(0xFFF59E0B)
    }

    // Tapping the card itself opens the full-screen Host Detail view!
    DkCard(
        press = DkCardPress.Sink,
        onClick = onOpenDetail,
        contentPadding = PaddingValues(DkSpacing.lg),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier
                    .size(10.dp)
                    .clip(CircleShape)
                    .background(dotColor),
            )
            Spacer(Modifier.width(9.dp))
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
                    val lat = (telemetry as? HostTelemetry.Online)?.metrics?.latencyMs ?: 0L
                    if (lat > 0L) {
                        DkStatusTag(text = "${lat}ms", color = colors.onSurfaceVariant)
                    }
                }
                val osHint = (telemetry as? HostTelemetry.Online)?.metrics?.let { m ->
                    val up = if (m.uptimeSec > 0) "运行 ${formatUptime(m.uptimeSec)}" else ""
                    val osShort = m.os.take(26)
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

        when (telemetry) {
            is HostTelemetry.Online -> {
                val m = telemetry.metrics
                val hist = telemetry.history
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
                        sparkValues = hist.map { it.cpu },
                        modifier = Modifier.weight(1f),
                    )
                    CompactMetricBlock(
                        label = "内存",
                        valueText = String.format(Locale.US, "%.1f%%", m.memPercent),
                        subText = "${formatKb(m.memUsedKb)} / ${formatKb(m.memTotalKb)}",
                        percent = m.memPercent,
                        sparkValues = hist.map { it.mem },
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
                        rxHistory = hist.map { it.rxBps },
                        txHistory = hist.map { it.txBps },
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
                        text = "正在获取实时状态 · ${host.username}@${host.address}:${host.port}",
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

        // Clean deduplicated quick actions: Terminal / Files / Snippets (card tap opens Host Detail!)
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
                label = "片段",
                icon = CcSshIcons.snippet,
                onClick = onOpenSnippets,
                modifier = Modifier.weight(1f),
            )
        }
    }
}
