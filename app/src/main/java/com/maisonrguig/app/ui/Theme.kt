package com.maisonrguig.app.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/** Palette of the reference app: brown, cream and chocolate. */
object Colors {
    val Brown = Color(0xFF79553B)
    val Cream = Color(0xFFF5EEE5)
    val Gold = Color(0xFFB89562)
    val Ink = Color(0xFF30251E)
    val Muted = Color(0xFF6B5D52)
    val Line = Color(0xFFE5D8C7)
    val FieldLine = Color(0xFF9C8B7B)
    val OnBrown = Color(0xFFF6E5CD)
    val Danger = Color(0xFF9E3E37)
    val Green = Color(0xFF315D48)
    val Late = Color(0xFFA8400F)
    val LateBackground = Color(0xFFFCE9DD)
}

private val scheme =
    lightColorScheme(
        primary = Colors.Brown,
        onPrimary = Color.White,
        primaryContainer = Colors.Line,
        onPrimaryContainer = Colors.Ink,
        secondary = Colors.Gold,
        secondaryContainer = Colors.Cream,
        onSecondaryContainer = Colors.Ink,
        background = Colors.Cream,
        onBackground = Colors.Ink,
        surface = Color.White,
        onSurface = Colors.Ink,
        onSurfaceVariant = Colors.Muted,
        surfaceContainerHigh = Color.White,
        surfaceContainerHighest = Color.White,
        outline = Colors.FieldLine,
        outlineVariant = Colors.Line,
        error = Colors.Danger,
    )

/** Read at arm's length on a counter, so nothing is smaller than 15 sp. */
private val typography =
    Typography().run {
        copy(
            headlineMedium = headlineMedium.copy(fontSize = 28.sp, fontWeight = FontWeight.Bold),
            titleLarge = titleLarge.copy(fontSize = 20.sp, fontWeight = FontWeight.Bold),
            titleMedium = titleMedium.copy(fontSize = 17.sp, fontWeight = FontWeight.SemiBold),
            bodyLarge = bodyLarge.copy(fontSize = 17.sp, lineHeight = 25.sp),
            bodyMedium = bodyMedium.copy(fontSize = 15.sp, lineHeight = 21.sp),
            bodySmall = bodySmall.copy(fontSize = 15.sp, lineHeight = 20.sp),
            labelLarge = labelLarge.copy(fontSize = 16.sp, fontWeight = FontWeight.Bold),
        )
    }

@Composable
fun MaisonTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = scheme, typography = typography, content = content)
}
