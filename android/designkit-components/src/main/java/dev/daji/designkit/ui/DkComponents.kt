package dev.daji.designkit.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.daji.designkit.core.theme.DkUiMode
import dev.daji.designkit.core.theme.LocalDkUiMode
import kotlin.math.abs
import kotlin.math.roundToInt
import top.yukonga.miuix.kmp.utils.PressFeedbackType
import androidx.compose.material3.Button as MaterialButton
import androidx.compose.material3.Card as MaterialCard
import androidx.compose.material3.CardDefaults as MaterialCardDefaults
import androidx.compose.material3.Switch as MaterialSwitch
import androidx.compose.material3.Text as MaterialText
import androidx.compose.material3.TextButton as MaterialTextButton
import top.yukonga.miuix.kmp.basic.Button as MiuixButton
import top.yukonga.miuix.kmp.basic.ButtonDefaults as MiuixButtonDefaults
import top.yukonga.miuix.kmp.basic.Card as MiuixCard
import top.yukonga.miuix.kmp.basic.CardDefaults as MiuixCardDefaults
import top.yukonga.miuix.kmp.basic.Switch as MiuixSwitch
import top.yukonga.miuix.kmp.basic.Text as MiuixText

enum class DkCardPress { Default, Tilt, Sink }

/** Both styles own their press feedback and clip it to the same card silhouette. */
@Composable
fun DkCard(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    containerColor: Color = Color.Unspecified,
    contentPadding: PaddingValues = PaddingValues(DkSpacing.lg),
    cornerRadius: Dp = DkRadius.lg,
    press: DkCardPress = DkCardPress.Default,
    content: @Composable ColumnScope.() -> Unit,
) {
    val background = if (containerColor == Color.Unspecified) dkColors().surfaceContainer else containerColor
    val cardModifier = modifier.fillMaxWidth()
    val body: @Composable ColumnScope.() -> Unit = {
        Column(Modifier.fillMaxWidth().padding(contentPadding), content = content)
    }
    when (LocalDkUiMode.current) {
        DkUiMode.Material -> {
            val shape = RoundedCornerShape(cornerRadius)
            val colors = MaterialCardDefaults.cardColors(containerColor = background)
            if (onClick == null) {
                MaterialCard(modifier = cardModifier, shape = shape, colors = colors, content = body)
            } else {
                MaterialCard(
                    onClick = onClick,
                    modifier = cardModifier,
                    shape = shape,
                    colors = colors,
                    content = body,
                )
            }
        }
        DkUiMode.Miuix -> MiuixCard(
            modifier = cardModifier,
            cornerRadius = cornerRadius,
            insideMargin = PaddingValues(0.dp),
            colors = MiuixCardDefaults.defaultColors(color = background),
            pressFeedbackType = when (if (dev.daji.designkit.core.theme.LocalDkThemeConfig.current.reducedMotion) DkCardPress.Default else press) {
                DkCardPress.Default -> PressFeedbackType.None
                DkCardPress.Tilt -> PressFeedbackType.Tilt
                DkCardPress.Sink -> PressFeedbackType.Sink
            },
            onClick = onClick,
        ) {
            Column(Modifier.fillMaxWidth().padding(contentPadding), content = content)
        }
    }
}

/** A titled group of cards or rows. */
@Composable
fun DkSection(
    title: String,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = DkSpacing.xxl),
    ) {
        DkText(
            text = title,
            modifier = Modifier.padding(start = DkSpacing.lg, bottom = DkSpacing.sm),
            style = DkTextStyle.Label,
            color = if (LocalDkUiMode.current == DkUiMode.Miuix) dkColors().onSurfaceVariant else dkColors().primary,
            maxLines = 1,
        )
        Column(verticalArrangement = Arrangement.spacedBy(DkSpacing.md), content = content)
    }
}

enum class DkButtonVariant { Primary, Tonal, Text }

