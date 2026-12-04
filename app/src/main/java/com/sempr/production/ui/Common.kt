package com.sempr.production.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sempr.production.ui.theme.SemColors

@Composable
fun SemChip(
    text: String,
    selected: Boolean,
    enabled: Boolean = true,
    accent: Color = SemColors.Blue,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(8.dp)
    Box(
        modifier = Modifier
            .padding(end = 6.dp)
            .background(if (selected) accent.copy(alpha = 0.22f) else SemColors.DarkGray, shape)
            .border(1.dp, if (selected) accent else SemColors.Line, shape)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 7.dp),
    ) {
        Text(
            text = text,
            color = when {
                !enabled -> SemColors.Muted.copy(alpha = 0.5f)
                selected -> SemColors.White
                else -> SemColors.Muted
            },
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
        )
    }
}

@Composable
fun TopBar(title: String, onBack: () -> Unit, trailing: @Composable () -> Unit = {}) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(SemColors.Black)
            .padding(horizontal = 8.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "‹ Назад",
            color = SemColors.Blue,
            fontSize = 15.sp,
            modifier = Modifier
                .clickable(onClick = onBack)
                .padding(8.dp),
        )
        Text(
            text = title,
            color = SemColors.White,
            fontSize = 16.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier
                .weight(1f)
                .padding(start = 4.dp),
        )
        trailing()
    }
}
