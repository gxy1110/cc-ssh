package dev.daji.designkit.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp

@Composable
fun DkFormField(
    label: String, value: String, onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier, hint: String? = null, errorText: String? = null,
    enabled: Boolean = true, readOnly: Boolean = false,
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(DkSpacing.sm)) {
        DkText(label, style = DkTextStyle.Subtitle)
        DkTextField(
            value, onValueChange, Modifier.semantics { contentDescription = label },
            enabled = enabled, readOnly = readOnly, errorText = errorText,
        )
        val note = errorText ?: hint
        if (note != null) DkText(
            note, style = DkTextStyle.Caption,
            color = if (errorText != null) dkColors().error else dkColors().onSurfaceVariant,
        )
    }
}

@Composable
fun DkPasswordField(
    value: String, onValueChange: (String) -> Unit, label: String,
    modifier: Modifier = Modifier, enabled: Boolean = true,
) {
    var revealed by remember(enabled) { mutableStateOf(false) }
    DkTextField(
        value, onValueChange, modifier.semantics { contentDescription = label },
        placeholder = label, enabled = enabled,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        visualTransformation = if (revealed) VisualTransformation.None else PasswordVisualTransformation(),
        trailingIcon = if (enabled) ({
            DkButton(
                stringResource(if (revealed) R.string.dk_hide else R.string.dk_reveal),
                { revealed = !revealed }, variant = DkButtonVariant.Text,
            )
        }) else null,
    )
}

/** Keep the draft (including an empty field or a minus sign) while validating the range. */
@Composable
fun DkNumberField(
    value: String, onValueChange: (String) -> Unit, range: IntRange,
    modifier: Modifier = Modifier, enabled: Boolean = true,
) {
    val hint = "${range.first} – ${range.last}"
    DkTextField(
        value, { if (it.isEmpty() || (it == "-" && range.first < 0) || it.toIntOrNull() != null) onValueChange(it) },
        modifier.semantics { contentDescription = hint },
        placeholder = hint, enabled = enabled, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        errorText = if (value.isNotEmpty() && value.toIntOrNull()?.let { it in range } != true) hint else null,
    )
}

@Composable
fun DkTextArea(
    value: String, onValueChange: (String) -> Unit, placeholder: String,
    modifier: Modifier = Modifier, enabled: Boolean = true, readOnly: Boolean = false,
) {
    DkTextField(
        value, onValueChange, modifier.heightIn(min = 120.dp, max = 240.dp),
        placeholder = placeholder, singleLine = false, enabled = enabled, readOnly = readOnly,
    )
}

internal fun parseSeed(text: String): Int? {
    val hex = text.trim().removePrefix("#")
    if (hex.length != 6 || !hex.all { it in "0123456789abcdefABCDEF" }) return null
    return hex.toInt(16) or 0xFF000000.toInt()
}

@Composable
fun DkColorPicker(
    selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier,
    colors: List<Int> = dev.daji.designkit.core.theme.DkKeyColors,
) {
    var hex by rememberSaveable(selected) {
        mutableStateOf(if (selected == 0) "" else "#%06X".format(selected and 0xffffff))
    }
    val candidate = parseSeed(hex)
    val error = if (hex.isNotEmpty() && candidate == null) stringResource(R.string.dk_invalid_color) else null
    Column(modifier, verticalArrangement = Arrangement.spacedBy(DkSpacing.sm)) {
        DkColorSwatches(colors, selected, onSelect)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(DkSpacing.sm)) {
            DkTextField(
                hex, { hex = it }, Modifier.weight(1f).semantics { contentDescription = "HEX" },
                placeholder = "#RRGGBB", errorText = error,
                trailingIcon = { Box(Modifier.size(DkSize.icon).background(candidate?.let { Color(it) } ?: dkColors().outline, CircleShape)) },
            )
            DkButton(
                stringResource(R.string.dk_apply), { candidate?.let(onSelect) },
                enabled = candidate != null && selected != candidate, variant = DkButtonVariant.Tonal,
            )
        }
        if (error != null) DkText(error, color = dkColors().error, style = DkTextStyle.Caption)
    }
}
