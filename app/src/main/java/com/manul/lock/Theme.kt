package com.manul.lock

import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.LayoutDirection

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
            secondary = Color(0xFF10B981),
            background = Color(0xFF090D12),
            surface = Color(0xFF141A22),
            onBackground = Color(0xFFF8FAFC),
            onSurface = Color(0xFFF8FAFC),
            onSurfaceVariant = Color(0xFFCBD5E1),
            outline = Color(0xFF64748B),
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
