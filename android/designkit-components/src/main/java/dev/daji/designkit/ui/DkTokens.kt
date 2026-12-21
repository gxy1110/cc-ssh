package dev.daji.designkit.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.daji.designkit.core.theme.DkUiMode
import dev.daji.designkit.core.theme.LocalDkUiMode

/** The 4dp-based spacing scale. Every margin, gap and padding in DesignKit comes from here. */
object DkSpacing {
    val xxs = 2.dp
    val xs = 4.dp
    val sm = 8.dp
    val md = 12.dp
    val lg = 16.dp
    val xl = 20.dp
    val xxl = 24.dp
    val xxxl = 32.dp
    val huge = 48.dp

    /** Horizontal page gutter used by every screen. */
    val page
        @Composable get() = if (LocalDkUiMode.current == DkUiMode.Miuix) md else lg
}

/** Corner radii. Cards are deliberately softer than the Material defaults. */
object DkRadius {
    val sm = 12.dp
    val md = 18.dp
    val lg = 24.dp
    val xl = 32.dp
    val hero = 28.dp
    val tile = 22.dp
    val pill = 100.dp
}

/** Fixed component sizes. */
object DkSize {
    val minTouchTarget = 48.dp
    val icon = 24.dp
    val smallIcon = 18.dp
    val bottomBar = 64.dp
    val swatch = 30.dp
}

/** Motion durations, in milliseconds. */
object DkMotion {
    const val Short = 150
    const val Medium = 280
    const val Long = 450
}

object DkLayout {
    val railBreakpoint = 600.dp
    val splitBreakpoint = 840.dp
    val contentMaxWidth = 720.dp
    val dialogMaxWidth = 560.dp
    val statusHeight = 188.dp
    val statusInset = 22.dp
    val tileHeight = 88.dp
    val tileInset = 14.dp
}

object DkDisplayType {
    val hero = 36.sp
    val heroLine = 44.sp
    val metric @Composable get() = if (LocalDkUiMode.current == DkUiMode.Material) 28.sp else 26.sp
    val detail = 14.sp
}

object DkElevation {
    val floating = 10.dp
    val raised = 4.dp
}

object DkOpacity {
    const val Disabled = 0.38f
    const val Scrim = 0.45f
    const val Secondary = 0.78f
}

object DkGlass {
    val edge = 28.dp
    val slot = 76.dp
    val inset = 4.dp
    val blur = 4.dp
    val refraction = 24.dp
    val restingHeight = DkSize.bottomBar - inset * 2
    val pressedHeight = 78.dp
    const val SurfaceAlpha = 0.4f
    const val PressScale = 1.2f
}
