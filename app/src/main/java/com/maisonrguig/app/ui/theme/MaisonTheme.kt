package com.maisonrguig.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/** Calm beige, white and brown, after the visual references in PROJECT_PLAN.md §8. */
object MaisonColors {
    val Brown = Color(0xFF5D4037)
    val DarkBrown = Color(0xFF3E2723)
    val Caramel = Color(0xFFA9714B)
    val Beige = Color(0xFFF5EEE4)
    val Cream = Color(0xFFFFFCF7)
    val Sand = Color(0xFFEADBC8)
    val Muted = Color(0xFF7A675B)

    /** Overdue orders: a warm terracotta that stands out from the browns. */
    val Overdue = Color(0xFFB3401B)
    val OverdueContainer = Color(0xFFFBE1D6)
    val Ready = Color(0xFF2E6B3A)
    val ReadyContainer = Color(0xFFDCEFD9)
}

private val scheme =
    lightColorScheme(
        primary = MaisonColors.Brown,
        onPrimary = Color.White,
        primaryContainer = MaisonColors.Sand,
        onPrimaryContainer = MaisonColors.DarkBrown,
        secondary = MaisonColors.Caramel,
        onSecondary = Color.White,
        secondaryContainer = Color(0xFFF3E3D3),
        onSecondaryContainer = MaisonColors.DarkBrown,
        background = MaisonColors.Beige,
        onBackground = MaisonColors.DarkBrown,
        surface = MaisonColors.Cream,
        onSurface = MaisonColors.DarkBrown,
        surfaceVariant = Color(0xFFEFE4D6),
        onSurfaceVariant = MaisonColors.Muted,
        outline = Color(0xFFBCA996),
        outlineVariant = Color(0xFFDCCDBB),
    )

/** Slightly larger text than the Material defaults: the app is read at arm's length on a counter. */
private val typography =
    Typography().let { base ->
        base.copy(
            headlineSmall = base.headlineSmall.copy(fontWeight = FontWeight.SemiBold),
            titleLarge = base.titleLarge.copy(fontWeight = FontWeight.SemiBold),
            titleMedium = base.titleMedium.copy(fontSize = 18.sp, fontWeight = FontWeight.SemiBold),
            bodyLarge = base.bodyLarge.copy(fontSize = 17.sp),
            bodyMedium = base.bodyMedium.copy(fontSize = 15.sp),
            labelLarge = base.labelLarge.copy(fontSize = 16.sp),
        )
    }

val CountStyle = TextStyle(fontSize = 40.sp, fontWeight = FontWeight.Bold)

@Composable
fun MaisonTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = scheme, typography = typography, content = content)
}
