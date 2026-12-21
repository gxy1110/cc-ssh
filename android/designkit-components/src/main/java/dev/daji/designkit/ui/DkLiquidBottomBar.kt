// Adapted from compose-miuix-ui example (IosLiquidGlassNavigationBar), Apache 2.0.

package dev.daji.designkit.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.EaseOut
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.fastCoerceIn
import androidx.compose.ui.util.lerp
import dev.daji.designkit.ui.animation.DampedDragAnimation
import dev.daji.designkit.ui.animation.InteractiveHighlight
import dev.daji.designkit.ui.liquid.InnerShadow
import dev.daji.designkit.ui.liquid.innerShadow
import dev.daji.designkit.ui.liquid.lens
import dev.daji.designkit.ui.liquid.rememberCombinedBackdrop
import dev.daji.designkit.ui.liquid.vibrancy
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sign
import kotlin.math.sin
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.blur.Backdrop
import top.yukonga.miuix.kmp.blur.blur
import top.yukonga.miuix.kmp.blur.drawBackdrop
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.material.EdgeLightSource
import top.yukonga.miuix.kmp.material.EdgePeak
import top.yukonga.miuix.kmp.material.EdgeStroke
import top.yukonga.miuix.kmp.material.drawEdgeStroke
import top.yukonga.miuix.kmp.material.isRuntimeShaderSupported
import top.yukonga.miuix.kmp.material.sensor.rememberDeviceTilt
import top.yukonga.miuix.kmp.theme.LocalContentColor as MiuixContentColor

val LocalFloatingBottomBarTabScale = staticCompositionLocalOf { { 1f } }

private val LocalTabReplica = staticCompositionLocalOf { false }
private val iosIndicatorSpecular = EdgeStroke(
    width = 1.dp,
    bevel = 2.dp,
    color = Color.White.copy(alpha = 0.12f),
    primary = EdgeLightSource(0.5f, -0.3f, -0.05f),
    secondary = EdgeLightSource(0.5f, 0.8f, -0.5f, intensity = 0.4f),
    peak = EdgePeak.Dual,
)

// The reference point used by the EdgeStroke shader.
private const val LIGHT_REF_X = 0.5f
private const val LIGHT_REF_Y = 0.7f
private const val GRAVITY_DIR_THRESHOLD_SQ = 0.01f // |g_xy| > 0.1 — about 6 degrees of tilt.
private const val GRAVITY_ANGLE_STEP_RAD = (3.0 * PI / 180.0).toFloat()

/** Tracks gravity for the rim's primary light with a clockwise offset. */
@Composable
private fun rememberQuantizedGravityAngle(): State<Float> {
    val tiltState = rememberDeviceTilt()
    return remember(tiltState) {
        derivedStateOf {
            val tilt = tiltState.value
            val magnitudeSquared = tilt.gravityX * tilt.gravityX + tilt.gravityY * tilt.gravityY
            if (magnitudeSquared > GRAVITY_DIR_THRESHOLD_SQ) {
                (atan2(tilt.gravityY, tilt.gravityX) / GRAVITY_ANGLE_STEP_RAD).roundToInt() * GRAVITY_ANGLE_STEP_RAD
            } else {
                (-PI / 2).toFloat()
            }
        }
    }
}

@Composable
private fun rememberGravityRotatedHighlight(
    angle: State<Float>,
    base: EdgeStroke = iosIndicatorSpecular,
    extraDegrees: Float = 0f,
): State<EdgeStroke> {
    return remember(angle, base, extraDegrees) {
        derivedStateOf {
            val rad = angle.value + (extraDegrees * PI / 180.0).toFloat()
            base.copy(primary = base.primary.copy(x = LIGHT_REF_X + cos(rad), y = LIGHT_REF_Y + sin(rad)))
        }
    }
}

