package com.sempr.production.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

object SemColors {
    val Black = Color(0xFF050505)
    val Graphite = Color(0xFF15171A)
    val DarkGray = Color(0xFF24272B)
    val Line = Color(0xFF34383E)
    val White = Color(0xFFF2F4F7)
    val Muted = Color(0xFF8A9099)
    val Blue = Color(0xFF2E7BFF)
    val Red = Color(0xFFE5242B)
    val Green = Color(0xFF2BD46A)
    val Amber = Color(0xFFFFB020)
}

@Composable
fun SemTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = SemColors.Blue,
            onPrimary = Color.White,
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
    HARDWARE("Зависит от устройства", SemColors.Blue),
    SOFTWARE("Программная обработка", SemColors.Blue),
    EXPERIMENTAL("Экспериментально", SemColors.Amber),
    UNSUPPORTED("Не поддерживается", SemColors.Red),
    PLANNED("В разработке", SemColors.Muted),
}
