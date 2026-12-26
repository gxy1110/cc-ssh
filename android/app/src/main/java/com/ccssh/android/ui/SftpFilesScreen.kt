package com.ccssh.android.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.graphics.BitmapFactory
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.ccssh.android.R
import com.ccssh.android.core.CoreClient
import com.ccssh.android.core.HostDto
import com.ccssh.android.core.SftpEntryDto
import com.ccssh.android.data.AppSettings
import dev.daji.designkit.ui.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

private val IMAGE_EXTS = setOf("png", "jpg", "jpeg", "gif", "webp", "bmp", "ico")
private val BINARY_EXTS = setOf(
    "zip", "tar", "gz", "tgz", "bz2", "xz", "7z", "rar",
    "pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx",
    "mp4", "mkv", "avi", "mov", "webm", "mp3", "wav", "flac", "ogg",
    "exe", "dll", "so", "dylib", "bin", "dmg", "iso", "apk", "aab", "aar",
    "woff", "woff2", "ttf", "otf", "db", "sqlite", "sqlite3", "jar", "pyc", "wasm",
)

private fun entryExt(name: String): String = name.substringAfterLast('.', "").lowercase(Locale.US)
private fun SftpEntryDto.isImage(): Boolean = !isDir && entryExt(name) in IMAGE_EXTS
private fun SftpEntryDto.isBinary(): Boolean = !isDir && entryExt(name) in BINARY_EXTS

private fun formatFileSize(bytes: Long): String = when {
    bytes < 1024L -> "$bytes B"
    bytes < 1024L * 1024L -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
    bytes < 1024L * 1024L * 1024L -> String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
    else -> String.format(Locale.US, "%.2f GB", bytes / (1024.0 * 1024.0 * 1024.0))
}

