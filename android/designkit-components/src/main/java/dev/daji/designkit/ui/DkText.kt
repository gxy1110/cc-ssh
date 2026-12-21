package dev.daji.designkit.ui

import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.daji.designkit.core.theme.DkUiMode
import dev.daji.designkit.core.theme.LocalDkUiMode
import top.yukonga.miuix.kmp.basic.Icon as MiuixIcon
import top.yukonga.miuix.kmp.basic.IconButton as MiuixIconButton
import top.yukonga.miuix.kmp.basic.Text as MiuixText

/** Type roles shared by both design languages. */
enum class DkTextStyle {
    Headline,
    Title,
    Subtitle,
    Body,
    Label,
    Caption,
}

/**
 * The only text primitive screens should use. It maps one role onto Material typography or
 * Miuix text styles, so switching [LocalDkUiMode] never changes a screen's own source.
 *
 * [fontSize] / [fontWeight] are escape hatches for components that animate type (the collapsing
 * top bar), not for screens: a screen must stay on the six roles above.
 */
@Composable
fun DkText(
    text: String,
    modifier: Modifier = Modifier,
    style: DkTextStyle = DkTextStyle.Body,
    color: Color = Color.Unspecified,
    maxLines: Int = Int.MAX_VALUE,
    overflow: TextOverflow = TextOverflow.Clip,
    fontSize: TextUnit? = null,
    fontWeight: FontWeight? = null,
    lineHeight: TextUnit? = null,
    fontFamily: FontFamily? = null,
) {
    val colors = dkColors()
    val resolved = if (color == Color.Unspecified) {
        when (style) {
            DkTextStyle.Caption -> colors.onSurfaceVariant
            DkTextStyle.Label -> colors.primary
            else -> colors.onBackground
        }
    } else {
        color
    }

    when (LocalDkUiMode.current) {
        DkUiMode.Material -> {
            val base = when (style) {
                DkTextStyle.Headline -> MaterialTheme.typography.headlineLarge
                DkTextStyle.Title -> MaterialTheme.typography.titleLarge
                DkTextStyle.Subtitle -> MaterialTheme.typography.titleMedium
                DkTextStyle.Body -> MaterialTheme.typography.bodyLarge
                DkTextStyle.Label -> MaterialTheme.typography.labelLarge
                DkTextStyle.Caption -> MaterialTheme.typography.bodySmall
            }
            Text(
                text = text,
                modifier = modifier,
                color = resolved,
                style = base.copy(
                    fontSize = fontSize ?: base.fontSize,
                    fontFamily = fontFamily ?: base.fontFamily,
                    lineHeight = lineHeight ?: base.lineHeight,
                    fontWeight = fontWeight ?: base.fontWeight,
                ),
                maxLines = maxLines,
                overflow = overflow,
            )
        }

        DkUiMode.Miuix -> MiuixText(
            text = text,
            modifier = modifier,
            color = resolved,
            lineHeight = lineHeight ?: TextUnit.Unspecified,
            fontFamily = fontFamily,
            fontSize = fontSize ?: when (style) {
                DkTextStyle.Headline -> 34.sp
                DkTextStyle.Title -> 22.sp
                DkTextStyle.Subtitle -> 17.sp
                DkTextStyle.Body -> 15.sp
                DkTextStyle.Label -> 13.sp
                DkTextStyle.Caption -> 12.sp
            },
            fontWeight = fontWeight ?: when (style) {
                DkTextStyle.Headline -> FontWeight.Bold
                DkTextStyle.Title -> FontWeight.SemiBold
                DkTextStyle.Subtitle -> FontWeight.Medium
                else -> FontWeight.Normal
            },
            maxLines = maxLines,
            overflow = overflow,
        )
    }
}

/** Icon primitive so a screen passes a vector and never imports the platform icon twice. */
@Composable
fun DkIcon(
    imageVector: ImageVector,
    contentDescription: String? = null,
    modifier: Modifier = Modifier,
    tint: Color = Color.Unspecified,
) {
    val resolvedTint = if (tint == Color.Unspecified) {
        when (LocalDkUiMode.current) {
            DkUiMode.Material -> androidx.compose.material3.LocalContentColor.current
            DkUiMode.Miuix -> top.yukonga.miuix.kmp.theme.LocalContentColor.current
        }
    } else {
        tint
    }

    when (LocalDkUiMode.current) {
        DkUiMode.Material -> Icon(
            imageVector = imageVector,
            contentDescription = contentDescription,
            modifier = modifier.size(DkSize.icon),
            tint = resolvedTint,
        )

        DkUiMode.Miuix -> MiuixIcon(
            imageVector = imageVector,
            contentDescription = contentDescription,
            modifier = modifier.size(DkSize.icon),
            tint = resolvedTint,
        )
    }
}

