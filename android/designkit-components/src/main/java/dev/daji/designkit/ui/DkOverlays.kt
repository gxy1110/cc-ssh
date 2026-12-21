package dev.daji.designkit.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

/**
 * Inline select. Tapping the field expands the options inside the layout instead of using a
 * platform popup, so Material and Miuix get the exact same shape, spacing and dismissal rules.
 */
@Composable
fun DkDropdown(
    label: String,
    selected: String,
    options: List<String>,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    var expanded by remember(enabled) { mutableStateOf(false) }
    val colors = dkColors()

    Column(modifier = modifier.fillMaxWidth()) {
        DkCard(
            modifier = Modifier.fillMaxWidth().semantics(mergeDescendants = true) { if (!enabled) disabled() },
            onClick = if (enabled) ({ expanded = !expanded }) else null,
            contentPadding = PaddingValues(DkSpacing.lg),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    DkText(
                        text = label,
                        style = DkTextStyle.Caption,
                        color = colors.onSurfaceVariant,
                    )
                    Spacer(modifier = Modifier.height(DkSpacing.xxs))
                    DkText(
                        text = selected,
                        style = DkTextStyle.Body,
                        color = if (enabled) colors.onSurface else colors.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                DkIcon(
                    imageVector = if (expanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                    tint = colors.onSurfaceVariant,
                )
            }
        }

        AnimatedVisibility(
            visible = expanded && enabled,
            enter = expandVertically() + fadeIn(),
            exit = shrinkVertically() + fadeOut(),
        ) {
            DkCard(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = DkSpacing.sm),
                contentPadding = PaddingValues(0.dp),
            ) {
                options.forEachIndexed { index, option ->
                    DkRow(
                        title = option,
                        modifier = Modifier.semantics { this.selected = option == selected; if (!enabled) disabled() },
                        trailing = if (option == selected) {
                            { DkIcon(imageVector = DkIcons.check, tint = colors.primary) }
                        } else {
                            null
                        },
                        onClick = {
                            if (enabled && expanded) onSelect(option)
                            expanded = false
                        },
                        showArrow = false,
                    )
                    if (index != options.lastIndex) DkDivider()
                }
            }
        }
    }
}

/**
 * Searchable variant of [DkDropdown]: the expanded panel starts with a search field and only
 * lists matching options. [maxVisibleOptions] limits the viewport, not the result set.
 */
@Composable
fun DkSearchableDropdown(
    label: String,
    selected: String,
    options: List<String>,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String = stringResource(R.string.dk_search),
    clearContentDescription: String = stringResource(R.string.dk_clear),
    emptyText: String = stringResource(R.string.dk_empty),
    enabled: Boolean = true,
    maxVisibleOptions: Int = 6,
) {
    var expanded by remember(enabled) { mutableStateOf(false) }
    var query by remember(enabled) { mutableStateOf("") }
    val colors = dkColors()

    val filtered = remember(query, options) {
        val normalized = query.trim()
        if (normalized.isEmpty()) {
            options
        } else {
            options.filter { it.contains(normalized, ignoreCase = true) }
        }
    }

    Column(modifier = modifier.fillMaxWidth()) {
        DkCard(
            modifier = Modifier.fillMaxWidth().semantics(mergeDescendants = true) { if (!enabled) disabled() },
            onClick = if (enabled) {
                ({
                    expanded = !expanded
                    if (expanded) query = ""
                })
            } else {
                null
            },
            contentPadding = PaddingValues(DkSpacing.lg),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    DkText(
                        text = label,
                        style = DkTextStyle.Caption,
                        color = colors.onSurfaceVariant,
                    )
                    Spacer(modifier = Modifier.height(DkSpacing.xxs))
                    DkText(
                        text = selected,
                        style = DkTextStyle.Body,
                        color = if (enabled) colors.onSurface else colors.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                DkIcon(
                    imageVector = if (expanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                    tint = colors.onSurfaceVariant,
                )
            }
        }

        AnimatedVisibility(
            visible = expanded && enabled,
            enter = expandVertically() + fadeIn(),
            exit = shrinkVertically() + fadeOut(),
        ) {
            DkCard(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = DkSpacing.sm),
                contentPadding = PaddingValues(0.dp),
            ) {
                val results = rememberLazyListState()
                Column(modifier = Modifier.padding(DkSpacing.md)) {
                    DkSearchBar(
                        value = query,
                        onValueChange = {
                            query = it
                            results.requestScrollToItem(0)
                        },
                        placeholder = placeholder,
                        clearContentDescription = clearContentDescription,
                    )
                }

                if (filtered.isEmpty()) {
                    DkText(
                        text = emptyText,
                        modifier = Modifier.padding(
                            start = DkSpacing.lg,
                            end = DkSpacing.lg,
                            bottom = DkSpacing.md,
                        ),
                        style = DkTextStyle.Caption,
                        color = colors.onSurfaceVariant,
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier.heightIn(max = DkSize.minTouchTarget * maxVisibleOptions.coerceAtLeast(1)),
                        state = results,
                    ) {
                        itemsIndexed(filtered) { index, option ->
                            DkRow(
                                title = option,
                                modifier = Modifier.semantics { this.selected = option == selected; if (!enabled) disabled() },
                                trailing = if (option == selected) {
                                    { DkIcon(imageVector = DkIcons.check, tint = colors.primary) }
                                } else {
                                    null
                                },
                                showArrow = false,
                                onClick = {
                                    if (enabled && expanded) onSelect(option)
                                    expanded = false
                                    query = ""
                                },
                            )
                            if (index != filtered.lastIndex) DkDivider()
                        }
                    }
                }
            }
        }
    }
}

