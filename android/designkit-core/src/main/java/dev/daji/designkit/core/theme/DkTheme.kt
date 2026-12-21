package dev.daji.designkit.core.theme

import android.app.Activity
import android.content.Context
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowInsetsControllerCompat
import com.materialkolor.dynamiccolor.ColorSpec
import com.materialkolor.dynamiccolor.DynamicScheme
import com.materialkolor.hct.Hct
import com.materialkolor.scheme.SchemeCmf
import com.materialkolor.scheme.SchemeContent
import com.materialkolor.scheme.SchemeExpressive
import com.materialkolor.scheme.SchemeFidelity
import com.materialkolor.scheme.SchemeFruitSalad
import com.materialkolor.scheme.SchemeMonochrome
import com.materialkolor.scheme.SchemeNeutral
import com.materialkolor.scheme.SchemeRainbow
import com.materialkolor.scheme.SchemeTonalSpot
import com.materialkolor.scheme.SchemeVibrant
import top.yukonga.miuix.kmp.theme.ColorSchemeMode
import top.yukonga.miuix.kmp.theme.LocalContentColor
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.ThemeColorSpec
import top.yukonga.miuix.kmp.theme.ThemeController
import top.yukonga.miuix.kmp.theme.ThemePaletteStyle

/** Which design language the whole app renders in. */
enum class DkUiMode {
    Material,
    Miuix,
}

/**
 * The palette the app should derive.
 *
 * `MONET_*` modes follow the system wallpaper (Android 12+) and fall back to
 * [FallbackSeedColor] on older devices.
 */
enum class DkColorMode {
    SYSTEM,
    LIGHT,
    DARK,
    MONET_SYSTEM,
    MONET_LIGHT,
    MONET_DARK,
    DARK_AMOLED,
    ;

    val isSystem: Boolean get() = this == SYSTEM || this == MONET_SYSTEM

    val isDark: Boolean
        get() = this == DARK || this == MONET_DARK || this == DARK_AMOLED

    val isAmoled: Boolean get() = this == DARK_AMOLED

    val isMonet: Boolean get() = this == MONET_SYSTEM || this == MONET_LIGHT || this == MONET_DARK
}

/** Material 3 palette styles supported by material-color-utilities. */
enum class DkPaletteStyle {
    TonalSpot,
    Neutral,
    Vibrant,
    Expressive,
    Rainbow,
    FruitSalad,
    Monochrome,
    Fidelity,
    Content,
    Cmf,
    ;

    val supportsSpec2025: Boolean
        get() = this == TonalSpot || this == Neutral || this == Vibrant || this == Expressive
}

/** Resolve a spec version to one the chosen palette style can actually render. */
fun ColorSpec.SpecVersion.effectiveFor(style: DkPaletteStyle): ColorSpec.SpecVersion = when {
    style == DkPaletteStyle.Cmf -> ColorSpec.SpecVersion.SPEC_2026
    this == ColorSpec.SpecVersion.SPEC_2026 -> ColorSpec.SpecVersion.SPEC_2021
    this == ColorSpec.SpecVersion.SPEC_2025 && !style.supportsSpec2025 -> ColorSpec.SpecVersion.SPEC_2021
    else -> this
}

/**
 * The complete visual configuration of a DesignKit app.
 *
 * Everything here is a value: no repository or SharedPreferences is involved, so a host
 * app can persist these fields however it likes.
 */
@Immutable
data class DkThemeConfig(
    val colorMode: DkColorMode = DkColorMode.SYSTEM,
    /** ARGB seed colour; `0` means "derive from the system wallpaper / fallback seed". */
    val keyColor: Int = 0,
    val paletteStyle: DkPaletteStyle = DkPaletteStyle.TonalSpot,
    val colorSpec: ColorSpec.SpecVersion = ColorSpec.SpecVersion.SPEC_2025,
    /** Use a pure black page in dark mode, including wallpaper palettes. */
    val pureBlack: Boolean = false,
    val reducedMotion: Boolean = false,
)

val LocalDkUiMode = staticCompositionLocalOf { DkUiMode.Material }

val LocalDkThemeConfig = staticCompositionLocalOf { DkThemeConfig() }

val LocalDkDark = staticCompositionLocalOf { false }

/** Seed used when neither the wallpaper nor a user colour is available. */
val FallbackSeedColor = Color(0xFFFF9CA8)

/** The 15 default seed colours offered by the reference manager, brand pink first. */
val DkKeyColors: List<Int> = listOf(
    0xFFFF9CA8, 0xFFF44336, 0xFFE91E63, 0xFF9C27B0, 0xFF673AB7, 0xFF3F51B5, 0xFF2196F3,
    0xFF00BCD4, 0xFF009688, 0xFF4FAF50, 0xFFFFEB3B, 0xFFFFC107, 0xFFFF9800, 0xFF795548,
    0xFF607D8F,
).map { it.toInt() }

