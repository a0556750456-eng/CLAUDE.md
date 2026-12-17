package com.manul.lock

import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Button as MaterialButton
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ButtonElevation
import androidx.compose.material3.OutlinedButton as MaterialOutlinedButton
import androidx.compose.material3.TextButton as MaterialTextButton
import androidx.compose.material3.FilledTonalButton as MaterialFilledTonalButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.material3.LocalTextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.LayoutDirection

internal object ManulPalette {
    val background = Color(0xFF000000)
    val surface = Color(0xFF0D1117)
    val surfaceSecondary = Color(0xFF161B22)
    val border = Color(0xFF28303D)
    val primary = Color(0xFF3B82F6)
    val secondary = Color(0xFF94A3B8)
    val secondaryBorder = Color(0xFF28303D)
    val text = Color(0xFFF8FAFC)
    val secondaryText = Color(0xFFCBD5E1)
    val lightBackground = Color(0xFFF8FAFC)
    val lightPrimary = Color(0xFF1D4ED8)
    val success = Color(0xFF15803D)
    val warning = Color(0xFFD97706)
    val danger = Color(0xFFDC2626)
}

private val ManulSecondaryContainer = ManulPalette.surfaceSecondary
private val ManulSecondaryText = ManulPalette.text
private val ManulSecondaryBorder = ManulPalette.secondaryBorder
private val ManulDisabledText = Color(0xFFCBD5E1)

@Composable
internal fun Button(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    shape: Shape = ButtonDefaults.shape,
    colors: ButtonColors = ButtonDefaults.buttonColors(
        containerColor = MaterialTheme.colorScheme.primary,
        contentColor = MaterialTheme.colorScheme.onPrimary,
        disabledContainerColor = MaterialTheme.colorScheme.primary,
        disabledContentColor = MaterialTheme.colorScheme.onPrimary,
    ),
    elevation: ButtonElevation? = ButtonDefaults.buttonElevation(),
    border: BorderStroke? = null,
    contentPadding: PaddingValues = ButtonDefaults.ContentPadding,
    interactionSource: MutableInteractionSource? = null,
    content: @Composable RowScope.() -> Unit,
) = MaterialButton(
    onClick = onClick,
    modifier = modifier,
    enabled = enabled,
    shape = shape,
    colors = colors,
    elevation = elevation,
    border = border,
    contentPadding = contentPadding,
    interactionSource = interactionSource,
) {
    CompositionLocalProvider(
        LocalTextStyle provides MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
    ) {
        content()
    }
}

@Composable
private fun manulSecondaryButtonColors(): ButtonColors = ButtonDefaults.buttonColors(
    containerColor = ManulSecondaryContainer,
    contentColor = ManulSecondaryText,
    disabledContainerColor = ManulSecondaryContainer,
    disabledContentColor = ManulDisabledText,
)

@Composable
internal fun OutlinedButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    shape: Shape = ButtonDefaults.shape,
    border: BorderStroke? = BorderStroke(1.dp, ManulSecondaryBorder),
    colors: ButtonColors = manulSecondaryButtonColors(),
    elevation: ButtonElevation? = null,
    contentPadding: PaddingValues = ButtonDefaults.ContentPadding,
    interactionSource: MutableInteractionSource? = null,
    content: @Composable RowScope.() -> Unit,
) = MaterialOutlinedButton(
    onClick = onClick,
    modifier = modifier,
    enabled = enabled,
    shape = shape,
    border = border,
    colors = colors,
    elevation = elevation,
    contentPadding = contentPadding,
    interactionSource = interactionSource,
) {
    CompositionLocalProvider(
        LocalTextStyle provides MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
    ) {
        content()
    }
}

@Composable
internal fun TextButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    shape: Shape = ButtonDefaults.shape,
    colors: ButtonColors = manulSecondaryButtonColors(),
    contentPadding: PaddingValues = ButtonDefaults.TextButtonContentPadding,
    interactionSource: MutableInteractionSource? = null,
    content: @Composable RowScope.() -> Unit,
) {
    val outlinedModifier = modifier.border(1.dp, ManulSecondaryBorder, shape)
    MaterialTextButton(
        onClick = onClick,
        modifier = outlinedModifier,
        enabled = enabled,
        shape = shape,
        colors = colors,
        contentPadding = contentPadding,
        interactionSource = interactionSource,
    ) {
        CompositionLocalProvider(
            LocalTextStyle provides MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
        ) {
            content()
        }
    }
}

@Composable
internal fun FilledTonalButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    shape: Shape = ButtonDefaults.shape,
    colors: ButtonColors = manulSecondaryButtonColors(),
    elevation: ButtonElevation? = ButtonDefaults.filledTonalButtonElevation(),
    contentPadding: PaddingValues = ButtonDefaults.ContentPadding,
    interactionSource: MutableInteractionSource? = null,
    content: @Composable RowScope.() -> Unit,
) = MaterialFilledTonalButton(
    onClick = onClick,
    modifier = modifier,
    enabled = enabled,
    shape = shape,
    colors = colors,
    elevation = elevation,
    contentPadding = contentPadding,
    interactionSource = interactionSource,
) {
    CompositionLocalProvider(
        LocalTextStyle provides MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
    ) {
        content()
    }
}

@Composable
internal fun manulSwitchColors() = SwitchDefaults.colors(
    checkedTrackColor = ManulPalette.primary,
    checkedThumbColor = Color.White,
    uncheckedTrackColor = ManulPalette.surfaceSecondary,
    uncheckedBorderColor = ManulPalette.border,
    uncheckedThumbColor = ManulPalette.secondaryText,
)

@Composable
internal fun manulHomeTheme(darkMode: Boolean, hebrew: Boolean, content: @Composable () -> Unit) {
    val colors = if (darkMode) {
        darkColorScheme(
            primary = ManulPalette.primary,
            onPrimary = Color.White,
            secondary = ManulPalette.secondary,
            secondaryContainer = ManulSecondaryContainer,
            onSecondaryContainer = ManulSecondaryText,
            background = ManulPalette.background,
            surface = ManulPalette.surface,
            surfaceVariant = ManulPalette.surfaceSecondary,
            surfaceContainerLowest = ManulPalette.background,
            surfaceContainerLow = ManulPalette.surfaceSecondary,
            surfaceContainer = ManulPalette.surfaceSecondary,
            surfaceContainerHigh = ManulPalette.surfaceSecondary,
            surfaceContainerHighest = ManulPalette.surfaceSecondary,
            onBackground = ManulPalette.text,
            onSurface = ManulPalette.text,
            onSurfaceVariant = ManulPalette.secondaryText,
            outline = ManulPalette.border,
            outlineVariant = ManulPalette.border,
        )
    } else {
        lightColorScheme(
            primary = ManulPalette.lightPrimary,
            secondary = ManulPalette.secondary,
            background = ManulPalette.lightBackground,
            surface = Color.White,
            onBackground = Color(0xFF0F172A),
            onSurface = Color(0xFF0F172A),
            onSurfaceVariant = Color(0xFF475569),
            outline = Color(0xFFCBD5E1),
            outlineVariant = Color(0xFFE2E8F0),
        )
    }
    MaterialTheme(colorScheme = colors) {
        androidx.compose.runtime.CompositionLocalProvider(
            LocalLayoutDirection provides if (hebrew) LayoutDirection.Rtl else LayoutDirection.Ltr,
            content = content,
        )
    }
}
