package com.shakhov.familysteps.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

val Accent = Color(0xFF3DDC97)
val AccentDark = Color(0xFF12A36B)
val WorkColor = Color(0xFFFFB547)

private val Light = lightColorScheme(
    primary = AccentDark, onPrimary = Color.White,
    background = Color(0xFFFAFAFA), surface = Color.White,
    surfaceVariant = Color(0xFFF0F0F0), onSurfaceVariant = Color(0xFF6B6B6B),
    onBackground = Color(0xFF111111), onSurface = Color(0xFF111111),
    outline = Color(0xFFE2E2E2),
)
private val Dark = darkColorScheme(
    primary = Accent, onPrimary = Color(0xFF00210F),
    background = Color(0xFF0E0E0E), surface = Color(0xFF161616),
    surfaceVariant = Color(0xFF222222), onSurfaceVariant = Color(0xFF9A9A9A),
    onBackground = Color(0xFFF2F2F2), onSurface = Color(0xFFF2F2F2),
    outline = Color(0xFF2C2C2C),
)

private val Type = Typography(
    displayLarge = TextStyle(fontSize = 56.sp, fontWeight = FontWeight.Light, letterSpacing = (-1).sp),
    titleLarge = TextStyle(fontSize = 22.sp, fontWeight = FontWeight.Medium),
    titleMedium = TextStyle(fontSize = 17.sp, fontWeight = FontWeight.Medium),
    bodyLarge = TextStyle(fontSize = 16.sp),
    bodyMedium = TextStyle(fontSize = 14.sp),
    labelMedium = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.Medium, letterSpacing = 0.5.sp),
)

@Composable
fun AppTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (isSystemInDarkTheme()) Dark else Light,
        typography = Type,
        content = content
    )
}
