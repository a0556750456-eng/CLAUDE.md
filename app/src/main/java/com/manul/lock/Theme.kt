package com.manul.lock

import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Button as MaterialButton
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ButtonElevation
import androidx.compose.material3.OutlinedButton as MaterialOutlinedButton
import androidx.compose.material3.TextButton as MaterialTextButton
import androidx.compose.material3.FilledTonalButton as MaterialFilledTonalButton
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.material3.LocalTextStyle
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.LayoutDirection

internal object ManulPalette {
    val background = Color(0xFF101A33)
    val surface = Color(0xFF1B2748)
    val surfaceSecondary = Color(0xFF27355E)
    val border = Color(0xFF7C9BFF)
    val primary = Color(0xFF2563EB)
    val secondary = Color(0xFF9B7BFF)
    val secondaryBorder = Color(0xFFA9BCFF)
    val text = Color(0xFFF8FAFC)
    val secondaryText = Color(0xFFCBD5E1)
    val onPrimary = Color(0xFFFFFFFF)
    val primaryContainer = Color(0xFF27337A)
    val navyDeep = Color(0xFF16213F)
    val navy = Color(0xFF1E2C52)
    val navyRaised = Color(0xFF2C3E73)
    val steel = Color(0xFF4A5FA5)
    val steelLight = Color(0xFFA9BCFF)
    val scrim = Color(0xB8000000)
    val lightBackground = Color(0xFFEEF2FF)
    val lightSurface = Color(0xFFFFFFFF)
    val lightSurfaceVariant = Color(0xFFDDE6FF)
    val lightContainer = Color(0xFFE6EBFF)
    val lightContainerHigh = Color(0xFFCBD5E1)
    val lightText = Color(0xFF0F172A)
    val lightSecondaryText = Color(0xFF475569)
    val lightBorder = Color(0xFFCBD5E1)
    val lightPrimary = Color(0xFF2563EB)
    val success = Color(0xFF15803D)
    val warning = Color(0xFFD97706)
    val danger = Color(0xFFDC2626)
}

internal object ManulSpacing {
    val screen = 20.dp
    val section = 16.dp
    val cardPadding = 18.dp
    val item = 12.dp
    val small = 8.dp
}

internal val ManulShapes = Shapes(
    extraSmall = RoundedCornerShape(14.dp),
    small = RoundedCornerShape(20.dp),
    medium = RoundedCornerShape(26.dp),
    large = RoundedCornerShape(32.dp),
    extraLarge = RoundedCornerShape(40.dp),
)

internal val ManulTypography = Typography(
    headlineSmall = TextStyle(fontSize = 26.sp, lineHeight = 32.sp, fontWeight = FontWeight.Bold),
    titleLarge = TextStyle(fontSize = 21.sp, lineHeight = 27.sp, fontWeight = FontWeight.Bold),
    titleMedium = TextStyle(fontSize = 17.sp, lineHeight = 23.sp, fontWeight = FontWeight.SemiBold),
    titleSmall = TextStyle(fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold),
    bodyLarge = TextStyle(fontSize = 16.sp, lineHeight = 23.sp),
    bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 20.sp),
    bodySmall = TextStyle(fontSize = 12.5.sp, lineHeight = 17.sp),
    labelLarge = TextStyle(fontSize = 14.sp, lineHeight = 18.sp, fontWeight = FontWeight.SemiBold),
    labelMedium = TextStyle(fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium),
    labelSmall = TextStyle(fontSize = 12.sp, lineHeight = 15.sp, fontWeight = FontWeight.Medium),
)

private val ManulSecondaryContainer = ManulPalette.surfaceSecondary
private val ManulSecondaryText = ManulPalette.text
private val ManulSecondaryBorder = ManulPalette.secondaryBorder
private val ManulDisabledText = ManulPalette.lightBorder

