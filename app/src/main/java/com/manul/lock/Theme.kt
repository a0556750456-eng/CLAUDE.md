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

private val ManulSecondaryContainer = Color(0xFF141C2B)
private val ManulSecondaryText = Color(0xFFF8FAFC)
private val ManulSecondaryBorder = Color(0xFF38BDF8)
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
    checkedTrackColor = Color(0xFF10B981),
    checkedThumbColor = Color.White,
    uncheckedTrackColor = Color(0xFF334155),
    uncheckedBorderColor = Color(0xFF64748B),
    uncheckedThumbColor = Color(0xFFCBD5E1),
)

@Composable
internal fun manulHomeTheme(darkMode: Boolean, hebrew: Boolean, content: @Composable () -> Unit) {
    val colors = if (darkMode) {
        darkColorScheme(
            primary = Color(0xFF38BDF8),
            onPrimary = Color(0xFF070A0F),
            secondary = Color(0xFF10B981),
            secondaryContainer = ManulSecondaryContainer,
            onSecondaryContainer = ManulSecondaryText,
            background = Color(0xFF070A0F),
            surface = Color(0xFF0E141F),
            surfaceVariant = Color(0xFF0E141F),
            surfaceContainerLowest = Color(0xFF070A0F),
            surfaceContainerLow = Color(0xFF0E141F),
            surfaceContainer = Color(0xFF0E141F),
            surfaceContainerHigh = Color(0xFF0E141F),
            surfaceContainerHighest = Color(0xFF0E141F),
            onBackground = Color(0xFFF8FAFC),
            onSurface = Color(0xFFF8FAFC),
            onSurfaceVariant = Color(0xFFCBD5E1),
            outline = Color(0xFF64748B),
            outlineVariant = Color(0xFF1E293B),
        )
    } else {
        lightColorScheme(
            primary = Color(0xFF0284C7),
            secondary = Color(0xFF059669),
            background = Color(0xFFF1F5F9),
            surface = Color.White,
            onBackground = Color(0xFF0F172A),
            onSurface = Color(0xFF0F172A),
            onSurfaceVariant = Color(0xFF475569),
        )
    }
    MaterialTheme(colorScheme = colors) {
        androidx.compose.runtime.CompositionLocalProvider(
            LocalLayoutDirection provides if (hebrew) LayoutDirection.Rtl else LayoutDirection.Ltr,
            content = content,
        )
    }
}