/** Softer silhouette than the Material defaults, shared by both design languages. */
val DkShapes = Shapes(
    extraSmall = androidx.compose.foundation.shape.RoundedCornerShape(8.dp),
    small = androidx.compose.foundation.shape.RoundedCornerShape(12.dp),
    medium = androidx.compose.foundation.shape.RoundedCornerShape(18.dp),
    large = androidx.compose.foundation.shape.RoundedCornerShape(24.dp),
    extraLarge = androidx.compose.foundation.shape.RoundedCornerShape(32.dp),
)

val DkTypography = Typography(
    bodyLarge = TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = FontWeight.Normal,
        fontSize = 16.sp,
        lineHeight = 24.sp,
        letterSpacing = 0.5.sp,
    ),
)

/**
 * Root of every DesignKit app.
 *
 * Switching [uiMode] at runtime is the point of the library: screens are written once and
 * the same content is painted by Material 3 Expressive or Miuix below this call.
 */
@Composable
fun DkTheme(
    uiMode: DkUiMode = LocalDkUiMode.current,
    config: DkThemeConfig = LocalDkThemeConfig.current,
    content: @Composable () -> Unit,
) {
    val systemDark = isSystemInDarkTheme()
    val dark = config.colorMode.isDark || (config.colorMode.isSystem && systemDark)

    CompositionLocalProvider(
        LocalDkUiMode provides uiMode,
        LocalDkThemeConfig provides config,
        LocalDkDark provides dark,
    ) {
        when (uiMode) {
            DkUiMode.Material -> DkMaterialTheme(config, dark, content)
            DkUiMode.Miuix -> DkMiuixTheme(config, dark, content)
        }
    }
}

/** Material 3 Expressive path. */
@Composable
private fun DkMaterialTheme(
    config: DkThemeConfig,
    dark: Boolean,
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val scheme = rememberDkColorScheme(context, config, dark)
    LaunchedEffect(dark) { applyBarAppearance(context, dark) }
    MaterialExpressiveTheme(
        colorScheme = scheme,
        motionScheme = MotionScheme.expressive(),
        shapes = DkShapes,
        typography = DkTypography,
        content = content,
    )
}

/** Miuix path. Miuix derives its own palette from the same seed/style/spec triple. */
@Composable
private fun DkMiuixTheme(
    config: DkThemeConfig,
    dark: Boolean,
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val seed = resolveMiuixSeed(context, config, dark)
    val controller = remember(config.colorMode, config.paletteStyle, config.colorSpec, dark, seed) {
        ThemeController(
            colorSchemeMode = when (config.colorMode) {
                // Preserve Miuix's native neutral surfaces until the user selects a seed.
                DkColorMode.SYSTEM -> if (seed == null) ColorSchemeMode.System else ColorSchemeMode.MonetSystem
                DkColorMode.LIGHT -> if (seed == null) ColorSchemeMode.Light else ColorSchemeMode.MonetLight
                DkColorMode.DARK -> if (seed == null) ColorSchemeMode.Dark else ColorSchemeMode.MonetDark
                DkColorMode.MONET_SYSTEM -> ColorSchemeMode.MonetSystem
                DkColorMode.MONET_LIGHT -> ColorSchemeMode.MonetLight
                DkColorMode.MONET_DARK, DkColorMode.DARK_AMOLED -> ColorSchemeMode.MonetDark
            },
            keyColor = seed,
            isDark = dark,
            paletteStyle = runCatching {
                ThemePaletteStyle.valueOf(config.paletteStyle.name)
            }.getOrDefault(ThemePaletteStyle.TonalSpot),
            colorSpec = when (config.colorSpec.effectiveFor(config.paletteStyle)) {
                ColorSpec.SpecVersion.SPEC_2021 -> ThemeColorSpec.Spec2021
                else -> ThemeColorSpec.Spec2025
            },
        )
    }

    MiuixTheme(controller = controller) {
        LaunchedEffect(dark) { applyBarAppearance(context, dark) }
        val base = MiuixTheme.colorScheme
        val colors = if (config.pureBlack && dark) {
            base.copy(background = Color.Black, surface = Color.Black)
        } else {
            base
        }
        MiuixTheme(colors) {
            CompositionLocalProvider(LocalContentColor provides MiuixTheme.colorScheme.onBackground) {
                content()
            }
        }
    }
}

@Composable
private fun rememberDkColorScheme(
    context: Context,
    config: DkThemeConfig,
    dark: Boolean,
): ColorScheme {
    val seed = resolveMaterialSeed(context, config, dark)
    return remember(seed, dark, config.paletteStyle, config.colorSpec, (config.colorMode.isAmoled || (config.pureBlack && dark))) {
        val scheme = createDynamicScheme(
            seedColor = seed,
            isDark = dark,
            style = config.paletteStyle,
            specVersion = config.colorSpec.effectiveFor(config.paletteStyle),
        )
        scheme.toColorScheme(amoled = (config.colorMode.isAmoled || (config.pureBlack && dark)))
    }
}

private fun resolveMaterialSeed(context: Context, config: DkThemeConfig, dark: Boolean): Color = when {
    config.keyColor != 0 -> Color(config.keyColor)
    config.colorMode.isMonet && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
        (if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)).primary
    else -> FallbackSeedColor
}