private data class PendingSftpDownload(val hostId: String, val paths: List<String>, val archive: Boolean)

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun SftpFilesScreen(
    client: CoreClient,
    hosts: List<HostDto>,
    selectedHostId: String?,
    isActiveTab: Boolean,
    settings: AppSettings,
    listState: LazyListState = rememberLazyListState(),
    chromeState: DkChromeState?,
    onSelectHost: (String?) -> Unit,
    onChangeSettings: ((AppSettings) -> AppSettings) -> Unit,
    onGoHosts: () -> Unit,
    onMessage: (String) -> Unit,
) {
    val colors = dkColors()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val host = remember(hosts, selectedHostId) { hosts.firstOrNull { it.id == selectedHostId } }
    var curPath by remember(selectedHostId) { mutableStateOf("") }
    var entries by remember(selectedHostId) { mutableStateOf<List<SftpEntryDto>>(emptyList()) }
    var loading by remember(selectedHostId) { mutableStateOf(false) }
    var error by remember(selectedHostId) { mutableStateOf<String?>(null) }
    var searchQuery by remember(selectedHostId) { mutableStateOf("") }
    var showSearch by remember(selectedHostId) { mutableStateOf(false) }

    // Cancel stale directory requests on rapid taps (fixes directory-switch race bug)
    var activeLoadJob by remember(selectedHostId) { mutableStateOf<Job?>(null) }

    // Multi-select is OFF by default; activated only on long-press or explicit toggle.
    var selectMode by remember(selectedHostId) { mutableStateOf(false) }
    var selectedPaths by remember(selectedHostId) { mutableStateOf<Set<String>>(emptySet()) }

    var actionEntry by remember { mutableStateOf<SftpEntryDto?>(null) }
    var showHostPicker by remember { mutableStateOf(false) }
    var showMkdirDialog by remember { mutableStateOf(false) }
    var mkdirName by remember { mutableStateOf("") }
    var renameTarget by remember { mutableStateOf<SftpEntryDto?>(null) }
    var renameDraft by remember { mutableStateOf("") }
    var chmodPaths by remember { mutableStateOf<List<String>?>(null) }
    var chmodDraft by remember { mutableStateOf("0644") }
    var deletePaths by remember { mutableStateOf<List<String>?>(null) }
    var downloadConfirmEntry by remember { mutableStateOf<SftpEntryDto?>(null) }

    var editorPath by remember { mutableStateOf<String?>(null) }
    var previewImagePath by remember { mutableStateOf<String?>(null) }
    var pendingDownload by remember { mutableStateOf<PendingSftpDownload?>(null) }

    val downloadLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream"),
    ) { uri ->
        val task = pendingDownload
        pendingDownload = null
        if (task != null && uri != null) {
            scope.launch {
                try {
                    client.saveDownload(task.hostId, task.paths, task.archive) {
                        context.contentResolver.openOutputStream(uri) ?: error("无法写入目标文件")
                    }
                    Toast.makeText(context, "已保存文件", Toast.LENGTH_SHORT).show()
                } catch (e: Exception) {
                    if (e is CancellationException) throw e
                    onMessage("下载失败：" + (e.message ?: "未知错误"))
                }
            }
        }
    }

    fun startDownload(hostId: String, paths: List<String>, archive: Boolean, suggestedName: String) {
        if (paths.isEmpty() || pendingDownload != null) return
        pendingDownload = PendingSftpDownload(hostId, paths, archive)
        try {
            downloadLauncher.launch(suggestedName)
        } catch (_: android.content.ActivityNotFoundException) {
            pendingDownload = null
            onMessage("找不到系统文件选择器")
        }
    }

    fun loadDir(targetHostId: String, dirPath: String) {
        activeLoadJob?.cancel()
        val job = scope.launch {
            loading = true
            error = null
            try {
                val res = client.sftpList(targetHostId, dirPath)
                curPath = res.path
                entries = res.entries
                selectedPaths = emptySet()
                selectMode = false
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                error = e.message ?: "加载目录失败"
            } finally {
                loading = false
            }
        }
        activeLoadJob = job
    }

    val uploadLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris ->
        val h = host ?: return@rememberLauncherForActivityResult
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        scope.launch {
            loading = true
            try {
                val payload = withContext(Dispatchers.IO) {
                    uris.mapNotNull { uri ->
                        val name = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                            ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
                            ?.takeIf { it.isNotBlank() }
                            ?: uri.lastPathSegment?.substringAfterLast('/')
                            ?: "upload.bin"
                        val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return@mapNotNull null
                        name to bytes
                    }
                }
                if (payload.isNotEmpty()) {
                    val count = client.sftpUpload(h.id, curPath.ifBlank { "." }, payload)
                    onMessage("已上传 $count 个文件")
                    loadDir(h.id, curPath)
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                onMessage("上传失败：" + (e.message ?: "未知错误"))
            } finally {
                loading = false
            }
        }
    }

    LaunchedEffect(selectedHostId) {
        val h = host ?: return@LaunchedEffect
        loadDir(h.id, "")
    }

    BackHandler(enabled = isActiveTab && host != null && (selectMode || showSearch || (curPath.isNotBlank() && curPath != "/"))) {
        when {
            selectMode -> {
                selectMode = false
                selectedPaths = emptySet()
            }
            showSearch -> {
                showSearch = false
                searchQuery = ""
            }
            host != null && curPath.isNotBlank() && curPath != "/" -> {
                val parent = curPath.trimEnd('/').substringBeforeLast('/', "").ifBlank { "/" }
                loadDir(host.id, parent)
            }
        }
    }

    fun openEntry(h: HostDto, entry: SftpEntryDto) {
        when {
            entry.isDir -> loadDir(h.id, entry.path)
            entry.isImage() -> previewImagePath = entry.path
            entry.isBinary() -> downloadConfirmEntry = entry
            else -> editorPath = entry.path
        }
    }

    val orderedHosts = remember(hosts, settings.favorites, settings.recent) {
        sortHostsForDisplay(hosts, settings)
    }

    val displayedEntries = remember(entries, settings.sftpShowHidden, settings.sftpSortBy, searchQuery) {
        val q = searchQuery.trim().lowercase(Locale.US)
        entries
            .asSequence()
            .filter { settings.sftpShowHidden || !it.name.startsWith(".") }
            .filter { q.isEmpty() || it.name.lowercase(Locale.US).contains(q) }
            .sortedWith(
                compareByDescending<SftpEntryDto> { it.isDir }.let { base ->
                    when (settings.sftpSortBy) {
                        "size" -> base.thenByDescending { it.size }.thenBy { it.name.lowercase(Locale.US) }
                        "time" -> base.thenByDescending { it.modTime }.thenBy { it.name.lowercase(Locale.US) }
                        else -> base.thenBy { it.name.lowercase(Locale.US) }
                    }
                },
            )
            .toList()
    }

    if (host == null) {
        DkScreen(
            title = "远程文件",
            subtitle = "选择服务器直接管理 SFTP 文件",
            listState = listState,
            chromeState = chromeState,
            actions = {
                DkIconButton(
                    imageVector = CcSshIcons.hosts,
                    contentDescription = "管理主机",
                    onClick = onGoHosts,
                    tint = colors.onBackground,
                )
            },
        ) {
            if (orderedHosts.isEmpty()) {
                DkCard {
                    DkEmptyState(
                        title = "暂无可用主机",
                        description = "先在主机页添加 SSH 服务器，即可直接浏览和编辑远程文件。",
                        icon = CcSshIcons.files,
                    )
                    DkButton(
                        text = "前往主机页",
                        modifier = Modifier.fillMaxWidth(),
                        onClick = onGoHosts,
                    )
                }
            } else {
                DkSection(title = "选择文件服务器") {
                    Column {
                        orderedHosts.forEachIndexed { i, h ->
                            DkGroupItem(index = i, count = orderedHosts.size) {
                                DkRow(
                                    title = h.alias,
                                    summary = "${h.username}@${h.address}:${h.port}",
                                    leadingIcon = CcSshIcons.files,
                                    onClick = { onSelectHost(h.id) },
                                )
                            }
                        }
                    }
                }
            }
        }
        return
    }

    val sortLabel = when (settings.sftpSortBy) {
        "size" -> "按大小"
        "time" -> "按时间"
        else -> "按名称"
    }

    DkScreen(
        title = host.alias,
        subtitle = "${curPath.ifBlank { "SFTP 远程文件" }} · ${displayedEntries.size} 项",
        listState = listState,
        chromeState = chromeState,
        actions = {
            DkIconButton(
                imageVector = CcSshIcons.search,
                contentDescription = "筛选文件",
                onClick = {
                    showSearch = !showSearch
                    if (!showSearch) searchQuery = ""
                },
                tint = if (showSearch) colors.primary else colors.onBackground,
            )
            DkIconButton(
                imageVector = CcSshIcons.hosts,
                contentDescription = "切换服务器",
                onClick = { showHostPicker = true },
                tint = colors.onBackground,
            )
            DkIconButton(
                imageVector = CcSshIcons.selectMode,
                contentDescription = if (selectMode) "退出多选" else "多选",
                onClick = {
                    selectMode = !selectMode
                    if (!selectMode) selectedPaths = emptySet()
                },
                tint = if (selectMode) colors.primary else colors.onBackground,
            )
            DkIconButton(
                imageVector = CcSshIcons.refresh,
                contentDescription = "刷新目录",
                onClick = { loadDir(host.id, curPath) },
                tint = colors.onBackground,
            )
        },
        lazyContent = {
            item(key = "toolbar") {
                DkCard(contentPadding = PaddingValues(DkSpacing.md)) {
                    val segments = remember(curPath) {
                        val clean = curPath.trimEnd('/')
                        if (clean.isEmpty() || clean == "/") listOf("/" to "/")
                        else {
                            val parts = clean.split('/').filter { it.isNotEmpty() }
                            buildList {
                                add("/" to "/")
                                var acc = ""
                                parts.forEach { seg ->
                                    acc += "/$seg"
                                    add(seg to acc)
                                }
                            }
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(
                            modifier = Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            segments.forEachIndexed { idx, (label, path) ->
                                val isLast = idx == segments.lastIndex
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(DkRadius.sm))
                                        .background(if (isLast) colors.primaryContainer else colors.surfaceContainerHigh)
                                        .clickable { loadDir(host.id, path) }
                                        .padding(horizontal = 10.dp, vertical = 6.dp),
                                ) {
                                    DkText(
                                        text = label,
                                        style = DkTextStyle.Caption,
                                        color = if (isLast) colors.onPrimaryContainer else colors.onSurface,
                                        maxLines = 1,
                                    )
                                }
                                if (!isLast) {
                                    DkText("/", style = DkTextStyle.Caption, color = colors.onSurfaceVariant)
                                }
                            }
                        }
                        if (curPath.isNotBlank()) {
                            DkIconButton(
                                imageVector = CcSshIcons.copy,
                                contentDescription = "复制当前路径",
                                tint = colors.onSurfaceVariant,
                                onClick = {
                                    val cm = context.getSystemService(ClipboardManager::class.java)
                                    cm?.setPrimaryClip(ClipData.newPlainText("sftp-path", curPath))
                                    onMessage("已复制路径：$curPath")
                                },
                            )
                        }
                    }

                    Spacer(Modifier.height(DkSpacing.sm))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(DkSpacing.xs),
                    ) {
                        SftpToolChip(
                            label = "上级",
                            icon = CcSshIcons.arrowUp,
                            enabled = curPath.isNotBlank() && curPath != "/",
                            onClick = {
                                val parent = curPath.trimEnd('/').substringBeforeLast('/', "").ifBlank { "/" }
                                loadDir(host.id, parent)
                            },
                            modifier = Modifier.weight(1f),
                        )
                        SftpToolChip(
                            label = "新建",
                            icon = CcSshIcons.folderAdd,
                            onClick = { mkdirName = ""; showMkdirDialog = true },
                            modifier = Modifier.weight(1f),
                        )
                        SftpToolChip(
                            label = "上传",
                            icon = CcSshIcons.upload,
                            highlighted = true,
                            onClick = {
                                try {
                                    uploadLauncher.launch(arrayOf("*/*"))
                                } catch (_: android.content.ActivityNotFoundException) {
                                    onMessage("找不到系统文件选择器")
                                }
                            },
                            modifier = Modifier.weight(1f),
                        )
                    }

                    Spacer(Modifier.height(DkSpacing.xs))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(DkSpacing.xs),
                    ) {
                        SftpToolChip(
                            label = sortLabel,
                            icon = CcSshIcons.sort,
                            onClick = {
                                val next = when (settings.sftpSortBy) {
                                    "name" -> "size"
                                    "size" -> "time"
                                    else -> "name"
                                }
                                onChangeSettings { it.copy(sftpSortBy = next) }
                            },
                            modifier = Modifier.weight(1f),
                        )
                        SftpToolChip(
                            label = if (settings.sftpShowHidden) "隐藏文件：开" else "隐藏文件：关",
                            icon = CcSshIcons.eye,
                            highlighted = !settings.sftpShowHidden,
                            onClick = {
                                onChangeSettings { it.copy(sftpShowHidden = !it.sftpShowHidden) }
                            },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }

            if (showSearch) {
                item(key = "search") {
                    Spacer(Modifier.height(DkSpacing.sm))
                    DkSearchBar(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        placeholder = "筛选当前目录文件名…",
                        clearContentDescription = stringResource(R.string.clear),
                    )
                }
            }

            if (selectMode) {
                item(key = "bulk") {
                    Spacer(Modifier.height(DkSpacing.sm))
                    DkCard(containerColor = colors.secondaryContainer, contentPadding = PaddingValues(DkSpacing.md)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            DkText(
                                text = "已选 ${selectedPaths.size} 项",
                                style = DkTextStyle.Subtitle,
                                color = colors.onSecondaryContainer,
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                DkButton(
                                    text = if (selectedPaths.size == displayedEntries.size && displayedEntries.isNotEmpty()) "取消全选" else "全选",
                                    variant = DkButtonVariant.Text,
                                    onClick = {
                                        selectedPaths = if (selectedPaths.size == displayedEntries.size) emptySet()
                                        else displayedEntries.map { it.path }.toSet()
                                    },
                                )
                                DkButton(
                                    text = "完成",
                                    variant = DkButtonVariant.Text,
                                    onClick = {
                                        selectMode = false
                                        selectedPaths = emptySet()
                                    },
                                )
                            }
                        }
                        if (selectedPaths.isNotEmpty()) {
                            Spacer(Modifier.height(DkSpacing.xs))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(DkSpacing.sm),
                            ) {
                                val pickedEntries = displayedEntries.filter { it.path in selectedPaths }
                                DkButton(
                                    text = if (pickedEntries.size == 1 && !pickedEntries[0].isDir) "下载" else "打包ZIP",
                                    variant = DkButtonVariant.Primary,
                                    onClick = {
                                        val singleFile = pickedEntries.size == 1 && !pickedEntries[0].isDir
                                        startDownload(
                                            host.id,
                                            pickedEntries.map { it.path },
                                            archive = !singleFile,
                                            suggestedName = if (singleFile) pickedEntries[0].name else "${host.alias}-files.zip",
                                        )
                                    },
                                    modifier = Modifier.weight(1f),
                                )
                                DkButton(
                                    text = "改权限",
                                    variant = DkButtonVariant.Tonal,
                                    onClick = {
                                        chmodDraft = "0644"
                                        chmodPaths = selectedPaths.toList()
                                    },
                                    modifier = Modifier.weight(1f),
                                )
                                DkButton(
                                    text = "删除",
                                    variant = DkButtonVariant.Tonal,
                                    onClick = { deletePaths = selectedPaths.toList() },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                    }
                }
            }

            if (!error.isNullOrBlank()) {
                item(key = "error") {
                    Spacer(Modifier.height(DkSpacing.sm))
                    DkWarningCard(message = error.orEmpty())
                }
            }

            item(key = "gap") { Spacer(Modifier.height(DkSpacing.md)) }

            if (loading && displayedEntries.isEmpty()) {
                item(key = "loading") { DkCard { DkLoadingIndicator(label = "正在读取远程目录…") } }
            } else if (displayedEntries.isEmpty()) {
                item(key = "empty") {
                    DkCard {
                        DkEmptyState(
                            title = if (searchQuery.isNotBlank()) "未找到匹配项" else "空目录",
                            description = if (searchQuery.isNotBlank()) "可清空筛选关键词或开启隐藏文件显示。" else "此目录暂无文件，可点击上方按钮上传文件或新建文件夹。",
                            icon = CcSshIcons.files,
                        )
                    }
                }
            } else {
                itemsIndexed(displayedEntries, key = { _, e -> e.path }) { idx, entry ->
                    val checked = entry.path in selectedPaths
                    DkGroupItem(index = idx, count = displayedEntries.size) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(if (checked) colors.primaryContainer.copy(alpha = 0.35f) else Color.Transparent)
                                .combinedClickable(
                                    onClick = {
                                        if (selectMode) {
                                            selectedPaths = if (checked) selectedPaths - entry.path else selectedPaths + entry.path
                                        } else {
                                            openEntry(host, entry)
                                        }
                                    },
                                    onLongClick = {
                                        selectMode = true
                                        selectedPaths = selectedPaths + entry.path
                                    },
                                )
                                .padding(horizontal = DkSpacing.lg, vertical = DkSpacing.md),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (selectMode) {
                                DkCheckbox(
                                    checked = checked,
                                    onCheckedChange = { next ->
                                        selectedPaths = if (next) selectedPaths + entry.path else selectedPaths - entry.path
                                    },
                                    label = entry.name,
                                )
                                Spacer(Modifier.width(4.dp))
                            }
                            val entryIcon = when {
                                entry.isDir -> CcSshIcons.files
                                entry.isImage() -> CcSshIcons.image
                                else -> CcSshIcons.fileDoc
                            }
                            val entryTint = when {
                                entry.isDir -> Color(0xFFF59E0B)
                                entry.isImage() -> colors.positive
                                else -> colors.primary
                            }
                            DkIcon(imageVector = entryIcon, tint = entryTint, modifier = Modifier.size(22.dp))
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                DkText(
                                    text = entry.name + if (entry.isSymlink) " →" else "",
                                    style = DkTextStyle.Body,
                                    color = colors.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                DkText(
                                    text = buildString {
                                        append(if (entry.isDir) "文件夹" else formatFileSize(entry.size))
                                        if (entry.permOctal.isNotBlank()) append("  ·  ${entry.permOctal}")
                                    },
                                    style = DkTextStyle.Caption,
                                    color = colors.onSurfaceVariant,
                                    maxLines = 1,
                                )
                            }
                            if (!selectMode) {
                                DkIconButton(
                                    imageVector = CcSshIcons.more,
                                    contentDescription = "更多操作 ${entry.name}",
                                    tint = colors.onSurfaceVariant,
                                    onClick = { actionEntry = entry },
                                )
                            }
                        }
                    }
                }
            }
        },
    )

    DkBottomSheet(
        visible = showHostPicker,
        onDismiss = { showHostPicker = false },
        title = "切换文件服务器",
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(DkSpacing.xs)) {
            orderedHosts.forEach { h ->
                DkRow(
                    title = h.alias,
                    summary = "${h.username}@${h.address}:${h.port}",
                    leadingIcon = CcSshIcons.files,
                    trailing = if (h.id == host.id) ({ DkIcon(CcSshIcons.check, tint = colors.primary) }) else null,
                    showArrow = false,
                    onClick = {
                        showHostPicker = false
                        if (h.id != host.id) onSelectHost(h.id)
                    },
                )
            }
        }
    }

    DkBottomSheet(
        visible = actionEntry != null,
        onDismiss = { actionEntry = null },
        title = actionEntry?.name.orEmpty(),
    ) {
        val target = actionEntry ?: return@DkBottomSheet
        Column(verticalArrangement = Arrangement.spacedBy(DkSpacing.xs)) {
            if (target.isDir) {
                DkRow(title = "打开目录", leadingIcon = CcSshIcons.files, onClick = {
                    actionEntry = null; loadDir(host.id, target.path)
                })
                DkRow(title = "打包下载 (.zip)", leadingIcon = CcSshIcons.download, onClick = {
                    actionEntry = null; startDownload(host.id, listOf(target.path), true, "${target.name}.zip")
                })
            } else {
                if (target.isImage()) {
                    DkRow(title = "预览图片", leadingIcon = CcSshIcons.image, onClick = {
                        actionEntry = null; previewImagePath = target.path
                    })
                } else {
                    DkRow(title = "在线编辑", leadingIcon = CcSshIcons.edit, onClick = {
                        actionEntry = null; editorPath = target.path
                    })
                }
                DkRow(title = "下载到本地", leadingIcon = CcSshIcons.download, onClick = {
                    actionEntry = null; startDownload(host.id, listOf(target.path), false, target.name)
                })
            }
            DkRow(title = "复制完整路径", leadingIcon = CcSshIcons.copy, onClick = {
                actionEntry = null
                val cm = context.getSystemService(ClipboardManager::class.java)
                cm?.setPrimaryClip(ClipData.newPlainText("sftp-path", target.path))
                onMessage("已复制 ${target.path}")
            })
            DkRow(title = "重命名", leadingIcon = CcSshIcons.edit, onClick = {
                actionEntry = null; renameDraft = target.name; renameTarget = target
            })
            DkRow(title = "修改权限 (${target.permOctal})", leadingIcon = CcSshIcons.lock, onClick = {
                actionEntry = null; chmodDraft = target.permOctal.ifBlank { "0644" }; chmodPaths = listOf(target.path)
            })
            DkRow(title = "删除", leadingIcon = CcSshIcons.delete, onClick = {
                actionEntry = null; deletePaths = listOf(target.path)
            })
        }
    }

    DkBottomSheet(
        visible = showMkdirDialog,
        onDismiss = { showMkdirDialog = false },
        title = "新建文件夹",
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(DkSpacing.md)) {
            DkTextField(value = mkdirName, onValueChange = { mkdirName = it }, placeholder = "输入新目录名")
            DkButton(
                text = "创建",
                enabled = mkdirName.isNotBlank(),
                modifier = Modifier.fillMaxWidth(),
                onClick = {
                    val name = mkdirName.trim()
                    val full = if (curPath == "/" || curPath.isBlank()) "/$name" else "${curPath.trimEnd('/')}/$name"
                    showMkdirDialog = false
                    scope.launch {
                        runCatching { client.sftpMkdir(host.id, full) }
                            .onSuccess { loadDir(host.id, curPath) }
                            .onFailure { onMessage("创建失败：" + it.message) }
                    }
                },
            )
        }
    }

    DkBottomSheet(
        visible = renameTarget != null,
        onDismiss = { renameTarget = null },
        title = "重命名",
    ) {
        val t = renameTarget ?: return@DkBottomSheet
        Column(verticalArrangement = Arrangement.spacedBy(DkSpacing.md)) {
            DkTextField(value = renameDraft, onValueChange = { renameDraft = it }, placeholder = "新名称")
            DkButton(
                text = "保存",
                enabled = renameDraft.isNotBlank() && renameDraft.trim() != t.name,
                modifier = Modifier.fillMaxWidth(),
                onClick = {
                    val base = if (curPath == "/") "" else curPath.trimEnd('/')
                    val next = "$base/${renameDraft.trim()}"
                    renameTarget = null
                    scope.launch {
                        runCatching { client.sftpRename(host.id, t.path, next) }
                            .onSuccess { loadDir(host.id, curPath) }
                            .onFailure { onMessage("重命名失败：" + it.message) }
                    }
                },
            )
        }
    }

    DkBottomSheet(
        visible = chmodPaths != null,
        onDismiss = { chmodPaths = null },
        title = "修改权限 (八进制)",
    ) {
        val paths = chmodPaths ?: return@DkBottomSheet
        Column(verticalArrangement = Arrangement.spacedBy(DkSpacing.md)) {
            DkTextField(value = chmodDraft, onValueChange = { chmodDraft = it.filter { c -> c in '0'..'7' }.take(4) }, placeholder = "0644 或 0755")
            DkButton(
                text = "应用到 ${paths.size} 项",
                enabled = chmodDraft.length >= 3,
                modifier = Modifier.fillMaxWidth(),
                onClick = {
                    val m = chmodDraft
                    chmodPaths = null
                    scope.launch {
                        runCatching {
                            if (paths.size == 1) client.sftpChmod(host.id, paths[0], m)
                            else client.sftpBatchChmod(host.id, paths, m)
                        }.onSuccess { loadDir(host.id, curPath) }
                            .onFailure { onMessage("修改权限失败：" + it.message) }
                    }
                },
            )
        }
    }

    DkDialog(
        visible = deletePaths != null,
        title = "确认删除",
        message = "永久删除所选 ${deletePaths?.size ?: 0} 项？（目录将递归删除，无法恢复）",
        confirmLabel = "删除",
        dismissLabel = "取消",
        onConfirm = {
            val targets = deletePaths.orEmpty()
            deletePaths = null
            scope.launch {
                runCatching {
                    if (targets.size == 1) client.sftpRemove(host.id, targets[0])
                    else client.sftpBatchRemove(host.id, targets)
                }.onSuccess { loadDir(host.id, curPath) }
                    .onFailure { onMessage("删除失败：" + it.message) }
            }
        },
        onDismiss = { deletePaths = null },
    )

    DkDialog(
        visible = downloadConfirmEntry != null,
        title = "下载文件",
        message = "\"${downloadConfirmEntry?.name.orEmpty()}\" 为二进制文件，是否下载到本地？",
        confirmLabel = "下载",
        dismissLabel = "取消",
        onConfirm = {
            val e = downloadConfirmEntry
            downloadConfirmEntry = null
            if (e != null) startDownload(host.id, listOf(e.path), false, e.name)
        },
        onDismiss = { downloadConfirmEntry = null },
    )

    editorPath?.let { path ->
        NativeTextEditorDialog(
            client = client,
            hostId = host.id,
            filePath = path,
            onDismiss = { editorPath = null },
            onSaved = { onMessage("已保存 ${path.substringAfterLast('/')}") },
        )
    }

    previewImagePath?.let { path ->
        NativeImagePreviewDialog(
            client = client,
            hostId = host.id,
            filePath = path,
            onDownload = { startDownload(host.id, listOf(path), false, path.substringAfterLast('/')) },
            onDismiss = { previewImagePath = null },
        )
    }
}

