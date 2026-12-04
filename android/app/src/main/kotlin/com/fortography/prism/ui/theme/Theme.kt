package com.fortography.prism.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

enum class PrismAccent(val label: String, val darkColor: Color, val lightColor: Color) {
    SAPPHIRE("蔚蓝", Color(0xFF38BDF8), Color(0xFF2563EB)),
    EMERALD("翡翠", Color(0xFF34D399), Color(0xFF059669)),
    AMBER("琥珀", Color(0xFFFBBF24), Color(0xFFD97706)),
    ROSE("玫瑰", Color(0xFFFB7185), Color(0xFFE11D48)),
    VIOLET("紫晶", Color(0xFFA78BFA), Color(0xFF7C3AED)),
    SLATE("钛灰", Color(0xFFCBD5E1), Color(0xFF475569)),
}

@Composable
fun PrismTheme(
    darkTheme: Boolean = true,
    accent: PrismAccent = PrismAccent.SAPPHIRE,
    content: @Composable () -> Unit,
) {
    val scheme = if (darkTheme) {
        darkColorScheme(
            primary = accent.darkColor,
            onPrimary = Color(0xFF082F49),
            background = Color(0xFF0B1120),
            surface = Color(0xCC0F172A),
            surfaceVariant = Color(0xFF1E293B),
            onBackground = Color(0xFFF1F5F9),
            onSurface = Color(0xFFF1F5F9),
            onSurfaceVariant = Color(0xFF94A3B8),
            outline = Color(0x1AFFFFFF),
        )
    } else {
        lightColorScheme(
            primary = accent.lightColor,
            onPrimary = Color.White,
            background = Color(0xFFF1F5F9),
            surface = Color(0xCCFFFFFF),
            surfaceVariant = Color(0xFFE2E8F0),
            onBackground = Color(0xFF0F172A),
            onSurface = Color(0xFF0F172A),
            onSurfaceVariant = Color(0xFF64748B),
            outline = Color(0x140F172A),
        )
    }

    MaterialTheme(
        colorScheme = scheme,
        content = content,
    )
}
