package dev.daji.designkit.ui

import android.content.ClipData
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text as MaterialText
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import dev.daji.designkit.core.theme.DkUiMode
import dev.daji.designkit.core.theme.LocalDkUiMode
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Text input.
 *
 * Material uses an outlined field; Miuix gets the same capsule painted by DesignKit (Miuix's own
 * TextField takes a `TextFieldState` overload, which would leak a foundation-specific state object
 * into every caller). Both share radius, padding and focus colour.
 */
@Composable
fun DkTextField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String = "",
    leadingIcon: ImageVector? = null,
    trailingIcon: (@Composable () -> Unit)? = null,
    singleLine: Boolean = true,
    enabled: Boolean = true,
    readOnly: Boolean = false,
    errorText: String? = null,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    visualTransformation: VisualTransformation = VisualTransformation.None,
) {
    val colors = dkColors()
    val shape = RoundedCornerShape(DkRadius.lg)

    val field = modifier.fillMaxWidth().semantics { if (errorText != null) error(errorText) }
    when (LocalDkUiMode.current) {
        DkUiMode.Material -> OutlinedTextField(
            value = value,
            onValueChange = onValueChange,
            enabled = enabled, readOnly = readOnly, isError = errorText != null,
            keyboardOptions = keyboardOptions, visualTransformation = visualTransformation,
            modifier = field,
            placeholder = { MaterialText(text = placeholder) },
            leadingIcon = leadingIcon?.let {
                {
                    DkIcon(
                        imageVector = it,
                        tint = colors.onSurfaceVariant,
                    )
                }
            },
            trailingIcon = trailingIcon,
            singleLine = singleLine,
            shape = shape,
            colors = OutlinedTextFieldDefaults.colors(
                focusedContainerColor = colors.surfaceContainer,
                unfocusedContainerColor = colors.surfaceContainer,
                focusedBorderColor = colors.primary,
                unfocusedBorderColor = colors.outline.copy(alpha = 0.3f),
                focusedTextColor = colors.onSurface,
                unfocusedTextColor = colors.onSurface,
                cursorColor = colors.primary,
            ),
        )

        DkUiMode.Miuix -> BasicTextField(
            value = value,
            onValueChange = onValueChange,
            enabled = enabled, readOnly = readOnly,
            keyboardOptions = keyboardOptions, visualTransformation = visualTransformation,
            modifier = field
                .clip(shape)
                .background(colors.surfaceContainer)
                .border(1.dp, if (errorText != null) colors.error else colors.outline.copy(alpha = 0.3f), shape)
                .heightIn(min = 52.dp)
                .padding(horizontal = DkSpacing.lg),
            textStyle = TextStyle(color = if (enabled) colors.onSurface else colors.onSurface.copy(alpha = DkOpacity.Disabled), fontSize = 16.sp),
            singleLine = singleLine,
            cursorBrush = SolidColor(colors.primary),
            decorationBox = { innerTextField ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(DkSpacing.sm),
                ) {
                    if (leadingIcon != null) {
                        DkIcon(imageVector = leadingIcon, tint = colors.onSurfaceVariant)
                    }
                    Box(modifier = Modifier.weight(1f).padding(vertical = DkSpacing.md)) {
                        if (value.isEmpty()) {
                            DkText(
                                text = placeholder,
                                style = DkTextStyle.Body,
                                color = colors.onSurfaceVariant,
                                maxLines = 1,
                            )
                        }
                        innerTextField()
                    }
                    trailingIcon?.invoke()
                }
            },
        )
    }
}

/** Search field: a [DkTextField] with a leading magnifier and a clear action once text exists. */
@Composable
fun DkSearchBar(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String = stringResource(R.string.dk_search),
    clearContentDescription: String = stringResource(R.string.dk_clear),
) {
    DkTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier,
        placeholder = placeholder,
        leadingIcon = DkIcons.search,
        trailingIcon = if (value.isNotEmpty()) {
            {
                DkIconButton(
                    imageVector = DkIcons.close,
                    contentDescription = clearContentDescription,
                    onClick = { onValueChange("") },
                )
            }
        } else {
            null
        },
    )
}

/**
 * Confirmation dialog. The surface is drawn by DesignKit instead of Material AlertDialog /
 * Miuix OverlayDialog so the two design languages keep the same radius, padding and button order.
 */
@Composable
fun DkDialog(
    visible: Boolean,
    title: String,
    message: String,
    confirmLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    dismissLabel: String? = null,
) {
    if (!visible) return

    Dialog(onDismissRequest = onDismiss) {
        DkCard(
            modifier = Modifier.widthIn(max = DkLayout.dialogMaxWidth).fillMaxWidth().verticalScroll(rememberScrollState()),
            containerColor = dkColors().surfaceContainerHigh,
            contentPadding = PaddingValues(DkSpacing.xl),
        ) {
            DkText(text = title, style = DkTextStyle.Subtitle)
            Spacer(modifier = Modifier.height(DkSpacing.sm))
            DkText(
                text = message,
                style = DkTextStyle.Body,
                color = dkColors().onSurfaceVariant,
            )
            Spacer(modifier = Modifier.height(DkSpacing.xl))
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(DkSpacing.sm, Alignment.End),
                verticalArrangement = Arrangement.spacedBy(DkSpacing.sm),
            ) {
                if (dismissLabel != null) {
                    DkButton(
                        text = dismissLabel,
                        onClick = onDismiss,
                        variant = DkButtonVariant.Text,
                    )
                }
                DkButton(text = confirmLabel, onClick = onConfirm)
            }
        }
    }
}

/** Monospace code block for component snippets. */
@Composable
fun DkCodeBlock(
    code: String,
    modifier: Modifier = Modifier,
    codeLabel: String = stringResource(R.string.dk_code),
    copyLabel: String = stringResource(R.string.dk_copy),
) {
    val colors = dkColors()
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    var copied by remember(code) { mutableStateOf(false) }
    LaunchedEffect(copied) {
        if (copied) {
            delay(1500)
            copied = false
        }
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(DkRadius.md))
            .background(colors.surfaceContainerHigh)
            .padding(DkSpacing.md),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            DkText(
                text = codeLabel,
                style = DkTextStyle.Label,
                color = colors.onSurfaceVariant,
            )
            Spacer(modifier = Modifier.weight(1f))
            DkButton(
                text = if (copied) stringResource(R.string.dk_copied) else copyLabel,
                onClick = {
                    scope.launch {
                        clipboard.setClipEntry(ClipEntry(ClipData.newPlainText(codeLabel, code)))
                        copied = true
                    }
                },
                variant = DkButtonVariant.Text,
            )
        }
        Spacer(modifier = Modifier.height(DkSpacing.xs))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
        ) {
            BasicText(
                text = code,
                style = TextStyle(
                    fontFamily = FontFamily.Monospace,
                    fontSize = 12.sp,
                    lineHeight = 18.sp,
                    color = colors.onSurface,
                ),
            )
        }
    }
}