@Composable
private fun SftpToolChip(
    label: String,
    icon: ImageVector,
    highlighted: Boolean = false,
    enabled: Boolean = true,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = dkColors()
    val bg = when {
        !enabled -> colors.surfaceContainerHigh.copy(alpha = 0.45f)
        highlighted -> colors.primaryContainer
        else -> colors.surfaceContainerHigh
    }
    val fg = when {
        !enabled -> colors.onSurfaceVariant.copy(alpha = 0.45f)
        highlighted -> colors.onPrimaryContainer
        else -> colors.onSurface
    }
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(DkRadius.sm))
            .background(bg)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        DkIcon(imageVector = icon, modifier = Modifier.size(15.dp), tint = fg)
        DkText(text = label, style = DkTextStyle.Caption, color = fg, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun NativeTextEditorDialog(
    client: CoreClient,
    hostId: String,
    filePath: String,
    onDismiss: () -> Unit,
    onSaved: () -> Unit,
) {
    val colors = dkColors()
    val scope = rememberCoroutineScope()
    var content by remember(filePath) { mutableStateOf("") }
    var original by remember(filePath) { mutableStateOf("") }
    var truncated by remember(filePath) { mutableStateOf(false) }
    var loading by remember(filePath) { mutableStateOf(true) }
    var saving by remember(filePath) { mutableStateOf(false) }
    var backup by remember(filePath) { mutableStateOf(true) }
    var error by remember(filePath) { mutableStateOf<String?>(null) }
    var confirmDiscard by remember { mutableStateOf(false) }
    val dirty = content != original

    LaunchedEffect(hostId, filePath) {
        loading = true
        error = null
        try {
            val res = client.sftpRead(hostId, filePath)
            content = res.content
            original = res.content
            truncated = res.truncated
        } catch (e: Exception) {
            error = e.message ?: "读取文件失败"
        } finally {
            loading = false
        }
    }

    fun requestClose() {
        if (saving) return
        if (dirty) confirmDiscard = true else onDismiss()
    }

    Dialog(
        onDismissRequest = ::requestClose,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(colors.background)
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .imePadding(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(colors.surfaceContainer)
                    .padding(horizontal = DkSpacing.md, vertical = DkSpacing.sm),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                DkIconButton(imageVector = CcSshIcons.close, contentDescription = "关闭", onClick = ::requestClose)
                Column(Modifier.weight(1f).padding(horizontal = 4.dp)) {
                    DkText(
                        text = filePath.substringAfterLast('/'),
                        style = DkTextStyle.Subtitle,
                        color = colors.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    DkText(
                        text = if (dirty) "$filePath · 未保存" else filePath,
                        style = DkTextStyle.Caption,
                        color = if (dirty) colors.primary else colors.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                DkButton(
                    text = if (saving) "保存中…" else "保存",
                    enabled = !loading && !saving && !truncated && dirty,
                    onClick = {
                        saving = true
                        error = null
                        scope.launch {
                            try {
                                client.sftpWrite(hostId, filePath, content, backup)
                                original = content
                                onSaved()
                            } catch (e: Exception) {
                                error = e.message ?: "保存失败"
                            } finally {
                                saving = false
                            }
                        }
                    },
                )
            }

            if (truncated) {
                Box(Modifier.padding(DkSpacing.md)) {
                    DkWarningCard(message = "文件超过 2 MiB 限制，仅支持只读预览。")
                }
            }
            if (!error.isNullOrBlank()) {
                Box(Modifier.padding(horizontal = DkSpacing.md, vertical = DkSpacing.xs)) {
                    DkWarningCard(message = error.orEmpty())
                }
            }
            if (!truncated && !loading) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = DkSpacing.lg, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    DkText("保存前生成 .bak 备份", style = DkTextStyle.Caption, color = colors.onSurfaceVariant, modifier = Modifier.weight(1f))
                    DkSwitch(checked = backup, onCheckedChange = { backup = it })
                }
            }

            if (loading) {
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    DkLoadingIndicator(label = "正在读取文件…")
                }
            } else {
                BasicTextField(
                    value = content,
                    onValueChange = { if (!truncated) content = it },
                    readOnly = truncated,
                    textStyle = TextStyle(
                        fontFamily = FontFamily.Monospace,
                        fontSize = 13.sp,
                        lineHeight = 20.sp,
                        color = colors.onSurface,
                    ),
                    cursorBrush = SolidColor(colors.primary),
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .background(colors.surface)
                        .verticalScroll(rememberScrollState())
                        .padding(DkSpacing.md),
                )
            }
        }
    }

    DkDialog(
        visible = confirmDiscard,
        title = "放弃未保存修改？",
        message = "当前文件有尚未保存的更改，离开后将丢失。",
        confirmLabel = "放弃并关闭",
        dismissLabel = "继续编辑",
        onConfirm = { confirmDiscard = false; onDismiss() },
        onDismiss = { confirmDiscard = false },
    )
}

