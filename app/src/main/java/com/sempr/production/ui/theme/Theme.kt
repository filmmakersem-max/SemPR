package com.sempr.production.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/** Палитра SemPR: тёмная киностудия, золото, медь, ковровые красный и бирюзовый. */
object SemColors {
    val Black = Color(0xFF0B0C0B)
    val Graphite = Color(0xFF191A18)
    val DarkGray = Color(0xFF24251F)
    val Line = Color(0xFF3A3830)
    val White = Color(0xFFF1EBDD)
    val Muted = Color(0xFF9A9384)

    val Gold = Color(0xFFD4AE72)
    val GoldDeep = Color(0xFFA8844B)
    val Copper = Color(0xFF6E2E1C)
    val CopperBright = Color(0xFFB4532F)
    val Cream = Color(0xFFE9DCC0)
    val CarpetRed = Color(0xFF8E2A22)
    val CarpetTeal = Color(0xFF1E5C5A)

    /** Основной акцент интерфейса (исторически назывался Blue). */
    val Blue = Gold
    val Red = Color(0xFFC62A22)
    val Green = Color(0xFF3CC47C)
    val Amber = Color(0xFFE0A33C)
    val Teal = Color(0xFF2E9C8F)
}

@Composable
fun SemTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = SemColors.Gold,
            onPrimary = SemColors.Black,
            secondary = SemColors.CopperBright,
            background = SemColors.Black,
            onBackground = SemColors.White,
            surface = SemColors.Graphite,
            onSurface = SemColors.White,
            surfaceVariant = SemColors.DarkGray,
            onSurfaceVariant = SemColors.Muted,
            error = SemColors.Red,
        ),
        content = content,
    )
}

/** Честный статус каждой функции (п. 32 ТЗ). */
enum class FeatureStatus(val title: String, val color: Color) {
    FULL("Работает", SemColors.Green),
    HARDWARE("Зависит от устройства", SemColors.Gold),
    SOFTWARE("Программная обработка", SemColors.Gold),
    EXPERIMENTAL("Экспериментально", SemColors.Amber),
    UNSUPPORTED("Не поддерживается", SemColors.Red),
    PLANNED("В разработке", SemColors.Muted),
}