@Composable
internal fun Button(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    shape: Shape = ButtonDefaults.shape,
    colors: ButtonColors = ButtonDefaults.buttonColors(
        containerColor = MaterialTheme.colorScheme.primary,
        contentColor = MaterialTheme.colorScheme.onPrimary,
        disabledContainerColor = MaterialTheme.colorScheme.surfaceVariant,
        disabledContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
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
    containerColor = MaterialTheme.colorScheme.secondaryContainer,
    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
    disabledContainerColor = MaterialTheme.colorScheme.surfaceVariant,
    disabledContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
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
    checkedTrackColor = MaterialTheme.colorScheme.primary,
    checkedBorderColor = Color(0xFF9B7BFF),
    checkedThumbColor = ManulPalette.onPrimary,
    // Scheme colors (identical values in Dark) so an unchecked switch
    // stays light in Light mode instead of a dark navy track.
    uncheckedTrackColor = MaterialTheme.colorScheme.surfaceVariant,
    uncheckedBorderColor = MaterialTheme.colorScheme.outline,
    uncheckedThumbColor = MaterialTheme.colorScheme.onSurfaceVariant,
    disabledCheckedTrackColor = ManulPalette.steel,
    disabledCheckedThumbColor = ManulPalette.secondaryText,
    disabledUncheckedTrackColor = ManulPalette.surface,
    disabledUncheckedBorderColor = ManulPalette.border,
    disabledUncheckedThumbColor = ManulPalette.steelLight,
)

@Composable
internal fun manulCardColors() = CardDefaults.cardColors(
    containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.82f),
    contentColor = MaterialTheme.colorScheme.onSurface,
    disabledContainerColor = MaterialTheme.colorScheme.surfaceVariant,
    disabledContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
)

@Composable
internal fun manulColorScheme(darkMode: Boolean): ColorScheme = if (darkMode) {
        darkColorScheme(
            primary = ManulPalette.primary,
            onPrimary = ManulPalette.onPrimary,
            primaryContainer = ManulPalette.primaryContainer,
            onPrimaryContainer = ManulPalette.text,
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
            tertiary = ManulPalette.warning,
            error = ManulPalette.danger,
            outline = ManulPalette.border,
            outlineVariant = ManulPalette.border,
        )
    } else {
        lightColorScheme(
            primary = ManulPalette.lightPrimary,
            onPrimary = ManulPalette.onPrimary,
            primaryContainer = ManulPalette.lightContainer,
            onPrimaryContainer = ManulPalette.lightText,
            secondary = ManulPalette.secondary,
            onSecondary = ManulPalette.onPrimary,
            tertiary = ManulPalette.warning,
            onTertiary = ManulPalette.onPrimary,
            background = ManulPalette.lightBackground,
            surface = ManulPalette.lightSurface,
            onBackground = ManulPalette.lightText,
            onSurface = ManulPalette.lightText,
            onSurfaceVariant = ManulPalette.lightSecondaryText,
            surfaceVariant = ManulPalette.lightSurfaceVariant,
            surfaceContainerLowest = ManulPalette.lightSurface,
            surfaceContainerLow = ManulPalette.lightContainer,
            surfaceContainer = ManulPalette.lightContainer,
            surfaceContainerHigh = ManulPalette.lightSurfaceVariant,
            surfaceContainerHighest = ManulPalette.lightContainerHigh,
            secondaryContainer = ManulPalette.lightSurfaceVariant,
            onSecondaryContainer = ManulPalette.lightText,
            error = ManulPalette.danger,
            outline = ManulPalette.lightBorder,
            outlineVariant = ManulPalette.lightContainerHigh,
        )
    }

@Composable
internal fun manulHomeTheme(darkMode: Boolean, hebrew: Boolean, content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = manulColorScheme(darkMode), typography = ManulTypography, shapes = ManulShapes) {
        androidx.compose.runtime.CompositionLocalProvider(
            LocalLayoutDirection provides if (hebrew) LayoutDirection.Rtl else LayoutDirection.Ltr,
            content = content,
        )
    }
}



// Approved design: deep navy -> blue -> violet ambient gradient, glass
// surfaces, large radii, glowing switches. No Sony/PS5 branding, and
// beauty is not sacrificed for battery saving (static gradient only).
internal val ManulGradient = Brush.linearGradient(
    listOf(Color(0xFF16213F), Color(0xFF24407C), Color(0xFF33509E), Color(0xFF4B3E8F))
)

// Light counterpart of the home gradient, so switching to light mode
// actually lightens the home screen instead of leaving it navy.
internal val ManulLightGradient = Brush.linearGradient(
    listOf(Color(0xFFEEF2FF), Color(0xFFDDE6FF), Color(0xFFC7D2FE), Color(0xFFDDD6FE))
)

internal fun manulHomeGradient(darkMode: Boolean): Brush =
    if (darkMode) ManulGradient else ManulLightGradient

internal val ManulGlassBorder = Color(0xFF9DB4FF).copy(alpha = 0.80f)

@Composable
internal fun ManulGradientBackground(content: @Composable () -> Unit) {
    Box(Modifier.fillMaxSize().background(ManulGradient)) { content() }
}