@Composable
fun RowScope.DkFloatingBarItem(
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val itemScale = LocalFloatingBottomBarTabScale.current
    // Replicas supply pixels only. clearAndSetSemantics alone leaves focusable nodes
    // in keyboard traversal, so keep the complete interaction chain on the base row.
    val interaction = if (LocalTabReplica.current) Modifier else {
        Modifier
            .semantics(mergeDescendants = true) {
                this.selected = selected
                role = Role.Tab
                onClick {
                    onClick()
                    true
                }
            }
            .onKeyEvent { event ->
                val activationKey = event.key == Key.Enter || event.key == Key.DirectionCenter ||
                    event.key == Key.NumPadEnter || event.key == Key.Spacebar
                if (activationKey) {
                    if (event.type == KeyEventType.KeyUp) onClick()
                    true
                } else false
            }
            .focusable()
    }
    Column(
        modifier
            .then(interaction)
            .fillMaxHeight()
            .weight(1f)
            .graphicsLayer {
                scaleX = itemScale()
                scaleY = scaleX
            },
        verticalArrangement = Arrangement.spacedBy(1.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
        content = content,
    )
}

/**
 * The first row is the only input target. A second, accent-tinted row is sampled by
 * the lens (or clipped by the solid indicator). Content must inherit LocalContentColor.
 */
@Composable
fun DkLiquidBottomBar(
    selectedIndex: Int,
    onSelected: (index: Int) -> Unit,
    backdrop: Backdrop?,
    tabsCount: Int,
    accentColor: Color,
    tabContentColor: Color,
    surfaceContainer: Color,
    outlineColor: Color = Color.Unspecified,
    isDark: Boolean,
    glass: Boolean,
    modifier: Modifier = Modifier,
    pageOffset: Float = selectedIndex.toFloat(),
    content: @Composable RowScope.((Int) -> Unit) -> Unit,
) {
    if (tabsCount <= 0) return
    val index = selectedIndex.coerceIn(0, tabsCount - 1)
    val page = if (pageOffset.isFinite()) {
        pageOffset.coerceIn(0f, (tabsCount - 1).toFloat())
    } else index.toFloat()
    val glassBackdrop = backdrop?.takeIf { glass && isRuntimeShaderSupported() }
    val containerColor = if (glassBackdrop != null) surfaceContainer.copy(alpha = DkGlass.SurfaceAlpha) else surfaceContainer
    val density = LocalDensity.current
    val isLtr = LocalLayoutDirection.current == LayoutDirection.Ltr
    val direction = if (isLtr) 1f else -1f
    val inset = with(density) { DkGlass.inset.roundToPx().toFloat() }
    val reduced = dev.daji.designkit.core.theme.LocalDkThemeConfig.current.reducedMotion
    val scope = rememberCoroutineScope()
    var widthPx by remember { mutableIntStateOf(0) }
    val tabWidth = ((widthPx - 2 * inset) / tabsCount).coerceAtLeast(0f)
    val offset = remember { Animatable(0f) }
    val panelOffset by remember(inset) {
        derivedStateOf {
            val fraction = (offset.value / widthPx.coerceAtLeast(1)).fastCoerceIn(-1f, 1f)
            inset * fraction.sign * EaseOut.transform(abs(fraction))
        }
    }
    val selected by rememberUpdatedState(index)
    val onSelect by rememberUpdatedState(onSelected)

    fun settlePanel() {
        scope.launch { offset.animateTo(0f, spring(1f, 300f, 0.5f)) }
    }

    val motion = remember(scope, tabsCount, tabWidth, isLtr, inset, reduced) {
        // Keep the requested position separate from the spring. On quick swipes a
        // replacement animateTo may still be waiting for the previous one to cancel.
        var target = page
        var downTab = 0f
        var travel = 0f
        DampedDragAnimation(
            animationScope = scope,
            initialValue = page,
            valueRange = 0f..(tabsCount - 1).toFloat(),
            visibilityThreshold = 0.001f,
            initialScale = 1f,
            pressedScale = DkGlass.pressedHeight / DkGlass.restingHeight,
            reducedMotion = reduced,
            onDragStarted = { position ->
                val logicalX = if (isLtr) position.x else widthPx - position.x
                val downX = logicalX - inset
                downTab = if (tabWidth > 0f) {
                    (downX / tabWidth).toInt().coerceIn(0, tabsCount - 1).toFloat()
                } else selected.toFloat()
                travel = 0f
                target = downTab
                updateValue(target)
            },
            onDrag = { _, delta ->
                if (tabWidth > 0f && delta.x != 0f) {
                    travel += delta.x
                    target = (downTab + direction * travel / tabWidth).coerceIn(valueRange)
                    updateValue(target)
                    val distance = travel
                    if (!reduced) scope.launch { offset.snapTo(distance) }
                }
            },
            onDragStopped = {
                val destination = target.roundToInt()
                updateValue(destination.toFloat())
                settlePanel()
                if (destination != selected) onSelect(destination)
            },
            onDragCancelled = {
                updateValue(selected.toFloat())
                settlePanel()
            },
        )
    }

    LaunchedEffect(motion, index, page) {
        if (motion.isDragging) return@LaunchedEffect
        if (page != index.toFloat()) {
            motion.followPage(page)
        } else if (motion.targetValue != page) {
            // A settled swipe needs only the last fraction of a tab. Do not trigger
            // a second press on that last frame or on intermediate pager updates.
            if (abs(motion.targetValue - page) < 1f) motion.followPage(page)
            else motion.animateToValue(page)
        }
    }

    fun activateTab(destination: Int) {
        if (destination !in 0 until tabsCount) return
        motion.animateToValue(destination.toFloat())
        if (destination != selected) onSelect(destination)
    }

    val highlight = if (glassBackdrop != null) {
        remember(motion) {
            InteractiveHighlight(
                progress = { motion.pressProgress },
                center = { size ->
                    val x = inset + (motion.value + 0.5f) * tabWidth
                    Offset(if (isLtr) x else size.width - x, size.height / 2f)
                },
            ).modifier
        }
    } else Modifier

    // Share the sensor registration. The solid path allocates neither shaders nor captures.
    val lightAngle = if (glassBackdrop != null) rememberQuantizedGravityAngle() else null
    val panel = if (glassBackdrop != null && lightAngle != null) {
        val edge = rememberGravityRotatedHighlight(lightAngle, extraDegrees = -45f)
        Modifier.drawBackdrop(
            backdrop = glassBackdrop,
            shape = { CircleShape },
            effects = {
                padding = maxOf(padding, 40.dp.toPx())
                vibrancy()
                blur(DkGlass.blur.toPx(), DkGlass.blur.toPx())
                lens(refractionHeight = DkGlass.refraction.toPx(), refractionAmount = DkGlass.refraction.toPx())
            },
            onDrawFront = { drawEdgeStroke(CircleShape, edge.value, 0.75f) },
            layerBlock = {
                val stretch = 16.dp.toPx() / size.width.coerceAtLeast(1f)
                scaleX = 1f + stretch * motion.pressProgress
                scaleY = scaleX
            },
            onDrawSurface = { drawRect(containerColor) },
        )
    } else Modifier.background(containerColor, CircleShape)

    Box(modifier.width(IntrinsicSize.Min), contentAlignment = Alignment.CenterStart) {
        Row(
            Modifier
                .onSizeChanged { widthPx = it.width }
                .selectableGroup()
                .graphicsLayer { translationX = panelOffset }
                .dropShadow(
                    shape = CircleShape,
                    shadow = Shadow(
                        radius = DkElevation.floating,
                        color = Color.Black,
                        alpha = if (isDark) 0.2f else 0.1f,
                    ),
                )
                .then(panel)
                .then(
                    if (outlineColor == Color.Unspecified) Modifier
                    else Modifier.border(1.dp, outlineColor, CircleShape),
                )
                .then(highlight)
                .then(motion.modifier)
                .height(DkSize.bottomBar)
                .padding(DkGlass.inset),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CompositionLocalProvider(
                LocalContentColor provides tabContentColor,
                MiuixContentColor provides tabContentColor,
            ) {
                content(::activateTab)
            }
        }

        if (tabWidth <= 0f) return@Box
        val indicator = Modifier
            .padding(horizontal = DkGlass.inset)
            .graphicsLayer { translationX = direction * motion.value * tabWidth + panelOffset }
        val indicatorSize = Modifier.height(DkGlass.restingHeight).width(with(density) { tabWidth.toDp() })
        val stretch: GraphicsLayerScope.() -> Unit = {
            val velocity = motion.velocity / 10f
            scaleX = motion.scaleX / (1f - (velocity * 0.75f).fastCoerceIn(-0.2f, 0.2f))
            scaleY = motion.scaleY * (1f - (velocity * 0.25f).fastCoerceIn(-0.2f, 0.2f))
        }

        CompositionLocalProvider(
            LocalTabReplica provides true,
            LocalFloatingBottomBarTabScale provides { lerp(1f, DkGlass.PressScale, motion.pressProgress) },
            LocalContentColor provides accentColor,
            MiuixContentColor provides accentColor,
        ) {
            if (glassBackdrop != null && lightAngle != null) {
                val tabs = rememberLayerBackdrop()
                val combined = rememberCombinedBackdrop(glassBackdrop, tabs)
                val edge = rememberGravityRotatedHighlight(lightAngle, extraDegrees = 90f)

                // Capture the actual surface under the accent icons too. Sampling bare
                // transparent icons would leave the base labels visible through the lens.
                Row(
                    Modifier
                        .clearAndSetSemantics {}
                        .alpha(0f)
                        .layerBackdrop(tabs)
                        .graphicsLayer { translationX = panelOffset }
                        .drawBackdrop(
                            backdrop = glassBackdrop,
                            shape = { CircleShape },
                            effects = {
                                vibrancy()
                                blur(DkGlass.blur.toPx(), DkGlass.blur.toPx())
                                lens(refractionHeight = DkGlass.refraction.toPx(), refractionAmount = DkGlass.refraction.toPx())
                            },
                            onDrawSurface = { drawRect(containerColor) },
                        )
                        .then(highlight)
                        .height(DkGlass.restingHeight)
                        .padding(horizontal = DkGlass.inset),
                    verticalAlignment = Alignment.CenterVertically,
                    content = { content(::activateTab) },
                )
                Box(
                    indicator
                        .drawBackdrop(
                            backdrop = combined,
                            shape = { CircleShape },
                            effects = {
                                val progress = motion.pressProgress
                                lens(
                                    refractionHeight = 10.dp.toPx() * progress,
                                    refractionAmount = 14.dp.toPx() * progress,
                                    depthEffect = true,
                                    chromaticAberration = 0.5f,
                                )
                            },
                            onDrawFront = { drawEdgeStroke(CircleShape, edge.value, motion.pressProgress) },
                            layerBlock = stretch,
                            onDrawSurface = {
                                val progress = motion.pressProgress
                                val shade = if (isDark) Color.White else Color.Black
                                drawRect(shade.copy(alpha = 0.1f * (1f - progress)))
                                drawRect(Color.Black.copy(alpha = 0.03f * progress))
                            },
                        )
                        .innerShadow(shape = CircleShape) {
                            InnerShadow(
                                radius = 8.dp * motion.pressProgress,
                                color = Color.Black.copy(alpha = 0.15f),
                                alpha = motion.pressProgress,
                            )
                        }
                        .then(indicatorSize),
                )
            } else {
                // Keep accent pixels aligned to their original cells as the clip slides.
                Box(
                    indicator
                        .graphicsLayer(stretch)
                        .clip(CircleShape)
                        .background(surfaceContainer)
                        .background(accentColor.copy(alpha = 0.15f))
                        .then(indicatorSize),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    Row(
                        Modifier
                            .clearAndSetSemantics {}
                            .graphicsLayer {
                                // Only the mask stretches. The inner label still gets
                                // the same 1.2x press scale as its glass counterpart.
                                stretch()
                                scaleX = 1f / scaleX
                                scaleY = 1f / scaleY
                            }
                            .wrapContentWidth(align = Alignment.Start, unbounded = true)
                            .requiredWidth(with(density) { (widthPx - 2 * inset).toDp() })
                            .height(DkGlass.restingHeight)
                            .graphicsLayer { translationX = -direction * motion.value * tabWidth },
                        verticalAlignment = Alignment.CenterVertically,
                        content = { content(::activateTab) },
                    )
                }
            }
        }
    }
}