private fun resolveMiuixSeed(context: Context, config: DkThemeConfig, dark: Boolean): Color? = when {
    config.keyColor != 0 -> Color(config.keyColor)
    config.colorMode.isMonet && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
        (if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)).primary
    config.colorMode.isMonet -> FallbackSeedColor
    else -> null
}

private fun applyBarAppearance(context: Context, dark: Boolean) {
    val window = (context as? Activity)?.window ?: return
    WindowInsetsControllerCompat(window, window.decorView).apply {
        isAppearanceLightStatusBars = !dark
        isAppearanceLightNavigationBars = !dark
    }
}

private fun createDynamicScheme(
    seedColor: Color,
    isDark: Boolean,
    style: DkPaletteStyle,
    specVersion: ColorSpec.SpecVersion,
): DynamicScheme {
    val seed = listOf(Hct.fromInt(seedColor.toArgb()))
    return when (style) {
        DkPaletteStyle.Neutral -> SchemeNeutral(seed, isDark, 0.0, specVersion)
        DkPaletteStyle.TonalSpot -> SchemeTonalSpot(seed, isDark, 0.0, specVersion)
        DkPaletteStyle.Vibrant -> SchemeVibrant(seed, isDark, 0.0, specVersion)
        DkPaletteStyle.Expressive -> SchemeExpressive(seed, isDark, 0.0, specVersion)
        DkPaletteStyle.Rainbow -> SchemeRainbow(seed, isDark, 0.0, specVersion)
        DkPaletteStyle.FruitSalad -> SchemeFruitSalad(seed, isDark, 0.0, specVersion)
        DkPaletteStyle.Monochrome -> SchemeMonochrome(seed, isDark, 0.0, specVersion)
        DkPaletteStyle.Fidelity -> SchemeFidelity(seed, isDark, 0.0, specVersion)
        DkPaletteStyle.Content -> SchemeContent(seed, isDark, 0.0, specVersion)
        DkPaletteStyle.Cmf -> SchemeCmf(seed, isDark, 0.0, specVersion)
    }
}

private fun DynamicScheme.toColorScheme(amoled: Boolean): ColorScheme {
    val scheme = ColorScheme(
        primary = Color(primary),
        onPrimary = Color(onPrimary),
        primaryContainer = Color(primaryContainer),
        onPrimaryContainer = Color(onPrimaryContainer),
        inversePrimary = Color(inversePrimary),
        secondary = Color(secondary),
        onSecondary = Color(onSecondary),
        secondaryContainer = Color(secondaryContainer),
        onSecondaryContainer = Color(onSecondaryContainer),
        tertiary = Color(tertiary),
        onTertiary = Color(onTertiary),
        tertiaryContainer = Color(tertiaryContainer),
        onTertiaryContainer = Color(onTertiaryContainer),
        background = Color(background),
        onBackground = Color(onBackground),
        surface = Color(surface),
        onSurface = Color(onSurface),
        surfaceVariant = Color(surfaceVariant),
        onSurfaceVariant = Color(onSurfaceVariant),
        surfaceTint = Color(surfaceTint),
        inverseSurface = Color(inverseSurface),
        inverseOnSurface = Color(inverseOnSurface),
        error = Color(error),
        onError = Color(onError),
        errorContainer = Color(errorContainer),
        onErrorContainer = Color(onErrorContainer),
        outline = Color(outline),
        outlineVariant = Color(outlineVariant),
        scrim = Color(scrim),
        surfaceBright = Color(surfaceBright),
        surfaceDim = Color(surfaceDim),
        surfaceContainer = Color(surfaceContainer),
        surfaceContainerHigh = Color(surfaceContainerHigh),
        surfaceContainerHighest = Color(surfaceContainerHighest),
        surfaceContainerLow = Color(surfaceContainerLow),
        surfaceContainerLowest = Color(surfaceContainerLowest),
        primaryFixed = Color(primaryFixed),
        primaryFixedDim = Color(primaryFixedDim),
        onPrimaryFixed = Color(onPrimaryFixed),
        onPrimaryFixedVariant = Color(onPrimaryFixedVariant),
        secondaryFixed = Color(secondaryFixed),
        secondaryFixedDim = Color(secondaryFixedDim),
        onSecondaryFixed = Color(onSecondaryFixed),
        onSecondaryFixedVariant = Color(onSecondaryFixedVariant),
        tertiaryFixed = Color(tertiaryFixed),
        tertiaryFixedDim = Color(tertiaryFixedDim),
        onTertiaryFixed = Color(onTertiaryFixed),
        onTertiaryFixedVariant = Color(onTertiaryFixedVariant),
    )
    return if (!amoled) {
        scheme
    } else {
        scheme.copy(
            background = Color.Black,
            onBackground = Color.White,
            surface = Color.Black,
            onSurface = Color.White,
            surfaceDim = Color.Black,
            surfaceContainerLowest = Color.Black,
            surfaceContainerLow = Color.Black,
            surfaceContainer = Color.Black,
            surfaceContainerHigh = Color.Black,
            surfaceContainerHighest = Color.Black,
        )
    }
}
