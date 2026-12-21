package dev.daji.designkit.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import dev.daji.designkit.core.theme.DkUiMode
import dev.daji.designkit.core.theme.LocalDkUiMode

@Composable
private fun ChoiceMark(checked: Boolean, radio: Boolean, enabled: Boolean) {
    val colors = dkColors()
    val shape = if (radio || LocalDkUiMode.current == DkUiMode.Miuix) CircleShape
        else RoundedCornerShape(DkSpacing.xs)
    val ink = if (!enabled) colors.onSurface.copy(alpha = DkOpacity.Disabled)
        else if (checked) colors.primary else colors.onSurfaceVariant
    Box(
        Modifier.size(DkSize.icon).border(2.dp, ink, shape)
            .background(if (checked && !radio) ink else Color.Transparent, shape),
        contentAlignment = Alignment.Center,
    ) {
        if (checked && radio) Box(Modifier.size(DkSpacing.md).background(ink, CircleShape))
        if (checked && !radio) DkIcon(DkIcons.check, tint = colors.onPrimary, modifier = Modifier.size(DkSize.smallIcon))
    }
}

@Composable
fun DkCheckbox(
    checked: Boolean, onCheckedChange: (Boolean) -> Unit, label: String,
    modifier: Modifier = Modifier, enabled: Boolean = true,
) {
    Box(
        modifier.sizeIn(minWidth = DkSize.minTouchTarget, minHeight = DkSize.minTouchTarget)
            .semantics { contentDescription = label }
            .toggleable(checked, enabled = enabled, role = Role.Checkbox, onValueChange = onCheckedChange),
        contentAlignment = Alignment.Center,
    ) { ChoiceMark(checked, false, enabled) }
}

@Composable
fun DkRadioButton(
    selected: Boolean, onSelect: () -> Unit, label: String,
    modifier: Modifier = Modifier, enabled: Boolean = true,
) {
    Box(
        modifier.sizeIn(minWidth = DkSize.minTouchTarget, minHeight = DkSize.minTouchTarget)
            .semantics { contentDescription = label }
            .selectable(selected, enabled = enabled, role = Role.RadioButton, onClick = onSelect),
        contentAlignment = Alignment.Center,
    ) { ChoiceMark(selected, true, enabled) }
}

@Composable
fun DkCheckboxRow(
    title: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier, summary: String? = null, enabled: Boolean = true,
) {
    DkRow(
        title = title, summary = summary,
        modifier = modifier.toggleable(checked, enabled = enabled, role = Role.Checkbox, onValueChange = onCheckedChange),
        trailing = { ChoiceMark(checked, false, enabled) },
    )
}

@Composable
fun DkRadioRow(
    title: String, selected: Boolean, onSelect: () -> Unit,
    modifier: Modifier = Modifier, summary: String? = null, enabled: Boolean = true,
) {
    DkRow(
        title = title, summary = summary,
        modifier = modifier.selectable(selected, enabled = enabled, role = Role.RadioButton, onClick = onSelect),
        trailing = { ChoiceMark(selected, true, enabled) },
    )
}

@Composable
fun DkFilterChip(
    text: String, selected: Boolean, onClick: () -> Unit,
    modifier: Modifier = Modifier, enabled: Boolean = true, singleChoice: Boolean = false,
) {
    val colors = dkColors()
    val shape = if (LocalDkUiMode.current == DkUiMode.Miuix) CircleShape else RoundedCornerShape(DkRadius.sm)
    val ink = when {
        !enabled -> colors.onSurface.copy(alpha = DkOpacity.Disabled)
        selected -> colors.onSecondaryContainer
        else -> colors.onSurface
    }
    Box(
        modifier.heightIn(min = DkSize.minTouchTarget).then(
            if (singleChoice) Modifier.selectable(selected, enabled, Role.RadioButton, onClick = onClick)
            else Modifier.toggleable(selected, enabled, Role.Checkbox) { onClick() },
        ),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            Modifier.background(if (selected) colors.secondaryContainer else colors.surfaceContainerHigh, shape)
                .padding(horizontal = DkSpacing.md, vertical = DkSpacing.sm),
            horizontalArrangement = Arrangement.spacedBy(DkSpacing.xs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (selected) DkIcon(DkIcons.check, tint = ink, modifier = Modifier.size(DkSize.smallIcon))
            DkText(text, style = DkTextStyle.Label, color = ink)
        }
    }
}

@Composable
fun <T> DkChipGroup(
    options: List<T>, selected: T, onSelect: (T) -> Unit,
    modifier: Modifier = Modifier, label: (T) -> String,
) {
    FlowRow(modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(DkSpacing.sm)) {
        options.forEach { option ->
            DkFilterChip(label(option), option == selected, { onSelect(option) }, singleChoice = true)
        }
    }
}

@Composable
fun <T> DkMultiSelect(
    options: List<T>, selected: Set<T>, onChange: (Set<T>) -> Unit,
    modifier: Modifier = Modifier, enabled: Boolean = true, label: (T) -> String,
) {
    Column(modifier) {
        options.forEachIndexed { index, option ->
            key(option) {
                DkGroupItem(index, options.size) {
                    DkCheckboxRow(label(option), option in selected, { checked ->
                        onChange(if (checked) selected + option else selected - option)
                    }, enabled = enabled)
                }
            }
        }
    }
}
