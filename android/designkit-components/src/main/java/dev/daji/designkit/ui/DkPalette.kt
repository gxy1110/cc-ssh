package dev.daji.designkit.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.graphics.Color
import dev.daji.designkit.core.theme.DkUiMode
import dev.daji.designkit.core.theme.LocalDkDark
import dev.daji.designkit.core.theme.LocalDkUiMode
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * The small, stable colour vocabulary every DesignKit component uses.
 *
 * Screens must never touch `MaterialTheme.colorScheme` or `MiuixTheme.colorScheme` directly:
 * both themes expose different token names, so going through [DkColors] is what keeps a screen
 * source-compatible with the two design languages.
 */
@Immutable
data class DkColors(
    val background: Color,
    val surface: Color,
    val surfaceContainer: Color,
    val surfaceContainerHigh: Color,
    val onBackground: Color,
    val onSurface: Color,
    val onSurfaceVariant: Color,
    val primary: Color,
    val onPrimary: Color,
    val primaryContainer: Color,
    val onPrimaryContainer: Color,
    val secondaryContainer: Color,
    val onSecondaryContainer: Color,
    val outline: Color,
    val error: Color,
    val onError: Color,
    val isDark: Boolean,
    val positiveContainer: Color = if (isDark) Color(0xFF1A3825) else Color(0xFFDFFAE4),
    val onPositiveContainer: Color = if (isDark) Color(0xFFB8E8C5) else Color(0xFF164A29),
    val positiveDecoration: Color = Color(0xFF36D167),
    val positive: Color = if (isDark) Color(0xFF84DDA1) else Color(0xFF187C48),
)

@Composable
@ReadOnlyComposable
fun dkColors(): DkColors = when (LocalDkUiMode.current) {
    DkUiMode.Material -> {
        val scheme = MaterialTheme.colorScheme
        DkColors(
            background = scheme.surfaceContainer,
            surface = scheme.surface,
            surfaceContainer = scheme.surfaceBright,
            surfaceContainerHigh = scheme.surfaceContainerHigh,
            onBackground = scheme.onBackground,
            onSurface = scheme.onSurface,
            onSurfaceVariant = scheme.onSurfaceVariant,
            primary = scheme.primary,
            onPrimary = scheme.onPrimary,
            primaryContainer = scheme.primaryContainer,
            onPrimaryContainer = scheme.onPrimaryContainer,
            secondaryContainer = scheme.secondaryContainer,
            onSecondaryContainer = scheme.onSecondaryContainer,
            outline = scheme.outline,
            error = scheme.error,
            onError = scheme.onError,
            isDark = LocalDkDark.current,
        )
    }

    DkUiMode.Miuix -> {
        val scheme = MiuixTheme.colorScheme
        DkColors(
            // SukiSU places the white cards on the Miuix scaffold surface.
            background = scheme.surface,
            surface = scheme.surface,
            surfaceContainer = scheme.surfaceContainer,
            surfaceContainerHigh = scheme.surfaceContainerHigh,
            onBackground = scheme.onBackground,
            onSurface = scheme.onSurface,
            onSurfaceVariant = scheme.onSurfaceVariantSummary,
            primary = scheme.primary,
            onPrimary = scheme.onPrimary,
            primaryContainer = scheme.primaryContainer,
            onPrimaryContainer = scheme.onPrimaryContainer,
            secondaryContainer = scheme.secondaryContainer,
            onSecondaryContainer = scheme.onSecondaryContainer,
            outline = scheme.outline,
            error = scheme.error,
            onError = scheme.onError,
            isDark = LocalDkDark.current,
        )
    }
}
