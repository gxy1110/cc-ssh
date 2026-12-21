package com.ccssh.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.ccssh.android.core.HostDto
import com.ccssh.android.core.SessionDto
import com.ccssh.android.data.AppSettings
import dev.daji.designkit.core.theme.DkUiMode
import dev.daji.designkit.ui.*

@Composable
fun WorkspaceHome(
    files: Boolean, hosts: List<HostDto>, sessions: List<SessionDto>, settings: AppSettings,
    opening: String?, onHosts: () -> Unit, onHost: (HostDto) -> Unit, onResume: (String) -> Unit,
) {
    val colors = dkColors()
    val material = settings.style == DkUiMode.Material
    val title = if (files) "远程文件" else "SSH 终端"
    val icon = if (files) CcSshIcons.files else CcSshIcons.terminal
    val live = sessions.filter { it.ownerType == "human" && !it.closed }
    val ordered = hosts.sortedWith(compareBy<HostDto> { settings.hostKey(it.id) !in settings.favorites }
        .thenBy { settings.recent.indexOf(settings.hostKey(it.id)).let { pos -> if (pos < 0) Int.MAX_VALUE else pos } })
    DkScreen(title = title, actions = {
        DkIconButton(imageVector = CcSshIcons.hosts, contentDescription = "管理主机", onClick = onHosts)
    }) {
        DkCard(containerColor = if (material) colors.secondaryContainer else colors.surfaceContainer,
            cornerRadius = if (material) 30.dp else 16.dp) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Box(Modifier.size(if (material) 58.dp else 46.dp)
                    .background(if (material) colors.primary else colors.primary.copy(alpha = .11f),
                        RoundedCornerShape(if (material) 23.dp else 13.dp)), contentAlignment = Alignment.Center) {
                    DkIcon(icon, modifier = Modifier.size(27.dp), tint = if (material) colors.onPrimary else colors.primary)
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    val text = if (material) colors.onSecondaryContainer else colors.onSurface
                    DkText(if (files) "浏览服务器文件" else "新建 SSH 会话", style = DkTextStyle.Title, color = text)
                    DkText(when {
                        hosts.isEmpty() -> "先添加一台 SSH 主机。"
                        files -> "选择主机即可使用 SFTP，无需打开终端。"
                        else -> "选择主机连接，或继续已有会话。"
                    }, style = DkTextStyle.Caption, color = text.copy(alpha = .8f))
                }
            }
            if (hosts.isEmpty()) {
                Spacer(Modifier.height(16.dp))
                DkButton(text = "前往主机列表", modifier = Modifier.fillMaxWidth(), onClick = onHosts)
            }
        }
        if (!files && live.isNotEmpty()) DkSection(title = "继续会话") {
            live.forEachIndexed { i, session ->
                DkGroupItem(index = i, count = live.size) {
                    DkRow(title = session.hostAlias, summary = "会话 " + session.id.takeLast(6),
                        leadingIcon = icon, trailing = { DkStatusTag("在线", color = colors.positive) },
                        onClick = { onResume(session.id) })
                }
            }
        }
        if (ordered.isNotEmpty()) DkSection(title = if (files) "选择文件服务器" else "快速连接") {
            ordered.forEachIndexed { i, host ->
                DkGroupItem(index = i, count = ordered.size) {
                    DkRow(title = if (opening == host.id) "连接中…" else host.alias,
                        summary = host.username + "@" + host.address + ":" + host.port,
                        leadingIcon = icon, onClick = { if (opening == null) onHost(host) })
                }
            }
        }
    }
}
