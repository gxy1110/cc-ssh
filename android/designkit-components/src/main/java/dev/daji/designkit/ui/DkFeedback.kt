package dev.daji.designkit.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

@Composable
fun DkProgressBar(progress: Float?, modifier: Modifier = Modifier) {
    val colors = dkColors()
    val bar = modifier.fillMaxWidth().height(DkSpacing.sm).clip(CircleShape)
    if (progress == null || !progress.isFinite()) {
        LinearProgressIndicator(modifier = bar, color = colors.primary, trackColor = colors.surfaceContainerHigh)
    } else {
        LinearProgressIndicator(
            progress = { progress.coerceIn(0f, 1f) }, modifier = bar,
            color = colors.primary, trackColor = colors.surfaceContainerHigh,
        )
    }
}

@Composable
fun DkLoadingIndicator(
    modifier: Modifier = Modifier, label: String = stringResource(R.string.dk_loading),
) {
    Row(
        modifier.semantics(mergeDescendants = true) {},
        horizontalArrangement = Arrangement.spacedBy(DkSpacing.md), verticalAlignment = Alignment.CenterVertically,
    ) {
        CircularProgressIndicator(modifier = Modifier.size(DkSize.icon), color = dkColors().primary, strokeWidth = 3.dp)
        DkText(label)
    }
}

@Composable
fun DkSkeleton(
    modifier: Modifier = Modifier, lines: Int = 3, label: String = stringResource(R.string.dk_loading),
) {
    val colors = dkColors()
    val count = lines.coerceIn(1, 20)
    Column(
        modifier.semantics {
            contentDescription = label
            progressBarRangeInfo = ProgressBarRangeInfo.Indeterminate
        },
        verticalArrangement = Arrangement.spacedBy(DkSpacing.md),
    ) {
        repeat(count) { index ->
            Box(Modifier.fillMaxWidth(if (index == count - 1) 0.56f else 1f)
                .height(DkSpacing.lg).background(colors.onSurface.copy(alpha = 0.12f), CircleShape))
        }
    }
}

@Composable
fun DkBadge(count: Int, modifier: Modifier = Modifier, label: String = count.toString()) {
    if (count <= 0) return
    val colors = dkColors()
    Box(
        modifier.clearAndSetSemantics { contentDescription = label }
            .defaultMinSize(minWidth = DkSize.icon, minHeight = DkSize.icon)
            .background(colors.error, CircleShape).padding(horizontal = DkSpacing.sm, vertical = DkSpacing.xxs),
        contentAlignment = Alignment.Center,
    ) {
        DkText(if (count > 99) "99+" else count.toString(), style = DkTextStyle.Caption, color = colors.onError)
    }
}

@Composable
fun DkBanner(
    title: String, message: String, modifier: Modifier = Modifier,
    icon: ImageVector = DkIcons.about, action: (@Composable () -> Unit)? = null,
) {
    val colors = dkColors()
    DkCard(modifier, containerColor = colors.secondaryContainer) {
        Row(horizontalArrangement = Arrangement.spacedBy(DkSpacing.md)) {
            DkIcon(icon, tint = colors.onSecondaryContainer)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(DkSpacing.xs)) {
                DkText(title, style = DkTextStyle.Subtitle, color = colors.onSecondaryContainer)
                DkText(message, style = DkTextStyle.Body, color = colors.onSecondaryContainer)
                action?.invoke()
            }
        }
    }
}

@Composable
fun DkWarningCard(message: String, modifier: Modifier = Modifier) {
    val colors = dkColors()
    DkCard(modifier, containerColor = colors.error.copy(alpha = 0.1f)) {
        Row(horizontalArrangement = Arrangement.spacedBy(DkSpacing.md)) {
            DkIcon(DkIcons.warning, tint = colors.error)
            DkText(message, Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite }, color = colors.onSurface)
        }
    }
}

@Composable
fun DkResultState(
    title: String, description: String, success: Boolean, modifier: Modifier = Modifier,
    action: (@Composable () -> Unit)? = null,
) {
    val colors = dkColors()
    Column(
        modifier.fillMaxWidth().padding(DkSpacing.lg),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(DkSpacing.sm),
    ) {
        DkIcon(
            if (success) DkIcons.check else DkIcons.warning,
            modifier = Modifier.size(DkSize.minTouchTarget), tint = if (success) colors.positive else colors.error,
        )
        DkText(title, Modifier.semantics { heading() }, style = DkTextStyle.Title)
        DkText(description, style = DkTextStyle.Body, color = colors.onSurfaceVariant)
        action?.invoke()
    }
}

@Composable
fun DkErrorState(
    title: String, description: String, retryLabel: String, onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    DkResultState(title, description, success = false, modifier = modifier) { DkButton(retryLabel, onRetry) }
}

/** Host controls the message lifetime and can keep undo available for as long as needed. */
@Composable
fun DkSnackbar(
    message: String, onDismiss: () -> Unit, modifier: Modifier = Modifier,
    action: (@Composable () -> Unit)? = null,
) {
    val colors = dkColors()
    DkCard(modifier.semantics { liveRegion = LiveRegionMode.Polite }, containerColor = colors.surfaceContainerHigh) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            DkText(message, Modifier.weight(1f), color = colors.onSurface)
            DkIconButton(DkIcons.close, stringResource(R.string.dk_close), onDismiss)
        }
        action?.invoke()
    }
}

@Composable
fun DkExpandableCard(
    title: String, expanded: Boolean, onExpandedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit,
) {
    DkCard(modifier, contentPadding = PaddingValues(0.dp)) {
        DkRow(
            title, onClick = { onExpandedChange(!expanded) },
            modifier = Modifier.semantics {
                if (expanded) collapse { onExpandedChange(false); true }
                else expand { onExpandedChange(true); true }
            },
            trailing = {
                DkIcon(if (expanded) DkIcons.collapse else DkIcons.expand, tint = dkColors().onSurfaceVariant)
            },
        )
        if (expanded) Column(Modifier.padding(horizontal = DkSpacing.lg).padding(bottom = DkSpacing.lg), content = content)
    }
}

@Composable
fun DkAvatar(name: String, modifier: Modifier = Modifier) {
    val colors = dkColors()
    Box(
        modifier.size(DkSize.minTouchTarget).background(colors.primaryContainer, CircleShape)
            .clearAndSetSemantics { contentDescription = name },
        contentAlignment = Alignment.Center,
    ) {
        val trimmed = name.trim()
        if (trimmed.isBlank()) DkIcon(DkIcons.person, tint = colors.onPrimaryContainer)
        else DkText(trimmed.substring(0, trimmed.offsetByCodePoints(0, 1)).uppercase(),
            style = DkTextStyle.Subtitle, color = colors.onPrimaryContainer, fontWeight = FontWeight.Bold)
    }
}