@Composable
private fun NativeImagePreviewDialog(
    client: CoreClient,
    hostId: String,
    filePath: String,
    onDownload: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = dkColors()
    var bitmap by remember(filePath) { mutableStateOf<android.graphics.Bitmap?>(null) }
    var loading by remember(filePath) { mutableStateOf(true) }
    var error by remember(filePath) { mutableStateOf<String?>(null) }

    LaunchedEffect(hostId, filePath) {
        loading = true
        error = null
        try {
            val bytes = client.sftpPreviewBytes(hostId, filePath)
            bitmap = withContext(Dispatchers.Default) {
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            } ?: error("不支持的图片格式")
        } catch (e: Exception) {
            error = e.message ?: "图片加载失败"
        } finally {
            loading = false
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(colors.background)
                .windowInsetsPadding(WindowInsets.safeDrawing),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(colors.surfaceContainer)
                    .padding(horizontal = DkSpacing.md, vertical = DkSpacing.sm),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                DkIconButton(imageVector = CcSshIcons.close, contentDescription = "关闭", onClick = onDismiss)
                DkText(
                    text = filePath.substringAfterLast('/'),
                    style = DkTextStyle.Subtitle,
                    color = colors.onSurface,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                DkIconButton(imageVector = CcSshIcons.download, contentDescription = "下载图片", onClick = onDownload)
            }
            Box(Modifier.weight(1f).fillMaxWidth().padding(DkSpacing.lg), contentAlignment = Alignment.Center) {
                when {
                    loading -> DkLoadingIndicator(label = "正在加载图片…")
                    !error.isNullOrBlank() -> DkWarningCard(message = error.orEmpty())
                    bitmap != null -> Image(
                        bitmap = bitmap!!.asImageBitmap(),
                        contentDescription = filePath,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }
    }
}
