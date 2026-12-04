package com.sempr.production.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.sempr.production.ui.theme.SemColors

/**
 * Оригинальный геометрический орнамент SemPR (ромбы, ступенчатые кресты),
 * нарисованный кодом. Не копирует конкретный ковёр или чужой рисунок.
 */
@Composable
fun OrnamentField(modifier: Modifier, alpha: Float = 0.55f, cell: Dp = 34.dp) {
    Canvas(modifier) {
        val c = cell.toPx()
        val cols = (size.width / c).toInt() + 2
        val rows = (size.height / c).toInt() + 2
        for (row in -1..rows) {
            for (col in -1..cols) {
                val cx = col * c + if (row % 2 == 0) 0f else c / 2f
                val cy = row * c * 0.85f
                drawMotif(Offset(cx, cy), c * 0.5f, (row + col) % 3, alpha)
            }
        }
        // мягкое затухание к центру экрана
        drawRect(
            Brush.radialGradient(
                listOf(SemColors.Black, SemColors.Black.copy(alpha = 0.85f), Color.Transparent),
                center = Offset(0f, size.height),
                radius = size.maxDimension * 0.9f,
            ),
        )
    }
}

private fun DrawScope.drawMotif(c: Offset, r: Float, variant: Int, alpha: Float) {
    val outer = when (variant) {
        0 -> SemColors.CarpetRed
        1 -> SemColors.CarpetTeal
        else -> SemColors.Copper
    }.copy(alpha = alpha)
    val inner = when (variant) {
        0 -> SemColors.CarpetTeal
        1 -> SemColors.CarpetRed
        else -> SemColors.GoldDeep
    }.copy(alpha = alpha)
    drawPath(diamond(c, r), outer)
    drawPath(diamond(c, r * 0.62f), inner)
    drawPath(diamond(c, r * 0.26f), SemColors.Cream.copy(alpha = alpha * 0.9f))
    // ступенчатый крест
    val s = r * 0.12f
    val cross = SemColors.Black.copy(alpha = alpha * 0.8f)
    drawRect(cross, Offset(c.x - s / 2, c.y - r * 0.45f), androidx.compose.ui.geometry.Size(s, r * 0.9f))
    drawRect(cross, Offset(c.x - r * 0.45f, c.y - s / 2), androidx.compose.ui.geometry.Size(r * 0.9f, s))
    drawPath(diamond(c, r), SemColors.Black.copy(alpha = alpha * 0.6f), style = Stroke(r * 0.06f))
}

private fun diamond(c: Offset, r: Float) = Path().apply {
    moveTo(c.x, c.y - r)
    lineTo(c.x + r, c.y)
    lineTo(c.x, c.y + r)
    lineTo(c.x - r, c.y)
    close()
}

/** Логотип: восьмиконечная звезда из двух квадратов с центральным ромбом. */
@Composable
fun SemLogo(size: Dp = 44.dp) {
    Canvas(Modifier.size(size)) {
        val c = center
        val r = this.size.minDimension * 0.34f
        val stroke = Stroke(this.size.minDimension * 0.05f)
        val sq = Path().apply {
            moveTo(c.x - r, c.y - r); lineTo(c.x + r, c.y - r); lineTo(c.x + r, c.y + r); lineTo(c.x - r, c.y + r); close()
        }
        drawPath(sq, SemColors.Gold, style = stroke)
        rotate(45f, c) { drawPath(sq, SemColors.Gold, style = stroke) }
        drawPath(diamond(c, r * 0.45f), SemColors.Gold)
        drawCircle(SemColors.Black, r * 0.14f, c)
    }
}
