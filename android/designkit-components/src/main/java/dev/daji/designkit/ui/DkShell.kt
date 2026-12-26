package dev.daji.designkit.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.daji.designkit.core.theme.DkUiMode
import dev.daji.designkit.core.theme.LocalDkUiMode
import top.yukonga.miuix.kmp.blur.LayerBackdrop
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.material.isRuntimeShaderSupported

data class DkNavItem(val label: String, val icon: ImageVector)

val LocalDkBottomBarVisible = compositionLocalOf { true }
val LocalDkBackdrop = compositionLocalOf<LayerBackdrop?> { null }

@Stable
class DkChromeState {
    var bottomBarVisible by mutableStateOf(true)
}

// Count actual vertical travel. Prefetched pages, restored list positions and item
// boundaries must not drive the dock. A small reversal filters fling noise.
private class DockScrollConnection(
    val chrome: DkChromeState,
    val list: LazyListState,
    val threshold: Float,
) : NestedScrollConnection {
    private var distance = 0f

    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
        if (consumed.y == 0f) return Offset.Zero
        if (distance * consumed.y < 0f) distance = 0f
        distance += consumed.y
        when {
            !list.canScrollBackward || !list.canScrollForward -> chrome.bottomBarVisible = true
            distance >= threshold -> chrome.bottomBarVisible = true
            distance <= -threshold -> chrome.bottomBarVisible = false
        }
        return Offset.Zero
    }
}

/**
 * Supply [bottomBar] here or bind an external dock to the active page’s [chromeState].
 * [contentBottomPadding] overrides the space above the system navigation area.
 */
@Composable
fun DkScreen(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    onBack: (() -> Unit)? = null,
    backContentDescription: String = stringResource(R.string.dk_back),
    listState: LazyListState = rememberLazyListState(),
    bottomBar: (@Composable () -> Unit)? = null,
    chromeState: DkChromeState? = null,
    contentBottomPadding: Dp? = null,
    lazyContent: (LazyListScope.() -> Unit)? = null,
    actions: (@Composable () -> Unit)? = null,
    captureBackdrop: Boolean = true,
    content: @Composable ColumnScope.() -> Unit = {},
) {
    val colors = dkColors()
    val chrome = chromeState ?: remember(listState) { DkChromeState() }
    val threshold = with(LocalDensity.current) { 16.dp.toPx() }
    val scroll = remember(listState, chrome, threshold) {
        DockScrollConnection(chrome, listState, threshold)
    }
    // A standalone dock needs its own opaque page layer. A pager already records
    // all its children together. Never record a dock into the layer it samples.
    val ownBackdrop = if (captureBackdrop && bottomBar != null && isRuntimeShaderSupported()) rememberLayerBackdrop() else null
    val nav = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val bottom = when {
        contentBottomPadding != null -> contentBottomPadding
        bottomBar != null || chromeState != null -> dockInset() - nav + DkSize.bottomBar + DkSpacing.lg
        else -> DkSpacing.xxl
    }
    val gutter = DkSpacing.page
    val compact = onBack != null
    val travel = if (compact) 0.dp else DkSpacing.xxxl
    val toolbar = if (compact) 56.dp else 60.dp
    Box(modifier.fillMaxSize()) {
        Box(
            Modifier.fillMaxSize()
                .then(if (ownBackdrop != null) Modifier.layerBackdrop(ownBackdrop) else Modifier)
                .background(colors.background)
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Top))
                .windowInsetsPadding(WindowInsets.navigationBars.only(WindowInsetsSides.Bottom))
                .imePadding(),
            contentAlignment = Alignment.TopCenter,
        ) {
            Box(Modifier.widthIn(max = DkLayout.contentMaxWidth).fillMaxSize()) {
                // Keep the viewport fixed. The space reserved for title travel scrolls
                // away with the content, so changing header height never feeds back
                // into the scroll range at the end of short lists.
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize().padding(top = toolbar).nestedScroll(scroll),
                    contentPadding = PaddingValues(
                        start = gutter, end = gutter,
                        top = travel + DkSpacing.sm, bottom = bottom,
                    ),
                ) {
                    if (!subtitle.isNullOrBlank()) {
                        item {
                            DkText(
                                text = subtitle,
                                modifier = Modifier.padding(horizontal = DkSpacing.sm).padding(bottom = DkSpacing.md),
                                style = DkTextStyle.Caption,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    if (lazyContent != null) lazyContent()
                    else item { Column(Modifier.fillMaxWidth(), content = content) }
                }

                val material = LocalDkUiMode.current == DkUiMode.Material
                val layoutDirection = LocalLayoutDirection.current
                val range = with(LocalDensity.current) { travel.toPx() }
                fun progress(): Float = when {
                    listState.firstVisibleItemIndex > 0 -> 1f
                    compact -> if (listState.canScrollBackward) 1f else 0f
                    else -> (listState.firstVisibleItemScrollOffset / range).coerceIn(0f, 1f)
                }
                Row(
                    modifier = Modifier.fillMaxWidth().height(toolbar)
                        .drawBehind {
                            if (material) drawRect(lerp(colors.background, colors.surfaceContainer, progress()))
                        }
                        .padding(start = if (compact) DkSpacing.sm else DkSpacing.xxl, end = DkSpacing.md),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (onBack != null) {
                        DkIconButton(DkIcons.back, backContentDescription, onBack, tint = colors.onBackground)
                    }
                    DkText(
                        text = title,
                        modifier = Modifier.weight(1f).semantics { heading() }.graphicsLayer {
                            if (!compact) {
                                val fraction = progress()
                                translationY = range * (1f - fraction)
                                scaleX = 1f - 0.36f * fraction
                                scaleY = scaleX
                                transformOrigin = TransformOrigin(if (layoutDirection == LayoutDirection.Rtl) 1f else 0f, 0.5f)
                            }
                        },
                        style = if (compact) DkTextStyle.Title else DkTextStyle.Headline,
                        fontSize = if (compact) 21.sp else if (material) 32.sp else 34.sp,
                        overflow = TextOverflow.Ellipsis,
                        maxLines = 1,
                    )
                    if (actions != null) {
                        Row(
                            modifier = Modifier.graphicsLayer {
                                translationY = if (compact) 0f else range * (1f - progress())
                            },
                            horizontalArrangement = Arrangement.spacedBy(2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) { actions() }
                    }
                }
            }
        }

        if (bottomBar != null) {
            CompositionLocalProvider(
                LocalDkBottomBarVisible provides (chrome.bottomBarVisible && !WindowInsets.isImeVisible),
                LocalDkBackdrop provides ownBackdrop,
            ) {
                Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth()) { bottomBar() }
            }
        }
    }
}

@Deprecated("Use DkBottomBar for both glass and solid navigation", ReplaceWith("DkBottomBar(items, selectedIndex, onSelect, modifier, glass, pageOffset)"))
@Composable
fun DkBottomBarLegacy(
    items: List<DkNavItem>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    glass: Boolean = true,
    pageOffset: Float = selectedIndex.toFloat(),
) = DkBottomBar(items, selectedIndex, onSelect, modifier, glass, pageOffset)
