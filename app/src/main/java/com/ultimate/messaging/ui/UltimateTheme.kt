package com.ultimate.messaging.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import com.ultimate.messaging.pdu.ThemePalette

@Composable
fun UltimateTheme(
    palette: ThemePalette,
    content: @Composable () -> Unit
) {
    val scheme = when (palette) {
        ThemePalette.CYBER_AMOLED -> darkColorScheme(
            primary = Color(0xFF00E5FF),
            secondary = Color(0xFFE040FB),
            tertiary = Color(0xFF00E676),
            background = Color(0xFF05070A),
            surface = Color(0xFF0C1017),
            error = Color(0xFFFF5252)
        )
        ThemePalette.SUNSET_CORAL -> darkColorScheme(
            primary = Color(0xFFFF7043),
            secondary = Color(0xFFFFCA28),
            tertiary = Color(0xFF26A69A),
            background = Color(0xFF140D0B),
            surface = Color(0xFF211613),
            error = Color(0xFFFF5252)
        )
        ThemePalette.OCEANIC_TEAL -> lightColorScheme(
            primary = Color(0xFF00796B),
            secondary = Color(0xFF0288D1),
            tertiary = Color(0xFF5E35B1),
            background = Color(0xFFF3F9FA),
            surface = Color(0xFFFFFFFF),
            error = Color(0xFFD32F2F)
        )
    }

    MaterialTheme(colorScheme = scheme, content = content)
}