/**
 * Bottom sheet drawn by DesignKit. It uses a full-screen `Dialog` with a scrim and a
 * top-rounded card, so it behaves the same regardless of the Material/Miuix theme in scope.
 */
@Composable
fun DkBottomSheet(
    visible: Boolean,
    onDismiss: () -> Unit,
    title: String,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    if (!visible) return

    val colors = dkColors()
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        val closeLabel = stringResource(R.string.dk_close)
        Box(Modifier.fillMaxSize()) {
            Box(
                Modifier.matchParentSize().background(Color.Black.copy(alpha = DkOpacity.Scrim))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() }, indication = null,
                        onClickLabel = stringResource(R.string.dk_close), onClick = onDismiss,
                    ).semantics { contentDescription = closeLabel },
            )
            Column(
                modifier = modifier
                    .align(Alignment.BottomCenter)
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Top))
                    .imePadding()
                    .widthIn(max = DkLayout.contentMaxWidth)
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(topStart = DkRadius.xl, topEnd = DkRadius.xl))
                    .background(colors.surfaceContainerHigh)
                    .pointerInput(Unit) {
                        detectTapGestures { }
                    }
                    .navigationBarsPadding()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = DkSpacing.page, vertical = DkSpacing.xl),
            ) {
                Box(
                    modifier = Modifier
                        .align(Alignment.CenterHorizontally)
                        .width(40.dp)
                        .height(4.dp)
                        .clip(CircleShape)
                        .background(colors.outline.copy(alpha = 0.4f)),
                )
                Spacer(modifier = Modifier.height(DkSpacing.lg))
                DkText(text = title, style = DkTextStyle.Subtitle)
                Spacer(modifier = Modifier.height(DkSpacing.md))
                content()
            }
        }
    }
}

/** Text tabs with an animated underline. One implementation for both design languages. */
@Composable
fun DkTabRow(
    tabs: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = dkColors()

    Column(modifier = modifier.fillMaxWidth()) {
        Row(modifier = Modifier.fillMaxWidth().selectableGroup()) {
            tabs.forEachIndexed { index, tab ->
                val selected = index == selectedIndex
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = DkSize.minTouchTarget)
                        .selectable(selected, role = Role.Tab) { onSelect(index) }
                        .padding(vertical = DkSpacing.md),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    DkText(
                        text = tab,
                        style = DkTextStyle.Label,
                        color = if (selected) colors.primary else colors.onSurfaceVariant,
                        maxLines = 2, overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    val indicatorWidth by animateDpAsState(
                        targetValue = if (selected) 28.dp else 0.dp,
                        animationSpec = spring(),
                        label = "dk-tab-indicator",
                    )
                    Box(
                        modifier = Modifier
                            .width(indicatorWidth)
                            .height(3.dp)
                            .clip(CircleShape)
                            .background(colors.primary),
                    )
                }
            }
        }
        DkDivider()
    }
}
