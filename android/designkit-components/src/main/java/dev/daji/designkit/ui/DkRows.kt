package dev.daji.designkit.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.dp
import dev.daji.designkit.core.theme.DkUiMode
import dev.daji.designkit.core.theme.LocalDkUiMode
import top.yukonga.miuix.kmp.basic.BasicComponent

/**
 * A list/settings row.
 *
 * Material renders a [ListItem]; Miuix renders a BasicComponent inside a card. Both accept the
 * same slots, so a settings page is written exactly once.
 */
@Composable
fun DkRow(
    title: String,
    modifier: Modifier = Modifier,
    summary: String? = null,
    leadingIcon: ImageVector? = null,
    trailing: (@Composable () -> Unit)? = null,
    onClick: (() -> Unit)? = null,
    showArrow: Boolean = onClick != null,
) {
    val colors = dkColors()
    val trailingContent: (@Composable () -> Unit)? = trailing ?: if (showArrow && onClick != null) {
        { DkIcon(Icons.AutoMirrored.Filled.KeyboardArrowRight, tint = colors.onSurfaceVariant) }
    } else {
        null
    }

    when (LocalDkUiMode.current) {
        DkUiMode.Material -> ListItem(
            modifier = modifier.then(
                if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier,
            ),
            content = { DkText(text = title, color = colors.onSurface) },
            supportingContent = summary?.let {
                {
                    DkText(
                        text = it,
                        style = DkTextStyle.Caption,
                        color = colors.onSurfaceVariant,
                        maxLines = 2,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                    )
                }
            },
            leadingContent = leadingIcon?.let {
                { DkIcon(imageVector = it, tint = colors.primary) }
            },
            trailingContent = trailingContent,
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        )

        DkUiMode.Miuix -> BasicComponent(
            modifier = modifier.fillMaxWidth().heightIn(min = DkSize.minTouchTarget),
            startAction = leadingIcon?.let {
                {
                    DkIcon(
                        imageVector = it,
                        modifier = Modifier.padding(end = DkSpacing.md),
                        tint = colors.primary,
                    )
                }
            },
            endActions = trailingContent?.let { block -> { block() } },
            insideMargin = PaddingValues(horizontal = DkSpacing.lg, vertical = DkSpacing.md),
            onClick = onClick,
        ) {
            DkText(text = title, color = colors.onSurface)
            if (summary != null) {
                DkText(
                    text = summary,
                    modifier = Modifier.padding(top = DkSpacing.xxs),
                    style = DkTextStyle.Caption,
                    color = colors.onSurfaceVariant,
                    maxLines = 2,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** Settings row with a trailing switch; the whole row is tappable. */
@Composable
fun DkSwitchRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    summary: String? = null,
    leadingIcon: ImageVector? = null,
    enabled: Boolean = true,
) {
    DkRow(
        title = title,
        modifier = modifier.semantics(mergeDescendants = true) {
            role = Role.Switch
            toggleableState = ToggleableState(checked)
            if (!enabled) disabled()
        },
        summary = summary,
        leadingIcon = leadingIcon,
        trailing = {
            DkSwitch(
                checked = checked,
                onCheckedChange = onCheckedChange,
                enabled = enabled,
                modifier = Modifier.clearAndSetSemantics {},
            )
        },
        onClick = if (enabled) ({ onCheckedChange(!checked) }) else null,
        showArrow = false,
    )
}

/** Navigation row with a chevron. */
@Composable
fun DkArrowRow(
    title: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    summary: String? = null,
    leadingIcon: ImageVector? = null,
    enabled: Boolean = true,
) {
    DkRow(
        title = title,
        modifier = if (enabled) modifier else modifier.alpha(DkOpacity.Disabled)
            .semantics(mergeDescendants = true) { disabled() },
        summary = summary,
        leadingIcon = leadingIcon,
        onClick = if (enabled) onClick else null,
    )
}

/** Adjacent lazy items form a continuous Miuix card or an Expressive segmented list. */
@Composable
fun DkGroupItem(
    index: Int,
    count: Int,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val material = LocalDkUiMode.current == DkUiMode.Material
    val join = if (material) DkSpacing.xs else 0.dp
    val top = if (index == 0) DkRadius.lg else join
    val bottom = if (index == count - 1) DkRadius.lg else join
    val shape = RoundedCornerShape(top, top, bottom, bottom)
    Column(
        modifier.fillMaxWidth()
            .padding(top = if (material && index > 0) DkSpacing.xxs else 0.dp)
            .clip(shape)
            .background(dkColors().surfaceContainer),
        content = content,
    )
}