/** Standard action button. */
@Composable
fun DkButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    variant: DkButtonVariant = DkButtonVariant.Primary,
    enabled: Boolean = true,
    leadingIcon: ImageVector? = null,
) {
    val colors = dkColors()

    when (LocalDkUiMode.current) {
        DkUiMode.Material -> {
            val content: @Composable RowScope.() -> Unit = {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(DkSpacing.sm),
                ) {
                    if (leadingIcon != null) {
                        DkIcon(leadingIcon, modifier = Modifier.size(DkSize.smallIcon))
                    }
                    MaterialText(text = text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            when (variant) {
                DkButtonVariant.Primary -> MaterialButton(
                    onClick = onClick,
                    modifier = modifier,
                    enabled = enabled,
                    content = content,
                )

                DkButtonVariant.Tonal -> FilledTonalButton(
                    onClick = onClick,
                    modifier = modifier,
                    enabled = enabled,
                    content = content,
                )

                DkButtonVariant.Text -> MaterialTextButton(
                    onClick = onClick,
                    modifier = modifier,
                    enabled = enabled,
                    content = content,
                )
            }
        }

        DkUiMode.Miuix -> when (variant) {
            DkButtonVariant.Primary -> MiuixButton(
                onClick = onClick,
                modifier = modifier,
                enabled = enabled,
                colors = MiuixButtonDefaults.buttonColorsPrimary(),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(DkSpacing.sm),
                ) {
                    if (leadingIcon != null) {
                        DkIcon(
                            leadingIcon,
                            modifier = Modifier.size(DkSize.smallIcon),
                            tint = colors.onPrimary,
                        )
                    }
                    MiuixText(
                        text = text,
                        color = colors.onPrimary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                    )
                }
            }

            DkButtonVariant.Tonal -> MiuixButton(
                onClick = onClick,
                modifier = modifier,
                enabled = enabled,
                colors = MiuixButtonDefaults.buttonColors(),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(DkSpacing.sm),
                ) {
                    if (leadingIcon != null) {
                        DkIcon(
                            leadingIcon,
                            modifier = Modifier.size(DkSize.smallIcon),
                            tint = colors.primary,
                        )
                    }
                    MiuixText(
                        text = text,
                        color = colors.primary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                    )
                }
            }

            // Miuix has no true text-only button: its TextButton always paints a neutral
            // secondaryVariant pill. A plain clickable label keeps the "text" emphasis.
            DkButtonVariant.Text -> Box(
                modifier = modifier
                    .defaultMinSize(minHeight = DkSize.minTouchTarget)
                    .clip(RoundedCornerShape(DkRadius.pill))
                    .clickable(enabled = enabled, onClick = onClick)
                    .padding(horizontal = DkSpacing.lg, vertical = DkSpacing.sm),
                contentAlignment = Alignment.Center,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(DkSpacing.sm),
                ) {
                    if (leadingIcon != null) {
                        DkIcon(
                            leadingIcon,
                            modifier = Modifier.size(DkSize.smallIcon),
                            tint = if (enabled) colors.primary else colors.onSurfaceVariant,
                        )
                    }
                    MiuixText(
                        text = text,
                        color = if (enabled) colors.primary else colors.onSurfaceVariant,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@Composable
fun DkSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    when (LocalDkUiMode.current) {
        DkUiMode.Material -> MaterialSwitch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = modifier,
            enabled = enabled,
        )

        DkUiMode.Miuix -> MiuixSwitch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = modifier,
            enabled = enabled,
        )
    }
}

/**
 * Adapted from SukiSU's CapsuleSlider. Let the platform slider measure the thumb and
 * own touch, keyboard, progress semantics and snapping. Only its two drawing slots vary.
 */
@Composable
fun DkSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    valueRange: ClosedFloatingPointRange<Float> = 0f..1f,
    steps: Int = 0,
    enabled: Boolean = true,
    onValueChangeFinished: (() -> Unit)? = null,
) {
    val colors = dkColors()
    val state = remember(valueRange, steps) { SliderState(value, steps, valueRange) }
    state.value = value
    val interaction = remember { MutableInteractionSource() }
    val activeColor = if (enabled) colors.primary else colors.onSurface.copy(alpha = DkOpacity.Disabled)
    val inactiveColor = if (enabled) colors.primary.copy(alpha = 0.2f) else colors.onSurface.copy(alpha = 0.12f)
    val thumbSize = 24.dp

    Slider(
        state = state,
        onValueChange = onValueChange,
        onValueChangeFinished = onValueChangeFinished,
        enabled = enabled,
        modifier = modifier.fillMaxWidth().defaultMinSize(minHeight = DkSize.minTouchTarget),
        interactionSource = interaction,
        thumb = {
            val pressed by interaction.collectIsPressedAsState()
            val dragged by interaction.collectIsDraggedAsState()
            val active = enabled && (pressed || dragged)
            val scale by animateFloatAsState(
                targetValue = if (active) 1.08f else 1f,
                animationSpec = spring(dampingRatio = 0.65f, stiffness = 650f),
                label = "sliderThumb",
            )
            val halo by animateFloatAsState(
                targetValue = if (active) 0.14f else 0f,
                animationSpec = tween(DkMotion.Short),
                label = "sliderHalo",
            )
            Box(
                Modifier.size(thumbSize)
                    .drawBehind { drawCircle(activeColor.copy(alpha = halo), 20.dp.toPx()) }
                    .graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                    }
                    .shadow(if (enabled) 2.dp else 0.dp, CircleShape)
                    .background(colors.surface, CircleShape)
                    .border(2.dp, activeColor, CircleShape),
            )
        },
        track = { slider ->
            Canvas(Modifier.fillMaxWidth().height(8.dp)) {
                // The track is measured between thumb centres. Draw an extra half
                // thumb at each end while keeping the actual travel within bounds.
                val radius = CornerRadius(size.height / 2f)
                val cap = thumbSize.toPx() / 2f
                val fraction = slider.coercedValueAsFraction.coerceIn(0f, 1f)
                val rtl = layoutDirection == LayoutDirection.Rtl
                val thumb = size.width * if (rtl) 1f - fraction else fraction
                val start = if (rtl) size.width + cap else -cap
                drawRoundRect(
                    inactiveColor,
                    topLeft = Offset(-cap, 0f),
                    size = Size(size.width + 2 * cap, size.height),
                    cornerRadius = radius,
                )
                drawRoundRect(
                    activeColor,
                    topLeft = Offset(minOf(thumb, start), 0f),
                    size = Size(abs(thumb - start), size.height),
                    cornerRadius = radius,
                )
                if (steps > 0) {
                    val spacing = size.width / (steps + 1)
                    if (spacing >= 5.dp.toPx()) {
                        for (stop in 0..(steps + 1)) {
                            val x = stop * spacing
                            val filled = if (rtl) x >= thumb else x <= thumb
                            drawCircle(
                                color = if (filled) colors.surface.copy(alpha = 0.7f) else activeColor,
                                radius = 1.5.dp.toPx(),
                                center = Offset(x, center.y),
                            )
                        }
                    }
                }
            }
        },
    )
}

