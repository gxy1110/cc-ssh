package dev.daji.designkit.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties

@Composable
fun DkNavigationRail(
    items: List<DkNavItem>, selectedIndex: Int, onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = dkColors()
    Column(
        modifier.fillMaxHeight().background(colors.surfaceContainer)
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Vertical + WindowInsetsSides.Start))
            .width(96.dp).verticalScroll(rememberScrollState()).selectableGroup()
            .padding(horizontal = DkSpacing.sm, vertical = DkSpacing.lg),
        verticalArrangement = Arrangement.spacedBy(DkSpacing.md, Alignment.CenterVertically),
    ) {
        items.forEachIndexed { index, item ->
            val active = index == selectedIndex
            val ink = if (active) colors.onSecondaryContainer else colors.onSurfaceVariant
            Column(
                Modifier.fillMaxWidth().heightIn(min = DkSize.minTouchTarget)
                    .clip(RoundedCornerShape(DkRadius.lg))
                    .background(if (active) colors.secondaryContainer else Color.Transparent)
                    .selectable(active, role = Role.Tab) { onSelect(index) }
                    .padding(vertical = DkSpacing.md),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(DkSpacing.xs),
            ) {
                DkIcon(item.icon, tint = ink)
                DkText(item.label, style = DkTextStyle.Caption, color = ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
fun DkBottomActionBar(
    primary: String, onPrimary: () -> Unit, modifier: Modifier = Modifier,
    enabled: Boolean = true, secondary: (@Composable () -> Unit)? = null,
) {
    FlowRow(
        modifier.fillMaxWidth().background(dkColors().surfaceContainer)
            .navigationBarsPadding().imePadding().padding(DkSpacing.lg),
        horizontalArrangement = Arrangement.spacedBy(DkSpacing.sm, Alignment.End),
        verticalArrangement = Arrangement.spacedBy(DkSpacing.sm),
    ) {
        secondary?.invoke()
        DkButton(primary, onPrimary, enabled = enabled)
    }
}

@Composable
fun DkFloatingActionButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector, label: String,
    onClick: () -> Unit, modifier: Modifier = Modifier,
) {
    val colors = dkColors()
    val shape = RoundedCornerShape(DkRadius.md)
    Box(
        modifier.size(56.dp).shadow(DkElevation.raised, shape).background(colors.primaryContainer, shape)
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { DkIcon(icon, contentDescription = label, tint = colors.onPrimaryContainer) }
}

/** Position inside a Box alongside the trigger. The host owns dismissal and selection. */
@Composable
fun DkMenu(
    expanded: Boolean, onDismiss: () -> Unit, modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    if (!expanded) return
    Popup(alignment = Alignment.TopEnd, onDismissRequest = onDismiss, properties = PopupProperties(focusable = true)) {
        Column(
            modifier.widthIn(max = 288.dp).heightIn(max = 360.dp).padding(DkSpacing.sm)
                .shadow(DkElevation.raised, RoundedCornerShape(DkRadius.md))
                .background(dkColors().surfaceContainer).verticalScroll(rememberScrollState()),
            content = content,
        )
    }
}
