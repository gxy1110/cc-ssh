package com.ccssh.android.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.ccssh.android.core.HostDto
import com.ccssh.android.core.SessionDto
import com.ccssh.android.data.AppSettings
import dev.daji.designkit.ui.*

@Composable
fun WorkspaceHome(
    hosts: List<HostDto>,
    sessions: List<SessionDto>,
    settings: AppSettings,
    opening: String?,
    hasActiveTerminal: Boolean,
    keepAliveActive: Boolean,
    listState: LazyListState = rememberLazyListState(),
    chromeState: DkChromeState?,
    onHosts: () -> Unit,
    onOpenSnippets: () -> Unit,
    onHost: (HostDto) -> Unit,
    onResume: (String) -> Unit,
    onCloseSession: (String) -> Unit,
    onCloseAllSessions: () -> Unit,
    onReopenTerminal: () -> Unit,
) {
    val colors = dkColors()
    val live = remember(sessions) { sessions.filter { it.ownerType == "human" && !it.closed } }
    val ordered = remember(hosts, settings.favorites, settings.recent) { sortHostsForDisplay(hosts, settings) }

    DkScreen(
        title = "SSH 终端",
        subtitle = buildString {
            append(if (live.isNotEmpty()) "${live.size} 个运行中会话 · 进入终端自动全屏" else "选择服务器启动全屏终端会话")
            if (keepAliveActive) append(" · 后台保活中")
        },
        listState = listState,
        chromeState = chromeState,
        actions = {
            DkIconButton(
                imageVector = CcSshIcons.snippet,
                contentDescription = "命令片段库",
                onClick = onOpenSnippets,
                tint = colors.onBackground,
            )
            DkIconButton(
                imageVector = CcSshIcons.hosts,
                contentDescription = "管理主机",
                onClick = onHosts,
                tint = colors.onBackground,
            )
        },
    ) {
        if (hasActiveTerminal && live.isNotEmpty()) {
            DkCard(containerColor = colors.primaryContainer, press = DkCardPress.Sink, onClick = onReopenTerminal) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    DkIcon(CcSshIcons.terminal, modifier = Modifier.size(28.dp), tint = colors.onPrimaryContainer)
                    Column(Modifier.weight(1f)) {
                        DkText("返回当前终端工作区", style = DkTextStyle.Subtitle, color = colors.onPrimaryContainer)
                        DkText(
                            "${live.size} 个会话后台持续保持连接",
                            style = DkTextStyle.Caption,
                            color = colors.onPrimaryContainer.copy(alpha = 0.82f),
                        )
                    }
                    DkButton(text = "进入", onClick = onReopenTerminal)
                }
            }
        }

        if (live.isNotEmpty()) {
            DkSection(title = "活跃会话 (${live.size})") {
                Column {
                    live.forEachIndexed { i, session ->
                        DkGroupItem(index = i, count = live.size) {
                            DkRow(
                                title = session.hostAlias,
                                summary = "SSH · ${session.id.takeLast(6)}",
                                leadingIcon = CcSshIcons.terminal,
                                trailing = {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        DkStatusTag("在线", color = colors.positive)
                                        DkIconButton(
                                            imageVector = CcSshIcons.close,
                                            contentDescription = "关闭会话",
                                            tint = colors.onSurfaceVariant,
                                            onClick = { onCloseSession(session.id) },
                                        )
                                    }
                                },
                                showArrow = false,
                                onClick = { onResume(session.id) },
                            )
                        }
                    }
                }
                if (live.size > 1) {
                    DkButton(
                        text = "断开全部 ${live.size} 个会话",
                        variant = DkButtonVariant.Tonal,
                        leadingIcon = CcSshIcons.close,
                        onClick = onCloseAllSessions,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }

        if (ordered.isEmpty()) {
            Spacer(Modifier.height(DkSpacing.md))
            DkCard {
                DkEmptyState(
                    title = "暂无 SSH 主机",
                    description = "请先在主机页添加一台服务器，之后可在此快速建立多标签终端。",
                    icon = CcSshIcons.terminal,
                )
                DkButton(text = "前往主机页", modifier = Modifier.fillMaxWidth(), onClick = onHosts)
            }
        } else {
            DkSection(title = "快速新建连接") {
                Column {
                    ordered.forEachIndexed { i, host ->
                        DkGroupItem(index = i, count = ordered.size) {
                            DkRow(
                                title = if (opening == host.id) "正在连接 ${host.alias}…" else host.alias,
                                summary = "${host.username}@${host.address}:${host.port}",
                                leadingIcon = CcSshIcons.terminal,
                                onClick = { if (opening == null) onHost(host) },
                            )
                        }
                    }
                }
            }
        }
    }
}