/** Small capsule that communicates a state, following the current key colour. */
@Composable
fun DkStatusTag(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = dkColors().primary,
) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(DkRadius.pill))
            .background(color.copy(alpha = 0.14f))
            .padding(horizontal = DkSpacing.md, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            modifier = Modifier
                .size(6.dp)
                .clip(CircleShape)
                .background(color),
        )
        DkText(text = text, style = DkTextStyle.Caption, color = color, maxLines = 1)
    }
}

/** Restore a selected item on narrow screens without scrolling the enclosing page. */
@Composable
private fun rememberSelectionScroll(index: Int, count: Int): ScrollState {
    val scroll = rememberScrollState()
    val viewport = scroll.viewportSize
    val overflow = scroll.maxValue
    LaunchedEffect(index, count, viewport, overflow) {
        if (index !in 0 until count || viewport == 0 || overflow <= 0 || overflow == Int.MAX_VALUE) {
            return@LaunchedEffect
        }
        val width = (viewport + overflow).toFloat() / count
        val left = index * width
        val right = left + width
        if (left < scroll.value || right > scroll.value + viewport) {
            val centered = (left + right - viewport) / 2
            scroll.animateScrollTo(centered.roundToInt().coerceIn(0, overflow))
        }
    }
    return scroll
}

/** Equal-width options with a single sliding indicator, mirrored in RTL. */
@Composable
fun <T> DkSegmented(
    options: List<T>,
    selected: T,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    label: (T) -> String,
) {
    if (options.isEmpty()) return
    val colors = dkColors()
    val selectedIndex = options.indexOf(selected)
    val position by animateFloatAsState(
        targetValue = selectedIndex.coerceAtLeast(0).toFloat(),
        animationSpec = spring(dampingRatio = 0.84f, stiffness = 520f),
        label = "segmentPosition",
    )
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(CircleShape)
            .background(colors.surfaceContainerHigh)
            .horizontalScroll(rememberSelectionScroll(selectedIndex, options.size))
            .width(IntrinsicSize.Max)
            .padding(horizontal = DkSpacing.xs)
            .selectableGroup()
            .drawBehind {
                if (selectedIndex < 0) return@drawBehind
                val cell = size.width / options.size
                val logical = position.coerceIn(0f, options.lastIndex.toFloat())
                val left = if (layoutDirection == LayoutDirection.Rtl) options.lastIndex - logical else logical
                val top = DkSpacing.xs.toPx()
                val height = (size.height - 2 * top).coerceAtLeast(0f)
                drawRoundRect(
                    color = colors.surface,
                    topLeft = Offset(left * cell, top),
                    size = Size(cell, height),
                    cornerRadius = CornerRadius(height / 2f),
                )
            },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        options.forEachIndexed { index, option ->
            val isSelected = index == selectedIndex
            val tint by animateColorAsState(
                targetValue = if (isSelected) colors.primary else colors.onSurfaceVariant,
                animationSpec = tween(DkMotion.Short),
                label = "segmentText",
            )
            Box(
                modifier = Modifier
                    .weight(1f)
                    .defaultMinSize(minWidth = DkSize.minTouchTarget, minHeight = DkSize.minTouchTarget)
                    .clip(CircleShape)
                    .selectable(
                        selected = isSelected,
                        role = Role.RadioButton,
                        onClick = { onSelect(option) },
                    )
                    .padding(DkSpacing.sm),
                contentAlignment = Alignment.Center,
            ) {
                DkText(
                    text = label(option),
                    style = DkTextStyle.Label,
                    color = tint,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** Keep each swatch compact while giving it a full, non-overlapping touch target. */
@Composable
fun DkColorSwatches(
    colorsList: List<Int>,
    selected: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = dkColors()
    Row(
        modifier = modifier
            .fillMaxWidth()
            .horizontalScroll(rememberSelectionScroll(colorsList.indexOf(selected), colorsList.size))
            .selectableGroup(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        colorsList.forEach { argb ->
            val isSelected = argb == selected
            val seed = Color(argb)
            val hex = remember(argb) {
                val code = argb.toUInt().toString(16).padStart(8, '0').uppercase()
                "#" + if (seed.alpha == 1f) code.takeLast(6) else code
            }
            Box(
                modifier = Modifier
                    .size(DkSize.minTouchTarget)
                    .clip(CircleShape)
                    .selectable(
                        selected = isSelected,
                        role = Role.RadioButton,
                        onClick = { onSelect(argb) },
                    )
                    .semantics { contentDescription = hex },
                contentAlignment = Alignment.Center,
            ) {
                if (isSelected) {
                    Box(
                        Modifier.size(DkSize.swatch + DkSpacing.sm)
                            .border(2.dp, colors.primary, CircleShape),
                    )
                }
                Box(
                    Modifier.size(DkSize.swatch)
                        .background(seed, CircleShape)
                        .border(1.dp, colors.outline.copy(alpha = 0.35f), CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    if (isSelected) {
                        val luminance = seed.compositeOver(colors.surfaceContainer).luminance()
                        DkIcon(
                            imageVector = DkIcons.check,
                            modifier = Modifier.size(DkSize.smallIcon),
                            tint = if (luminance > 0.179f) Color.Black else Color.White,
                        )
                    }
                }
            }
        }
    }
}

/** Empty state used by list pages. */
@Composable
fun DkEmptyState(
    title: String,
    description: String,
    modifier: Modifier = Modifier,
    icon: ImageVector = Icons.Filled.Star,
) {
    val colors = dkColors()
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = DkSpacing.xxxl),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .size(56.dp)
                .clip(CircleShape)
                .background(colors.surfaceContainerHigh),
            contentAlignment = Alignment.Center,
        ) {
            DkIcon(icon, tint = colors.onSurfaceVariant)
        }
        Spacer(modifier = Modifier.height(DkSpacing.md))
        DkText(text = title, style = DkTextStyle.Subtitle, color = colors.onSurface)
        Spacer(modifier = Modifier.height(DkSpacing.xs))
        DkText(
            text = description,
            style = DkTextStyle.Caption,
            color = colors.onSurfaceVariant,
        )
    }
}
