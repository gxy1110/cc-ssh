package dev.daji.designkit.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.daji.designkit.core.theme.DkUiMode
import dev.daji.designkit.core.theme.LocalDkUiMode

/** Bottom edge of the floating surface, measured from the window edge. */
@Composable
internal fun dockInset(): Dp {
    val inset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    return if (inset > 0.dp) inset + DkSpacing.sm else DkGlass.edge
}

/** Both styles share the floating bar. A horizontal page swipe supplies a fractional [pageOffset]. */
@Composable
fun DkBottomBar(
    items: List<DkNavItem>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    glass: Boolean = true,
    pageOffset: Float = selectedIndex.toFloat(),
) {
    if (items.isEmpty()) return
    val colors = dkColors()
    val backdrop = LocalDkBackdrop.current
    val material = LocalDkUiMode.current == DkUiMode.Material
    val visible = LocalDkBottomBarVisible.current
    val bottom = dockInset()
    val reduced = dev.daji.designkit.core.theme.LocalDkThemeConfig.current.reducedMotion

    AnimatedVisibility(
        visible = visible,
        modifier = modifier,
        enter = if (reduced) androidx.compose.animation.EnterTransition.None else slideInVertically(tween(DkMotion.Medium)) { it } + fadeIn(tween(DkMotion.Short)),
        exit = if (reduced) androidx.compose.animation.ExitTransition.None else slideOutVertically(tween(210)) { it } + fadeOut(tween(210)),
    ) {
        Box(
            Modifier.fillMaxWidth()
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
                .padding(start = DkGlass.edge, end = DkGlass.edge, bottom = bottom),
            contentAlignment = Alignment.Center,
        ) {
            // The sampled row stores window coordinates. Renew it together with the
            // lens when multi-window bounds, font scale or system bars change.
            key(LocalWindowInfo.current.containerSize, LocalDensity.current, bottom) {
                DkLiquidBottomBar(
                    selectedIndex = selectedIndex,
                    pageOffset = pageOffset,
                    onSelected = onSelect,
                    backdrop = backdrop,
                    tabsCount = items.size,
                    accentColor = colors.primary,
                    tabContentColor = colors.onSurface,
                    surfaceContainer = if (material) colors.surfaceContainerHigh else colors.surfaceContainer,
                    isDark = colors.isDark,
                    glass = glass,
                    modifier = Modifier
                        .width(DkGlass.slot * items.size + DkGlass.inset * 2)
                        .pointerInput(Unit) { detectTapGestures { } },
                ) { activateTab ->
                    items.forEachIndexed { index, item ->
                        DkFloatingBarItem(
                            selected = index == selectedIndex,
                            onClick = { activateTab(index) },
                            modifier = Modifier.defaultMinSize(minWidth = DkGlass.slot),
                        ) {
                            // Each copy is tinted by its own provider. Selecting by index here
                            // would leave the old icon coloured when the lens moves away.
                            val tint = LocalContentColor.current
                            DkIcon(imageVector = item.icon, tint = tint)
                            DkText(
                                text = item.label,
                                style = DkTextStyle.Caption,
                                color = tint,
                                fontSize = 11.sp,
                                lineHeight = 14.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }
}