/** Standard 48dp icon button used by top bars and search fields. */
@Composable
fun DkIconButton(
    imageVector: ImageVector,
    contentDescription: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tint: Color = Color.Unspecified,
) {
    val resolvedTint = if (tint == Color.Unspecified) dkColors().onSurfaceVariant else tint
    when (LocalDkUiMode.current) {
        DkUiMode.Material -> IconButton(onClick = onClick, modifier = modifier) {
            Icon(
                imageVector = imageVector,
                contentDescription = contentDescription,
                modifier = Modifier.size(DkSize.icon),
                tint = resolvedTint,
            )
        }

        DkUiMode.Miuix -> MiuixIconButton(onClick = onClick, modifier = modifier) {
            MiuixIcon(
                imageVector = imageVector,
                contentDescription = contentDescription,
                modifier = Modifier.size(DkSize.icon),
                tint = resolvedTint,
            )
        }
    }
}

/** Hairline divider that reads correctly on both surfaces. */
@Composable
fun DkDivider(modifier: Modifier = Modifier, color: Color = dkColors().outline.copy(alpha = 0.18f)) {
    when (LocalDkUiMode.current) {
        DkUiMode.Material -> androidx.compose.material3.HorizontalDivider(modifier = modifier, color = color)
        DkUiMode.Miuix -> top.yukonga.miuix.kmp.basic.HorizontalDivider(modifier = modifier, color = color)
    }
}

private fun symbol(name: String, svg: String) =
    ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).apply {
        addPath(
            pathData = PathParser().parsePathString(svg).toNodes(),
            fill = SolidColor(Color.Black),
            pathFillType = PathFillType.EvenOdd,
        )
    }.build()

/** Shared navigation and appearance symbols. */
object DkIcons {
    val expand = Icons.Filled.KeyboardArrowDown
    val collapse = Icons.Filled.KeyboardArrowUp
    val home = Icons.Filled.Home
    val catalog = symbol(
        "Components",
        "M3 5Q3 3 5 3H9Q11 3 11 5V9Q11 11 9 11H5Q3 11 3 9Z " +
            "M13 5Q13 3 15 3H19Q21 3 21 5V9Q21 11 19 11H15Q13 11 13 9Z " +
            "M3 15Q3 13 5 13H9Q11 13 11 15V19Q11 21 9 21H5Q3 21 3 19Z " +
            "M17 13a4 4 0 1 0 0 8a4 4 0 1 0 0 -8",
    )
    val palette = symbol(
        "Palette",
        "M12 2 C6.4 2 2 6.3 2 12 S6.5 22 12 22 C15 22 15.9 19.5 14.6 17.5 " +
            "C13.9 16.4 14.5 15.3 16.2 15.3 H17.5 C24.8 15.3 23 2 12 2 Z " +
            "M6 11a1.45 1.45 0 1 0 0 2.9a1.45 1.45 0 1 0 0 -2.9 " +
            "M8.5 6.5a1.45 1.45 0 1 0 0 2.9a1.45 1.45 0 1 0 0 -2.9 " +
            "M13.5 5a1.45 1.45 0 1 0 0 2.9a1.45 1.45 0 1 0 0 -2.9 " +
            "M17.8 8.2a1.45 1.45 0 1 0 0 2.9a1.45 1.45 0 1 0 0 -2.9",
    )
    val night = symbol("Night", "M20.7 15A9.3 9.3 0 0 1 9 3.3 A9.5 9.5 0 1 0 20.7 15Z")
    val dock = symbol(
        "Dock",
        "M8 5H16a7 7 0 0 1 0 14H8A7 7 0 0 1 8 5Z M8 7a5 5 0 0 0 0 10H16a5 5 0 0 0 0 -10Z " +
            "M8 8.5a3.5 3.5 0 1 0 0 7a3.5 3.5 0 1 0 0 -7",
    )
    val settings = Icons.Filled.Settings
    val about = Icons.Filled.Info
    val search = Icons.Filled.Search
    val star = Icons.Filled.Star
    val favorite = Icons.Filled.Favorite
    val check = Icons.Filled.Check
    val person = Icons.Filled.Person
    val warning = Icons.Filled.Warning
    val close = Icons.Filled.Close
    val back = Icons.AutoMirrored.Filled.ArrowBack
}
